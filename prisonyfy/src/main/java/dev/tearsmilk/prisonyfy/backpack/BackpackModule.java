package dev.tearsmilk.prisonyfy.backpack;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.Lang;
import dev.tearsmilk.prisonyfy.hud.Fx;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class BackpackModule implements Module, Listener, org.bukkit.command.TabExecutor {

    private static final int SIZE = 54;

    private static final class Holder implements InventoryHolder {
        final UUID owner;
        Inventory inv;

        Holder(UUID owner) {
            this.owner = owner;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private final PrisonyfyPlugin plugin;
    private final Map<UUID, ItemStack[]> cache = new HashMap<>();
    private final java.util.Set<UUID> dirty = new java.util.HashSet<>();
    private BukkitTask flushTask;
    private ConfigFile file;
    private Lang lang;
    private NamespacedKey key;
    private BukkitTask task;

    public BackpackModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "backpack";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "backpack.yml");
        lang = new Lang(plugin, file);
        key = new NamespacedKey("blockyfy", "backpack");
        plugin.db().schema("CREATE TABLE IF NOT EXISTS backpacks (uuid TEXT PRIMARY KEY, items BLOB)");
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.bind("backpack", this);
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                ensure(p);
            }
        }, 40L, 40L);
        flushTask = Bukkit.getScheduler().runTaskTimer(plugin, this::flush, 600L, 600L);
    }

    @Override
    public void reload() {
        file.load();
        for (Player p : Bukkit.getOnlinePlayers()) {
            ensure(p);
        }
    }

    @Override
    public void disable() {
        if (task != null) {
            task.cancel();
        }
        if (flushTask != null) {
            flushTask.cancel();
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Holder h) {
                save(h.owner, h.inv.getContents());
                p.closeInventory();
            }
        }
        flush();
        HandlerList.unregisterAll(this);
    }

    @Override
    public void moved(UUID from, UUID to) {
        ItemStack[] v = cache.remove(from);
        if (v != null) {
            cache.put(to, v);
        }
        if (dirty.remove(from)) {
            dirty.add(to);
        }
    }

    private void flush() {
        for (UUID id : List.copyOf(dirty)) {
            ItemStack[] items = cache.get(id);
            if (items != null) {
                write(id, items);
            }
        }
        dirty.clear();
    }

    private Holder openHolder(Player p) {
        if (p.getOpenInventory().getTopInventory().getHolder() instanceof Holder h && h.owner.equals(p.getUniqueId())) {
            return h;
        }
        return null;
    }

    public boolean available(Player p) {
        return enabled() && p.hasPermission("prisonyfy.backpack");
    }

    public ItemStack[] storage(Player p) {
        Holder h = openHolder(p);
        ItemStack[] src = h != null ? h.inv.getContents() : load(p.getUniqueId());
        ItemStack[] out = new ItemStack[SIZE];
        for (int i = 0; i < SIZE && i < src.length; i++) {
            out[i] = src[i] == null || src[i].getType().isAir() ? null : src[i].clone();
        }
        return out;
    }

    public void setStorage(Player p, ItemStack[] items) {
        ItemStack[] copy = new ItemStack[SIZE];
        for (int i = 0; i < SIZE && i < items.length; i++) {
            copy[i] = items[i] == null || items[i].getType().isAir() ? null : items[i].clone();
        }
        Holder h = openHolder(p);
        if (h != null) {
            h.inv.setContents(copy);
            return;
        }
        cache.put(p.getUniqueId(), copy);
        dirty.add(p.getUniqueId());
    }

    public ItemStack collect(Player p, ItemStack item) {
        if (item == null || item.getType().isAir() || !available(p) || p.getGameMode() == GameMode.CREATIVE
                || !file.yaml().getBoolean("auto-collect", true) || !allowed(item)) {
            return item;
        }
        Holder h = openHolder(p);
        if (h != null) {
            java.util.Map<Integer, ItemStack> left = h.inv.addItem(item.clone());
            return left.isEmpty() ? null : left.values().iterator().next();
        }
        ItemStack[] items = load(p.getUniqueId());
        int rest = item.getAmount();
        int max = item.getMaxStackSize();
        for (int i = 0; i < SIZE && rest > 0; i++) {
            ItemStack it = items[i];
            if (it != null && it.isSimilar(item) && it.getAmount() < max) {
                int put = Math.min(rest, max - it.getAmount());
                it.setAmount(it.getAmount() + put);
                rest -= put;
            }
        }
        for (int i = 0; i < SIZE && rest > 0; i++) {
            if (items[i] == null || items[i].getType().isAir()) {
                ItemStack it = item.clone();
                int put = Math.min(rest, max);
                it.setAmount(put);
                items[i] = it;
                rest -= put;
            }
        }
        if (rest != item.getAmount()) {
            dirty.add(p.getUniqueId());
        }
        if (rest <= 0) {
            return null;
        }
        ItemStack left = item.clone();
        left.setAmount(rest);
        return left;
    }

    private boolean enabled() {
        return file.yaml().getBoolean("enabled", true);
    }

    private int slot() {
        int s = file.yaml().getInt("slot", 17);
        return s < 9 || s > 35 ? 17 : s;
    }

    private boolean isBag(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    private ItemStack bagItem() {
        Material m = Material.matchMaterial(file.yaml().getString("item.material", "PAPER"));
        ItemStack it = new ItemStack(m == null || !m.isItem() || m.isAir() ? Material.PAPER : m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Fx.item(file.yaml().getString("item.name", "Рюкзак")));
        List<Component> lore = new ArrayList<>();
        for (String l : file.yaml().getStringList("item.lore")) {
            lore.add(Fx.item(l));
        }
        meta.lore(lore);
        String model = file.yaml().getString("item.model", "minecraft:bundle");
        if (model != null && !model.isBlank()) {
            NamespacedKey k = NamespacedKey.fromString(model);
            if (k != null) {
                meta.setItemModel(k);
            }
        }
        meta.setMaxStackSize(1);
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    private void ensure(Player p) {
        if (!enabled() || !p.hasPermission("prisonyfy.backpack") || p.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        dev.tearsmilk.prisonyfy.factions.FactionsModule fm = plugin.module(dev.tearsmilk.prisonyfy.factions.FactionsModule.class);
        if (fm != null && fm.choosing(p)) {
            return;
        }
        PlayerInventory inv = p.getInventory();
        int s = slot();
        for (int i = 0; i < inv.getSize(); i++) {
            if (i != s && isBag(inv.getItem(i))) {
                inv.setItem(i, null);
            }
        }
        if (isBag(p.getItemOnCursor())) {
            p.setItemOnCursor(null);
        }
        ItemStack cur = inv.getItem(s);
        if (isBag(cur)) {
            return;
        }
        inv.setItem(s, bagItem());
        if (cur != null && !cur.getType().isAir()) {
            for (ItemStack left : inv.addItem(cur).values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), left);
            }
        }
    }

    private ItemStack[] load(UUID id) {
        ItemStack[] c = cache.get(id);
        if (c != null) {
            return c;
        }
        ItemStack[] items = new ItemStack[SIZE];
        try {
            byte[] data = plugin.db().first("SELECT items FROM backpacks WHERE uuid = ?", rs -> rs.getBytes(1), id.toString());
            if (data != null) {
                ItemStack[] got = ItemStack.deserializeItemsFromBytes(data);
                System.arraycopy(got, 0, items, 0, Math.min(got.length, SIZE));
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Рюкзак: не удалось загрузить " + id + ": " + e.getMessage());
        }
        cache.put(id, items);
        return items;
    }

    private void save(UUID id, ItemStack[] contents) {
        ItemStack[] copy = new ItemStack[SIZE];
        for (int i = 0; i < SIZE && i < contents.length; i++) {
            copy[i] = contents[i] == null ? null : contents[i].clone();
        }
        cache.put(id, copy);
        dirty.remove(id);
        write(id, copy);
    }

    private void write(UUID id, ItemStack[] copy) {
        ItemStack[] ser = new ItemStack[SIZE];
        for (int i = 0; i < SIZE; i++) {
            ser[i] = copy[i] == null ? ItemStack.empty() : copy[i];
        }
        byte[] data = ItemStack.serializeItemsAsBytes(ser);
        plugin.db().updateAsync("INSERT OR REPLACE INTO backpacks (uuid, items) VALUES (?, ?)", id.toString(), data);
    }

    public void open(Player p) {
        Holder h = new Holder(p.getUniqueId());
        h.inv = Bukkit.createInventory(h, SIZE, lang.get("title"));
        h.inv.setContents(load(p.getUniqueId()).clone());
        p.openInventory(h.inv);
        lang.sound(p, "open");
    }

    private boolean allowed(ItemStack it) {
        if (it == null || it.getType().isAir()) {
            return true;
        }
        if (isBag(it)) {
            return false;
        }
        return !file.yaml().getBoolean("only-blocks", true) || it.getType().isBlock();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        boolean bagClicked = e.getClickedInventory() instanceof PlayerInventory && e.getSlot() == slot() && isBag(e.getCurrentItem());
        boolean bagMoved = isBag(e.getCurrentItem()) || isBag(e.getCursor())
                || (e.getClick() == ClickType.NUMBER_KEY && isBag(p.getInventory().getItem(e.getHotbarButton())))
                || (e.getClick() == ClickType.SWAP_OFFHAND && isBag(p.getInventory().getItemInOffHand()));
        if (e.getClick() == ClickType.NUMBER_KEY && e.getClickedInventory() instanceof PlayerInventory && e.getSlot() == slot()) {
            bagMoved = true;
        }
        if (bagClicked || bagMoved) {
            e.setCancelled(true);
            InventoryType top = e.getView().getTopInventory().getType();
            boolean own = top == InventoryType.CRAFTING || e.getView().getTopInventory().getHolder() instanceof Holder;
            if (bagClicked && own && !(e.getView().getTopInventory().getHolder() instanceof Holder)
                    && e.getClick() != ClickType.DOUBLE_CLICK) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (p.isOnline()) {
                        open(p);
                    }
                });
            }
            return;
        }
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder)) {
            return;
        }
        boolean intoTop = e.getClickedInventory() == e.getView().getTopInventory();
        if (intoTop && !allowed(e.getCursor())) {
            e.setCancelled(true);
            lang.actionbar(p, "only-blocks");
            return;
        }
        if (intoTop && e.getClick() == ClickType.NUMBER_KEY && !allowed(p.getInventory().getItem(e.getHotbarButton()))) {
            e.setCancelled(true);
            lang.actionbar(p, "only-blocks");
            return;
        }
        if (!intoTop && e.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY && !allowed(e.getCurrentItem())) {
            e.setCancelled(true);
            lang.actionbar(p, "only-blocks");
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (isBag(e.getOldCursor())) {
            e.setCancelled(true);
            return;
        }
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder)) {
            if (e.getView().getBottomInventory() instanceof PlayerInventory) {
                int top = e.getView().getTopInventory().getSize();
                for (int raw : e.getRawSlots()) {
                    if (raw >= top && e.getView().convertSlot(raw) == slot()) {
                        e.setCancelled(true);
                        return;
                    }
                }
            }
            return;
        }
        int top = e.getView().getTopInventory().getSize();
        for (int raw : e.getRawSlots()) {
            if (raw < top && !allowed(e.getOldCursor())) {
                e.setCancelled(true);
                if (e.getWhoClicked() instanceof Player p) {
                    lang.actionbar(p, "only-blocks");
                }
                return;
            }
            if (raw >= top && e.getView().convertSlot(raw) == slot()) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof Holder h) {
            save(h.owner, h.inv.getContents());
            if (e.getPlayer() instanceof Player p) {
                lang.sound(p, "close");
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent e) {
        if (isBag(e.getItemDrop().getItemStack())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        e.getDrops().removeIf(this::isBag);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onItemSpawn(org.bukkit.event.entity.ItemSpawnEvent e) {
        if (isBag(e.getEntity().getItemStack())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(org.bukkit.event.entity.EntityPickupItemEvent e) {
        if (isBag(e.getItem().getItemStack())) {
            e.setCancelled(true);
            e.getItem().remove();
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHopper(org.bukkit.event.inventory.InventoryPickupItemEvent e) {
        if (isBag(e.getItem().getItemStack())) {
            e.setCancelled(true);
            e.getItem().remove();
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) {
                ensure(p);
            }
        });
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (dirty.remove(id) && cache.get(id) != null) {
            write(id, cache.get(id));
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) {
                ensure(p);
            }
        }, 5L);
    }

    @Override
    public boolean onCommand(@NotNull org.bukkit.command.CommandSender sender, @NotNull org.bukkit.command.Command command, @NotNull String label, String @NotNull [] args) {
        if (!(sender instanceof Player p)) {
            lang.onlyPlayers(sender);
            return true;
        }
        if (!enabled() || !p.hasPermission("prisonyfy.backpack")) {
            lang.noPermission(p);
            return true;
        }
        open(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull org.bukkit.command.CommandSender sender, @NotNull org.bukkit.command.Command command, @NotNull String alias, String @NotNull [] args) {
        return List.of();
    }
}
