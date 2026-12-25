package dev.anticheat.plugin;

import dev.anticheat.core.Detection;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

import java.util.*;

final class Commands implements TabExecutor {
    private static final List<String> SUBS = List.of("help", "gui", "alerts", "info", "violations", "evidence",
            "history", "freeze", "unfreeze", "freezeinfo", "reload", "stats", "version");
    private final AntiCheatPlugin plugin;

    Commands(AntiCheatPlugin plugin) { this.plugin = plugin; }

    private static void say(CommandSender s, String m) { s.sendMessage(Component.text(m)); }

    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        String sub = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
        if (!SUBS.contains(sub)) sub = "help";
        String needed = switch (sub) {
            case "freeze", "unfreeze" -> "anticheat.freeze";
            case "reload" -> "anticheat.reload";
            case "alerts" -> "anticheat.alerts";
            default -> "anticheat.view";
        };
        if (!s.hasPermission(needed)) {
            say(s, "You do not have permission.");
            return true;
        }
        switch (sub) {
            case "help" -> say(s, "/anticheat " + String.join("|", SUBS));
            case "version" -> say(s, "AntiCheat " + plugin.getPluginMeta().getVersion());
            case "stats" -> say(s, "Detections since start: " + plugin.stats);
            case "reload" -> {
                plugin.load();
                say(s, "Reloaded (database changes need a restart).");
            }
            case "gui" -> {
                if (s instanceof Player p) Gui.open(plugin, p);
                else say(s, "Players only.");
            }
            case "alerts" -> {
                if (!(s instanceof Player p)) say(s, "Players only.");
                else if (plugin.mutedAlerts.remove(p.getUniqueId())) say(s, "Alerts on.");
                else {
                    plugin.mutedAlerts.add(p.getUniqueId());
                    say(s, "Alerts off.");
                }
            }
            default -> {
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : null;
                if (t == null) {
                    say(s, "Usage: /anticheat " + sub + " <online player>");
                    return true;
                }
                target(s, sub, t);
            }
        }
        return true;
    }

    private void target(CommandSender s, String sub, Player t) {
        UUID id = t.getUniqueId();
        switch (sub) {
            case "info" -> say(s, "%s %s ping=%dms VL=%s frozen=%s".formatted(t.getName(), plugin.platform(t),
                    t.getPing(), plugin.scoring.levels(id, System.currentTimeMillis()),
                    plugin.freezes.get(id).isPresent()));
            case "violations" -> say(s, "VL: " + plugin.scoring.levels(id, System.currentTimeMillis()));
            case "freeze" -> say(s, plugin.freeze(t, (long) (plugin.cfg("freeze").getDouble("manual-seconds", 10) * 1000),
                    "staff request", s.getName(), false) ? "Frozen." : "Already frozen.");
            case "unfreeze" -> {
                if (plugin.freezes.unfreeze(id)) {
                    plugin.released(id, s.getName());
                    say(s, "Unfrozen.");
                } else say(s, "Not frozen.");
            }
            case "freezeinfo" -> say(s, plugin.freezes.get(id)
                    .map(f -> "Frozen, %.1fs left: %s".formatted(f.remaining(System.currentTimeMillis()) / 1000.0, f.reason()))
                    .orElse("Not frozen."));
            default -> history(plugin, s, id, sub.equals("evidence"));
        }
    }

    static void history(AntiCheatPlugin plugin, CommandSender s, UUID id, boolean detailed) {
        plugin.store.history(id, 10).whenComplete((list, error) -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (error != null) say(s, "Could not read history.");
                else if (list.isEmpty()) say(s, "No detections.");
                else for (Detection d : list) {
                    say(s, "%s %s %d%% VL %.1f".formatted(java.time.Instant.ofEpochMilli(d.time()), d.check(),
                            d.confidence(), d.vl()));
                    if (detailed) say(s, "  %s | %dms tps %.1f | %s %.0f %.0f %.0f | %s".formatted(d.evidence(),
                            d.ping(), d.tps(), d.world(), d.x(), d.y(), d.z(), d.state()));
                }
            });
        });
    }

    @Override public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        if (!s.hasPermission("anticheat.view")) return List.of();
        if (a.length == 1) return SUBS.stream().filter(x -> x.startsWith(a[0].toLowerCase(Locale.ROOT))).toList();
        return null; // Bukkit completes player names
    }
}
