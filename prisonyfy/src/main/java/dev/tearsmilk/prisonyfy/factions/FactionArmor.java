package dev.tearsmilk.prisonyfy.factions;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.hud.Fx;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.DyedItemColor;
import io.papermc.paper.datacomponent.item.Equippable;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;

@SuppressWarnings("UnstableApiUsage")
final class FactionArmor implements Listener {

    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private final PrisonyfyPlugin plugin;
    private final FactionsModule module;
    private final NamespacedKey key;
    private BukkitTask task;
    private ConfigurationSection cfg;

    FactionArmor(PrisonyfyPlugin plugin, FactionsModule module) {
        this.plugin = plugin;
        this.module = module;
        this.key = new NamespacedKey(plugin, "faction_armor");
    }

    void enable(ConfigurationSection cfg) {
        this.cfg = cfg;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        restart();
    }

    void reload(ConfigurationSection cfg) {
        this.cfg = cfg;
        restart();
    }

    void disable() {
        HandlerList.unregisterAll(this);
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void restart() {
        if (task != null) {
            task.cancel();
        }
        long every = Math.max(5L, cfg == null ? 20L : cfg.getLong("check-ticks", 20L));
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                apply(p);
            }
        }, every, every);
    }

    private boolean enabled() {
        return cfg != null && cfg.getBoolean("enabled", true);
    }

    private static String slotKey(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> "head";
            case CHEST -> "chest";
            case LEGS -> "legs";
            default -> "feet";
        };
    }

    private String option(FactionsModule.Faction f, String path, String fallback) {
        String v = cfg.getString("factions." + f.id() + "." + path);
        if (v == null) {
            v = cfg.getString("default." + path, fallback);
        }
        return v == null ? null : v.replace("<id>", f.id());
    }

    private String asset(FactionsModule.Faction f, String s) {
        String v = cfg.getString("factions." + f.id() + ".assets." + s);
        if (v == null) {
            v = cfg.getString("factions." + f.id() + ".asset");
        }
        if (v == null) {
            v = cfg.getString("default.assets." + s);
        }
        if (v == null) {
            v = cfg.getString("default.asset", "minecraft:leather");
        }
        return v == null ? "" : v.replace("<id>", f.id());
    }

    private String stamp(FactionsModule.Faction f, EquipmentSlot slot) {
        String s = slotKey(slot);
        String raw = String.join("|", f.id(), s, asset(f, s), String.valueOf(option(f, "equip-sound", "")), String.valueOf(option(f, "models." + s, "")),
                String.valueOf(option(f, "color", "")), String.valueOf(option(f, "name", "")), String.valueOf(cfg.getStringList("default.lore")),
                f.display());
        return f.id() + ":" + Integer.toHexString(raw.hashCode());
    }

    String armorId(ItemStack item) {
        if (item == null || item.isEmpty()) {
            return null;
        }
        return item.getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    private static Component text(String raw) {
        return Fx.parse(raw).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    private ItemStack create(FactionsModule.Faction f, EquipmentSlot slot) {
        String s = slotKey(slot);
        ItemStack item = ItemStack.of(Material.PAPER);
        String model = option(f, "models." + s, "minecraft:leather_" + switch (slot) {
            case HEAD -> "helmet";
            case CHEST -> "chestplate";
            case LEGS -> "leggings";
            default -> "boots";
        });
        item.setData(DataComponentTypes.ITEM_MODEL, Key.key(model));
        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        Equippable.Builder eq = Equippable.equippable(slot)
                .swappable(false)
                .damageOnHurt(false)
                .equipOnInteract(false)
                .dispensable(false)
                .equipSound(Key.key(option(f, "equip-sound", "minecraft:item.armor.equip_leather")));
        String asset = asset(f, s);
        if (asset != null && !asset.isBlank()) {
            eq.assetId(Key.key(asset));
        }
        item.setData(DataComponentTypes.EQUIPPABLE, eq.build());
        String color = option(f, "color", null);
        if (color != null && !color.isBlank()) {
            try {
                item.setData(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor(Color.fromRGB(Integer.parseInt(color.replace("#", ""), 16))));
            } catch (NumberFormatException ignored) {
                plugin.getLogger().warning("Фракционная броня: неверный цвет " + color + " у " + f.id());
            }
        }
        item.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay().addHiddenComponents(DataComponentTypes.DYED_COLOR, DataComponentTypes.EQUIPPABLE).build());
        String slotName = cfg.getString("slots." + s, s);
        String name = option(f, "name", "<faction> <gray><slot></gray>");
        item.setData(DataComponentTypes.ITEM_NAME, text(name.replace("<faction>", f.display()).replace("<slot>", slotName)));
        List<Component> lore = new ArrayList<>();
        for (String line : cfg.getStringList("default.lore")) {
            lore.add(text(line.replace("<faction>", f.display())));
        }
        if (!lore.isEmpty()) {
            item.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        }
        String st = stamp(f, slot);
        item.editPersistentDataContainer(pdc -> pdc.set(key, PersistentDataType.STRING, st));
        return item;
    }

    void apply(Player p) {
        if (!p.isOnline() || p.isDead()) {
            return;
        }
        FactionsModule.Faction f = enabled() ? module.of(p.getUniqueId()) : null;
        PlayerInventory inv = p.getInventory();
        if (f == null) {
            strip(p);
            return;
        }
        List<ItemStack> giveBack = new ArrayList<>();
        for (EquipmentSlot slot : SLOTS) {
            ItemStack cur = inv.getItem(slot);
            String want = stamp(f, slot);
            if (want.equals(armorId(cur))) {
                continue;
            }
            if (cur != null && !cur.isEmpty() && armorId(cur) == null) {
                giveBack.add(cur.clone());
            }
            inv.setItem(slot, create(f, slot));
        }
        purgeLoose(p);
        for (ItemStack g : giveBack) {
            for (ItemStack rest : inv.addItem(g).values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), rest);
            }
        }
    }

    private void purgeLoose(Player p) {
        PlayerInventory inv = p.getInventory();
        ItemStack[] storage = inv.getStorageContents();
        for (int i = 0; i < storage.length; i++) {
            if (armorId(storage[i]) != null) {
                inv.setItem(i, null);
            }
        }
        if (armorId(inv.getItemInOffHand()) != null) {
            inv.setItemInOffHand(null);
        }
        if (armorId(p.getItemOnCursor()) != null) {
            p.setItemOnCursor(null);
        }
    }

    void strip(Player p) {
        PlayerInventory inv = p.getInventory();
        for (EquipmentSlot slot : SLOTS) {
            if (armorId(inv.getItem(slot)) != null) {
                inv.setItem(slot, null);
            }
        }
        purgeLoose(p);
    }

    void applyLater(Player p) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> apply(p), 2L);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onClick(InventoryClickEvent e) {
        if (armorId(e.getCurrentItem()) != null || armorId(e.getCursor()) != null) {
            e.setCancelled(true);
            return;
        }
        if (e.getClick() == org.bukkit.event.inventory.ClickType.NUMBER_KEY && e.getWhoClicked() instanceof Player p) {
            int b = e.getHotbarButton();
            if (b >= 0 && armorId(p.getInventory().getItem(b)) != null) {
                e.setCancelled(true);
            }
        }
        if (e.getClick() == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND && e.getWhoClicked() instanceof Player p
                && armorId(p.getInventory().getItemInOffHand()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onDrag(InventoryDragEvent e) {
        if (armorId(e.getOldCursor()) != null) {
            e.setCancelled(true);
            return;
        }
        for (ItemStack i : e.getNewItems().values()) {
            if (armorId(i) != null) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onDrop(PlayerDropItemEvent e) {
        if (armorId(e.getItemDrop().getItemStack()) != null) {
            e.getItemDrop().remove();
            applyLater(e.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (armorId(e.getMainHandItem()) != null || armorId(e.getOffHandItem()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        e.getDrops().removeIf(i -> armorId(i) != null);
        e.getItemsToKeep().removeIf(i -> armorId(i) != null);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        applyLater(e.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        applyLater(e.getPlayer());
    }
}
