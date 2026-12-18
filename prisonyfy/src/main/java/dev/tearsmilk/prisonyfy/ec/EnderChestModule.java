package dev.tearsmilk.prisonyfy.ec;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.economy.EconomyModule;
import dev.tearsmilk.prisonyfy.economy.Sapphires;
import dev.tearsmilk.prisonyfy.hud.Fx;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

public final class EnderChestModule implements Module, TabExecutor, Listener {

    private static final int SIZE = 54;

    private final class Chest implements InventoryHolder {
        final UUID owner;
        final String ownerName;
        int slots;
        Inventory inv;

        Chest(UUID owner, String ownerName, int slots) {
            this.owner = owner;
            this.ownerName = ownerName;
            this.slots = slots;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private final PrisonyfyPlugin plugin;
    private final Map<UUID, Chest> open = new HashMap<>();
    private ConfigFile file;
    private Texts texts;
    private NamespacedKey lockKey;

    public EnderChestModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "ec";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "ec.yml");
        texts = new Texts(file);
        lockKey = new NamespacedKey("blockyfy", "ec_locked");
        plugin.db().schema("CREATE TABLE IF NOT EXISTS ender_chests (uuid TEXT PRIMARY KEY, slots INTEGER NOT NULL, items BLOB)");
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.bind("ec", this);
    }

    @Override
    public void reload() {
        file.load();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        for (Chest c : new ArrayList<>(open.values())) {
            for (var v : new ArrayList<>(c.inv.getViewers())) {
                v.closeInventory();
            }
            save(c, false);
        }
        open.clear();
    }

    private int freeSlots() {
        return Math.max(1, Math.min(SIZE, file.yaml().getInt("settings.free-slots", 18)));
    }

    private long price() {
        return Math.max(0, file.yaml().getLong("settings.slot-price", 5));
    }

    private Sapphires sapphires() {
        EconomyModule e = plugin.module(EconomyModule.class);
        return e == null ? null : e.sapphires();
    }

    private String money(long n) {
        Sapphires s = sapphires();
        return s == null ? n + " ✦" : s.format(n);
    }

