package dev.tearsmilk.prisonyfy.regions;

import dev.tearsmilk.prisonyfy.mines.MinesModule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.projectiles.ProjectileSource;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class RegionListener implements Listener {

    private static final Set<CreatureSpawnEvent.SpawnReason> NATURAL = EnumSet.of(
            CreatureSpawnEvent.SpawnReason.NATURAL, CreatureSpawnEvent.SpawnReason.SPAWNER, CreatureSpawnEvent.SpawnReason.REINFORCEMENTS,
            CreatureSpawnEvent.SpawnReason.JOCKEY, CreatureSpawnEvent.SpawnReason.PATROL, CreatureSpawnEvent.SpawnReason.RAID,
            CreatureSpawnEvent.SpawnReason.VILLAGE_INVASION, CreatureSpawnEvent.SpawnReason.TRAP,
            CreatureSpawnEvent.SpawnReason.SILVERFISH_BLOCK, CreatureSpawnEvent.SpawnReason.ENDER_PEARL, CreatureSpawnEvent.SpawnReason.LIGHTNING,
            CreatureSpawnEvent.SpawnReason.DROWNED, CreatureSpawnEvent.SpawnReason.TRIAL_SPAWNER);

    private final RegionsModule rg;
    private final Map<UUID, Set<String>> inside = new HashMap<>();
    private final Map<UUID, Long> lastWarn = new HashMap<>();

    RegionListener(RegionsModule rg) {
        this.rg = rg;
    }

    private boolean inMine(Location loc) {
        MinesModule m = rg.plugin().module(MinesModule.class);
        return m != null && m.isMineBlock(loc);
    }

    private void deny(Player p, String key) {
        long now = System.currentTimeMillis();
        Long last = lastWarn.get(p.getUniqueId());
        if (last != null && now - last < 1000) {
            return;
        }
        lastWarn.put(p.getUniqueId(), now);
        rg.lang().actionbar(p, key);
        rg.lang().sound(p, "deny");
    }

    private boolean check(Player p, Location loc, Flag f, String key) {
        if (rg.can(p, loc, f)) {
            return true;
        }
        deny(p, key);
        return false;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onBreak(BlockBreakEvent e) {
        Location loc = e.getBlock().getLocation();
        if (inMine(loc)) {
            return;
        }
        if (!check(e.getPlayer(), loc, Flag.BREAK, "deny-break")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onPlace(BlockPlaceEvent e) {
        if (!check(e.getPlayer(), e.getBlock().getLocation(), Flag.PLACE, "deny-place")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onBucketEmpty(PlayerBucketEmptyEvent e) {
        if (!check(e.getPlayer(), e.getBlock().getLocation(), Flag.PLACE, "deny-place")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onBucketFill(PlayerBucketFillEvent e) {
        if (!check(e.getPlayer(), e.getBlock().getLocation(), Flag.BREAK, "deny-break")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onSign(SignChangeEvent e) {
        if (!check(e.getPlayer(), e.getBlock().getLocation(), Flag.BUILD, "deny-build")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || rg.isWand(e.getItem())) {
            return;
        }
        Player p = e.getPlayer();
        Location loc = b.getLocation();
        if (e.getAction() == Action.PHYSICAL) {
            Flag f = b.getType() == Material.FARMLAND || b.getType() == Material.TURTLE_EGG ? Flag.BREAK : Flag.INTERACT;
            if (!rg.can(p, loc, f)) {
                e.setCancelled(true);
            }
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Material t = b.getType();
        if (t.isInteractable() && !(p.isSneaking() && e.getItem() != null)) {
            if (t == Material.ENDER_CHEST || t == Material.CRAFTING_TABLE) {
                return;
            }
            BlockState st = b.getState(false);
            Flag f = st instanceof Container || t == Material.LECTERN || t == Material.CHISELED_BOOKSHELF
                    || t == Material.DECORATED_POT || t == Material.JUKEBOX ? Flag.CONTAINER : Flag.INTERACT;
            if (!check(p, loc, f, f == Flag.CONTAINER ? "deny-container" : "deny-interact")) {
                e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
                e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            }
            return;
        }
        ItemStack item = e.getItem();
        if (item != null && modifies(item.getType()) && !check(p, loc, Flag.PLACE, "deny-place")) {
            e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
    }

    private static boolean modifies(Material m) {
        String n = m.name();
        return n.endsWith("_HOE") || n.endsWith("_SHOVEL") || n.endsWith("_AXE") || n.endsWith("_SPAWN_EGG") || n.endsWith("_BOAT")
                || n.endsWith("_RAFT") || n.endsWith("MINECART") || m == Material.BONE_MEAL || m == Material.FLINT_AND_STEEL
                || m == Material.FIRE_CHARGE || m == Material.ARMOR_STAND || m == Material.ITEM_FRAME || m == Material.GLOW_ITEM_FRAME
                || m == Material.PAINTING || m == Material.END_CRYSTAL || m == Material.HONEYCOMB || m == Material.BRUSH
                || m == Material.SHEARS;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onEntityInteract(PlayerInteractEntityEvent e) {
        Entity en = e.getRightClicked();
        if ((en instanceof Hanging || en.getType().name().contains("ARMOR_STAND"))
                && !check(e.getPlayer(), en.getLocation(), Flag.BUILD, "deny-build")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (!check(e.getPlayer(), e.getRightClicked().getLocation(), Flag.BUILD, "deny-build")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onHangingPlace(HangingPlaceEvent e) {
        if (e.getPlayer() != null && !check(e.getPlayer(), e.getEntity().getLocation(), Flag.PLACE, "deny-place")) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onHangingBreak(HangingBreakEvent e) {
        Location loc = e.getEntity().getLocation();
        if (e instanceof HangingBreakByEntityEvent be) {
            Player p = source(be.getRemover());
            if (p != null) {
                if (!check(p, loc, Flag.BREAK, "deny-break")) {
                    e.setCancelled(true);
                }
                return;
            }
        }
        if (e.getCause() == HangingBreakEvent.RemoveCause.EXPLOSION && !rg.test(loc, Flag.EXPLOSIONS)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onVehicle(VehicleDestroyEvent e) {
        Player p = source(e.getAttacker());
        if (p != null && !check(p, e.getVehicle().getLocation(), Flag.BREAK, "deny-break")) {
            e.setCancelled(true);
        }
    }

    private static Player source(Entity damager) {
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile pr) {
            ProjectileSource s = pr.getShooter();
            if (s instanceof Player p) {
                return p;
            }
        }
        return null;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onDamageBy(EntityDamageByEntityEvent e) {
        Entity victim = e.getEntity();
        Player attacker = source(e.getDamager());
        if (victim instanceof Player pv) {
            if (attacker != null) {
                if (attacker.equals(pv)) {
                    return;
                }
                if (!rg.test(pv.getLocation(), Flag.PVP) || !rg.test(attacker.getLocation(), Flag.PVP)) {
                    e.setCancelled(true);
                    deny(attacker, "deny-pvp");
                }
                return;
            }
            if (!rg.test(pv.getLocation(), Flag.MOB_DAMAGE)) {
                e.setCancelled(true);
            }
            return;
        }
        if (attacker != null && (victim instanceof Hanging || victim instanceof Vehicle || !(victim instanceof LivingEntity)
                || victim.getType().name().contains("ARMOR_STAND"))) {
            if (!check(attacker, victim.getLocation(), Flag.BREAK, "deny-break")) {
                e.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) {
            return;
        }
        EntityDamageEvent.DamageCause c = e.getCause();
        if (c == EntityDamageEvent.DamageCause.VOID || c == EntityDamageEvent.DamageCause.KILL
                || c == EntityDamageEvent.DamageCause.SUICIDE || c == EntityDamageEvent.DamageCause.WORLD_BORDER) {
            return;
        }
        Flag f = c == EntityDamageEvent.DamageCause.FALL ? Flag.FALL_DAMAGE : Flag.DAMAGE;
        if (!rg.test(p.getLocation(), f)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onSplash(PotionSplashEvent e) {
        if (!(e.getPotion().getShooter() instanceof Player thrower)) {
            return;
        }
        boolean throwerOk = rg.test(thrower.getLocation(), Flag.PVP);
        for (LivingEntity le : new ArrayList<>(e.getAffectedEntities())) {
            if (le instanceof Player p && !p.equals(thrower) && (!throwerOk || !rg.test(p.getLocation(), Flag.PVP))) {
                e.setIntensity(le, 0);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onHunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && e.getFoodLevel() < p.getFoodLevel() && !rg.test(p.getLocation(), Flag.HUNGER)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onDrop(PlayerDropItemEvent e) {
        if (!rg.test(e.getPlayer().getLocation(), Flag.ITEM_DROP)) {
            e.setCancelled(true);
            deny(e.getPlayer(), "deny-drop");
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && !rg.test(e.getItem().getLocation(), Flag.ITEM_PICKUP)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onSpawn(CreatureSpawnEvent e) {
        if (e.getEntity() instanceof Mob && NATURAL.contains(e.getSpawnReason()) && !rg.test(e.getLocation(), Flag.MOB_SPAWNING)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> !rg.test(b.getLocation(), Flag.EXPLOSIONS));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> !rg.test(b.getLocation(), Flag.EXPLOSIONS));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onSpread(BlockSpreadEvent e) {
        if (e.getSource().getType() == Material.FIRE && !rg.test(e.getBlock().getLocation(), Flag.FIRE_SPREAD)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onBurn(BlockBurnEvent e) {
        if (!rg.test(e.getBlock().getLocation(), Flag.FIRE_SPREAD)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onIgnite(BlockIgniteEvent e) {
        Location loc = e.getBlock().getLocation();
        switch (e.getCause()) {
            case SPREAD, LAVA, LIGHTNING -> {
                if (!rg.test(loc, Flag.FIRE_SPREAD)) {
                    e.setCancelled(true);
                }
            }
            default -> {
                if (e.getPlayer() != null && !check(e.getPlayer(), loc, Flag.PLACE, "deny-place")) {
                    e.setCancelled(true);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onLeaves(LeavesDecayEvent e) {
        if (!rg.test(e.getBlock().getLocation(), Flag.LEAF_DECAY)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onEntityBlock(EntityChangeBlockEvent e) {
        Entity en = e.getEntity();
        if (en instanceof Player p) {
            if (!check(p, e.getBlock().getLocation(), Flag.BUILD, "deny-build")) {
                e.setCancelled(true);
            }
            return;
        }
        if (en instanceof Mob && !rg.test(e.getBlock().getLocation(), Flag.BUILD)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onMove(PlayerMoveEvent e) {
        Location from = e.getFrom();
        Location to = e.getTo();
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()
                && from.getWorld() == to.getWorld()) {
            return;
        }
        if (!moved(e.getPlayer(), from, to)) {
            Location back = from.clone();
            back.setYaw(to.getYaw());
            back.setPitch(to.getPitch());
            e.setTo(back);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onTeleport(PlayerTeleportEvent e) {
        if (!moved(e.getPlayer(), e.getFrom(), e.getTo())) {
            e.setCancelled(true);
        }
    }

    private boolean moved(Player p, Location from, Location to) {
        List<Region> now = rg.regionsAt(to);
        Set<String> before = inside.getOrDefault(p.getUniqueId(), Set.of());
        if (!now.isEmpty() && !rg.can(p, to, Flag.ENTRY) && rg.can(p, from, Flag.ENTRY)) {
            deny(p, "deny-entry");
            return false;
        }
        Set<String> names = new HashSet<>();
        for (Region r : now) {
            names.add(r.name());
            if (!before.contains(r.name()) && r.greeting() != null) {
                notify(p, "enter", r, r.greeting());
            }
        }
        for (String n : before) {
            if (!names.contains(n)) {
                Region r = rg.region(n);
                if (r != null && r.farewell() != null) {
                    notify(p, "leave", r, r.farewell());
                }
            }
        }
        if (names.isEmpty()) {
            inside.remove(p.getUniqueId());
        } else {
            inside.put(p.getUniqueId(), names);
        }
        return true;
    }

    private void notify(Player p, String kind, Region r, String text) {
        String mode = rg.file().yaml().getString("notify-mode", "title");
        String raw;
        switch (mode) {
            case "chat" -> p.sendMessage(rg.lang().format(rg.lang().raw(kind + "-chat").replace("<text>", text).replace("<region>", r.display())));
            case "actionbar" -> p.sendActionBar(rg.lang().format(rg.lang().raw(kind + "-actionbar").replace("<text>", text).replace("<region>", r.display())));
            default -> {
                raw = rg.lang().raw(kind + "-title").replace("<text>", text).replace("<region>", r.display());
                String sub = rg.lang().raw(kind + "-subtitle").replace("<text>", text).replace("<region>", r.display());
                p.showTitle(net.kyori.adventure.title.Title.title(rg.lang().format(raw), rg.lang().format(sub),
                        net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(200), java.time.Duration.ofMillis(1500),
                                java.time.Duration.ofMillis(400))));
            }
        }
    }

    @EventHandler
    void onQuit(PlayerQuitEvent e) {
        inside.remove(e.getPlayer().getUniqueId());
        lastWarn.remove(e.getPlayer().getUniqueId());
    }
}
