package dev.tearsmilk.prisonyfy.economy;

import org.bukkit.Bukkit;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerJoinEvent;

final class CoinListener implements Listener {

    private final EconomyModule eco;

    CoinListener(EconomyModule eco) {
        this.eco = eco;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    void onDrop(org.bukkit.event.player.PlayerDropItemEvent e) {
        ItemStack it = e.getItemDrop().getItemStack();
        if (eco.isCoin(it) || (eco.sapphires() != null && eco.sapphires().isToken(it))) {
            e.setCancelled(true);
            eco.lang().actionbar(e.getPlayer(), "cannot-drop");
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    void onPlace(BlockPlaceEvent e) {
        if (eco.isCoin(e.getItemInHand())) {
            e.setCancelled(true);
            eco.lang().fail(e.getPlayer(), "cannot-place");
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block b = e.getClickedBlock();
        if (b != null && b.getType() == Material.COMPOSTER && eco.isCoin(e.getItem())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onConsume(PlayerItemConsumeEvent e) {
        if (eco.isCoin(e.getItem())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    void onInteractEntity(PlayerInteractEntityEvent e) {
        if (e.getRightClicked() instanceof AbstractVillager) {
            return;
        }
        ItemStack hand = e.getPlayer().getInventory().getItem(e.getHand());
        if (eco.isCoin(hand)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    void onHopper(InventoryMoveItemEvent e) {
        if (e.getDestination().getType() == InventoryType.COMPOSTER && eco.isCoin(e.getItem())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    void onCraft(PrepareItemCraftEvent e) {
        for (ItemStack i : e.getInventory().getMatrix()) {
            if (eco.isCoin(i)) {
                e.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler
    void onAnvil(PrepareAnvilEvent e) {
        if (eco.isCoin(e.getInventory().getFirstItem()) || eco.isCoin(e.getInventory().getSecondItem())) {
            e.setResult(null);
        }
    }

    @EventHandler
    void onGrindstone(PrepareGrindstoneEvent e) {
        for (ItemStack i : e.getInventory().getContents()) {
            if (eco.isCoin(i)) {
                e.setResult(null);
                return;
            }
        }
    }

    @EventHandler
    void onSmithing(PrepareSmithingEvent e) {
        for (ItemStack i : e.getInventory().getContents()) {
            if (eco.isCoin(i)) {
                e.setResult(null);
                return;
            }
        }
    }

    @EventHandler
    void onJoinLegacy(PlayerJoinEvent e) {
        eco.convertLegacy(e.getPlayer().getInventory(), e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void onOpenLegacy(InventoryOpenEvent e) {
        if (e.getPlayer() instanceof Player p) {
            eco.convertLegacy(e.getInventory(), p);
            eco.convertLegacy(p.getInventory(), p);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onPickupCoin(org.bukkit.event.entity.EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player p) || !eco.isCoin(e.getItem().getItemStack())) {
            return;
        }
        e.setCancelled(true);
        org.bukkit.inventory.Inventory tmp = Bukkit.createInventory(null, 9);
        tmp.setItem(0, e.getItem().getItemStack());
        e.getItem().remove();
        eco.convertLegacy(tmp, p);
    }
}
