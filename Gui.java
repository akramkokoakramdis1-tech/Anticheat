package dev.anticheat.plugin;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.*;

final class Gui implements Listener {
    static final class Holder implements InventoryHolder {
        final Map<Integer, UUID> slots = new HashMap<>();
        Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }

    private final AntiCheatPlugin plugin;

    Gui(AntiCheatPlugin plugin) { this.plugin = plugin; }

    static void open(AntiCheatPlugin plugin, Player viewer) {
        Holder h = new Holder();
        h.inventory = Bukkit.createInventory(h, 54, Component.text("AntiCheat: players"));
        ItemStack filler = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
        for (int i = 0; i < 54; i++) h.inventory.setItem(i, filler);
        int slot = 0;
        for (Player t : Bukkit.getOnlinePlayers()) {
            if (slot == 54) break;
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta m = (SkullMeta) head.getItemMeta();
            m.setOwningPlayer(t);
            m.displayName(Component.text(t.getName()));
            m.lore(List.of(Component.text(plugin.platform(t) + " " + t.getPing() + "ms"),
                    Component.text("VL " + plugin.scoring.levels(t.getUniqueId(), System.currentTimeMillis())),
                    Component.text("Frozen: " + plugin.freezes.get(t.getUniqueId()).isPresent()),
                    Component.text("Click for evidence")));
            head.setItemMeta(m);
            h.slots.put(slot, t.getUniqueId());
            h.inventory.setItem(slot++, head);
        }
        viewer.openInventory(h.inventory);
    }

    @EventHandler public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        UUID id = h.slots.get(e.getRawSlot());
        if (id != null && e.getWhoClicked() instanceof Player p && p.hasPermission("anticheat.view")) {
            p.closeInventory();
            Commands.history(plugin, p, id, true);
        }
    }

    @EventHandler public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }
}
