package dev.tearsmilk.prisonyfy.regions;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

final class WandListener implements Listener {

    private final RegionsModule rg;

    WandListener(RegionsModule rg) {
        this.rg = rg;
    }

    private boolean allowed(Player p) {
        return p.hasPermission("prisonyfy.rg") || p.hasPermission("prisonyfy.mine");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onInteract(PlayerInteractEvent e) {
        if (e.getClickedBlock() == null || !rg.isWand(e.getItem())) {
            return;
        }
        Player p = e.getPlayer();
        if (!allowed(p)) {
            return;
        }
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
            rg.setPos(p, 1, e.getClickedBlock().getLocation());
        } else if (e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            rg.setPos(p, 2, e.getClickedBlock().getLocation());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onBreak(BlockBreakEvent e) {
        if (rg.isWand(e.getPlayer().getInventory().getItemInMainHand()) && allowed(e.getPlayer())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    void onQuit(PlayerQuitEvent e) {
        rg.forget(e.getPlayer().getUniqueId());
    }
}
