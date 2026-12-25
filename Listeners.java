package dev.anticheat.plugin;

import dev.anticheat.core.Checks;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.*;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;

import java.util.*;

final class Listeners implements Listener {
    private static final class Data {
        final Checks.History history = new Checks.History();
        final Checks.ClickRate clicks = new Checks.ClickRate();
        final Checks.Movement movement = new Checks.Movement();
        final Checks.Window targets = new Checks.Window(), places = new Checks.Window(), loots = new Checks.Window();
        long exemptUntil;
        int placeCounter;
    }

    private final AntiCheatPlugin plugin;
    private final Map<UUID, Data> players = new HashMap<>();

    Listeners(AntiCheatPlugin plugin) { this.plugin = plugin; }

    private Data data(Player p) { return players.computeIfAbsent(p.getUniqueId(), k -> new Data()); }

    private void exempt(Player p, long millis) {
        Data d = data(p);
        d.exemptUntil = Math.max(d.exemptUntil, System.currentTimeMillis() + millis);
        d.movement.reset();
    }

    void tick() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Location l = p.getLocation();
            data(p).history.add(now, l.getX(), l.getY(), l.getZ());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        Location from = e.getFrom(), to = e.getTo();
        if (plugin.freezes.get(p.getUniqueId()).isPresent()) {
            Location held = from.clone();
            held.setY(Math.min(from.getY(), to.getY())); // falling is still allowed
            held.setYaw(to.getYaw());
            held.setPitch(to.getPitch());
            e.setTo(held);
            exempt(p, 1000);
            return;
        }
        if (from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ()) return;
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR || p.getAllowFlight()
                || p.isGliding() || p.isRiptiding() || p.isInsideVehicle() || p.isSwimming() || p.isClimbing()
                || p.isInWater() || p.isInLava() || p.hasPotionEffect(PotionEffectType.LEVITATION)
                || p.hasPotionEffect(PotionEffectType.SLOW_FALLING)) {
            exempt(p, 3000);
            return;
        }
        if (nearSpecial(to)) exempt(p, 2000);
        Data d = data(p);
        if (System.currentTimeMillis() < d.exemptUntil) return;

        double horizontal = Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ());
        AttributeInstance speed = p.getAttribute(Attribute.MOVEMENT_SPEED);
        double scale = speed == null ? 1 : Math.max(1, speed.getValue() / 0.13);
        double limit = plugin.profile(p, "speed-limit", 0.45) * scale;
        d.movement.speed(horizontal, limit).ifPresent(ev -> plugin.flag(p, "movement", "speed", ev));

        boolean airborne = !supported(to) && p.getNearbyEntities(3, 3, 3).isEmpty();
        d.movement.hover(airborne, to.getY() - from.getY(), (int) plugin.profile(p, "hover-ticks", 20))
                .ifPresent(ev -> plugin.flag(p, "movement", "hover", ev));
    }

    private boolean supported(Location l) {
        for (double dx = -0.4; dx <= 0.4; dx += 0.4)
            for (double dz = -0.4; dz <= 0.4; dz += 0.4)
                for (double dy = -1.5; dy <= 0; dy += 0.5)
                    if (!l.clone().add(dx, dy, dz).getBlock().getType().isAir()) return true;
        return false;
    }

    private boolean nearSpecial(Location l) {
        for (int x = -1; x <= 1; x++)
            for (int y = -2; y <= 1; y++)
                for (int z = -1; z <= 1; z++) {
                    String n = l.clone().add(x, y, z).getBlock().getType().name();
                    if (n.contains("ICE") || n.contains("SLIME") || n.contains("HONEY") || n.contains("PISTON")
                            || n.contains("BUBBLE") || n.contains("WATER") || n.contains("LAVA")
                            || n.contains("SOUL") || n.contains("SCAFFOLDING") || n.contains("POWDER_SNOW")) return true;
                }
        return false;
    }

    @EventHandler(ignoreCancelled = true)
    public void onAttack(PrePlayerAttackEntityEvent e) {
        Player p = e.getPlayer();
        if (p.getGameMode() == GameMode.CREATIVE) return;
        Data d = data(p);
        long now = System.currentTimeMillis();
        d.clicks.click(now, plugin.profile(p, "max-cps", 18), plugin.cfg("detections").getDouble("autoclicker.min-stddev-ms", 8))
                .ifPresent(ev -> plugin.flag(p, "combat", "autoclicker", ev));
        int targets = d.targets.add(now, 250, e.getAttacked().getUniqueId());
        if (targets >= 3) plugin.flag(p, "combat", "multiaura", targets + " targets within 250ms");

        String item = p.getInventory().getItemInMainHand().getType().name();
        AttributeInstance range = p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        // Spears and maces have their own attack rules, so they are not judged.
        if (!(e.getAttacked() instanceof Player target) || range == null || item.endsWith("_SPEAR")
                || item.equals("MACE") || p.isInsideVehicle() || target.isInsideVehicle()) return;
        Location eye = p.getEyeLocation();
        BoundingBox box = target.getBoundingBox();
        double best = Double.MAX_VALUE;
        for (Checks.History.Pos at : data(target).history.since(now - p.getPing() - 200))
            best = Math.min(best, Checks.reach(eye.getX(), eye.getY(), eye.getZ(), at.x(), at.y(), at.z(),
                    box.getWidthX() / 2, box.getHeight()));
        double limit = range.getValue() + plugin.profile(p, "reach-tolerance", 0.4);
        if (best != Double.MAX_VALUE && best > limit)
            plugin.flag(p, "combat", "reach", "distance=%.2f limit=%.2f".formatted(best, limit));
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Data d = data(e.getPlayer());
        if (e.getPlayer().getGameMode() == GameMode.CREATIVE) return;
        int n = d.places.add(System.currentTimeMillis(), 1000, d.placeCounter++);
        if (n > plugin.cfg("detections").getInt("fastplace.max-per-second", 18)) {
            d.places.clear();
            plugin.flag(e.getPlayer(), "player", "fastplace", n + " blocks in 1s");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onLoot(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !e.isShiftClick()
                || e.getView().getTopInventory().getHolder() instanceof Gui.Holder) return;
        Data d = data(p);
        int n = d.loots.add(System.currentTimeMillis(), 300, e.getRawSlot());
        if (n >= plugin.cfg("detections").getInt("cheststealer.slots-per-300ms", 8)) {
            d.loots.clear();
            plugin.flag(p, "inventory", "cheststealer", n + " slots shift-clicked within 300ms");
        }
    }

    @EventHandler public void onVelocity(PlayerVelocityEvent e) { exempt(e.getPlayer(), 4000); }
    @EventHandler public void onRiptide(PlayerRiptideEvent e) { exempt(e.getPlayer(), 6000); }
    @EventHandler public void onTeleport(PlayerTeleportEvent e) {
        if (e.getCause() == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
                && plugin.freezes.get(e.getPlayer().getUniqueId()).isPresent()) e.setCancelled(true);
        exempt(e.getPlayer(), 3000);
    }
    @EventHandler public void onDamage(EntityDamageEvent e) { if (e.getEntity() instanceof Player p) exempt(p, 2000); }
    @EventHandler public void onKnockback(EntityKnockbackEvent e) { if (e.getEntity() instanceof Player p) exempt(p, 4000); }
    @EventHandler public void onJoin(PlayerJoinEvent e) { exempt(e.getPlayer(), 5000); }

    @EventHandler public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        players.remove(id);
        plugin.scoring.forget(id);
        plugin.mutedAlerts.remove(id);
        if (plugin.freezes.unfreeze(id)) plugin.released(id, "disconnect");
    }
}
