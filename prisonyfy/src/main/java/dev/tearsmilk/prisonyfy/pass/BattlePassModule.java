package dev.tearsmilk.prisonyfy.pass;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.economy.EconomyModule;
import dev.tearsmilk.prisonyfy.hud.Fx;
import dev.tearsmilk.prisonyfy.mines.MinesModule;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class BattlePassModule implements Module, TabExecutor, Listener {

    static final class State {
        long xp;
        boolean premium;
        final Set<String> claimed = new HashSet<>();
        int blocks;
    }

    private static final class Holder implements InventoryHolder {
        int page;
        final Map<Integer, String> rewards = new HashMap<>();
        int prev = -1;
        int next = -1;
        int buy = -1;
        int quests = -1;
        int claimAll = -1;
        Inventory inv;

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private static final int PER_PAGE = 7;

    private final PrisonyfyPlugin plugin;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private final Map<UUID, Long> confirm = new ConcurrentHashMap<>();
    private ConfigFile file;
    private Texts texts;
    private String season;

    public BattlePassModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "battlepass";
    }

    @Override
    public void enable() throws SQLException {
        file = new ConfigFile(plugin, "battlepass.yml");
        texts = new Texts(file);
        plugin.db().schema("CREATE TABLE IF NOT EXISTS bp_players (uuid TEXT NOT NULL, season TEXT NOT NULL, xp INTEGER NOT NULL, premium INTEGER NOT NULL, claimed TEXT NOT NULL, PRIMARY KEY (uuid, season))");
        loadStates();
        plugin.placeholders().register("bp_level", p -> String.valueOf(level(state(p.getUniqueId()))));
        plugin.placeholders().register("bp_xp", p -> String.valueOf(xpInLevel(state(p.getUniqueId()))));
        plugin.placeholders().register("bp_need", p -> String.valueOf(perLevel()));
        plugin.placeholders().register("bp_premium", p -> state(p.getUniqueId()).premium || p.hasPermission(premiumPerm()) ? raw("premium-yes") : raw("premium-no"));
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.bind("battlepass", this);
    }

    @Override
    public void reload() throws SQLException {
        file.load();
        if (!y().getString("season.id", "s1").equals(season)) {
            loadStates();
        }
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        states.forEach(this::save);
    }

    @Override
    public void moved(UUID from, UUID to) {
        State s = states.remove(from);
        if (s != null) {
            states.put(to, s);
        }
        plugin.db().updateAsync("UPDATE OR REPLACE bp_players SET uuid = ? WHERE uuid = ?", to.toString(), from.toString());
    }

    private void loadStates() throws SQLException {
        states.clear();
        season = y().getString("season.id", "s1");
        plugin.db().query("SELECT uuid, xp, premium, claimed FROM bp_players WHERE season = ?", rs -> {
            State s = new State();
            s.xp = rs.getLong(2);
            s.premium = rs.getInt(3) != 0;
            for (String c : rs.getString(4).split(",")) {
                if (!c.isBlank()) {
                    s.claimed.add(c.trim());
                }
            }
            states.put(UUID.fromString(rs.getString(1)), s);
            return null;
        }, season);
    }

    private org.bukkit.configuration.file.YamlConfiguration y() {
        return file.yaml();
    }

    private void save(UUID id, State s) {
        plugin.db().updateAsync("INSERT OR REPLACE INTO bp_players (uuid, season, xp, premium, claimed) VALUES (?, ?, ?, ?, ?)",
                id.toString(), season, s.xp, s.premium ? 1 : 0, String.join(",", s.claimed));
    }

    private State state(UUID id) {
        return states.computeIfAbsent(id, k -> new State());
    }

    private int maxLevel() {
        return Math.max(1, y().getInt("season.levels", 30));
    }

    private long perLevel() {
        return Math.max(1, y().getLong("season.xp-per-level", 100));
    }

    private int level(State s) {
        return (int) Math.min(maxLevel(), s.xp / perLevel());
    }

    private long xpInLevel(State s) {
        return level(s) >= maxLevel() ? perLevel() : s.xp % perLevel();
    }

    private String premiumPerm() {
        return y().getString("premium.permission", "prisonyfy.battlepass.premium");
    }

    private boolean premium(Player p) {
        return state(p.getUniqueId()).premium || p.hasPermission(premiumPerm());
    }

    private ConfigurationSection auto() {
        return y().getConfigurationSection("auto-currency");
    }

    private List<Reward> rewards(int level, boolean prem) {
        return Reward.list(y().getList("rewards." + level + (prem ? ".premium" : ".free")));
    }

    private void send(CommandSender to, String key, String... vars) {
        Fx.send(plugin, texts, to, "messages." + key, vars);
    }

    private String raw(String key, String... vars) {
        return Fx.raw(plugin, texts, "messages." + key, vars);
    }

    public void addXp(Player p, long amount) {
        if (amount == 0) {
            return;
        }
        State s = state(p.getUniqueId());
        int before = level(s);
        s.xp = Math.max(0, s.xp + amount);
        save(p.getUniqueId(), s);
        int now = level(s);
        if (amount > 0 && y().getBoolean("xp-actionbar", true)) {
            p.sendActionBar(Fx.parse(raw("xp-gained", "xp", String.valueOf(amount), "level", String.valueOf(now),
                    "have", String.valueOf(xpInLevel(s)), "need", String.valueOf(perLevel()))));
        }
        if (now > before) {
            send(p, "level-up", "level", String.valueOf(now));
            Fx.title(p, raw("level-title", "level", String.valueOf(now)), raw("level-subtitle"), 5, 50, 15);
            Fx.sound(p, y().getString("sounds.level-up"));
        }
    }

    private boolean claimable(Player p, State s, int lvl, boolean prem) {
        return lvl <= level(s) && !s.claimed.contains((prem ? "p" : "f") + lvl) && !rewards(lvl, prem).isEmpty() && (!prem || premium(p));
    }

    private boolean claim(Player p, int lvl, boolean prem) {
        State s = state(p.getUniqueId());
        String key = (prem ? "p" : "f") + lvl;
        List<Reward> list = rewards(lvl, prem);
        if (list.isEmpty() || s.claimed.contains(key)) {
            return false;
        }
        if (lvl > level(s)) {
            send(p, "locked", "level", String.valueOf(lvl));
            Fx.sound(p, y().getString("sounds.fail"));
            return false;
        }
        if (prem && !premium(p)) {
            send(p, "need-premium");
            Fx.sound(p, y().getString("sounds.fail"));
            return false;
        }
        s.claimed.add(key);
        save(p.getUniqueId(), s);
        for (Reward r : list) {
            r.give(plugin, auto(), p);
        }
        send(p, "claimed", "level", String.valueOf(lvl), "track", raw(prem ? "track-premium" : "track-free"));
        p.sendMessage(Fx.parse(Reward.lines(plugin, auto(), p, list, raw("reward-line"))));
        Fx.sound(p, y().getString("sounds.claim"));
        return true;
    }

    private void buy(Player p) {
        if (premium(p)) {
            send(p, "already-premium");
            return;
        }
        long price = y().getLong("premium.price-sapphires", 0);
        if (price <= 0) {
            send(p, "buy-disabled");
            return;
        }
        Long c = confirm.get(p.getUniqueId());
        long now = System.currentTimeMillis();
        if (c == null || now - c > 5000) {
            confirm.put(p.getUniqueId(), now);
            send(p, "buy-confirm", "price", String.valueOf(price));
            Fx.sound(p, y().getString("sounds.click"));
            return;
        }
        confirm.remove(p.getUniqueId());
        EconomyModule eco = plugin.module(EconomyModule.class);
        if (eco == null || eco.sapphires() == null || !eco.sapphires().take(p.getUniqueId(), price)) {
            send(p, "no-sapphires", "price", String.valueOf(price));
            Fx.sound(p, y().getString("sounds.fail"));
            return;
        }
        State s = state(p.getUniqueId());
        s.premium = true;
        save(p.getUniqueId(), s);
        send(p, "bought");
        String b = raw("bought-broadcast", "player", p.getName());
        if (!b.isEmpty()) {
            Bukkit.broadcast(Fx.parse(b));
        }
        Fx.title(p, raw("bought-title"), raw("bought-subtitle"), 5, 50, 15);
        Fx.sound(p, y().getString("sounds.premium"));
    }

    public void open(Player p, int page) {
        State s = state(p.getUniqueId());
        int pages = (maxLevel() + PER_PAGE - 1) / PER_PAGE;
        if (page < 0) {
            page = Math.min(pages - 1, Math.max(0, level(s) - 1) / PER_PAGE);
        }
        page = Math.max(0, Math.min(pages - 1, page));
        Holder h = new Holder();
        h.page = page;
        Inventory inv = Bukkit.createInventory(h, 54, Fx.parse(Fx.fill(y().getString("menu.title", "Боевой пропуск"),
                "page", String.valueOf(page + 1), "pages", String.valueOf(pages))));
        h.inv = inv;
        ItemStack fill = pane(y().getString("menu.fill", "BLACK_STAINED_GLASS_PANE"));
        for (int i = 0; i < 54; i++) {
            inv.setItem(i, fill);
        }
        boolean prem = premium(p);
        int lvl = level(s);
        inv.setItem(4, simple(Material.NETHER_STAR, raw("info-name", "season", y().getString("season.name", "")),
                List.of(raw("info-lore", "level", String.valueOf(lvl), "max", String.valueOf(maxLevel()),
                        "have", String.valueOf(xpInLevel(s)), "need", String.valueOf(perLevel()),
                        "bar", bar(xpInLevel(s), perLevel()), "ends", y().getString("season.ends", "-"),
                        "premium", raw(prem ? "premium-yes" : "premium-no"))), true));
        inv.setItem(9, simple(Material.LIME_STAINED_GLASS_PANE, raw("row-free"), List.of(raw("row-free-lore")), false));
        inv.setItem(27, simple(prem ? Material.ORANGE_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE, raw("row-premium"),
                List.of(raw(prem ? "row-premium-lore-on" : "row-premium-lore-off")), false));
        for (int i = 0; i < PER_PAGE; i++) {
            int l = page * PER_PAGE + i + 1;
            if (l > maxLevel()) {
                break;
            }
            int col = i + 1;
            inv.setItem(9 + col, rewardIcon(p, s, l, false));
            h.rewards.put(9 + col, "f" + l);
            inv.setItem(18 + col, levelPane(s, l));
            inv.setItem(27 + col, rewardIcon(p, s, l, true));
            h.rewards.put(27 + col, "p" + l);
        }
        if (page > 0) {
            h.prev = 45;
            inv.setItem(45, simple(Material.ARROW, raw("prev"), List.of(raw("page", "page", String.valueOf(page), "pages", String.valueOf(pages))), false));
        }
        if (page < pages - 1) {
            h.next = 53;
            inv.setItem(53, simple(Material.ARROW, raw("next"), List.of(raw("page", "page", String.valueOf(page + 2), "pages", String.valueOf(pages))), false));
        }
        h.claimAll = 48;
        inv.setItem(48, simple(Material.HOPPER, raw("claim-all"), List.of(raw("claim-all-lore", "count", String.valueOf(countClaimable(p, s)))), countClaimable(p, s) > 0));
        if (plugin.module(QuestsModule.class) != null) {
            h.quests = 49;
            inv.setItem(49, simple(Material.WRITABLE_BOOK, raw("quests"), List.of(raw("quests-lore")), false));
        }
        if (!prem && y().getLong("premium.price-sapphires", 0) > 0) {
            h.buy = 50;
            inv.setItem(50, simple(Material.GOLD_INGOT, raw("buy"), List.of(raw("buy-lore", "price", String.valueOf(y().getLong("premium.price-sapphires", 0)))), true));
        }
        p.openInventory(inv);
        Fx.sound(p, y().getString("sounds.open"));
    }

    private int countClaimable(Player p, State s) {
        int n = 0;
        for (int l = 1; l <= level(s); l++) {
            if (claimable(p, s, l, false)) {
                n++;
            }
            if (claimable(p, s, l, true)) {
                n++;
            }
        }
        return n;
    }

    private String bar(long have, long need) {
        int len = Math.max(5, y().getInt("menu.bar-length", 20));
        int fill = (int) Math.min(len, Math.floor((double) have / need * len));
        return y().getString("menu.bar-on", "<#7CFC00>|</#7CFC00>").repeat(fill) + y().getString("menu.bar-off", "<#3A3F47>|</#3A3F47>").repeat(len - fill);
    }

    private ItemStack pane(String mat) {
        Material m = Material.matchMaterial(mat);
        ItemStack i = new ItemStack(m == null || !m.isItem() ? Material.BLACK_STAINED_GLASS_PANE : m);
        ItemMeta meta = i.getItemMeta();
        meta.displayName(Component.text(" "));
        meta.setHideTooltip(true);
        i.setItemMeta(meta);
        return i;
    }

    private ItemStack simple(Material mat, String name, List<String> lore, boolean glint) {
        return decorate(new ItemStack(mat), name, lore, glint);
    }

    private ItemStack decorate(ItemStack i, String name, List<String> lore, boolean glint) {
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

    private ItemStack levelPane(State s, int l) {
        int lvl = level(s);
        Material mat = l <= lvl ? Material.LIME_STAINED_GLASS_PANE : l == lvl + 1 ? Material.YELLOW_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE;
        ItemStack i = new ItemStack(mat, Math.max(1, Math.min(64, l)));
        String lore = l <= lvl ? raw("level-reached") : l == lvl + 1
                ? raw("level-next", "have", String.valueOf(xpInLevel(s)), "need", String.valueOf(perLevel()), "bar", bar(xpInLevel(s), perLevel()))
                : raw("level-locked", "xp", String.valueOf((long) l * perLevel() - s.xp));
        return decorate(i, raw("level-name", "level", String.valueOf(l)), List.of(lore), false);
    }

    private ItemStack rewardIcon(Player p, State s, int l, boolean prem) {
        List<Reward> list = rewards(l, prem);
        if (list.isEmpty()) {
            return pane(y().getString("menu.fill", "BLACK_STAINED_GLASS_PANE"));
        }
        String key = (prem ? "p" : "f") + l;
        boolean got = s.claimed.contains(key);
        boolean ready = claimable(p, s, l, prem);
        ItemStack i = got ? new ItemStack(Material.LIME_DYE) : list.get(0).iconItem(plugin, auto(), p);
        String state = got ? raw("state-claimed") : ready ? raw("state-ready")
                : prem && !premium(p) ? raw("state-premium") : raw("state-locked", "level", String.valueOf(l));
        String name = raw(prem ? "reward-name-premium" : "reward-name-free", "level", String.valueOf(l));
        return decorate(i, name, List.of(Reward.lines(plugin, auto(), p, list, raw("reward-line")), "", state), ready);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getInventory()) {
            return;
        }
        int slot = e.getSlot();
        if (slot == h.prev) {
            open(p, h.page - 1);
        } else if (slot == h.next) {
            open(p, h.page + 1);
        } else if (slot == h.buy) {
            buy(p);
            if (premium(p)) {
                open(p, h.page);
            }
        } else if (slot == h.quests) {
            QuestsModule q = plugin.module(QuestsModule.class);
            if (q != null) {
                q.open(p);
            }
        } else if (slot == h.claimAll) {
            State s = state(p.getUniqueId());
            int n = 0;
            for (int l = 1; l <= level(s); l++) {
                if (claimable(p, s, l, false) && claim(p, l, false)) {
                    n++;
                }
                if (claimable(p, s, l, true) && claim(p, l, true)) {
                    n++;
                }
            }
            if (n == 0) {
                send(p, "nothing");
                Fx.sound(p, y().getString("sounds.fail"));
            }
            open(p, h.page);
        } else if (h.rewards.containsKey(slot)) {
            String key = h.rewards.get(slot);
            if (claim(p, Integer.parseInt(key.substring(1)), key.charAt(0) == 'p')) {
                open(p, h.page);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        int per = y().getInt("xp-sources.mine-blocks.per", 0);
        long xp = y().getLong("xp-sources.mine-blocks.xp", 0);
        Player p = e.getPlayer();
        if (per <= 0 || xp <= 0 || p.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        MinesModule m = plugin.module(MinesModule.class);
        if (m == null || m.mineAt(e.getBlock().getLocation()) == null) {
            return;
        }
        State s = state(p.getUniqueId());
        if (++s.blocks >= per) {
            s.blocks = 0;
            addXp(p, xp);
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (args.length >= 1 && List.of("xp", "premium", "reset").contains(args[0].toLowerCase(Locale.ROOT))) {
            return admin(sender, args);
        }
        if (!(sender instanceof Player p)) {
            plugin.texts().send(sender, "only-players");
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("buy")) {
            buy(p);
            return true;
        }
        open(p, -1);
        return true;
    }

    private boolean admin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.battlepass.admin")) {
            plugin.texts().send(sender, "no-permission");
            return true;
        }
        if (args.length < 2) {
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
        State s = state(t.getUniqueId());
        String name = t.getName() == null ? args[1] : t.getName();
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "xp" -> {
                long n;
                try {
                    n = Long.parseLong(args.length >= 3 ? args[2] : "x");
                } catch (NumberFormatException e) {
                    send(sender, "admin-help");
                    return true;
                }
                if (t instanceof Player online) {
                    addXp(online, n);
                } else {
                    s.xp = Math.max(0, s.xp + n);
                    save(t.getUniqueId(), s);
                }
                send(sender, "admin-xp", "player", name, "xp", String.valueOf(n), "level", String.valueOf(level(s)));
            }
            case "premium" -> {
                s.premium = args.length < 3 || !args[2].equalsIgnoreCase("off");
                save(t.getUniqueId(), s);
                send(sender, "admin-premium", "player", name, "state", raw(s.premium ? "premium-yes" : "premium-no"));
                if (s.premium && t instanceof Player online) {
                    send(online, "bought");
                    Fx.sound(online, y().getString("sounds.premium"));
                }
            }
            default -> {
                states.remove(t.getUniqueId());
                plugin.db().updateAsync("DELETE FROM bp_players WHERE uuid = ? AND season = ?", t.getUniqueId().toString(), season);
                send(sender, "admin-reset", "player", name);
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        boolean admin = sender.hasPermission("prisonyfy.battlepass.admin");
        if (args.length == 1) {
            List<String> opts = new ArrayList<>(List.of("buy"));
            if (admin) {
                opts.addAll(List.of("xp", "premium", "reset"));
            }
            return Fx.filter(opts, args[0]);
        }
        if (!admin) {
            return List.of();
        }
        if (args.length == 2) {
            return Fx.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("premium")) {
            return Fx.filter(List.of("on", "off"), args[2]);
        }
        return List.of();
    }
}
