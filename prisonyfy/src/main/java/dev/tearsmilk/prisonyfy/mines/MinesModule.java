package dev.tearsmilk.prisonyfy.mines;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Durations;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.Lang;
import dev.tearsmilk.prisonyfy.regions.Cuboid;
import dev.tearsmilk.prisonyfy.regions.RegionsModule;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.block.BlockDamageAbortEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

public final class MinesModule implements Module, TabExecutor, Listener {

    private static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1,32}");

    private final PrisonyfyPlugin plugin;
    private final Map<String, Mine> mines = new LinkedHashMap<>();
    private final Map<String, BukkitTask> fills = new HashMap<>();
    private final Map<UUID, Long> fullWarned = new HashMap<>();
    private final Map<UUID, Long> lockWarned = new HashMap<>();
    private final Map<UUID, Long> mined = new HashMap<>();
    private final Set<UUID> dirty = new HashSet<>();
    private long[] thresholds = new long[0];
    private BukkitTask saver;
    private LevelMenu levelMenu;
    private final Map<UUID, Long> regionWarned = new HashMap<>();
    private ConfigFile file;
    private Lang lang;
    private BukkitTask timer;
    private int blocksPerTick;
    private Set<Long> warnSeconds = new HashSet<>();
    private int titleSeconds;
    private int warnRadius;
    private int percentDelay;
    private int margin;

    public MinesModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "mines";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "mines.yml");
        lang = new Lang(plugin, file);
        readSettings();
        readMines(true);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.bind("mine", this);
        timer = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        mined.clear();
        dirty.clear();
        try {
            plugin.db().schema("CREATE TABLE IF NOT EXISTS mine_stats (uuid TEXT PRIMARY KEY, blocks INTEGER NOT NULL)");
            plugin.db().query("SELECT uuid, blocks FROM mine_stats", rs -> {
                mined.put(UUID.fromString(rs.getString("uuid")), rs.getLong("blocks"));
                return null;
            });
        } catch (Exception ex) {
            plugin.getLogger().warning("Не удалось загрузить статистику шахт: " + ex.getMessage());
        }
        saver = Bukkit.getScheduler().runTaskTimer(plugin, this::flush, 600L, 600L);
        plugin.bind("blocks", new BlocksCommand(this));
        levelMenu = new LevelMenu(plugin, this, file);
        Bukkit.getPluginManager().registerEvents(levelMenu, plugin);
        plugin.bind("level", levelMenu);
        plugin.placeholders().register("blocks", p -> String.valueOf(blocks(p.getUniqueId())));
        plugin.placeholders().register("level", p -> String.valueOf(level(blocks(p.getUniqueId()))));
        plugin.placeholders().register("level_next", p -> {
            long b = blocks(p.getUniqueId());
            int lvl = level(b);
            if (lvl >= thresholds.length) {
                return file.yaml().getString("levels.max-text", "макс.");
            }
            return String.valueOf(thresholds[lvl]);
        });
        plugin.placeholders().register("level_tag", p -> {
            int lvl = level(blocks(p.getUniqueId()));
            String f = lvl <= 0 ? file.yaml().getString("levels.tag-zero", "") : file.yaml().getString("levels.tag", "");
            return f.replace("{level}", String.valueOf(lvl)).replace("{icon}", icon(lvl));
        });
        plugin.placeholders().register("mine", p -> {
            Mine m = mineNear(p.getLocation());
            return m == null ? file.yaml().getString("placeholders.none", "") : m.display();
        });
        plugin.placeholders().register("mine_reset", p -> {
            Mine m = mineNear(p.getLocation());
            if (m == null) {
                return file.yaml().getString("placeholders.none-reset", "");
            }
            if (m.resetting) {
                return file.yaml().getString("placeholders.resetting", "");
            }
            long s = m.secondsToReset();
            return s < 0 ? file.yaml().getString("placeholders.no-timer", "") : Durations.format(s);
        });
        plugin.placeholders().register("mine_left", p -> {
            Mine m = mineNear(p.getLocation());
            return m == null ? file.yaml().getString("placeholders.none-left", "") : String.valueOf(m.percentLeft());
        });
        if (file.yaml().getBoolean("settings.reset-on-start", true)) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                for (Mine m : mines.values()) {
                    reset(m, false);
                }
            });
        }
        plugin.getLogger().info("Шахт загружено: " + mines.size());
    }

    @Override
    public void reload() {
        file.load();
        readSettings();
        readMines(false);
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        if (saver != null) {
            saver.cancel();
        }
        if (levelMenu != null) {
            HandlerList.unregisterAll(levelMenu);
        }
        flush();
        if (timer != null) {
            timer.cancel();
        }
        for (BukkitTask t : fills.values()) {
            t.cancel();
        }
        fills.clear();
    }

    private void readSettings() {
        List<Long> th = new ArrayList<>();
        for (Object o : file.yaml().getList("levels.thresholds", List.of(1000, 3000, 5000, 7000, 10000, 15000, 20000, 25000, 30000, 35000))) {
            try {
                th.add(Long.parseLong(String.valueOf(o).trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        th.sort(Long::compare);
        thresholds = th.stream().mapToLong(Long::longValue).toArray();
        YamlConfiguration y = file.yaml();
        blocksPerTick = Math.max(100, y.getInt("settings.blocks-per-tick", 15000));
        warnSeconds = new HashSet<>();
        for (Integer i : y.getIntegerList("settings.warn-seconds")) {
            warnSeconds.add((long) i);
        }
        titleSeconds = y.getInt("settings.title-seconds", 5);
        warnRadius = y.getInt("settings.warn-radius", 24);
        percentDelay = Math.max(0, y.getInt("settings.percent-reset-delay", 3));
        margin = Math.max(0, y.getInt("settings.area-margin", 4));
    }

    private void readMines(boolean startup) {
        Map<String, Mine> old = new HashMap<>(mines);
        mines.clear();
        ConfigurationSection s = file.yaml().getConfigurationSection("mines");
        if (s == null) {
            return;
        }
        for (String name : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(name);
            if (c == null) {
                continue;
            }
            Cuboid box = readBox(c);
            if (box == null) {
                plugin.getLogger().warning("mines.yml: у шахты " + name + " неверные world/min/max");
                continue;
            }
            Mine prev = old.get(name);
            Mine m = prev != null && prev.box.equals(box) ? prev : new Mine(name, box);
            m.box = box;
            m.composition = readComposition(c, name);
            m.materials(resolve(m.composition, name));
            m.intervalSec = parseInterval(c.getString("interval", "0"));
            m.percent = Math.max(0, Math.min(100, c.getInt("percent", 0)));
            m.display = c.getString("display");
            m.level = Math.max(0, c.getInt("level", 0));
            ConfigurationSection tp = c.getConfigurationSection("tp");
            m.hasTp = tp != null && tp.contains("x");
            if (m.hasTp) {
                m.tpWorld = tp.getString("world", box.world());
                m.tpX = tp.getDouble("x");
                m.tpY = tp.getDouble("y");
                m.tpZ = tp.getDouble("z");
                m.tpYaw = (float) tp.getDouble("yaw");
                m.tpPitch = (float) tp.getDouble("pitch");
            }
            if (m != prev) {
                m.nextReset = System.currentTimeMillis() + m.intervalSec * 1000L;
                if (!startup || !file.yaml().getBoolean("settings.reset-on-start", true)) {
                    count(m);
                }
            } else if (m.intervalSec > 0 && m.nextReset > System.currentTimeMillis() + m.intervalSec * 1000L) {
                m.nextReset = System.currentTimeMillis() + m.intervalSec * 1000L;
            }
            mines.put(name, m);
        }
    }

    private static long parseInterval(String s) {
        if (s == null || s.equals("0") || s.equalsIgnoreCase("off")) {
            return 0;
        }
        return Math.max(0, Durations.parseSeconds(s));
    }

    private Cuboid readBox(ConfigurationSection c) {
        String w = c.getString("world");
        int[] a = coords(c.getString("min"));
        int[] b = coords(c.getString("max"));
        if (w == null || a == null || b == null) {
            return null;
        }
        return Cuboid.of(w, a[0], a[1], a[2], b[0], b[1], b[2]);
    }

    static int[] coords(String s) {
        if (s == null) {
            return null;
        }
        String[] p = s.trim().split("[\\s,]+");
        if (p.length != 3) {
            return null;
        }
        try {
            return new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Composition readComposition(ConfigurationSection c, String name) {
        ConfigurationSection blocks = c.getConfigurationSection("blocks");
        if (blocks == null) {
            String preset = c.getString("preset");
            if (preset != null) {
                blocks = file.yaml().getConfigurationSection("presets." + preset);
                if (blocks == null) {
                    plugin.getLogger().warning("mines.yml: у шахты " + name + " неизвестный пресет " + preset);
                }
            }
        }
        Map<String, Integer> m = new LinkedHashMap<>();
        if (blocks != null) {
            for (String k : blocks.getKeys(false)) {
                m.put(k.toLowerCase(Locale.ROOT), blocks.getInt(k));
            }
        }
        return new Composition(m);
    }

    private Material[] resolve(Composition comp, String name) {
        Material[] out = new Material[comp.keys().size()];
        for (int i = 0; i < out.length; i++) {
            Material mat = Material.matchMaterial(comp.keys().get(i));
            if (mat == null || !mat.isBlock() || mat.isAir()) {
                plugin.getLogger().warning("Шахта " + name + ": блок " + comp.keys().get(i) + " не найден, заменён на камень");
                mat = Material.STONE;
            }
            out[i] = mat;
        }
        return out;
    }

    private void count(Mine m) {
        World w = Bukkit.getWorld(m.box.world());
        if (w == null) {
            return;
        }
        Cuboid b = m.box;
        long n = 0;
        for (int x = b.minX(); x <= b.maxX(); x++) {
            for (int z = b.minZ(); z <= b.maxZ(); z++) {
                for (int y = b.minY(); y <= b.maxY(); y++) {
                    if (!w.getBlockAt(x, y, z).getType().isAir()) {
                        n++;
                    }
                }
            }
        }
        m.total = b.volume();
        m.remaining = n;
    }

    public Mine mine(String name) {
        return name == null ? null : mines.get(name.toLowerCase(Locale.ROOT));
    }

    public Mine mineAt(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return null;
        }
        String w = loc.getWorld().getName();
        for (Mine m : mines.values()) {
            if (m.box.contains(w, loc.getBlockX(), loc.getBlockY(), loc.getBlockZ())) {
                return m;
            }
        }
        return null;
    }

    public boolean isMineBlock(Location loc) {
        return mineAt(loc) != null;
    }

    public Mine mineNear(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return null;
        }
        String w = loc.getWorld().getName();
        int x = loc.getBlockX(), y = loc.getBlockY(), z = loc.getBlockZ();
        for (Mine m : mines.values()) {
            Cuboid b = m.box;
            if (b.world().equals(w) && x >= b.minX() - margin && x <= b.maxX() + margin && y >= b.minY() - margin
                    && y <= b.maxY() + margin + 2 && z >= b.minZ() - margin && z <= b.maxZ() + margin) {
                return m;
            }
        }
        return null;
    }

    private List<Player> nearby(Mine m, int radius) {
        List<Player> out = new ArrayList<>();
        World w = Bukkit.getWorld(m.box.world());
        if (w == null) {
            return out;
        }
        Cuboid b = m.box;
        for (Player p : w.getPlayers()) {
            Location l = p.getLocation();
            if (l.getX() >= b.minX() - radius && l.getX() <= b.maxX() + 1 + radius && l.getZ() >= b.minZ() - radius
                    && l.getZ() <= b.maxZ() + 1 + radius && l.getY() >= b.minY() - radius && l.getY() <= b.maxY() + 1 + radius) {
                out.add(p);
            }
        }
        return out;
    }

    private static boolean inside(Mine m, Location l) {
        Cuboid b = m.box;
        return l.getWorld() != null && l.getWorld().getName().equals(b.world()) && l.getX() >= b.minX() && l.getX() < b.maxX() + 1
                && l.getZ() >= b.minZ() && l.getZ() < b.maxZ() + 1 && l.getY() >= b.minY() && l.getY() < b.maxY() + 2;
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Mine m : new ArrayList<>(mines.values())) {
            if (m.resetting) {
                continue;
            }
            if (m.pendingReset > 0 && now >= m.pendingReset) {
                reset(m, true);
                continue;
            }
            if (m.intervalSec <= 0) {
                continue;
            }
            long left = m.secondsToReset();
            if (left <= 0) {
                reset(m, true);
                continue;
            }
            if (warnSeconds.contains(left) && m.warned.add(left)) {
                for (Player p : nearby(m, warnRadius)) {
                    lang.send(p, "warn", "mine", m.display(), "time", Durations.format(left));
                    lang.sound(p, "warn");
                }
            }
            if (left <= titleSeconds) {
                for (Player p : nearby(m, warnRadius)) {
                    lang.title(p, "warn-title", "warn-subtitle", "mine", m.display(), "time", String.valueOf(left));
                }
            }
        }
    }

    public boolean reset(Mine m, boolean announce) {
        if (m.resetting) {
            return false;
        }
        World w = Bukkit.getWorld(m.box.world());
        if (w == null) {
            plugin.getLogger().warning("Шахта " + m.name + ": мир " + m.box.world() + " не загружен");
            m.nextReset = System.currentTimeMillis() + Math.max(60, m.intervalSec) * 1000L;
            return false;
        }
        if (m.composition == null || m.composition.isEmpty()) {
            plugin.getLogger().warning("Шахта " + m.name + ": не задан состав блоков");
            m.nextReset = System.currentTimeMillis() + Math.max(60, m.intervalSec) * 1000L;
            return false;
        }
        m.resetting = true;
        m.pendingReset = 0;
        Location tp = m.tp();
        for (Player p : w.getPlayers()) {
            if (inside(m, p.getLocation()) && tp != null) {
                Location to = tp.clone();
                if (!m.hasTp) {
                    to.setYaw(p.getLocation().getYaw());
                    to.setPitch(p.getLocation().getPitch());
                }
                p.teleport(to, PlayerTeleportEvent.TeleportCause.PLUGIN);
                lang.send(p, "teleported-out", "mine", m.display());
            }
        }
        if (tp != null) {
            for (org.bukkit.entity.LivingEntity e : w.getLivingEntities()) {
                if (!(e instanceof Player) && !e.isDead() && inside(m, e.getLocation())
                        && !e.getPersistentDataContainer().has(new org.bukkit.NamespacedKey("blockyfy", "trader"))) {
                    e.teleport(tp.clone(), PlayerTeleportEvent.TeleportCause.PLUGIN);
                }
            }
        }
        Cuboid b = m.box;
        long volume = b.volume();
        Material[] mats = m.materials;
        org.bukkit.block.data.BlockData[] datas = new org.bukkit.block.data.BlockData[mats.length];
        for (int i = 0; i < mats.length; i++) {
            datas[i] = mats[i].createBlockData();
            if (datas[i] instanceof org.bukkit.block.data.type.Leaves leaves) {
                leaves.setPersistent(true);
            }
        }
        Composition comp = m.composition;
        long[] cursor = {0};
        Runnable step = () -> {
            ThreadLocalRandom r = ThreadLocalRandom.current();
            long end = Math.min(volume, cursor[0] + blocksPerTick);
            for (long i = cursor[0]; i < end; i++) {
                int[] c = b.at(i);
                int idx = comp.pickIndex(r.nextDouble());
                Block block = w.getBlockAt(c[0], c[1], c[2]);
                if (block.getType() != mats[idx]) {
                    block.setBlockData(datas[idx], false);
                }
            }
            cursor[0] = end;
        };
        if (volume <= blocksPerTick) {
            step.run();
            finish(m, announce);
        } else {
            BukkitTask[] holder = new BukkitTask[1];
            holder[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
                step.run();
                if (cursor[0] >= volume) {
                    holder[0].cancel();
                    fills.remove(m.name);
                    finish(m, announce);
                }
            }, 1L, 1L);
            fills.put(m.name, holder[0]);
        }
        return true;
    }

    private void finish(Mine m, boolean announce) {
        m.total = m.box.volume();
        m.remaining = m.total;
        m.nextReset = System.currentTimeMillis() + m.intervalSec * 1000L;
        m.warned.clear();
        m.resetting = false;
        if (announce) {
            for (Player p : nearby(m, warnRadius)) {
                lang.actionbar(p, "reset-done", "mine", m.display());
                lang.sound(p, "reset");
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onPlace(BlockPlaceEvent e) {
        if (isMineBlock(e.getBlock().getLocation()) && !canBuild(e.getPlayer())) {
            e.setCancelled(true);
            lang.actionbar(e.getPlayer(), "deny-place");
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onBucket(PlayerBucketEmptyEvent e) {
        if (isMineBlock(e.getBlock().getLocation()) && !canBuild(e.getPlayer())) {
            e.setCancelled(true);
            lang.actionbar(e.getPlayer(), "deny-place");
        }
    }

    void levelUp(Player p, int lvl) {
        StringBuilder opened = new StringBuilder();
        for (Mine m : mines.values()) {
            if (m.level == lvl) {
                if (!opened.isEmpty()) {
                    opened.append(", ");
                }
                opened.append(m.display());
            }
        }
        lang.title(p, "levelup-title", "levelup-subtitle", "level", String.valueOf(lvl));
        lang.sound(p, "levelup");
        for (Player o : Bukkit.getOnlinePlayers()) {
            lang.send(o, "levelup-broadcast", "player", p.getName(), "level", String.valueOf(lvl));
        }
        if (!opened.isEmpty()) {
            lang.send(p, "levelup-opened", "mine", opened.toString());
        }
        rewards(p);
    }

    void rewards(Player p) {
        ConfigurationSection rs = file.yaml().getConfigurationSection("levels.group-rewards");
        dev.tearsmilk.prisonyfy.groups.GroupsModule g = plugin.module(dev.tearsmilk.prisonyfy.groups.GroupsModule.class);
        if (rs == null || g == null || !p.isOnline()) {
            return;
        }
        int lvl = level(blocks(p.getUniqueId()));
        for (String key : rs.getKeys(false)) {
            int need;
            try {
                need = Integer.parseInt(key);
            } catch (NumberFormatException ex) {
                continue;
            }
            String group = rs.getString(key);
            if (group == null || lvl < need || g.group(group) == null) {
                continue;
            }
            boolean has = false;
            for (dev.tearsmilk.prisonyfy.groups.GroupsModule.Membership m : g.memberships(p)) {
                if (m.group().equalsIgnoreCase(group) && m.expiresAt() == null) {
                    has = true;
                    break;
                }
            }
            if (!has) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "group add " + p.getName() + " " + group);
                lang.send(p, "group-reward", "level", key);
            }
        }
    }

    @EventHandler
    void onRewardJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> rewards(p), 60L);
    }

    private static boolean canBuild(Player p) {
        return p.getGameMode() == GameMode.CREATIVE && p.hasPermission("prisonyfy.mine");
    }

    long[] thresholds() {
        return thresholds;
    }

    java.util.Collection<Mine> all() {
        return mines.values();
    }

    private int regionNeed(Location loc) {
        ConfigurationSection rs = file.yaml().getConfigurationSection("levels.regions");
        RegionsModule rg = plugin.module(RegionsModule.class);
        if (rs == null || rg == null || loc == null) {
            return 0;
        }
        int need = 0;
        for (dev.tearsmilk.prisonyfy.regions.Region r : rg.regionsAt(loc)) {
            need = Math.max(need, rs.getInt(r.name(), 0));
        }
        return need;
    }

    private boolean levelAllows(Player p, Location from, Location to) {
        if (p.hasPermission("prisonyfy.mine.bypass")) {
            return true;
        }
        int need = regionNeed(to);
        if (need <= 0) {
            return true;
        }
        long b = blocks(p.getUniqueId());
        if (level(b) >= need || regionNeed(from) >= need) {
            return true;
        }
        long now = System.currentTimeMillis();
        Long last = regionWarned.get(p.getUniqueId());
        if (last == null || now - last > 2000) {
            regionWarned.put(p.getUniqueId(), now);
            long req = need <= thresholds.length ? thresholds[need - 1] : 0;
            lang.actionbar(p, "locked-region", "level", String.valueOf(need), "need", String.valueOf(Math.max(0, req - b)));
            lang.sound(p, "fail");
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onLevelMove(org.bukkit.event.player.PlayerMoveEvent e) {
        Location from = e.getFrom();
        Location to = e.getTo();
        if (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ()
                && from.getWorld() == to.getWorld()) {
            return;
        }
        if (!levelAllows(e.getPlayer(), from, to)) {
            Location back = from.clone();
            back.setYaw(to.getYaw());
            back.setPitch(to.getPitch());
            e.setTo(back);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onLevelTeleport(PlayerTeleportEvent e) {
        if (!levelAllows(e.getPlayer(), e.getFrom(), e.getTo())) {
            e.setCancelled(true);
        }
    }

    @Override
    public void moved(UUID from, UUID to) {
        Long v = mined.remove(from);
        if (v != null) {
            mined.merge(to, v, Long::sum);
        }
        if (dirty.remove(from)) {
            dirty.add(to);
        }
    }

    public Map<UUID, Long> allBlocks() {
        return java.util.Collections.unmodifiableMap(mined);
    }

    public long blocks(UUID id) {
        return mined.getOrDefault(id, 0L);
    }

    public int level(long blocks) {
        int l = 0;
        for (long t : thresholds) {
            if (blocks >= t) {
                l++;
            }
        }
        return l;
    }

    public String icon(int level) {
        List<String> icons = file.yaml().getStringList("levels.icons");
        if (level <= 0 || icons.isEmpty()) {
            return "";
        }
        return icons.get(Math.min(level, icons.size()) - 1);
    }

    void flush() {
        if (dirty.isEmpty()) {
            return;
        }
        for (UUID id : dirty) {
            plugin.db().updateAsync("INSERT OR REPLACE INTO mine_stats (uuid, blocks) VALUES (?, ?)", id.toString(), blocks(id));
        }
        dirty.clear();
    }

    void changeBlocks(UUID id, long value) {
        long before = blocks(id);
        setBlocks(id, value);
        flush();
        Player p = Bukkit.getPlayer(id);
        int was = level(before);
        int now = level(blocks(id));
        if (p != null && now > was) {
            levelUp(p, now);
        }
    }

    Lang lang() {
        return lang;
    }

    private void setBlocks(UUID id, long value) {
        mined.put(id, Math.max(0, value));
        dirty.add(id);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onLocked(BlockBreakEvent e) {
        Mine m = mineAt(e.getBlock().getLocation());
        Player p = e.getPlayer();
        if (m == null || m.level <= 0 || canBuild(p) || p.hasPermission("prisonyfy.mine.bypass")) {
            return;
        }
        long b = blocks(p.getUniqueId());
        if (level(b) >= m.level) {
            return;
        }
        e.setCancelled(true);
        long now = System.currentTimeMillis();
        Long last = lockWarned.get(p.getUniqueId());
        if (last == null || now - last > 2000) {
            lockWarned.put(p.getUniqueId(), now);
            long need = m.level <= thresholds.length ? thresholds[m.level - 1] : 0;
            lang.actionbar(p, "locked", "mine", m.display(), "level", String.valueOf(m.level),
                    "need", String.valueOf(Math.max(0, need - b)));
        }
    }

    private boolean selfDrop(Material type) {
        for (String s : file.yaml().getStringList("settings.self-drop")) {
            if (type == Material.matchMaterial(s)) {
                return true;
            }
        }
        return false;
    }

    private static float tierSpeed(Material tool) {
        String n = tool.name();
        if (!n.endsWith("_PICKAXE")) {
            return 0;
        }
        if (n.startsWith("NETHERITE")) {
            return 9;
        }
        if (n.startsWith("DIAMOND")) {
            return 8;
        }
        if (n.startsWith("GOLDEN")) {
            return 12;
        }
        if (n.startsWith("IRON")) {
            return 6;
        }
        if (n.startsWith("COPPER")) {
            return 5;
        }
        if (n.startsWith("STONE")) {
            return 4;
        }
        return 2;
    }

    private NamespacedKey speedKey() {
        return new NamespacedKey("blockyfy", "hard_speed");
    }

    private void clearSpeed(Player p) {
        AttributeInstance a = p.getAttribute(Attribute.BLOCK_BREAK_SPEED);
        if (a != null) {
            a.removeModifier(speedKey());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void onHardDamage(BlockDamageEvent e) {
        Player p = e.getPlayer();
        clearSpeed(p);
        if (!selfDrop(e.getBlock().getType()) || mineAt(e.getBlock().getLocation()) == null) {
            return;
        }
        ItemStack tool = e.getItemInHand();
        float speed = tierSpeed(tool.getType());
        if (speed <= 0) {
            return;
        }
        int eff = tool.getEnchantmentLevel(Enchantment.EFFICIENCY);
        if (eff > 0) {
            speed += eff * eff + 1;
        }
        AttributeInstance a = p.getAttribute(Attribute.BLOCK_BREAK_SPEED);
        if (a != null) {
            a.addTransientModifier(new AttributeModifier(speedKey(), speed - 1,
                    AttributeModifier.Operation.MULTIPLY_SCALAR_1, EquipmentSlotGroup.ANY));
        }
    }

    @EventHandler
    void onHardAbort(BlockDamageAbortEvent e) {
        clearSpeed(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onSelfDrop(BlockBreakEvent e) {
        Player p = e.getPlayer();
        clearSpeed(p);
        if (p.getGameMode() == GameMode.CREATIVE || mineAt(e.getBlock().getLocation()) == null) {
            return;
        }
        Material type = e.getBlock().getType();
        if (!selfDrop(type)) {
            return;
        }
        e.setDropItems(false);
        ItemStack item = toBackpack(p, new ItemStack(type));
        Map<Integer, ItemStack> left = item == null ? Map.of() : p.getInventory().addItem(item);
        for (ItemStack rest : left.values()) {
            p.getWorld().dropItemNaturally(e.getBlock().getLocation().add(0.5, 0.5, 0.5), rest);
        }
        if (!left.isEmpty()) {
            lang.actionbar(p, "inventory-full");
        }
    }

    private ItemStack toBackpack(Player p, ItemStack item) {
        dev.tearsmilk.prisonyfy.backpack.BackpackModule bp = plugin.module(dev.tearsmilk.prisonyfy.backpack.BackpackModule.class);
        return bp == null ? item : bp.collect(p, item);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onDrop(BlockDropItemEvent e) {
        Player p = e.getPlayer();
        if (p.getGameMode() == GameMode.CREATIVE || !file.yaml().getBoolean("settings.auto-pickup", true)) {
            return;
        }
        if (!file.yaml().getBoolean("settings.auto-pickup-everywhere", false) && mineAt(e.getBlock().getLocation()) == null) {
            return;
        }
        boolean full = false;
        Iterator<Item> it = e.getItems().iterator();
        while (it.hasNext()) {
            Item item = it.next();
            ItemStack rest = toBackpack(p, item.getItemStack());
            if (rest == null) {
                it.remove();
                continue;
            }
            Map<Integer, ItemStack> left = p.getInventory().addItem(rest);
            if (left.isEmpty()) {
                it.remove();
            } else {
                item.setItemStack(left.values().iterator().next());
                full = true;
            }
        }
        if (full) {
            long now = System.currentTimeMillis();
            Long last = fullWarned.get(p.getUniqueId());
            if (last == null || now - last > 3000) {
                fullWarned.put(p.getUniqueId(), now);
                lang.actionbar(p, "inventory-full");
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void onBreak(BlockBreakEvent e) {
        Mine m = mineAt(e.getBlock().getLocation());
        if (m == null || m.resetting) {
            return;
        }
        Player breaker = e.getPlayer();
        if (breaker.getGameMode() != GameMode.CREATIVE) {
            UUID id = breaker.getUniqueId();
            long before = blocks(id);
            setBlocks(id, before + 1);
            int was = level(before);
            int now = level(before + 1);
            if (now > was) {
                levelUp(breaker, now);
            }
        }
        m.remaining = Math.max(0, m.remaining - 1);
        if (m.pendingReset == 0 && Mine.percentReached(m.total, m.remaining, m.percent)) {
            m.pendingReset = System.currentTimeMillis() + percentDelay * 1000L;
            for (Player p : nearby(m, warnRadius)) {
                lang.send(p, "percent-reached", "mine", m.display(), "percent", String.valueOf(m.percent),
                        "time", Durations.format(Math.max(1, percentDelay)));
                lang.sound(p, "warn");
            }
        }
    }

    private String path(Mine m) {
        return "mines." + m.name;
    }

    private void writeBox(String path, Cuboid b) {
        YamlConfiguration y = file.yaml();
        y.set(path + ".world", b.world());
        y.set(path + ".min", b.minX() + " " + b.minY() + " " + b.minZ());
        y.set(path + ".max", b.maxX() + " " + b.maxY() + " " + b.maxZ());
    }

    private void saveAndReload() {
        file.save();
        file.load();
        readMines(false);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.mine")) {
            lang.noPermission(sender);
            return true;
        }
        if (args.length == 0) {
            lang.send(sender, "help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("list")) {
            if (mines.isEmpty()) {
                lang.send(sender, "list-empty");
                return true;
            }
            lang.send(sender, "list-header", "count", String.valueOf(mines.size()));
            for (Mine m : mines.values()) {
                lang.send(sender, "list-entry", "name", m.name, "display", m.display(), "world", m.box.world(),
                        "left", String.valueOf(m.percentLeft()), "reset", timeText(m));
            }
            return true;
        }
        if (sub.equals("mined")) {
            if (args.length < 2) {
                lang.fail(sender, "usage-mined");
                return true;
            }
            org.bukkit.OfflinePlayer t = Bukkit.getOfflinePlayerIfCached(args[1]);
            if (t == null) {
                lang.playerNotFound(sender, args[1]);
                return true;
            }
            if (args.length >= 3) {
                long v;
                try {
                    v = Long.parseLong(args[2]);
                } catch (NumberFormatException ex) {
                    lang.fail(sender, "usage-mined");
                    return true;
                }
                setBlocks(t.getUniqueId(), v);
                flush();
            }
            long b = blocks(t.getUniqueId());
            lang.ok(sender, "mined-info", "player", String.valueOf(t.getName()), "blocks", String.valueOf(b),
                    "level", String.valueOf(level(b)));
            return true;
        }
        if (sub.equals("presets")) {
            ConfigurationSection ps = file.yaml().getConfigurationSection("presets");
            lang.send(sender, "presets", "presets", ps == null ? "-" : String.join(", ", ps.getKeys(false)));
            return true;
        }
        if (args.length < 2) {
            lang.fail(sender, "need-name");
            return true;
        }
        String name = args[1].toLowerCase(Locale.ROOT);
        if (sub.equals("create") || sub.equals("redefine")) {
            Cuboid box = boxFrom(sender, args);
            if (box == null) {
                return true;
            }
            if (sub.equals("create")) {
                if (!NAME.matcher(name).matches()) {
                    lang.fail(sender, "invalid-name", "name", name);
                    return true;
                }
                if (mines.containsKey(name)) {
                    lang.fail(sender, "exists", "name", name);
                    return true;
                }
                String path = "mines." + name;
                writeBox(path, box);
                ConfigurationSection presets = file.yaml().getConfigurationSection("presets");
                String preset = presets != null && presets.contains(name) ? name : file.yaml().getString("settings.default-preset", "stone");
                file.yaml().set(path + ".preset", preset);
                file.yaml().set(path + ".interval", file.yaml().getString("settings.default-interval", "10m"));
                file.yaml().set(path + ".percent", file.yaml().getInt("settings.default-percent", 75));
                file.yaml().set(path + ".display", file.yaml().getString("default-names." + name));
                int defLevel = file.yaml().getInt("default-levels." + name, 0);
                if (defLevel > 0) {
                    file.yaml().set(path + ".level", defLevel);
                }
                saveAndReload();
                Mine m = mines.get(name);
                if (m != null) {
                    reset(m, false);
                }
                lang.ok(sender, "created", "name", name, "world", box.world(), "box", box.describe(), "volume", String.valueOf(box.volume()),
                        "preset", preset);
            } else {
                Mine m = mines.get(name);
                if (m == null) {
                    lang.fail(sender, "not-found", "name", name);
                    return true;
                }
                writeBox(path(m), box);
                saveAndReload();
                lang.ok(sender, "redefined", "name", name, "box", box.describe(), "volume", String.valueOf(box.volume()));
            }
            return true;
        }
        Mine m = mines.get(name);
        if (m == null) {
            lang.fail(sender, "not-found", "name", name);
            return true;
        }
        switch (sub) {
            case "delete", "remove" -> {
                BukkitTask t = fills.remove(m.name);
                if (t != null) {
                    t.cancel();
                }
                file.yaml().set(path(m), null);
                saveAndReload();
                lang.ok(sender, "deleted", "name", m.name);
            }
            case "info" -> {
                lang.send(sender, "info-header", "name", m.name, "display", m.display());
                lang.send(sender, "info-box", "world", m.box.world(), "box", m.box.describe(), "volume", String.valueOf(m.box.volume()));
                lang.send(sender, "info-blocks", "blocks", m.composition.isEmpty() ? "-" : m.composition.describe());
                lang.send(sender, "info-reset", "interval", m.intervalSec > 0 ? Durations.format(m.intervalSec) : "-",
                        "percent", m.percent > 0 ? m.percent + "%" : "-", "left", String.valueOf(m.percentLeft()), "reset", timeText(m));
                Location tp = m.tp();
                lang.send(sender, "info-tp", "tp", tp == null ? "-" : String.format(Locale.ROOT, "%s %.1f %.1f %.1f", tp.getWorld().getName(),
                        tp.getX(), tp.getY(), tp.getZ()));
            }
            case "setblocks", "blocks" -> {
                if (args.length < 3) {
                    lang.fail(sender, "usage-setblocks");
                    return true;
                }
                List<String> tokens = Arrays.asList(Arrays.copyOfRange(args, 2, args.length));
                ConfigurationSection presets = file.yaml().getConfigurationSection("presets");
                if (tokens.size() == 1 && !tokens.get(0).contains(":") && presets != null && presets.contains(tokens.get(0).toLowerCase(Locale.ROOT))) {
                    file.yaml().set(path(m) + ".blocks", null);
                    file.yaml().set(path(m) + ".preset", tokens.get(0).toLowerCase(Locale.ROOT));
                } else {
                    Composition c;
                    try {
                        c = Composition.parse(tokens);
                    } catch (IllegalArgumentException ex) {
                        lang.fail(sender, "bad-block", "value", ex.getMessage());
                        return true;
                    }
                    for (String k : c.keys()) {
                        Material mat = Material.matchMaterial(k);
                        if (mat == null || !mat.isBlock() || mat.isAir()) {
                            lang.fail(sender, "bad-block", "value", k);
                            return true;
                        }
                    }
                    if (c.isEmpty()) {
                        lang.fail(sender, "usage-setblocks");
                        return true;
                    }
                    file.yaml().set(path(m) + ".preset", null);
                    file.yaml().set(path(m) + ".blocks", c.asMap());
                }
                saveAndReload();
                Mine nm = mines.get(name);
                lang.ok(sender, "blocks-set", "name", name, "blocks", nm == null ? "-" : nm.composition.describe());
            }
            case "interval" -> {
                if (args.length < 3) {
                    lang.fail(sender, "usage-interval");
                    return true;
                }
                long sec = parseInterval(args[2]);
                if (sec <= 0 && !(args[2].equals("0") || args[2].equalsIgnoreCase("off"))) {
                    lang.fail(sender, "bad-time", "value", args[2]);
                    return true;
                }
                file.yaml().set(path(m) + ".interval", sec <= 0 ? "off" : args[2].toLowerCase(Locale.ROOT));
                m.nextReset = System.currentTimeMillis() + sec * 1000L;
                m.warned.clear();
                saveAndReload();
                lang.ok(sender, "interval-set", "name", name, "time", sec <= 0 ? "-" : Durations.format(sec));
            }
            case "percent" -> {
                if (args.length < 3) {
                    lang.fail(sender, "usage-percent");
                    return true;
                }
                int n;
                try {
                    n = Integer.parseInt(args[2].replace("%", ""));
                } catch (NumberFormatException ex) {
                    n = -1;
                }
                if (n < 0 || n > 100) {
                    lang.fail(sender, "bad-percent", "value", args[2]);
                    return true;
                }
                file.yaml().set(path(m) + ".percent", n);
                saveAndReload();
                lang.ok(sender, "percent-set", "name", name, "percent", n == 0 ? "-" : n + "%");
            }
            case "reset" -> {
                if (reset(m, true)) {
                    lang.ok(sender, "reset-started", "name", name, "volume", String.valueOf(m.box.volume()));
                } else {
                    lang.fail(sender, "reset-failed", "name", name);
                }
            }
            case "settp" -> {
                Location l;
                if (args.length >= 6) {
                    World w = Bukkit.getWorld(args[2]);
                    if (w == null) {
                        lang.fail(sender, "world-not-found", "world", args[2]);
                        return true;
                    }
                    try {
                        l = new Location(w, Double.parseDouble(args[3]), Double.parseDouble(args[4]), Double.parseDouble(args[5]),
                                args.length > 6 ? Float.parseFloat(args[6]) : 0f, args.length > 7 ? Float.parseFloat(args[7]) : 0f);
                    } catch (NumberFormatException ex) {
                        lang.fail(sender, "usage-settp");
                        return true;
                    }
                } else if (sender instanceof Player p) {
                    l = p.getLocation();
                } else {
                    lang.fail(sender, "usage-settp");
                    return true;
                }
                if (args.length == 3 && args[2].equalsIgnoreCase("reset")) {
                    file.yaml().set(path(m) + ".tp", null);
                } else {
                    String tp = path(m) + ".tp";
                    file.yaml().set(tp + ".world", l.getWorld().getName());
                    file.yaml().set(tp + ".x", round(l.getX()));
                    file.yaml().set(tp + ".y", round(l.getY()));
                    file.yaml().set(tp + ".z", round(l.getZ()));
                    file.yaml().set(tp + ".yaw", round(l.getYaw()));
                    file.yaml().set(tp + ".pitch", round(l.getPitch()));
                }
                saveAndReload();
                lang.ok(sender, "tp-set", "name", name);
            }
            case "tp" -> {
                if (!(sender instanceof Player p)) {
                    lang.onlyPlayers(sender);
                    return true;
                }
                Location l = m.tp();
                if (l == null) {
                    lang.fail(sender, "world-not-found", "world", m.box.world());
                    return true;
                }
                p.teleportAsync(l, PlayerTeleportEvent.TeleportCause.COMMAND);
                lang.ok(p, "teleported", "mine", m.display());
            }
            case "level" -> {
                int lvl;
                try {
                    lvl = args.length > 2 ? Integer.parseInt(args[2]) : -1;
                } catch (NumberFormatException ex) {
                    lvl = -1;
                }
                if (lvl < 0 || lvl > thresholds.length) {
                    lang.fail(sender, "usage-level", "max", String.valueOf(thresholds.length));
                    return true;
                }
                file.yaml().set(path(m) + ".level", lvl == 0 ? null : lvl);
                saveAndReload();
                lang.ok(sender, "level-set", "name", name, "level", String.valueOf(lvl));
            }
            case "display" -> {
                String text = args.length > 2 ? String.join(" ", Arrays.copyOfRange(args, 2, args.length)) : null;
                file.yaml().set(path(m) + ".display", text);
                saveAndReload();
                lang.ok(sender, "display-set", "name", name);
            }
            default -> lang.send(sender, "help");
        }
        return true;
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private String timeText(Mine m) {
        if (m.resetting) {
            return file.yaml().getString("placeholders.resetting", "");
        }
        long s = m.secondsToReset();
        return s < 0 ? "-" : Durations.format(s);
    }

    private Cuboid boxFrom(CommandSender sender, String[] args) {
        if (args.length >= 9) {
            RegionsModule rg = plugin.module(RegionsModule.class);
            if (rg == null) {
                return null;
            }
            return rg.parseBox(sender, args, 2);
        }
        if (!(sender instanceof Player p)) {
            lang.fail(sender, "usage-create");
            return null;
        }
        RegionsModule rg = plugin.module(RegionsModule.class);
        Cuboid c = rg == null ? null : rg.selection(p);
        if (c == null) {
            lang.fail(sender, "no-selection");
        }
        return c;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.mine")) {
            return List.of();
        }
        if (args.length == 1) {
            return Lang.filter(List.of("create", "redefine", "delete", "list", "info", "setblocks", "interval", "percent", "reset",
                    "settp", "tp", "display", "level", "mined", "presets"), args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            if (sub.equals("create") || sub.equals("list") || sub.equals("presets")) {
                return List.of();
            }
            if (sub.equals("mined")) {
                List<String> names = new ArrayList<>();
                Bukkit.getOnlinePlayers().forEach(pl -> names.add(pl.getName()));
                return Lang.filter(names, args[1]);
            }
            return Lang.filter(mines.keySet(), args[1]);
        }
        switch (sub) {
            case "setblocks", "blocks" -> {
                List<String> opts = new ArrayList<>();
                ConfigurationSection ps = file.yaml().getConfigurationSection("presets");
                if (ps != null && args.length == 3) {
                    opts.addAll(ps.getKeys(false));
                }
                String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
                if (!typed.contains(":")) {
                    for (Material mat : Material.values()) {
                        if (mat.isBlock() && !mat.isAir() && !mat.isLegacy()) {
                            String n = mat.name().toLowerCase(Locale.ROOT);
                            if (n.startsWith(typed)) {
                                opts.add(n + ":");
                            }
                        }
                        if (opts.size() > 60) {
                            break;
                        }
                    }
                } else {
                    String base = typed.substring(0, typed.indexOf(':') + 1);
                    for (String w : List.of("10", "20", "25", "50", "80")) {
                        opts.add(base + w);
                    }
                }
                return Lang.filter(opts, typed);
            }
            case "interval" -> {
                return args.length == 3 ? Lang.filter(List.of("1m", "5m", "10m", "15m", "30m", "off"), args[2]) : List.of();
            }
            case "percent" -> {
                return args.length == 3 ? Lang.filter(List.of("50", "70", "80", "90", "0"), args[2]) : List.of();
            }
            case "settp" -> {
                if (args.length == 3) {
                    List<String> o = new ArrayList<>(List.of("reset"));
                    for (World w : Bukkit.getWorlds()) {
                        o.add(w.getName());
                    }
                    return Lang.filter(o, args[2]);
                }
                return List.of();
            }
            case "create", "redefine" -> {
                if (args.length == 3) {
                    List<String> o = new ArrayList<>();
                    for (World w : Bukkit.getWorlds()) {
                        o.add(w.getName());
                    }
                    return Lang.filter(o, args[2]);
                }
                if (args.length <= 9 && sender instanceof Player p) {
                    Location l = p.getLocation();
                    int[] c = {l.getBlockX(), l.getBlockY(), l.getBlockZ()};
                    return List.of(String.valueOf(c[(args.length - 4) % 3]));
                }
                return List.of();
            }
            default -> {
                return List.of();
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFall(org.bukkit.event.entity.EntityChangeBlockEvent e) {
        if (!(e.getEntity() instanceof org.bukkit.entity.FallingBlock) || e.getTo() != Material.AIR) {
            return;
        }
        if (file.yaml().getBoolean("settings.no-gravity", true) && mineAt(e.getBlock().getLocation()) != null) {
            e.setCancelled(true);
        }
    }


    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSuffocate(org.bukkit.event.entity.EntityDamageEvent e) {
        if (e.getCause() != org.bukkit.event.entity.EntityDamageEvent.DamageCause.SUFFOCATION || !(e.getEntity() instanceof Player)) {
            return;
        }
        Player p = (Player) e.getEntity();
        if (file.yaml().getBoolean("settings.no-suffocation", true) && (mineAt(p.getLocation()) != null || mineAt(p.getEyeLocation()) != null)) {
            e.setCancelled(true);
        }
    }

}
