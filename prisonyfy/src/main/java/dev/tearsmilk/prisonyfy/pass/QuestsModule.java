package dev.tearsmilk.prisonyfy.pass;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Durations;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.hud.Fx;
import dev.tearsmilk.prisonyfy.mines.Mine;
import dev.tearsmilk.prisonyfy.mines.MinesModule;
import io.papermc.paper.event.player.PlayerPurchaseEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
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
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public final class QuestsModule implements Module, TabExecutor, Listener {

    public record Quest(String id, String type, Set<String> targets, int amount, String display, Material icon,
                        int minLevel, int maxLevel, int weight, long xp, List<Reward> rewards) {
    }

    static final class Entry {
        final String quest;
        int progress;
        boolean done;

        Entry(String quest, int progress, boolean done) {
            this.quest = quest;
            this.progress = progress;
            this.done = done;
        }
    }

    static final class Daily {
        String day;
        final List<Entry> entries = new ArrayList<>();
        boolean bonus;
    }

    private static final class Holder implements InventoryHolder {
        int bp = -1;
        Inventory inv;

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private static final String BONUS = "_bonus";

    private final PrisonyfyPlugin plugin;
    private final Map<String, Quest> quests = new LinkedHashMap<>();
    private final Map<UUID, Daily> data = new ConcurrentHashMap<>();
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private ConfigFile file;
    private Texts texts;
    private BukkitTask task;

    public QuestsModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "quests";
    }

    @Override
    public void enable() throws SQLException {
        file = new ConfigFile(plugin, "quests.yml");
        texts = new Texts(file);
        plugin.db().schema("CREATE TABLE IF NOT EXISTS quest_daily (uuid TEXT NOT NULL, day TEXT NOT NULL, slot INTEGER NOT NULL, quest TEXT NOT NULL, progress INTEGER NOT NULL, done INTEGER NOT NULL, PRIMARY KEY (uuid, slot))");
        plugin.db().query("SELECT uuid, day, slot, quest, progress, done FROM quest_daily ORDER BY uuid, slot", rs -> {
            Daily d = data.computeIfAbsent(UUID.fromString(rs.getString(1)), k -> new Daily());
            d.day = rs.getString(2);
            if (rs.getInt(3) < 0) {
                d.bonus = rs.getInt(6) != 0;
            } else {
                d.entries.add(new Entry(rs.getString(4), rs.getInt(5), rs.getInt(6) != 0));
            }
            return null;
        });
        load();
        plugin.placeholders().register("quests_done", p -> String.valueOf(daily(p).entries.stream().filter(e -> e.done).count()));
        plugin.placeholders().register("quests_total", p -> String.valueOf(daily(p).entries.size()));
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.bind("quest", this);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1200L, 1200L);
    }

    @Override
    public void reload() {
        file.load();
        load();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        if (task != null) {
            task.cancel();
        }
        flush();
    }

    @Override
    public void moved(UUID from, UUID to) {
        Daily d = data.remove(from);
        if (d != null) {
            data.put(to, d);
        }
        plugin.db().updateAsync("UPDATE OR REPLACE quest_daily SET uuid = ? WHERE uuid = ?", to.toString(), from.toString());
    }

    private void load() {
        quests.clear();
        ConfigurationSection sec = file.yaml().getConfigurationSection("quests");
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection q = sec.getConfigurationSection(id);
            if (q == null) {
                continue;
            }
            try {
                Set<String> targets = new HashSet<>();
                if (q.isList("target")) {
                    q.getStringList("target").forEach(t -> targets.add(t.toLowerCase(Locale.ROOT)));
                } else if (q.isString("target")) {
                    targets.add(q.getString("target").toLowerCase(Locale.ROOT));
                }
                Material icon = Material.matchMaterial(q.getString("icon", "PAPER"));
                quests.put(id, new Quest(id, q.getString("type", "mine").toLowerCase(Locale.ROOT), targets, Math.max(1, q.getInt("amount", 1)),
                        q.getString("display", id), icon == null ? Material.PAPER : icon, q.getInt("min-level", 0), q.getInt("max-level", Integer.MAX_VALUE),
                        Math.max(1, q.getInt("weight", 10)), q.getLong("xp", 0), Reward.list(q.getList("rewards"))));
            } catch (RuntimeException e) {
                plugin.getLogger().warning("quests.yml: квест " + id + ": " + e.getMessage());
            }
        }
        plugin.getLogger().info("Квестов загружено: " + quests.size());
    }

    private ConfigurationSection auto() {
        return file.yaml().getConfigurationSection("auto-currency");
    }

    private ZoneId zone() {
        try {
            return ZoneId.of(file.yaml().getString("daily.time-zone", "Europe/Moscow"));
        } catch (RuntimeException e) {
            return ZoneId.of("Europe/Moscow");
        }
    }

    private String today() {
        return LocalDate.now(zone()).toString();
    }

    private long secondsToReset() {
        ZonedDateTime now = ZonedDateTime.now(zone());
        ZonedDateTime next = now.toLocalDate().plusDays(1).atStartOfDay(zone());
        return Math.max(1, next.toEpochSecond() - now.toEpochSecond());
    }

    private int level(Player p) {
        MinesModule m = plugin.module(MinesModule.class);
        return m == null ? 0 : m.level(m.blocks(p.getUniqueId()));
    }

    Daily daily(Player p) {
        Daily d = data.computeIfAbsent(p.getUniqueId(), k -> new Daily());
        String today = today();
        if (!today.equals(d.day) || d.entries.isEmpty()) {
            roll(p, d, today);
        }
        return d;
    }

    private void roll(Player p, Daily d, String today) {
        d.day = today;
        d.entries.clear();
        d.bonus = false;
        int lvl = level(p);
        List<Quest> pool = new ArrayList<>();
        for (Quest q : quests.values()) {
            if (lvl >= q.minLevel() && lvl <= q.maxLevel()) {
                pool.add(q);
            }
        }
        int count = Math.max(1, file.yaml().getInt("daily.count", 4));
        Set<String> types = new HashSet<>();
        while (d.entries.size() < count && !pool.isEmpty()) {
            List<Quest> fresh = pool.stream().filter(q -> !types.contains(q.type())).toList();
            List<Quest> from = fresh.isEmpty() ? pool : fresh;
            int total = from.stream().mapToInt(Quest::weight).sum();
            int r = ThreadLocalRandom.current().nextInt(total);
            Quest pick = from.get(from.size() - 1);
            for (Quest q : from) {
                r -= q.weight();
                if (r < 0) {
                    pick = q;
                    break;
                }
            }
            pool.remove(pick);
            types.add(pick.type());
            d.entries.add(new Entry(pick.id(), 0, false));
        }
        UUID id = p.getUniqueId();
        plugin.db().updateAsync("DELETE FROM quest_daily WHERE uuid = ?", id.toString());
        dirty.add(id);
        flush();
    }

    private void flush() {
        for (UUID id : List.copyOf(dirty)) {
            dirty.remove(id);
            Daily d = data.get(id);
            if (d == null) {
                continue;
            }
            for (int i = 0; i < d.entries.size(); i++) {
                Entry e = d.entries.get(i);
                plugin.db().updateAsync("INSERT OR REPLACE INTO quest_daily (uuid, day, slot, quest, progress, done) VALUES (?, ?, ?, ?, ?, ?)",
                        id.toString(), d.day, i, e.quest, e.progress, e.done ? 1 : 0);
            }
            plugin.db().updateAsync("INSERT OR REPLACE INTO quest_daily (uuid, day, slot, quest, progress, done) VALUES (?, ?, ?, ?, ?, ?)",
                    id.toString(), d.day, -1, BONUS, 0, d.bonus ? 1 : 0);
        }
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            progress(p, "playtime", "*", 1);
        }
        flush();
    }

    public void progress(Player p, String type, String target, int amount) {
        if (amount <= 0 || quests.isEmpty()) {
            return;
        }
        Daily d = daily(p);
        String t = target == null ? "*" : target.toLowerCase(Locale.ROOT);
        boolean changed = false;
        for (Entry e : d.entries) {
            Quest q = quests.get(e.quest);
            if (e.done || q == null || !q.type().equals(type)) {
                continue;
            }
            if (!q.targets().isEmpty() && !q.targets().contains("*") && !q.targets().contains(t)) {
                continue;
            }
            e.progress = Math.min(q.amount(), e.progress + amount);
            changed = true;
            if (e.progress >= q.amount()) {
                e.done = true;
                complete(p, q);
            }
        }
        if (changed) {
            dirty.add(p.getUniqueId());
            if (!d.bonus && d.entries.stream().allMatch(e -> e.done)) {
                d.bonus = true;
                bonus(p);
            }
        }
    }

    private void complete(Player p, Quest q) {
        for (Reward r : q.rewards()) {
            r.give(plugin, auto(), p);
        }
        BattlePassModule bp = plugin.module(BattlePassModule.class);
        if (bp != null && q.xp() > 0) {
            bp.addXp(p, q.xp());
        }
        send(p, "completed", "quest", title(q), "xp", String.valueOf(q.xp()));
        String list = Reward.lines(plugin, auto(), p, q.rewards(), raw("reward-line"));
        if (!list.isEmpty()) {
            p.sendMessage(Fx.parse(list));
        }
        Fx.title(p, raw("title"), Fx.fill(raw("subtitle"), "quest", title(q)), 5, 40, 10);
        Fx.sound(p, file.yaml().getString("sounds.complete"));
        dirty.add(p.getUniqueId());
        flush();
    }

    private void bonus(Player p) {
        List<Reward> rewards = Reward.list(file.yaml().getList("daily.bonus.rewards"));
        for (Reward r : rewards) {
            r.give(plugin, auto(), p);
        }
        long xp = file.yaml().getLong("daily.bonus.xp", 0);
        BattlePassModule bp = plugin.module(BattlePassModule.class);
        if (bp != null && xp > 0) {
            bp.addXp(p, xp);
        }
        send(p, "bonus", "xp", String.valueOf(xp));
        String list = Reward.lines(plugin, auto(), p, rewards, raw("reward-line"));
        if (!list.isEmpty()) {
            p.sendMessage(Fx.parse(list));
        }
        Fx.sound(p, file.yaml().getString("sounds.bonus"));
        flush();
    }

    private String title(Quest q) {
        return Fx.fill(q.display(), "amount", String.valueOf(q.amount()));
    }

    private void send(CommandSender to, String key, String... vars) {
        Fx.send(plugin, texts, to, "messages." + key, vars);
    }

    private String raw(String key, String... vars) {
        return Fx.raw(plugin, texts, "messages." + key, vars);
    }

    private String bar(int progress, int amount) {
        int len = Math.max(5, file.yaml().getInt("menu.bar-length", 20));
        int fill = (int) Math.floor((double) progress / amount * len);
        String on = file.yaml().getString("menu.bar-on", "<#7CFC00>|</#7CFC00>");
        String off = file.yaml().getString("menu.bar-off", "<#3A3F47>|</#3A3F47>");
        return on.repeat(fill) + off.repeat(len - fill);
    }

    public void open(Player p) {
        Daily d = daily(p);
        Holder h = new Holder();
        int rows = Math.max(3, Math.min(6, file.yaml().getInt("menu.rows", 4)));
        Inventory inv = Bukkit.createInventory(h, rows * 9, Fx.parse(file.yaml().getString("menu.title", "Квесты")));
        h.inv = inv;
        Material fill = Material.matchMaterial(file.yaml().getString("menu.fill", "BLACK_STAINED_GLASS_PANE"));
        if (fill != null && fill.isItem() && !fill.isAir()) {
            ItemStack f = new ItemStack(fill);
            ItemMeta m = f.getItemMeta();
            m.displayName(Component.text(" "));
            f.setItemMeta(m);
            for (int i = 0; i < inv.getSize(); i++) {
                inv.setItem(i, f);
            }
        }
        int n = Math.min(9, d.entries.size());
        int step = n <= 5 ? 2 : 1;
        for (int i = 0; i < n; i++) {
            Entry e = d.entries.get(i);
            Quest q = quests.get(e.quest);
            int slot = 13 + (int) Math.round(step * (i - (n - 1) / 2.0));
            inv.setItem(slot, q == null ? new ItemStack(Material.BARRIER) : icon(p, q, e));
        }
        inv.setItem(4, info(d));
        inv.setItem(inv.getSize() - 5, bonusIcon(p, d));
        if (plugin.module(BattlePassModule.class) != null) {
            h.bp = inv.getSize() - 1;
            inv.setItem(h.bp, simple(Material.NETHER_STAR, raw("menu-bp"), List.of(raw("menu-bp-lore"))));
        }
        p.openInventory(inv);
        Fx.sound(p, file.yaml().getString("sounds.open"));
    }

    private ItemStack simple(Material mat, String name, List<String> lore) {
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
        m.addItemFlags(ItemFlag.values());
        i.setItemMeta(m);
        return i;
    }

    private ItemStack info(Daily d) {
        long done = d.entries.stream().filter(e -> e.done).count();
        return simple(Material.CLOCK, raw("menu-info"), List.of(raw("menu-info-lore", "done", String.valueOf(done),
                "total", String.valueOf(d.entries.size()), "time", Durations.format(secondsToReset()))));
    }

    private ItemStack bonusIcon(Player p, Daily d) {
        List<Reward> rewards = Reward.list(file.yaml().getList("daily.bonus.rewards"));
        String list = Reward.lines(plugin, auto(), p, rewards, raw("reward-line"));
        long xp = file.yaml().getLong("daily.bonus.xp", 0);
        ItemStack i = simple(d.bonus ? Material.CHEST_MINECART : Material.CHEST, raw("menu-bonus"),
                List.of(raw("menu-bonus-lore", "xp", String.valueOf(xp)), list, "", raw(d.bonus ? "state-done" : "state-bonus")));
        if (d.bonus) {
            ItemMeta m = i.getItemMeta();
            m.setEnchantmentGlintOverride(true);
            i.setItemMeta(m);
        }
        return i;
    }

    private ItemStack icon(Player p, Quest q, Entry e) {
        List<String> lore = new ArrayList<>();
        lore.add(raw("lore-progress", "progress", String.valueOf(e.progress), "amount", String.valueOf(q.amount())));
        lore.add(bar(e.progress, q.amount()));
        lore.add("");
        lore.add(raw("lore-rewards"));
        if (q.xp() > 0) {
            lore.add(Fx.fill(raw("reward-line"), "reward", raw("xp-reward", "xp", String.valueOf(q.xp()))));
        }
        String list = Reward.lines(plugin, auto(), p, q.rewards(), raw("reward-line"));
        if (!list.isEmpty()) {
            lore.add(list);
        }
        lore.add("");
        lore.add(raw(e.done ? "state-done" : "state-progress"));
        ItemStack i = simple(e.done ? Material.LIME_DYE : q.icon(), (e.done ? raw("done-prefix") : "") + title(q), lore);
        if (e.done) {
            ItemMeta m = i.getItemMeta();
            m.setEnchantmentGlintOverride(true);
            i.setItemMeta(m);
        }
        return i;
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
        if (e.getSlot() == h.bp) {
            BattlePassModule bp = plugin.module(BattlePassModule.class);
            if (bp != null) {
                bp.open(p, -1);
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Daily d = data.get(p.getUniqueId());
        boolean fresh = d == null || !today().equals(d.day);
        daily(p);
        if (fresh && file.yaml().getBoolean("daily.notify-on-join", true)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) {
                    send(p, "new-day", "count", String.valueOf(daily(p).entries.size()));
                }
            }, 60L);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (p.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        String mat = e.getBlock().getType().name().toLowerCase(Locale.ROOT);
        progress(p, "break", mat, 1);
        MinesModule mines = plugin.module(MinesModule.class);
        Mine m = mines == null ? null : mines.mineAt(e.getBlock().getLocation());
        if (m != null) {
            progress(p, "mine", "*", 1);
            progress(p, "mine-in", m.name(), 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(EntityDeathEvent e) {
        Player p = e.getEntity().getKiller();
        if (p != null && p != e.getEntity()) {
            progress(p, "kill", e.getEntityType().name().toLowerCase(Locale.ROOT), 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFish(PlayerFishEvent e) {
        if (e.getState() == PlayerFishEvent.State.CAUGHT_FISH) {
            progress(e.getPlayer(), "fish", "*", 1);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTrade(PlayerPurchaseEvent e) {
        progress(e.getPlayer(), "trade", e.getTrade().getResult().getType().name().toLowerCase(Locale.ROOT), 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent e) {
        if (e.getWhoClicked() instanceof Player p && e.getCurrentItem() != null) {
            ItemStack r = e.getRecipe().getResult();
            progress(p, "craft", r.getType().name().toLowerCase(Locale.ROOT), Math.max(1, r.getAmount()));
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (args.length >= 1 && (args[0].equalsIgnoreCase("reset") || args[0].equalsIgnoreCase("progress"))) {
            return admin(sender, args);
        }
        if (!(sender instanceof Player p)) {
            plugin.texts().send(sender, "only-players");
            return true;
        }
        open(p);
        return true;
    }

    private boolean admin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.quest.admin")) {
            plugin.texts().send(sender, "no-permission");
            return true;
        }
        if (args.length < 2) {
            send(sender, "admin-help");
            return true;
        }
        Player t = Bukkit.getPlayerExact(args[1]);
        if (t == null) {
            plugin.texts().send(sender, "player-not-found", "player", args[1]);
            return true;
        }
        if (args[0].equalsIgnoreCase("reset")) {
            roll(t, data.computeIfAbsent(t.getUniqueId(), k -> new Daily()), today());
            send(sender, "reset", "player", t.getName());
            return true;
        }
        if (args.length < 4) {
            send(sender, "admin-help");
            return true;
        }
        try {
            int slot = Integer.parseInt(args[2]) - 1;
            int amount = Integer.parseInt(args[3]);
            Daily d = daily(t);
            if (slot < 0 || slot >= d.entries.size()) {
                send(sender, "admin-help");
                return true;
            }
            Entry e = d.entries.get(slot);
            Quest q = quests.get(e.quest);
            if (q != null) {
                progress(t, q.type(), q.targets().isEmpty() ? "*" : q.targets().iterator().next(), amount);
            }
            send(sender, "progressed", "player", t.getName());
        } catch (NumberFormatException e) {
            send(sender, "admin-help");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.quest.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            return Fx.filter(List.of("reset", "progress"), args[0]);
        }
        if (args.length == 2) {
            return Fx.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        }
        return List.of();
    }

    public Map<String, Quest> quests() {
        return quests;
    }
}
