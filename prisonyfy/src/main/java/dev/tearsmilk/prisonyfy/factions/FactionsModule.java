package dev.tearsmilk.prisonyfy.factions;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.hud.Fx;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class FactionsModule implements Module, TabExecutor, Listener {

    public record Faction(String id, String display, String prefix, int order, Material icon, int slot, List<String> description) {
    }

    private final PrisonyfyPlugin plugin;
    private org.bukkit.scheduler.BukkitTask checkTask;
    private final Map<String, Faction> factions = new LinkedHashMap<>();
    private final Map<UUID, String> members = new ConcurrentHashMap<>();
    private final Set<UUID> switching = ConcurrentHashMap.newKeySet();
    private ConfigFile file;
    private Texts texts;
    private FactionArmor armor;

    public FactionsModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "factions";
    }

    @Override
    public void enable() throws SQLException {
        file = new ConfigFile(plugin, "factions.yml");
        texts = new Texts(file);
        plugin.db().schema("CREATE TABLE IF NOT EXISTS factions (uuid TEXT PRIMARY KEY, faction TEXT NOT NULL, chosen_at INTEGER NOT NULL)");
        plugin.db().query("SELECT uuid, faction FROM factions", rs -> {
            members.put(UUID.fromString(rs.getString(1)), rs.getString(2));
            return null;
        });
        load();
        plugin.placeholders().register("faction", p -> {
            Faction f = of(p.getUniqueId());
            return f == null ? file.yaml().getString("no-faction.prefix", "") : f.prefix();
        });
        plugin.placeholders().register("faction_name", p -> {
            Faction f = of(p.getUniqueId());
            return f == null ? file.yaml().getString("no-faction.display", "") : f.display();
        });
        for (String id : factions.keySet()) {
            plugin.placeholders().register("faction_count_" + id, p -> String.valueOf(count(id)));
            plugin.placeholders().register("faction_online_" + id, p -> String.valueOf(online(id)));
        }
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.bind("faction", this);
        checkTask = Bukkit.getScheduler().runTaskTimer(plugin, this::checkUnlocks, 100L, 100L);
        armor = new FactionArmor(plugin, this);
        armor.enable(file.yaml().getConfigurationSection("armor"));
    }

    @Override
    public void reload() {
        file.load();
        load();
        if (armor != null) {
            armor.reload(file.yaml().getConfigurationSection("armor"));
        }
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        if (armor != null) {
            armor.disable();
        }
        if (checkTask != null) {
            checkTask.cancel();
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (sessions.remove(p.getUniqueId()) != null) {
                p.closeInventory();
            }
            unstash(p);
        }
    }

    @Override
    public void moved(UUID from, UUID to) {
        String f = members.remove(from);
        if (f != null) {
            members.put(to, f);
        }
        plugin.db().updateAsync("UPDATE OR REPLACE factions SET uuid = ? WHERE uuid = ?", to.toString(), from.toString());
    }

    private void load() {
        factions.clear();
        ConfigurationSection sec = file.yaml().getConfigurationSection("factions");
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection f = sec.getConfigurationSection(id);
            if (f == null) {
                continue;
            }
            Material icon = Material.matchMaterial(f.getString("icon", "WHITE_BANNER"));
            factions.put(id.toLowerCase(Locale.ROOT), new Faction(id.toLowerCase(Locale.ROOT), f.getString("display", id), f.getString("prefix", ""),
                    f.getInt("order", 9), icon == null ? Material.WHITE_BANNER : icon, f.getInt("slot", -1), f.getStringList("description")));
        }
        plugin.getLogger().info("Фракций загружено: " + factions.size());
    }

    public Faction of(UUID id) {
        String f = members.get(id);
        return f == null ? null : factions.get(f);
    }

    public boolean choosing(Player p) {
        return sessions.containsKey(p.getUniqueId()) || p.getPersistentDataContainer().has(stashKey, org.bukkit.persistence.PersistentDataType.BYTE_ARRAY);
    }

    public int rank(Player p) {
        Faction f = of(p.getUniqueId());
        return f == null ? 9 : Math.max(0, Math.min(9, f.order()));
    }

    public Map<String, Faction> factions() {
        return factions;
    }

    private long count(String id) {
        return members.values().stream().filter(id::equals).count();
    }

    private long online(String id) {
        return Bukkit.getOnlinePlayers().stream().filter(p -> id.equals(members.get(p.getUniqueId()))).count();
    }

    private void send(CommandSender to, String key, String... vars) {
        Fx.send(plugin, texts, to, "messages." + key, vars);
    }

    private String raw(String key, String... vars) {
        return Fx.raw(plugin, texts, "messages." + key, vars);
    }

    private ItemStack item(Material mat, String name, List<String> lore, boolean glint) {
        ItemStack i = new ItemStack(mat);
        ItemMeta m = i.getItemMeta();
        m.displayName(Fx.item(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) {
            for (String part : s.split("\n")) {
                l.add(Fx.item(part));
            }
        }
        m.lore(l);
        if (glint) {
            m.setEnchantmentGlintOverride(true);
        }
        m.addItemFlags(ItemFlag.values());
        i.setItemMeta(m);
        return i;
    }

    private record Session(List<String> ids, int pending, long at) {
    }

    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    private ItemStack modeled(ItemStack i, String model) {
        if (model == null || model.isEmpty()) {
            return i;
        }
        org.bukkit.NamespacedKey k = org.bukkit.NamespacedKey.fromString(model);
        if (k != null) {
            ItemMeta m = i.getItemMeta();
            m.setItemModel(k);
            i.setItemMeta(m);
        }
        return i;
    }

    private ItemStack noTooltip(ItemStack i) {
        if (file.yaml().getBoolean("menu.hide-list-tooltips", true)) {
            ItemMeta m = i.getItemMeta();
            m.setHideTooltip(true);
            i.setItemMeta(m);
        }
        return i;
    }

    private String model(Faction f, String kind) {
        return Fx.fill(file.yaml().getString("models." + kind, ""), "id", f.id());
    }

    private ItemStack result(Faction f, boolean confirm) {
        List<String> lore = new ArrayList<>(f.description());
        lore.add("");
        lore.add(raw("lore-members", "count", String.valueOf(count(f.id())), "online", String.valueOf(online(f.id()))));
        lore.add("");
        lore.add(raw(confirm ? "lore-confirm" : "lore-choose"));
        ItemStack i = modeled(item(confirm ? Material.RED_DYE : Material.LIME_DYE, raw(confirm ? "button-confirm" : "button-choose", "faction", f.display()), lore, false), model(f, confirm ? "confirm" : "choose"));
        ItemMeta m = i.getItemMeta();
        m.getPersistentDataContainer().set(panelKey, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        i.setItemMeta(m);
        return i;
    }

    private ItemStack flag(Faction f) {
        List<String> lore = new ArrayList<>(f.description());
        lore.add("");
        lore.add(raw("lore-select"));
        return noTooltip(modeled(item(f.icon(), f.display(), lore, false), model(f, "flag")));
    }

    private ItemStack cost(Faction f) {
        return noTooltip(modeled(item(Material.PAPER, raw("cost-name", "faction", f.display()), List.of(raw("cost-lore")), false), model(f, "cost")));
    }

    private final org.bukkit.NamespacedKey stashKey = new org.bukkit.NamespacedKey("blockyfy", "faction_stash");
    private final org.bukkit.NamespacedKey panelKey = new org.bukkit.NamespacedKey("blockyfy", "faction_panel");

    private boolean isPanel(ItemStack i) {
        return i != null && i.hasItemMeta() && i.getItemMeta().getPersistentDataContainer().has(panelKey, org.bukkit.persistence.PersistentDataType.BYTE);
    }

    private void purge(Player p) {
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length; i++) {
            if (isPanel(c[i])) {
                p.getInventory().setItem(i, null);
            }
        }
        if (isPanel(p.getItemOnCursor())) {
            p.setItemOnCursor(null);
        }
    }

    private void stash(Player p) {
        if (!file.yaml().getBoolean("menu.hide-inventory", true)) {
            return;
        }
        org.bukkit.persistence.PersistentDataContainer pdc = p.getPersistentDataContainer();
        if (pdc.has(stashKey, org.bukkit.persistence.PersistentDataType.BYTE_ARRAY)) {
            return;
        }
        ItemStack[] items = p.getInventory().getStorageContents();
        if (items.length > 0 && isPanel(items[0])) {
            return;
        }
        boolean any = false;
        ItemStack[] copy = new ItemStack[items.length];
        for (int i = 0; i < items.length; i++) {
            copy[i] = items[i] == null ? ItemStack.empty() : items[i].clone();
            any |= items[i] != null && !items[i].getType().isAir();
        }
        if (any) {
            pdc.set(stashKey, org.bukkit.persistence.PersistentDataType.BYTE_ARRAY, ItemStack.serializeItemsAsBytes(copy));
        }
        ItemStack[] fill = new ItemStack[items.length];
        for (int i = 0; i < fill.length; i++) {
            fill[i] = filler();
        }
        p.getInventory().setStorageContents(fill);
    }

    private ItemStack filler() {
        ItemStack i = new ItemStack(Material.PAPER);
        ItemMeta m = i.getItemMeta();
        String model = file.yaml().getString("models.filler", "shadersfy:hidden");
        org.bukkit.NamespacedKey k = org.bukkit.NamespacedKey.fromString(model);
        if (k != null) {
            m.setItemModel(k);
        }
        m.setHideTooltip(true);
        m.setMaxStackSize(1);
        m.getPersistentDataContainer().set(panelKey, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        i.setItemMeta(m);
        return i;
    }

    private void unstash(Player p) {
        purge(p);
        org.bukkit.persistence.PersistentDataContainer pdc = p.getPersistentDataContainer();
        byte[] data = pdc.get(stashKey, org.bukkit.persistence.PersistentDataType.BYTE_ARRAY);
        if (data == null) {
            return;
        }
        pdc.remove(stashKey);
        ItemStack[] saved = ItemStack.deserializeItemsFromBytes(data);
        ItemStack[] now = p.getInventory().getStorageContents();
        java.util.List<ItemStack> extra = new ArrayList<>();
        for (int i = 0; i < now.length; i++) {
            if (now[i] != null && !now[i].getType().isAir()) {
                extra.add(now[i]);
            }
        }
        ItemStack[] put = new ItemStack[now.length];
        for (int i = 0; i < put.length && i < saved.length; i++) {
            put[i] = saved[i] == null || saved[i].isEmpty() ? null : saved[i];
        }
        p.getInventory().setStorageContents(put);
        for (ItemStack e : extra) {
            for (ItemStack rest : p.getInventory().addItem(e).values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), rest);
            }
        }
    }

    private final Map<UUID, Long> dialogShown = new ConcurrentHashMap<>();

    private void openChoose(Player p) {
        if ("dialog".equalsIgnoreCase(file.yaml().getString("menu.style", "merchant"))) {
            long now = System.currentTimeMillis();
            Long last = dialogShown.get(p.getUniqueId());
            if (last != null && now - last < file.yaml().getLong("menu.reopen-seconds", 30) * 1000L) {
                return;
            }
            dialogShown.put(p.getUniqueId(), now);
            dev.tearsmilk.prisonyfy.dw.DialogsModule dw = plugin.module(dev.tearsmilk.prisonyfy.dw.DialogsModule.class);
            if (dw != null && dw.open(p, file.yaml().getString("menu.dialog", "factions"))) {
                return;
            }
        }
        openChooseMerchant(p);
    }

    private void openChooseMerchant(Player p) {
        stash(p);
        List<String> ids = new ArrayList<>();
        List<org.bukkit.inventory.MerchantRecipe> recipes = new ArrayList<>();
        List<Faction> list = new ArrayList<>(factions.values());
        list.sort(java.util.Comparator.comparingInt(Faction::order));
        for (Faction f : list) {
            org.bukkit.inventory.MerchantRecipe r = new org.bukkit.inventory.MerchantRecipe(flag(f), 0, Integer.MAX_VALUE, false, 0, 0f, 0, 0, true);
            r.addIngredient(cost(f));
            recipes.add(r);
            ids.add(f.id());
        }
        org.bukkit.inventory.Merchant m = Bukkit.createMerchant();
        m.setRecipes(recipes);
        switching.add(p.getUniqueId());
        sessions.put(p.getUniqueId(), new Session(ids, -1, 0));
        Component title = Fx.parse(file.yaml().getString("menu.title", ""));
        if (file.yaml().getBoolean("menu.trade-gui", true)) {
            title = dev.tearsmilk.prisonyfy.traders.TradeGui.title(title);
        }
        String g = file.yaml().getString("menu.overlay", "");
        if (!g.isEmpty()) {
            title = title.append(dev.tearsmilk.prisonyfy.traders.TradeGui.overlay(g.charAt(0), file.yaml().getInt("menu.overlay-width", 124)));
        }
        org.bukkit.inventory.MenuType.MERCHANT.builder().merchant(m)
                .title(title)
                .checkReachable(false).build(p).open();
        switching.remove(p.getUniqueId());
        Fx.sound(p, file.yaml().getString("sounds.open"));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && sessions.containsKey(p.getUniqueId())
                    && p.getOpenInventory().getTopInventory() instanceof org.bukkit.inventory.MerchantInventory mi) {
                showResult(p, mi, false);
            }
        }, 2L);
    }

    private void showResult(Player p, org.bukkit.inventory.MerchantInventory mi, boolean confirm) {
        Session s = sessions.get(p.getUniqueId());
        if (s == null) {
            return;
        }
        int idx = Math.max(0, mi.getSelectedRecipeIndex());
        if (idx >= s.ids().size()) {
            return;
        }
        Faction f = factions.get(s.ids().get(idx));
        if (f != null) {
            mi.setItem(0, result(f, confirm));
            p.updateInventory();
        }
    }

    private void choose(Player p, Faction f) {
        if (of(p.getUniqueId()) != null) {
            send(p, "already", "faction", of(p.getUniqueId()).display());
            p.closeInventory();
            return;
        }
        members.put(p.getUniqueId(), f.id());
        plugin.db().updateAsync("INSERT OR REPLACE INTO factions (uuid, faction, chosen_at) VALUES (?, ?, ?)",
                p.getUniqueId().toString(), f.id(), System.currentTimeMillis());
        p.closeInventory();
        send(p, "chosen", "faction", f.display());
        String b = raw("broadcast", "player", p.getName(), "faction", f.display());
        if (!b.isEmpty()) {
            Bukkit.broadcast(Fx.parse(b));
        }
        Fx.title(p, Fx.fill(raw("title"), "faction", f.display()), raw("subtitle"), 5, 60, 15);
        Fx.sound(p, file.yaml().getString("sounds.chosen"));
        if (armor != null) {
            armor.applyLater(p);
        }
    }

    private int minerLevel(Player p) {
        dev.tearsmilk.prisonyfy.mines.MinesModule m = plugin.module(dev.tearsmilk.prisonyfy.mines.MinesModule.class);
        return m == null ? Integer.MAX_VALUE : m.level(m.blocks(p.getUniqueId()));
    }

    private int minLevel() {
        return Math.max(0, file.yaml().getInt("min-level", 5));
    }

    private boolean unlocked(Player p) {
        return minerLevel(p) >= minLevel();
    }

    private boolean required(Player p) {
        return file.yaml().getBoolean("required", true) && !factions.isEmpty() && of(p.getUniqueId()) == null
                && !p.hasPermission("prisonyfy.faction.bypass") && unlocked(p);
    }

    private void checkUnlocks() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!sessions.containsKey(p.getUniqueId()) && !switching.contains(p.getUniqueId()) && required(p)) {
                send(p, "unlocked", "level", String.valueOf(minLevel()));
                send(p, "need");
                openChoose(p);
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        unstash(p);
        if (of(p.getUniqueId()) != null || factions.isEmpty() || !unlocked(p)) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && required(p) && !sessions.containsKey(p.getUniqueId())) {
                send(p, "need");
                openChoose(p);
            }
        }, Math.max(1, file.yaml().getLong("open-delay-ticks", 40)));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        switching.remove(e.getPlayer().getUniqueId());
        dialogShown.remove(e.getPlayer().getUniqueId());
        sessions.remove(e.getPlayer().getUniqueId());
        unstash(e.getPlayer());
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getPlayer() instanceof Player p) || !sessions.containsKey(p.getUniqueId())) {
            return;
        }
        if (e.getInventory() instanceof org.bukkit.inventory.MerchantInventory mi) {
            mi.setItem(0, null);
            mi.setItem(1, null);
        }
        if (switching.contains(p.getUniqueId())) {
            return;
        }
        sessions.remove(p.getUniqueId());
        Bukkit.getScheduler().runTask(plugin, () -> purge(p));
        unstash(p);
        if (!required(p)) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && required(p) && !sessions.containsKey(p.getUniqueId())) {
                openChoose(p);
            }
        }, 10L);
    }

    @EventHandler
    public void onSelect(org.bukkit.event.inventory.TradeSelectEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !sessions.containsKey(p.getUniqueId())) {
            return;
        }
        Session s = sessions.get(p.getUniqueId());
        sessions.put(p.getUniqueId(), new Session(s.ids(), -1, 0));
        org.bukkit.inventory.MerchantInventory mi = e.getInventory();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (mi != null && sessions.containsKey(p.getUniqueId())) {
                showResult(p, mi, false);
                Fx.sound(p, file.yaml().getString("sounds.select"));
            }
        });
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !sessions.containsKey(p.getUniqueId())
                || !(e.getView().getTopInventory() instanceof org.bukkit.inventory.MerchantInventory mi)) {
            return;
        }
        e.setCancelled(true);
        if (e.getRawSlot() != 2 && e.getRawSlot() != 0) {
            Bukkit.getScheduler().runTask(plugin, () -> showResult(p, mi, sessions.containsKey(p.getUniqueId()) && sessions.get(p.getUniqueId()).pending() >= 0));
            return;
        }
        Session s = sessions.get(p.getUniqueId());
        int idx = Math.max(0, mi.getSelectedRecipeIndex());
        if (idx < 0 || idx >= s.ids().size()) {
            return;
        }
        Faction f = factions.get(s.ids().get(idx));
        if (f == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (s.pending() != idx || now - s.at() > 6000) {
            sessions.put(p.getUniqueId(), new Session(s.ids(), idx, now));
            send(p, "confirm", "faction", f.display());
            Fx.sound(p, file.yaml().getString("sounds.select"));
            Bukkit.getScheduler().runTask(plugin, () -> showResult(p, mi, true));
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> choose(p, f));
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && sessions.containsKey(p.getUniqueId())
                && e.getView().getTopInventory() instanceof org.bukkit.inventory.MerchantInventory) {
            e.setCancelled(true);
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("set")) {
            return set(sender, args);
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("resetall")) {
            if (!sender.hasPermission("prisonyfy.faction.admin")) {
                plugin.texts().send(sender, "no-permission");
                return true;
            }
            if (args.length < 2 || !args[1].equalsIgnoreCase("confirm")) {
                send(sender, "resetall-confirm");
                return true;
            }
            int n = members.size();
            members.clear();
            plugin.db().updateAsync("DELETE FROM factions");
            send(sender, "resetall-done", "count", String.valueOf(n));
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (required(online)) {
                    send(online, "need");
                    openChoose(online);
                }
            }
            return true;
        }
        if (!(sender instanceof Player p)) {
            plugin.texts().send(sender, "only-players");
            return true;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("join")) {
            Faction cur = of(p.getUniqueId());
            if (cur != null) {
                send(p, "already", "faction", cur.display());
                return true;
            }
            if (!unlocked(p) && !p.hasPermission("prisonyfy.faction.admin")) {
                send(p, "locked", "level", String.valueOf(minLevel()), "current", String.valueOf(minerLevel(p)));
                return true;
            }
            Faction target = factions.get(args[1].toLowerCase(Locale.ROOT));
            if (target == null) {
                send(p, "unknown", "faction", args[1]);
                return true;
            }
            choose(p, target);
            dialogShown.remove(p.getUniqueId());
            return true;
        }
        Faction f = of(p.getUniqueId());
        if (f == null) {
            if (!unlocked(p) && !p.hasPermission("prisonyfy.faction.admin")) {
                send(p, "locked", "level", String.valueOf(minLevel()), "current", String.valueOf(minerLevel(p)));
                return true;
            }
            openChoose(p);
            return true;
        }
        List<String> parts = new ArrayList<>();
        for (Faction x : factions.values()) {
            parts.add(raw("info-line", "faction", x.display(), "count", String.valueOf(count(x.id())), "online", String.valueOf(online(x.id()))));
        }
        send(p, "info", "faction", f.display(), "list", String.join("\n", parts));
        return true;
    }

    private boolean set(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.faction.admin")) {
            plugin.texts().send(sender, "no-permission");
            return true;
        }
        if (args.length < 3) {
            send(sender, "admin-help");
            return true;
        }
        OfflinePlayer t = Bukkit.getPlayerExact(args[1]);
        if (t == null) {
            t = Bukkit.getOfflinePlayerIfCached(args[1]);
        }
        if (t == null) {
            plugin.texts().send(sender, "player-not-found", "player", args[1]);
            return true;
        }
        String id = args[2].toLowerCase(Locale.ROOT);
        String name = t.getName() == null ? args[1] : t.getName();
        if (id.equals("none")) {
            members.remove(t.getUniqueId());
            plugin.db().updateAsync("DELETE FROM factions WHERE uuid = ?", t.getUniqueId().toString());
            send(sender, "admin-cleared", "player", name);
            if (t instanceof Player online && required(online)) {
                openChoose(online);
            }
            return true;
        }
        Faction f = factions.get(id);
        if (f == null) {
            send(sender, "unknown", "faction", args[2]);
            return true;
        }
        members.put(t.getUniqueId(), f.id());
        plugin.db().updateAsync("INSERT OR REPLACE INTO factions (uuid, faction, chosen_at) VALUES (?, ?, ?)",
                t.getUniqueId().toString(), f.id(), System.currentTimeMillis());
        send(sender, "admin-set", "player", name, "faction", f.display());
        if (t instanceof Player online && sessions.containsKey(online.getUniqueId())) {
            sessions.remove(online.getUniqueId());
            online.closeInventory();
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.faction.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            return Fx.filter(List.of("set", "resetall"), args[0]);
        }
        if (args.length == 2) {
            return Fx.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        }
        if (args.length == 3) {
            List<String> opts = new ArrayList<>(factions.keySet());
            opts.add("none");
            return Fx.filter(opts, args[2]);
        }
        return List.of();
    }
}
