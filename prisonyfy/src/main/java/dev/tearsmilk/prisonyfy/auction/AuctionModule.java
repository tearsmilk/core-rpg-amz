package dev.tearsmilk.prisonyfy.auction;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Durations;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.economy.EconomyModule;
import dev.tearsmilk.prisonyfy.economy.Lang;
import dev.tearsmilk.prisonyfy.economy.Sapphires;
import dev.tearsmilk.prisonyfy.hud.Fx;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class AuctionModule implements Module, TabExecutor, Listener {

    private static final class Lot {
        final long id;
        final UUID seller;
        final String sellerName;
        final ItemStack item;
        final long price;
        final long created;
        long expires;

        Lot(long id, UUID seller, String sellerName, ItemStack item, long price, long created, long expires) {
            this.id = id;
            this.seller = seller;
            this.sellerName = sellerName;
            this.item = item;
            this.price = price;
            this.created = created;
            this.expires = expires;
        }

        boolean expired() {
            return System.currentTimeMillis() >= expires;
        }
    }

    private static final class Holder implements InventoryHolder {
        final boolean mine;
        final int page;
        final Long confirm;
        final Map<Integer, Long> lots = new HashMap<>();
        final Map<Integer, String> buttons = new HashMap<>();
        Inventory inv;

        Holder(boolean mine, int page, Long confirm) {
            this.mine = mine;
            this.page = page;
            this.confirm = confirm;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private final PrisonyfyPlugin plugin;
    private final Map<Long, Lot> lots = new LinkedHashMap<>();
    private ConfigFile file;
    private Lang lang;
    private long nextId = 1;

    public AuctionModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "auction";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "auction.yml");
        lang = new Lang(plugin, file);
        plugin.db().schema("CREATE TABLE IF NOT EXISTS auction (id INTEGER PRIMARY KEY, seller TEXT NOT NULL, seller_name TEXT NOT NULL, "
                + "item BLOB NOT NULL, price INTEGER NOT NULL, created INTEGER NOT NULL, expires INTEGER NOT NULL)");
        lots.clear();
        plugin.db().query("SELECT id, seller, seller_name, item, price, created, expires FROM auction ORDER BY id", rs -> {
            long id = rs.getLong(1);
            try {
                ItemStack item = ItemStack.deserializeBytes(rs.getBytes(4));
                lots.put(id, new Lot(id, UUID.fromString(rs.getString(2)), rs.getString(3), item, rs.getLong(5), rs.getLong(6), rs.getLong(7)));
            } catch (Exception ex) {
                plugin.getLogger().warning("Аукцион: лот " + id + " не загружен: " + ex.getMessage());
            }
            nextId = Math.max(nextId, id + 1);
            return null;
        });
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.bind("ah", this);
        plugin.placeholders().register("auction_lots", p -> String.valueOf(active().size()));
    }

    @Override
    public void reload() {
        file.load();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Holder) {
                p.closeInventory();
            }
        }
    }

    private YamlConfiguration y() {
        return file.yaml();
    }

    private Sapphires sapphires() {
        EconomyModule e = plugin.module(EconomyModule.class);
        return e == null ? null : e.sapphires();
    }

    private String money(long n) {
        Sapphires s = sapphires();
        return s == null ? n + " ✦" : s.format(n);
    }

    private List<Lot> active() {
        List<Lot> out = new ArrayList<>();
        for (Lot l : lots.values()) {
            if (!l.expired()) {
                out.add(l);
            }
        }
        out.sort(Comparator.comparingLong((Lot l) -> l.created).reversed());
        return out;
    }

    private List<Lot> of(UUID id) {
        List<Lot> out = new ArrayList<>();
        for (Lot l : lots.values()) {
            if (l.seller.equals(id)) {
                out.add(l);
            }
        }
        out.sort(Comparator.comparingLong((Lot l) -> l.created).reversed());
        return out;
    }

    private int limit(Player p) {
        int lim = y().getInt("settings.limit", 5);
        for (int n : y().getIntegerList("settings.limit-permissions")) {
            if (n > lim && p.hasPermission("prisonyfy.auction.limit." + n)) {
                lim = n;
            }
        }
        return lim;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!(sender instanceof Player p)) {
            lang.onlyPlayers(sender);
            return true;
        }
        if (args.length == 0) {
            open(p, false, 0);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "sell", "s" -> {
                if (args.length < 2) {
                    lang.fail(p, "usage");
                    return true;
                }
                sell(p, args[1]);
            }
            case "my", "me", "lots" -> open(p, true, 0);
            default -> lang.send(p, "usage");
        }
        return true;
    }

    private void sell(Player p, String raw) {
        long price;
        try {
            price = Long.parseLong(raw);
        } catch (NumberFormatException ex) {
            price = -1;
        }
        long min = Math.max(1, y().getLong("settings.min-price", 1));
        long max = y().getLong("settings.max-price", 1000000);
        if (price < min || price > max) {
            lang.fail(p, "bad-price", "min", money(min), "max", money(max));
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.getType().isAir()) {
            lang.fail(p, "empty-hand");
            return;
        }
        if (!allowed(hand.getType())) {
            lang.fail(p, "not-allowed");
            return;
        }
        int lim = limit(p);
        if (of(p.getUniqueId()).size() >= lim) {
            lang.fail(p, "limit", "limit", String.valueOf(lim));
            return;
        }
        ItemStack item = hand.clone();
        p.getInventory().setItemInMainHand(null);
        long now = System.currentTimeMillis();
        long dur = Durations.parseSeconds(y().getString("settings.duration", "2d"));
        Lot l = new Lot(nextId++, p.getUniqueId(), p.getName(), item, price, now, now + Math.max(60, dur) * 1000L);
        lots.put(l.id, l);
        plugin.db().updateAsync("INSERT INTO auction (id, seller, seller_name, item, price, created, expires) VALUES (?, ?, ?, ?, ?, ?, ?)",
                l.id, l.seller.toString(), l.sellerName, item.serializeAsBytes(), l.price, l.created, l.expires);
        lang.ok(p, "listed", "item", name(item), "amount", String.valueOf(item.getAmount()), "price", money(price),
                "time", Durations.format((l.expires - now) / 1000));
    }

    private boolean allowed(Material m) {
        String n = m.name();
        for (String e : y().getStringList("settings.allowed-items")) {
            if (n.equalsIgnoreCase(e)) {
                return true;
            }
        }
        List<String> types = y().getStringList("settings.allowed-types");
        for (String tier : y().getStringList("settings.allowed-tiers")) {
            String pre = tier.toUpperCase(Locale.ROOT) + "_";
            if (n.startsWith(pre)) {
                String rest = n.substring(pre.length());
                for (String t : types) {
                    if (rest.equalsIgnoreCase(t)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void remove(Lot l) {
        lots.remove(l.id);
        plugin.db().updateAsync("DELETE FROM auction WHERE id = ?", l.id);
    }

    private static String name(ItemStack i) {
        ItemMeta m = i.getItemMeta();
        if (m != null && m.hasDisplayName() && m.displayName() != null) {
            return Texts.mm().serialize(m.displayName());
        }
        return "<lang:" + i.getType().translationKey() + ">";
    }

    private ItemStack button(String path, String... vars) {
        Material mat = Material.matchMaterial(y().getString(path + ".material", "PAPER"));
        ItemStack i = new ItemStack(mat == null || !mat.isItem() ? Material.PAPER : mat);
        ItemMeta m = i.getItemMeta();
        m.displayName(Fx.item(Fx.fill(y().getString(path + ".name", " "), vars)));
        List<Component> lore = new ArrayList<>();
        for (String s : y().getStringList(path + ".lore")) {
            lore.add(Fx.item(Fx.fill(s, vars)));
        }
        m.lore(lore);
        m.addItemFlags(ItemFlag.values());
        i.setItemMeta(m);
        return i;
    }

    private void fill(Inventory inv, int from, int to) {
        Material fill = Material.matchMaterial(y().getString("menu.fill", "BLACK_STAINED_GLASS_PANE"));
        if (fill == null || !fill.isItem() || fill.isAir()) {
            return;
        }
        ItemStack f = new ItemStack(fill);
        ItemMeta m = f.getItemMeta();
        m.setHideTooltip(true);
        f.setItemMeta(m);
        for (int i = from; i < to; i++) {
            inv.setItem(i, f);
        }
    }

    private void put(Holder h, int slot, String id, ItemStack item) {
        if (slot >= 0 && slot < h.inv.getSize()) {
            h.inv.setItem(slot, item);
            h.buttons.put(slot, id);
        }
    }

    void open(Player p, boolean mine, int page) {
        List<Lot> list = mine ? of(p.getUniqueId()) : active();
        int per = 45;
        int pages = Math.max(1, (list.size() + per - 1) / per);
        int pg = Math.max(0, Math.min(page, pages - 1));
        Holder h = new Holder(mine, pg, null);
        String title = Fx.fill(y().getString(mine ? "menu.title-my" : "menu.title", "Аукцион"),
                "page", String.valueOf(pg + 1), "pages", String.valueOf(pages));
        h.inv = Bukkit.createInventory(h, 54, Fx.parse(title));
        fill(h.inv, 45, 54);
        long now = System.currentTimeMillis();
        for (int i = 0; i < per && pg * per + i < list.size(); i++) {
            Lot l = list.get(pg * per + i);
            h.inv.setItem(i, display(p, l, mine, now));
            h.lots.put(i, l.id);
        }
        Sapphires s = sapphires();
        String bal = money(s == null ? 0 : s.balance(p.getUniqueId()));
        if (pg > 0) {
            put(h, 45, "prev", button("menu.prev", "page", String.valueOf(pg)));
        }
        if (pg < pages - 1) {
            put(h, 53, "next", button("menu.next", "page", String.valueOf(pg + 2)));
        }
        ItemStack info = button("menu.info", "balance", bal, "lots", String.valueOf(active().size()),
                "mine", String.valueOf(of(p.getUniqueId()).size()), "limit", String.valueOf(limit(p)),
                "tax", String.valueOf(y().getInt("settings.tax", 0)));
        if (info.getType() == Material.PLAYER_HEAD && info.getItemMeta() instanceof SkullMeta sm) {
            sm.setOwningPlayer(p);
            info.setItemMeta(sm);
        }
        put(h, 49, "info", info);
        put(h, 48, "refresh", button("menu.refresh"));
        if (mine) {
            put(h, 50, "back", button("menu.back"));
        } else {
            put(h, 50, "my", button("menu.my", "mine", String.valueOf(of(p.getUniqueId()).size()), "limit", String.valueOf(limit(p))));
        }
        p.openInventory(h.inv);
    }

    private ItemStack display(Player viewer, Lot l, boolean mine, long now) {
        ItemStack i = l.item.clone();
        ItemMeta m = i.getItemMeta();
        if (m == null) {
            return i;
        }
        List<Component> lore = m.hasLore() && m.lore() != null ? new ArrayList<>(m.lore()) : new ArrayList<>();
        String key;
        if (mine) {
            key = l.expired() ? "menu.lot.expired" : "menu.lot.mine";
        } else {
            key = l.seller.equals(viewer.getUniqueId()) ? "menu.lot.own" : "menu.lot.buy";
        }
        List<String> lines = new ArrayList<>(y().getStringList("menu.lot.lore"));
        lines.addAll(y().getStringList(key));
        if (!mine && viewer.hasPermission("prisonyfy.auction.admin")) {
            lines.addAll(y().getStringList("menu.lot.admin"));
        }
        for (String s : lines) {
            lore.add(Fx.item(Fx.fill(s, "seller", l.sellerName, "price", money(l.price),
                    "time", Durations.format(Math.max(0, (l.expires - now) / 1000)), "id", String.valueOf(l.id))));
        }
        m.lore(lore);
        i.setItemMeta(m);
        return i;
    }

    private void confirm(Player p, Lot l) {
        Holder h = new Holder(false, 0, l.id);
        h.inv = Bukkit.createInventory(h, 27, Fx.parse(y().getString("menu.confirm.title", "Подтверждение")));
        fill(h.inv, 0, 27);
        h.inv.setItem(13, display(p, l, false, System.currentTimeMillis()));
        put(h, 11, "yes", button("menu.confirm.buy", "price", money(l.price)));
        put(h, 15, "no", button("menu.confirm.cancel"));
        p.openInventory(h.inv);
    }

    private void buy(Player p, Lot l) {
        if (!lots.containsKey(l.id) || l.expired()) {
            lang.fail(p, "gone");
            return;
        }
        if (l.seller.equals(p.getUniqueId())) {
            lang.fail(p, "own");
            return;
        }
        Sapphires s = sapphires();
        if (s == null || !s.take(p.getUniqueId(), l.price)) {
            lang.fail(p, "no-money", "price", money(l.price), "balance", money(s == null ? 0 : s.balance(p.getUniqueId())));
            return;
        }
        remove(l);
        long tax = l.price * Math.max(0, Math.min(100, y().getInt("settings.tax", 0))) / 100;
        long gain = l.price - tax;
        s.add(l.seller, gain);
        give(p, l.item.clone());
        lang.ok(p, "bought", "item", name(l.item), "amount", String.valueOf(l.item.getAmount()), "price", money(l.price), "seller", l.sellerName);
        Player seller = Bukkit.getPlayer(l.seller);
        if (seller != null) {
            lang.ok(seller, "sold", "item", name(l.item), "amount", String.valueOf(l.item.getAmount()), "buyer", p.getName(),
                    "price", money(gain), "balance", money(s.balance(l.seller)));
        }
    }

    private void give(Player p, ItemStack item) {
        for (ItemStack left : p.getInventory().addItem(item).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), left);
            lang.send(p, "dropped");
        }
    }

    @EventHandler
    void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h) || !(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        e.setCancelled(true);
        if (e.getClickedInventory() != e.getView().getTopInventory()) {
            return;
        }
        int slot = e.getRawSlot();
        if (h.confirm != null) {
            String b = h.buttons.get(slot);
            Lot l = lots.get(h.confirm);
            if ("yes".equals(b)) {
                if (l == null) {
                    lang.fail(p, "gone");
                } else {
                    buy(p, l);
                }
                open(p, false, 0);
            } else if ("no".equals(b)) {
                open(p, false, 0);
            }
            return;
        }
        String b = h.buttons.get(slot);
        if (b != null) {
            switch (b) {
                case "prev" -> open(p, h.mine, h.page - 1);
                case "next" -> open(p, h.mine, h.page + 1);
                case "refresh" -> open(p, h.mine, h.page);
                case "my" -> open(p, true, 0);
                case "back" -> open(p, false, 0);
                default -> {
                }
            }
            return;
        }
        Long id = h.lots.get(slot);
        Lot l = id == null ? null : lots.get(id);
        if (l == null) {
            if (id != null) {
                lang.fail(p, "gone");
                open(p, h.mine, h.page);
            }
            return;
        }
        if (!h.mine && e.getClick() == ClickType.SHIFT_RIGHT && p.hasPermission("prisonyfy.auction.admin")) {
            l.expires = System.currentTimeMillis();
            plugin.db().updateAsync("UPDATE auction SET expires = ? WHERE id = ?", l.expires, l.id);
            lang.ok(p, "admin-removed", "id", String.valueOf(l.id), "seller", l.sellerName);
            open(p, false, h.page);
            return;
        }
        if (h.mine || l.seller.equals(p.getUniqueId())) {
            if (!l.seller.equals(p.getUniqueId())) {
                return;
            }
            remove(l);
            give(p, l.item.clone());
            lang.ok(p, "withdrawn", "item", name(l.item), "amount", String.valueOf(l.item.getAmount()));
            open(p, h.mine, h.page);
            return;
        }
        if (l.expired()) {
            lang.fail(p, "gone");
            open(p, false, h.page);
            return;
        }
        confirm(p, l);
    }

    @EventHandler
    void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) {
                return;
            }
            int n = 0;
            for (Lot l : of(p.getUniqueId())) {
                if (l.expired()) {
                    n++;
                }
            }
            if (n > 0) {
                lang.send(p, "expired-notice", "count", String.valueOf(n));
            }
        }, 60L);
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (args.length == 1) {
            return Lang.filter(List.of("sell", "my"), args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("sell")) {
            return Lang.filter(List.of("1", "5", "10", "50", "100"), args[1]);
        }
        return List.of();
    }
}