    private Chest load(UUID id, String name) {
        Chest c = open.get(id);
        if (c != null) {
            return c;
        }
        ItemStack[] items = new ItemStack[SIZE];
        int slots = freeSlots();
        boolean found = false;
        try {
            Object[] row = plugin.db().first("SELECT slots, items FROM ender_chests WHERE uuid = ?",
                    rs -> new Object[]{rs.getInt(1), rs.getBytes(2)}, id.toString());
            if (row != null) {
                found = true;
                slots = Math.max(slots, (Integer) row[0]);
                byte[] data = (byte[]) row[1];
                if (data != null && data.length > 0) {
                    ItemStack[] got = ItemStack.deserializeItemsFromBytes(data);
                    System.arraycopy(got, 0, items, 0, Math.min(got.length, SIZE));
                }
            }
        } catch (Exception ex) {
            plugin.getLogger().log(Level.SEVERE, "Эндер-сундук " + id + " не загружен: " + ex.getMessage(), ex);
            return null;
        }
        c = new Chest(id, name, slots);
        if (!found) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                ItemStack[] old = p.getEnderChest().getContents();
                int last = -1;
                for (int i = 0; i < old.length && i < SIZE; i++) {
                    if (old[i] != null && !old[i].getType().isAir()) {
                        items[i] = old[i].clone();
                        last = i;
                    }
                }
                if (last >= 0) {
                    c.slots = Math.max(c.slots, last + 1);
                    p.getEnderChest().clear();
                }
            }
        }
        c.inv = Bukkit.createInventory(c, SIZE, Fx.parse(Fx.fill(file.yaml().getString("settings.title", "Эндер-сундук"),
                "player", name, "slots", String.valueOf(c.slots))));
        for (int i = 0; i < SIZE; i++) {
            if (i < c.slots) {
                c.inv.setItem(i, items[i]);
            }
        }
        paintLocks(c);
        open.put(id, c);
        if (!found) {
            save(c, true);
        }
        return c;
    }

    private void paintLocks(Chest c) {
        for (int i = c.slots; i < SIZE; i++) {
            c.inv.setItem(i, lockItem(i + 1, i == c.slots));
        }
    }

    private ItemStack lockItem(int slot, boolean next) {
        String path = next ? "locked.next" : "locked.later";
        Material m = Material.matchMaterial(file.yaml().getString(path + ".material", next ? "LIME_STAINED_GLASS_PANE" : "GRAY_STAINED_GLASS_PANE"));
        ItemStack i = new ItemStack(m == null || !m.isItem() ? Material.GRAY_STAINED_GLASS_PANE : m);
        ItemMeta meta = i.getItemMeta();
        meta.displayName(Fx.item(Fx.fill(file.yaml().getString(path + ".name", "Закрыто"), "slot", String.valueOf(slot), "price", money(price()))));
        List<Component> lore = new ArrayList<>();
        for (String s : file.yaml().getStringList(path + ".lore")) {
            lore.add(Fx.item(Fx.fill(s, "slot", String.valueOf(slot), "price", money(price()))));
        }
        meta.lore(lore);
        meta.addItemFlags(ItemFlag.values());
        meta.getPersistentDataContainer().set(lockKey, PersistentDataType.BYTE, (byte) 1);
        i.setItemMeta(meta);
        return i;
    }

    private boolean isLock(ItemStack i) {
        return i != null && i.hasItemMeta() && i.getItemMeta().getPersistentDataContainer().has(lockKey);
    }

    private void save(Chest c, boolean async) {
        ItemStack[] items = new ItemStack[SIZE];
        for (int i = 0; i < c.slots && i < SIZE; i++) {
            ItemStack it = c.inv.getItem(i);
            items[i] = it == null || isLock(it) ? ItemStack.empty() : it.clone();
        }
        for (int i = c.slots; i < SIZE; i++) {
            items[i] = ItemStack.empty();
        }
        byte[] data = ItemStack.serializeItemsAsBytes(items);
        String sql = "INSERT OR REPLACE INTO ender_chests (uuid, slots, items) VALUES (?, ?, ?)";
        if (async) {
            plugin.db().updateAsync(sql, c.owner.toString(), c.slots, data);
        } else {
            try {
                plugin.db().update(sql, c.owner.toString(), c.slots, data);
            } catch (Exception ex) {
                plugin.getLogger().log(Level.SEVERE, "Эндер-сундук " + c.owner + " не сохранён: " + ex.getMessage(), ex);
            }
        }
    }

    private void show(Player viewer, Chest c) {
        viewer.openInventory(c.inv);
        Fx.sound(viewer, file.yaml().getString("sounds.open"));
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!(sender instanceof Player p)) {
            plugin.texts().send(sender, "only-players");
            return true;
        }
        if (!p.hasPermission("prisonyfy.ec")) {
            Fx.send(plugin, texts, p, "messages.no-command");
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase(p.getName())) {
            Chest c = load(p.getUniqueId(), p.getName());
            if (c != null) {
                show(p, c);
                Fx.send(plugin, texts, p, "messages.opened");
            }
            return true;
        }
        if (!p.hasPermission("prisonyfy.ec.others")) {
            plugin.texts().send(p, "no-permission");
            return true;
        }
        Player online = Bukkit.getPlayerExact(args[0]);
        OfflinePlayer target = online != null ? online : Bukkit.getOfflinePlayerIfCached(args[0]);
        if (target == null) {
            plugin.texts().send(p, "player-not-found", "player", args[0]);
            return true;
        }
        Chest c = load(target.getUniqueId(), String.valueOf(target.getName()));
        if (c != null) {
            show(p, c);
            Fx.send(plugin, texts, p, "messages.opened-other", "player", String.valueOf(target.getName()));
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    void onBlock(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || !file.yaml().getBoolean("settings.replace-block", true)) {
            return;
        }
        Block b = e.getClickedBlock();
        if (b == null || b.getType() != Material.ENDER_CHEST || e.useInteractedBlock() == org.bukkit.event.Event.Result.DENY) {
            return;
        }
        Player p = e.getPlayer();
        if (p.isSneaking() && e.getItem() != null) {
            return;
        }
        e.setCancelled(true);
        Chest c = load(p.getUniqueId(), p.getName());
        if (c != null) {
            show(p, c);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Chest c) || !(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        if (e.getAction() == InventoryAction.COLLECT_TO_CURSOR) {
            for (int i = c.slots; i < SIZE; i++) {
                if (c.inv.getItem(i) != null && c.inv.getItem(i).getType() == e.getCursor().getType()) {
                    e.setCancelled(true);
                    return;
                }
            }
        }
        if (e.getClickedInventory() != e.getView().getTopInventory()) {
            return;
        }
        int slot = e.getSlot();
        if (slot < c.slots) {
            return;
        }
        e.setCancelled(true);
        if (slot != c.slots) {
            Fx.send(plugin, texts, p, "messages.locked-order");
            Fx.sound(p, file.yaml().getString("sounds.fail"));
            return;
        }
        if (!p.getUniqueId().equals(c.owner)) {
            return;
        }
        Sapphires s = sapphires();
        long price = price();
        if (s == null || !s.take(p.getUniqueId(), price)) {
            Fx.send(plugin, texts, p, "messages.no-money", "price", money(price), "balance", money(s == null ? 0 : s.balance(p.getUniqueId())));
            Fx.sound(p, file.yaml().getString("sounds.fail"));
            return;
        }
        c.slots++;
        c.inv.setItem(c.slots - 1, null);
        paintLocks(c);
        save(c, true);
        Fx.send(plugin, texts, p, "messages.unlocked", "slot", String.valueOf(c.slots), "price", money(price),
                "balance", money(s.balance(p.getUniqueId())));
        Fx.sound(p, file.yaml().getString("sounds.unlock"));
    }

    @EventHandler(priority = EventPriority.HIGH)
    void onDrag(InventoryDragEvent e) {
        if (!(e.getInventory().getHolder() instanceof Chest c)) {
            return;
        }
        for (int raw : e.getRawSlots()) {
            if (raw < SIZE && raw >= c.slots) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof Chest c)) {
            return;
        }
        save(c, true);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (c.inv.getViewers().isEmpty() && Bukkit.getPlayer(c.owner) == null) {
                open.remove(c.owner);
            }
        });
    }

    @EventHandler
    void onQuit(PlayerQuitEvent e) {
        Chest c = open.get(e.getPlayer().getUniqueId());
        if (c == null) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (c.inv.getViewers().isEmpty()) {
                save(c, true);
                open.remove(c.owner);
            }
        });
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (args.length == 1 && sender.hasPermission("prisonyfy.ec.others")) {
            return Fx.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[0]);
        }
        return List.of();
    }
}
