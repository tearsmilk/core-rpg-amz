package dev.tearsmilk.prisonyfy.top;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.EconomyModule;
import dev.tearsmilk.prisonyfy.economy.Lang;
import dev.tearsmilk.prisonyfy.hud.Fx;
import dev.tearsmilk.prisonyfy.mines.MinesModule;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class TopModule implements Module, TabExecutor, Listener {

    private static final class Holo {
        final String id;
        final String type;
        Location loc;
        final List<TextDisplay> entities = new ArrayList<>();

        Holo(String id, String type, Location loc) {
            this.id = id;
            this.type = type;
            this.loc = loc;
        }
    }

    private record Entry(UUID id, long value) {
    }

    private final PrisonyfyPlugin plugin;
    private final Map<String, Holo> holos = new LinkedHashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<UUID, Long> kills = new java.util.concurrent.ConcurrentHashMap<>();
    private ConfigFile file;
    private Lang lang;
    private NamespacedKey key;
    private BukkitTask task;

    public TopModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "top";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "tops.yml");
        lang = new Lang(plugin, file);
        key = new NamespacedKey("blockyfy", "top_holo");
        plugin.db().schema("CREATE TABLE IF NOT EXISTS top_holograms (id TEXT PRIMARY KEY, type TEXT NOT NULL, world TEXT NOT NULL, "
                + "x REAL NOT NULL, y REAL NOT NULL, z REAL NOT NULL)");
        try {
            plugin.db().schema("ALTER TABLE top_holograms ADD COLUMN yaw REAL NOT NULL DEFAULT 0");
        } catch (Exception ignored) {
        }
        plugin.db().schema("CREATE TABLE IF NOT EXISTS top_kills (uuid TEXT PRIMARY KEY, kills INTEGER NOT NULL)");
        kills.clear();
        plugin.db().query("SELECT uuid, kills FROM top_kills", rs -> {
            kills.put(UUID.fromString(rs.getString(1)), rs.getLong(2));
            return null;
        });
        holos.clear();
        plugin.db().query("SELECT id, type, world, x, y, z, yaw FROM top_holograms", rs -> {
            World w = Bukkit.getWorld(rs.getString(3));
            String id = rs.getString(1);
            holos.put(id, new Holo(id, rs.getString(2), w == null ? null
                    : new Location(w, rs.getDouble(4), rs.getDouble(5), rs.getDouble(6), rs.getFloat(7), 0f)));
            return null;
        });
        for (World w : Bukkit.getWorlds()) {
            for (TextDisplay td : w.getEntitiesByClass(TextDisplay.class)) {
                if (td.getPersistentDataContainer().has(key)) {
                    td.remove();
                }
            }
        }
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.bind("top", this);
        schedule();
    }

    @Override
    public void reload() {
        file.load();
        schedule();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        if (task != null) {
            task.cancel();
        }
        for (Holo h : holos.values()) {
            despawn(h);
        }
    }

    private YamlConfiguration y() {
        return file.yaml();
    }

    private void schedule() {
        if (task != null) {
            task.cancel();
        }
        long period = Math.max(5, y().getLong("settings.update", 30)) * 20L;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::refresh, 20L, period);
    }

    @Override
    public void moved(UUID from, UUID to) {
        Long v = kills.remove(from);
        if (v != null) {
            kills.merge(to, v, Long::sum);
        }
        String n = names.remove(from);
        if (n != null) {
            names.put(to, n);
        }
    }

    private Set<String> types() {
        ConfigurationSection s = y().getConfigurationSection("types");
        return s == null ? Set.of() : s.getKeys(false);
    }

    private Map<UUID, Long> source(String type) {
        String src = y().getString("types." + type + ".source", type);
        if (src.equalsIgnoreCase("kills")) {
            return kills;
        }
        if (src.equalsIgnoreCase("dollars") || src.equalsIgnoreCase("money")) {
            EconomyModule e = plugin.module(EconomyModule.class);
            return e == null ? Map.of() : e.allMoney();
        }
        if (src.equalsIgnoreCase("sapphires")) {
            EconomyModule e = plugin.module(EconomyModule.class);
            return e == null || e.sapphires() == null ? Map.of() : e.sapphires().all();
        }
        MinesModule m = plugin.module(MinesModule.class);
        return m == null ? Map.of() : m.allBlocks();
    }

    private List<Entry> top(String type, int size) {
        Set<String> excluded = new HashSet<>();
        for (String n : y().getStringList("settings.exclude")) {
            excluded.add(n.toLowerCase(Locale.ROOT));
        }
        Set<UUID> ops = new HashSet<>();
        if (y().getBoolean("settings.exclude-ops", true)) {
            for (org.bukkit.OfflinePlayer op : Bukkit.getOperators()) {
                ops.add(op.getUniqueId());
                if (op.getName() != null) {
                    excluded.add(op.getName().toLowerCase(Locale.ROOT));
                }
            }
        }
        List<Entry> all = new ArrayList<>();
        for (Map.Entry<UUID, Long> e : source(type).entrySet()) {
            if (e.getValue() <= 0 || ops.contains(e.getKey())) {
                continue;
            }
            String n = name(e.getKey());
            if (n != null && excluded.contains(n.toLowerCase(Locale.ROOT))) {
                continue;
            }
            all.add(new Entry(e.getKey(), e.getValue()));
        }
        all.sort((a, b) -> Long.compare(b.value, a.value));
        return all.size() > size ? all.subList(0, size) : all;
    }

    private String name(UUID id) {
        String n = names.get(id);
        if (n == null) {
            n = Bukkit.getOfflinePlayer(id).getName();
            names.put(id, n == null ? "?" : n);
        }
        return n;
    }

    private List<String> lines(String type) {
        String base = "types." + type;
        int size = Math.max(1, Math.min(30, y().getInt("settings.size", 10)));
        List<String> out = new ArrayList<>(y().getStringList(base + ".header"));
        List<Entry> list = top(type, size);
        MinesModule mines = plugin.module(MinesModule.class);
        List<String> colors = y().getStringList("settings.place-colors");
        for (int i = 0; i < size; i++) {
            String color = i < colors.size() ? colors.get(i) : y().getString("settings.place-color", "<gray>");
            if (i < list.size()) {
                Entry e = list.get(i);
                long level = mines == null ? 0 : mines.level(mines.blocks(e.id));
                out.add(Fx.fill(y().getString(base + ".line", "<color><pos>.<reset> <white><player></white> <gray>- <value>"),
                        "color", color, "pos", String.valueOf(i + 1), "player", name(e.id), "value", String.valueOf(e.value),
                        "level", String.valueOf(level)));
            } else {
                out.add(Fx.fill(y().getString("settings.empty-line", "<color><pos>.<reset> <dark_gray>---"), "color", color, "pos", String.valueOf(i + 1)));
            }
        }
        out.addAll(y().getStringList(base + ".footer"));
        return out;
    }

    private Component text(String type) {
        return Fx.parse(String.join("<newline>", lines(type)));
    }

    private void refresh() {
        Map<String, Component> cache = new HashMap<>();
        for (Holo h : holos.values()) {
            if (h.loc == null || h.loc.getWorld() == null || !h.loc.isChunkLoaded()) {
                h.entities.clear();
                continue;
            }
            Component c = cache.computeIfAbsent(h.type, this::text);
            boolean alive = !h.entities.isEmpty();
            for (TextDisplay td : h.entities) {
                alive &= td.isValid();
            }
            if (!alive) {
                spawn(h, c);
            } else {
                for (TextDisplay td : h.entities) {
                    td.text(c);
                }
            }
        }
    }

    private void spawn(Holo h, Component c) {
        despawn(h);
        String mode = y().getString("settings.billboard", "fixed").toUpperCase(java.util.Locale.ROOT);
        Display.Billboard bb;
        try {
            bb = Display.Billboard.valueOf(mode);
        } catch (IllegalArgumentException ex) {
            bb = Display.Billboard.FIXED;
        }
        boolean both = bb == Display.Billboard.FIXED && y().getBoolean("settings.double-sided", true);
        h.entities.add(spawnOne(h, c, h.loc.getYaw(), bb, both));
        if (both) {
            h.entities.add(spawnOne(h, c, h.loc.getYaw() + 180f, bb, true));
        }
    }

    private TextDisplay spawnOne(Holo h, Component c, float yaw, Display.Billboard bb, boolean offset) {
        int bg = (int) Long.parseLong(y().getString("settings.background", "60000000"), 16);
        float scale = (float) y().getDouble("settings.scale", 1.0);
        Location at = h.loc.clone();
        at.setYaw(yaw);
        at.setPitch(0f);
        if (offset) {
            double r = Math.toRadians(yaw);
            double eps = y().getDouble("settings.side-gap", 0.02);
            at.add(-Math.sin(r) * eps, 0, Math.cos(r) * eps);
        }
        return h.loc.getWorld().spawn(at, TextDisplay.class, td -> {
            td.setPersistent(false);
            td.text(c);
            td.setBillboard(bb);
            td.setAlignment(TextDisplay.TextAlignment.CENTER);
            td.setLineWidth(400);
            td.setShadowed(y().getBoolean("settings.shadow", true));
            td.setBackgroundColor(Color.fromARGB(bg));
            td.setViewRange(y().getInt("settings.view-range", 64) / 64f);
            td.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), new org.joml.AxisAngle4f(),
                    new org.joml.Vector3f(scale, scale, scale), new org.joml.AxisAngle4f()));
            td.getPersistentDataContainer().set(key, PersistentDataType.STRING, h.id);
        });
    }

    private void despawn(Holo h) {
        for (TextDisplay td : h.entities) {
            td.remove();
        }
        h.entities.clear();
    }

    private void save(Holo h) {
        plugin.db().updateAsync("INSERT OR REPLACE INTO top_holograms (id, type, world, x, y, z, yaw) VALUES (?, ?, ?, ?, ?, ?, ?)",
                h.id, h.type, h.loc.getWorld().getName(), h.loc.getX(), h.loc.getY(), h.loc.getZ(), (double) h.loc.getYaw());
    }

    private Location spot(Player p) {
        Location l = p.getLocation();
        double step = Math.max(1, y().getDouble("settings.yaw-snap", 45));
        float yaw = (float) (Math.round((l.getYaw() + 180.0) / step) * step % 360.0);
        return new Location(l.getWorld(), l.getBlockX() + 0.5, l.getY() + y().getDouble("settings.height", 2.5), l.getBlockZ() + 0.5, yaw, 0f);
    }

    @EventHandler
    void onJoin(PlayerJoinEvent e) {
        names.put(e.getPlayer().getUniqueId(), e.getPlayer().getName());
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("holo")) {
            holo(sender, args);
            return true;
        }
        String type = args.length >= 1 ? args[0].toLowerCase(Locale.ROOT) : y().getString("settings.default", "blocks");
        if (!types().contains(type)) {
            lang.fail(sender, "unknown-type", "list", String.join(", ", types()));
            return true;
        }
        for (String line : lines(type)) {
            sender.sendMessage(Fx.parse(line));
        }
        return true;
    }

    private void holo(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.top.admin")) {
            lang.noPermission(sender);
            return;
        }
        String sub = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
        switch (sub) {
            case "create" -> {
                if (!(sender instanceof Player p)) {
                    lang.onlyPlayers(sender);
                    return;
                }
                if (args.length < 4) {
                    lang.fail(sender, "usage");
                    return;
                }
                String id = args[2].toLowerCase(Locale.ROOT);
                String type = args[3].toLowerCase(Locale.ROOT);
                if (!types().contains(type)) {
                    lang.fail(sender, "unknown-type", "list", String.join(", ", types()));
                    return;
                }
                Holo old = holos.remove(id);
                if (old != null) {
                    despawn(old);
                }
                Holo h = new Holo(id, type, spot(p));
                holos.put(id, h);
                save(h);
                spawn(h, text(type));
                lang.ok(sender, "created", "id", id, "type", type);
            }
            case "move" -> {
                if (!(sender instanceof Player p)) {
                    lang.onlyPlayers(sender);
                    return;
                }
                Holo h = args.length >= 3 ? holos.get(args[2].toLowerCase(Locale.ROOT)) : null;
                if (h == null) {
                    lang.fail(sender, "not-found", "id", args.length >= 3 ? args[2] : "");
                    return;
                }
                h.loc = spot(p);
                save(h);
                spawn(h, text(h.type));
                lang.ok(sender, "moved", "id", h.id);
            }
            case "remove", "delete" -> {
                Holo h = args.length >= 3 ? holos.remove(args[2].toLowerCase(Locale.ROOT)) : null;
                if (h == null) {
                    lang.fail(sender, "not-found", "id", args.length >= 3 ? args[2] : "");
                    return;
                }
                despawn(h);
                plugin.db().updateAsync("DELETE FROM top_holograms WHERE id = ?", h.id);
                lang.ok(sender, "removed", "id", h.id);
            }
            case "list" -> {
                if (holos.isEmpty()) {
                    lang.send(sender, "list-empty");
                    return;
                }
                lang.send(sender, "list-header");
                for (Holo h : holos.values()) {
                    String where = h.loc == null ? "?" : h.loc.getWorld().getName() + " " + h.loc.getBlockX() + " " + h.loc.getBlockY() + " " + h.loc.getBlockZ();
                    lang.send(sender, "list-line", "id", h.id, "type", h.type, "where", where);
                }
            }
            default -> lang.send(sender, "usage");
        }
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        boolean admin = sender.hasPermission("prisonyfy.top.admin");
        if (args.length == 1) {
            List<String> o = new ArrayList<>(types());
            if (admin) {
                o.add("holo");
            }
            return Lang.filter(o, args[0]);
        }
        if (!admin || !args[0].equalsIgnoreCase("holo")) {
            return List.of();
        }
        if (args.length == 2) {
            return Lang.filter(List.of("create", "move", "remove", "list"), args[1]);
        }
        if (args.length == 3 && !args[1].equalsIgnoreCase("create")) {
            return Lang.filter(holos.keySet(), args[2]);
        }
        if (args.length == 4 && args[1].equalsIgnoreCase("create")) {
            return Lang.filter(types(), args[3]);
        }
        return List.of();
    }

    @org.bukkit.event.EventHandler(ignoreCancelled = true)
    public void onKill(org.bukkit.event.entity.PlayerDeathEvent e) {
        org.bukkit.entity.Player killer = e.getEntity().getKiller();
        if (killer == null || killer.getUniqueId().equals(e.getEntity().getUniqueId())) {
            return;
        }
        long n = kills.merge(killer.getUniqueId(), 1L, Long::sum);
        plugin.db().updateAsync("INSERT OR REPLACE INTO top_kills (uuid, kills) VALUES (?, ?)", killer.getUniqueId().toString(), n);
    }

    public long kills(UUID id) {
        return kills.getOrDefault(id, 0L);
    }

}
