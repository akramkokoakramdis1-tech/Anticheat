package dev.anticheat.plugin;

import dev.anticheat.core.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.SQLException;
import java.util.*;

public final class AntiCheatPlugin extends JavaPlugin {
    private static final String[] FILES = {"detections", "discord", "messages", "database", "freeze", "platforms"};
    private final Map<String, FileConfiguration> configs = new HashMap<>();
    private final Map<String, Long> alertTimes = new HashMap<>();
    final Set<UUID> mutedAlerts = new HashSet<>();
    final Map<String, Integer> stats = new TreeMap<>();
    Scoring scoring;
    FreezeManager freezes;
    Discord discord;
    Store store;

    @Override public void onEnable() {
        saveDefaultConfig();
        for (String f : FILES) if (!new File(getDataFolder(), f + ".yml").exists()) saveResource(f + ".yml", false);
        freezes = new FreezeManager(System::currentTimeMillis, 10_000);
        load();
        discord = new Discord(getLogger()::warning);
        try {
            FileConfiguration db = cfg("database");
            boolean mysql = "mysql".equalsIgnoreCase(db.getString("type"));
            String url = mysql ? db.getString("mysql.url")
                    : "jdbc:sqlite:" + new File(getDataFolder(), db.getString("sqlite-file", "data.db"));
            store = new Store(url, mysql ? db.getString("mysql.user") : null,
                    mysql ? db.getString("mysql.password") : null, getLogger()::warning);
        } catch (SQLException e) {
            getLogger().severe("Database unavailable, disabling: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        Listeners listeners = new Listeners(this);
        Commands commands = new Commands(this);
        getServer().getPluginManager().registerEvents(listeners, this);
        getServer().getPluginManager().registerEvents(new Gui(this), this);
        Objects.requireNonNull(getCommand("anticheat")).setExecutor(commands);
        Objects.requireNonNull(getCommand("anticheat")).setTabCompleter(commands);
        getServer().getScheduler().runTaskTimer(this, () -> {
            listeners.tick();
            for (FreezeManager.Freeze f : freezes.expire()) released(f.uuid(), "timer");
        }, 1, 1);
    }

    @Override public void onDisable() {
        if (freezes != null) freezes.clear();
        if (discord != null) discord.close();
        if (store != null) store.close();
    }

    void load() {
        reloadConfig();
        for (String f : FILES)
            configs.put(f, YamlConfiguration.loadConfiguration(new File(getDataFolder(), f + ".yml")));
        Scoring.Settings s = new Scoring.Settings(getConfig().getDouble("vl-decay-per-second", 0.1),
                getConfig().getLong("evidence-window-seconds", 60) * 1000,
                getConfig().getInt("confidence.medium", 50), getConfig().getInt("confidence.high", 75),
                getConfig().getInt("confidence.critical", 90));
        if (scoring == null) scoring = new Scoring(s); else scoring.settings(s);
        freezes.cooldown(cfg("freeze").getLong("cooldown-seconds", 10) * 1000);
    }

    FileConfiguration cfg(String name) { return configs.get(name); }

    Platform platform(Player p) {
        var pm = getServer().getPluginManager();
        if (pm.isPluginEnabled("floodgate")) {
            try {
                Class<?> api = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
                Object instance = api.getMethod("getInstance").invoke(null);
                boolean bedrock = (boolean) api.getMethod("isFloodgatePlayer", UUID.class)
                        .invoke(instance, p.getUniqueId());
                return bedrock ? Platform.BEDROCK : Platform.JAVA;
            } catch (ReflectiveOperationException e) {
                return Platform.UNKNOWN;
            }
        }
        return pm.isPluginEnabled("Geyser-Spigot") ? Platform.UNKNOWN : Platform.JAVA;
    }

    /** UNKNOWN uses the Bedrock profile because it is the more lenient one. */
    double profile(Player p, String key, double fallback) {
        String name = platform(p) == Platform.JAVA ? "java" : "bedrock";
        return cfg("platforms").getDouble(name + "." + key, fallback);
    }

    void flag(Player p, String category, String check, String evidence) {
        if (p.hasPermission("anticheat.bypass") || !cfg("detections").getBoolean(check + ".enabled", true)) return;
        double tps = Bukkit.getTPS()[0];
        if (tps < getConfig().getDouble("min-tps", 18) || p.getPing() > getConfig().getInt("max-ping", 300)) return;

        long now = System.currentTimeMillis();
        Scoring.Score score = scoring.flag(p.getUniqueId(), check, cfg("detections").getDouble(check + ".vl", 1),
                cfg("detections").getInt(check + ".max-confidence", 70), now);
        Location l = p.getLocation();
        String state = "gliding=" + p.isGliding() + " riptide=" + p.isRiptiding() + " water=" + p.isInWater()
                + " vehicle=" + p.isInsideVehicle();
        Detection d = new Detection(p.getUniqueId(), p.getName(), platform(p), category, check, score.vl(),
                score.confidence(), score.severity(), evidence, p.getPing(), tps, p.getWorld().getName(),
                l.getX(), l.getY(), l.getZ(), state, now);
        store.save(d);
        stats.merge(check, 1, Integer::sum);
        alert(d, now);
        if (score.severity().ordinal() >= Severity.HIGH.ordinal()) autoFreeze(p, d);
    }

    private void alert(Detection d, long now) {
        if (d.confidence() < getConfig().getInt("alerts.min-confidence", 50)) return;
        String key = d.uuid() + d.check() + d.severity();
        if (now - alertTimes.getOrDefault(key, 0L) < getConfig().getLong("alerts.cooldown-seconds", 10) * 1000) return;
        alertTimes.put(key, now);
        if (getConfig().getBoolean("alerts.enabled", true)
                && getConfig().getBoolean("alerts.categories." + d.category(), true)) {
            staff("%s: %s %d%% VL %.1f %s %dms | %s".formatted(d.player(), d.check(), d.confidence(), d.vl(),
                    d.platform(), d.ping(), d.evidence()));
        }
        Map<String, String> f = new LinkedHashMap<>();
        f.put("Player", d.player());
        f.put("UUID", d.uuid().toString());
        f.put("Platform", d.platform().name());
        f.put("Category", d.category());
        f.put("Confidence", d.confidence() + "%");
        f.put("Violation level", "%.1f".formatted(d.vl()));
        f.put("Evidence", d.evidence());
        f.put("Ping / TPS", d.ping() + "ms / " + "%.1f".formatted(d.tps()));
        f.put("Location", "%s %.0f %.0f %.0f".formatted(d.world(), d.x(), d.y(), d.z()));
        boolean critical = d.severity() == Severity.CRITICAL;
        String url = webhook(critical ? "critical" : d.category());
        discord.send(url, (critical ? "CRITICAL: " : "Detection: ") + d.check(), critical ? 0xE74C3C : 0xF1C40F, f);
    }

    private void autoFreeze(Player p, Detection d) {
        // Never interrupt flight or rides: freezing these could cause a fall or desync.
        if (!cfg("freeze").getBoolean("enabled", true) || p.isGliding() || p.isRiptiding() || p.isInsideVehicle()) return;
        boolean critical = d.severity() == Severity.CRITICAL;
        double seconds = cfg("freeze").getDouble(critical ? "critical-seconds" : "high-seconds", critical ? 3 : 2);
        freeze(p, (long) (seconds * 1000), d.check() + " (" + d.confidence() + "%)", "automatic", true);
    }

    boolean freeze(Player p, long millis, String reason, String actor, boolean automatic) {
        if (freezes.freeze(p.getUniqueId(), millis, reason, automatic).isEmpty()) return false;
        p.sendMessage(Component.text(cfg("messages").getString("frozen", "You are temporarily frozen."),
                NamedTextColor.RED));
        String detail = millis / 1000.0 + "s: " + reason;
        store.action(p.getUniqueId(), actor, "freeze", detail);
        staff("Froze " + p.getName() + " for " + detail);
        discord.send(webhook("freeze"), "Player frozen", 0x3498DB, Map.of("Player", p.getName(), "Detail", detail));
        return true;
    }

    void released(UUID id, String actor) {
        store.action(id, actor, "unfreeze", "");
        Player p = Bukkit.getPlayer(id);
        if (p != null) p.sendMessage(Component.text(cfg("messages").getString("unfrozen", "You can move again."),
                NamedTextColor.GREEN));
        discord.send(webhook("freeze"), "Player unfrozen", 0x2ECC71,
                Map.of("Player", p == null ? id.toString() : p.getName(), "By", actor));
    }

    private String webhook(String key) {
        String url = cfg("discord").getString("webhooks." + key, "");
        return url.isBlank() ? cfg("discord").getString("webhooks.general", "") : url;
    }

    private void staff(String message) {
        for (Player s : Bukkit.getOnlinePlayers())
            if (s.hasPermission("anticheat.alerts") && !mutedAlerts.contains(s.getUniqueId()))
                s.sendMessage(Component.text("[AntiCheat] " + message, NamedTextColor.GOLD));
    }
}
