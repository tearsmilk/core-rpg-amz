package dev.tearsmilk.prisonyfy.holo;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.Lang;
import dev.tearsmilk.prisonyfy.hud.Fx;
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
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.jetbrains.annotations.NotNull;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class HologramsModule implements Module, TabExecutor, Listener {

    private static final class Holo {
        final String id;
        Location loc;
        List<String> lines;
        String billboard;
        float scale;
        final List<TextDisplay> entities = new ArrayList<>();

        Holo(String id, Location loc, List<String> lines, String billboard, float scale) {
            this.id = id;
            this.loc = loc;
            this.lines = lines;
            this.billboard = billboard;
            this.scale = scale;
        }
    }

    private static final List<String> SUBS = List.of("create", "addline", "setline", "removeline", "text", "move", "nudge",
            "rotate", "turn", "face", "billboard", "scale", "remove", "list", "tp");

    private final PrisonyfyPlugin plugin;
    private final Map<String, Holo> holos = new LinkedHashMap<>();
    private ConfigFile file;
    private Lang lang;
    private NamespacedKey key;
    private BukkitTask task;

    public HologramsModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "holograms";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "holograms.yml");
        lang = new Lang(plugin, file);
        key = new NamespacedKey("blockyfy", "holo");
        plugin.db().schema("CREATE TABLE IF NOT EXISTS holograms (id TEXT PRIMARY KEY, world TEXT NOT NULL, x REAL NOT NULL, y REAL NOT NULL, "
                + "z REAL NOT NULL, yaw REAL NOT NULL, pitch REAL NOT NULL, lines TEXT NOT NULL, billboard TEXT NOT NULL, scale REAL NOT NULL)");
        for (World w : Bukkit.getWorlds()) {
            for (TextDisplay td : w.getEntitiesByClass(TextDisplay.class)) {
                if (td.getPersistentDataContainer().has(key)) {
                    td.remove();
                }
            }
        }
        holos.clear();
        plugin.db().query("SELECT id, world, x, y, z, yaw, pitch, lines, billboard, scale FROM holograms", rs -> {
            World w = Bukkit.getWorld(rs.getString(2));
            if (w != null) {
                String id = rs.getString(1);
                holos.put(id, new Holo(id, new Location(w, rs.getDouble(3), rs.getDouble(4), rs.getDouble(5), rs.getFloat(6), rs.getFloat(7)),
                        new ArrayList<>(Arrays.asList(rs.getString(8).split("\n", -1))), rs.getString(9), rs.getFloat(10)));
            }
            return null;
        });
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.bind("holo", this);
        schedule();
        plugin.getLogger().info("Голограмм загружено: " + holos.size());
    }

    @Override
    public void reload() {
        file.load();
        for (Holo h : holos.values()) {
            despawn(h);
        }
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

    private void schedule() {
        if (task != null) {
            task.cancel();
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::check, 10L, 100L);
    }

    private void check() {
        for (Holo h : holos.values()) {
            if (!h.loc.isChunkLoaded()) {
                continue;
            }
            boolean ok = !h.entities.isEmpty();
            for (TextDisplay td : h.entities) {
                if (!td.isValid()) {
                    ok = false;
                    break;
                }
            }
            if (!ok) {
                spawn(h);
            }
        }
    }

    private Component text(Holo h) {
        return Fx.parse(String.join("\n", h.lines));
    }

    private void spawn(Holo h) {
        despawn(h);
        if (!h.loc.isChunkLoaded()) {
            return;
        }
        Display.Billboard bb;
        try {
            bb = Display.Billboard.valueOf(h.billboard.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            bb = Display.Billboard.FIXED;
        }
        Component c = text(h);
        boolean both = bb == Display.Billboard.FIXED && file.yaml().getBoolean("settings.double-sided", true);
        h.entities.add(spawnOne(h, c, h.loc.getYaw(), h.loc.getPitch(), bb, both));
        if (both) {
            h.entities.add(spawnOne(h, c, h.loc.getYaw() + 180f, -h.loc.getPitch(), bb, true));
        }
    }

    private TextDisplay spawnOne(Holo h, Component c, float yaw, float pitch, Display.Billboard bb, boolean offset) {
        int bg = (int) Long.parseLong(file.yaml().getString("settings.background", "60000000"), 16);
        Location at = h.loc.clone();
        at.setYaw(yaw);
        at.setPitch(pitch);
        if (offset) {
            at.add(at.getDirection().multiply(-file.yaml().getDouble("settings.side-gap", 0.02)));
        }
        return h.loc.getWorld().spawn(at, TextDisplay.class, td -> {
            td.setPersistent(false);
            td.text(c);
            td.setBillboard(bb);
            td.setAlignment(TextDisplay.TextAlignment.CENTER);
            td.setLineWidth(file.yaml().getInt("settings.line-width", 400));
            td.setShadowed(file.yaml().getBoolean("settings.shadow", true));
            td.setBackgroundColor(Color.fromARGB(bg));
            td.setViewRange(file.yaml().getInt("settings.view-range", 48) / 64f);
            td.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(h.scale, h.scale, h.scale), new AxisAngle4f()));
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
        plugin.db().updateAsync("INSERT OR REPLACE INTO holograms (id, world, x, y, z, yaw, pitch, lines, billboard, scale) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                h.id, h.loc.getWorld().getName(), h.loc.getX(), h.loc.getY(), h.loc.getZ(), (double) h.loc.getYaw(),
                (double) h.loc.getPitch(), String.join("\n", h.lines), h.billboard, (double) h.scale);
    }

    private void update(Holo h) {
        save(h);
        spawn(h);
    }

    private Location spot(Player p) {
        Location l = p.getLocation();
        double step = Math.max(1, file.yaml().getDouble("settings.yaw-snap", 45));
        float yaw = (float) (((Math.round((l.getYaw() + 180.0) / step) * step) % 360.0 + 360.0) % 360.0);
        return new Location(l.getWorld(), l.getBlockX() + 0.5, l.getY() + file.yaml().getDouble("settings.height", 2.0),
                l.getBlockZ() + 0.5, yaw, 0f);
    }

    private List<String> parseLines(String[] args, int from) {
        String raw = String.join(" ", Arrays.copyOfRange(args, from, args.length));
        if (raw.toLowerCase(Locale.ROOT).startsWith("template:")) {
            List<String> t = file.yaml().getStringList("templates." + raw.substring(9).trim());
            if (!t.isEmpty()) {
                return new ArrayList<>(t);
            }
        }
        return new ArrayList<>(Arrays.asList(raw.split("\\|", -1)));
    }

    private static float norm(float yaw) {
        return ((yaw % 360f) + 360f) % 360f;
    }

    private Holo need(CommandSender s, String[] args, int min, String usage) {
        if (args.length < min) {
            lang.fail(s, "usage-" + usage);
            return null;
        }
        Holo h = holos.get(args[1].toLowerCase(Locale.ROOT));
        if (h == null) {
            lang.fail(s, "not-found", "id", args[1]);
        }
        return h;
    }

    private Integer index(CommandSender s, Holo h, String raw, boolean allowEnd) {
        try {
            int i = Integer.parseInt(raw);
            if (i >= 1 && i <= h.lines.size() + (allowEnd ? 1 : 0)) {
                return i - 1;
            }
        } catch (NumberFormatException ignored) {
        }
        lang.fail(s, "bad-line", "max", String.valueOf(h.lines.size()));
        return null;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.holo.admin")) {
            lang.noPermission(sender);
            return true;
        }
        if (args.length == 0) {
            lang.send(sender, "help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        Player pl = sender instanceof Player p ? p : null;
        switch (sub) {
            case "create" -> {
                if (pl == null) {
                    lang.onlyPlayers(sender);
                    return true;
                }
                if (args.length < 3) {
                    lang.fail(sender, "usage-create");
                    return true;
                }
                String id = args[1].toLowerCase(Locale.ROOT);
                if (!id.matches("[a-z0-9_-]{1,32}")) {
                    lang.fail(sender, "invalid-id", "id", args[1]);
                    return true;
                }
                if (holos.containsKey(id)) {
                    lang.fail(sender, "exists", "id", id);
                    return true;
                }
                Holo h = new Holo(id, spot(pl), parseLines(args, 2), file.yaml().getString("settings.billboard", "fixed"),
                        (float) file.yaml().getDouble("settings.scale", 1.0));
                holos.put(id, h);
                update(h);
                lang.ok(sender, "created", "id", id, "yaw", String.valueOf(Math.round(h.loc.getYaw())));
            }
            case "text" -> {
                Holo h = need(sender, args, 3, "text");
                if (h != null) {
                    h.lines = parseLines(args, 2);
                    update(h);
                    lang.ok(sender, "changed", "id", h.id);
                }
            }
            case "addline" -> {
                Holo h = need(sender, args, 3, "addline");
                if (h != null) {
                    h.lines.add(String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                    update(h);
                    lang.ok(sender, "changed", "id", h.id);
                }
            }
            case "setline" -> {
                Holo h = need(sender, args, 4, "setline");
                Integer i = h == null ? null : index(sender, h, args[2], true);
                if (i != null) {
                    String t = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
                    if (i == h.lines.size()) {
                        h.lines.add(t);
                    } else {
                        h.lines.set(i, t);
                    }
                    update(h);
                    lang.ok(sender, "changed", "id", h.id);
                }
            }
            case "removeline" -> {
                Holo h = need(sender, args, 3, "removeline");
                Integer i = h == null ? null : index(sender, h, args[2], false);
                if (i != null) {
                    if (h.lines.size() <= 1) {
                        lang.fail(sender, "last-line");
                        return true;
                    }
                    h.lines.remove((int) i);
                    update(h);
                    lang.ok(sender, "changed", "id", h.id);
                }
            }
            case "move" -> {
                if (pl == null) {
                    lang.onlyPlayers(sender);
                    return true;
                }
                Holo h = need(sender, args, 2, "move");
                if (h != null) {
                    h.loc = spot(pl);
                    update(h);
                    lang.ok(sender, "moved", "id", h.id, "yaw", String.valueOf(Math.round(h.loc.getYaw())));
                }
            }
            case "nudge" -> {
                Holo h = need(sender, args, 5, "nudge");
                if (h != null) {
                    try {
                        h.loc.add(Double.parseDouble(args[2]), Double.parseDouble(args[3]), Double.parseDouble(args[4]));
                    } catch (NumberFormatException e) {
                        lang.fail(sender, "usage-nudge");
                        return true;
                    }
                    update(h);
                    lang.ok(sender, "changed", "id", h.id);
                }
            }
            case "rotate", "turn" -> {
                Holo h = need(sender, args, 3, sub);
                if (h != null) {
                    try {
                        float yaw = Float.parseFloat(args[2]);
                        h.loc.setYaw(norm(sub.equals("turn") ? h.loc.getYaw() + yaw : yaw));
                        if (args.length >= 4) {
                            h.loc.setPitch(Math.max(-90f, Math.min(90f, Float.parseFloat(args[3]))));
                        }
                    } catch (NumberFormatException e) {
                        lang.fail(sender, "usage-" + sub);
                        return true;
                    }
                    update(h);
                    lang.ok(sender, "rotated", "id", h.id, "yaw", String.valueOf(Math.round(h.loc.getYaw())),
                            "pitch", String.valueOf(Math.round(h.loc.getPitch())));
                }
            }
            case "face" -> {
                if (pl == null) {
                    lang.onlyPlayers(sender);
                    return true;
                }
                Holo h = need(sender, args, 2, "face");
                if (h != null && h.loc.getWorld() == pl.getWorld()) {
                    Location eye = pl.getEyeLocation();
                    double dx = eye.getX() - h.loc.getX();
                    double dz = eye.getZ() - h.loc.getZ();
                    h.loc.setYaw(norm((float) Math.toDegrees(Math.atan2(-dx, dz))));
                    update(h);
                    lang.ok(sender, "rotated", "id", h.id, "yaw", String.valueOf(Math.round(h.loc.getYaw())),
                            "pitch", String.valueOf(Math.round(h.loc.getPitch())));
                }
            }
            case "billboard" -> {
                Holo h = need(sender, args, 3, "billboard");
                if (h != null) {
                    try {
                        Display.Billboard.valueOf(args[2].toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException e) {
                        lang.fail(sender, "usage-billboard");
                        return true;
                    }
                    h.billboard = args[2].toLowerCase(Locale.ROOT);
                    update(h);
                    lang.ok(sender, "changed", "id", h.id);
                }
            }
            case "scale" -> {
                Holo h = need(sender, args, 3, "scale");
                if (h != null) {
                    try {
                        h.scale = Math.max(0.1f, Math.min(10f, Float.parseFloat(args[2])));
                    } catch (NumberFormatException e) {
                        lang.fail(sender, "usage-scale");
                        return true;
                    }
                    update(h);
                    lang.ok(sender, "changed", "id", h.id);
                }
            }
            case "remove", "delete" -> {
                Holo h = need(sender, args, 2, "remove");
                if (h != null) {
                    despawn(h);
                    holos.remove(h.id);
                    plugin.db().updateAsync("DELETE FROM holograms WHERE id = ?", h.id);
                    lang.ok(sender, "removed", "id", h.id);
                }
            }
            case "list" -> {
                if (holos.isEmpty()) {
                    lang.send(sender, "list-empty");
                    return true;
                }
                lang.send(sender, "list-header");
                for (Holo h : holos.values()) {
                    lang.send(sender, "list-line", "id", h.id, "where", h.loc.getWorld().getName() + " "
                            + Math.round(h.loc.getX()) + " " + Math.round(h.loc.getY()) + " " + Math.round(h.loc.getZ()),
                            "yaw", String.valueOf(Math.round(h.loc.getYaw())));
                }
            }
            case "tp" -> {
                if (pl == null) {
                    lang.onlyPlayers(sender);
                    return true;
                }
                Holo h = need(sender, args, 2, "tp");
                if (h != null) {
                    Location l = h.loc.clone().add(h.loc.getDirection().setY(0).normalize().multiply(-3));
                    l.setY(h.loc.getY() - 1.5);
                    l.setYaw(h.loc.getYaw());
                    l.setPitch(0f);
                    pl.teleport(l);
                }
            }
            default -> lang.send(sender, "help");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.holo.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            return Lang.filter(SUBS, args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && !sub.equals("create") && !sub.equals("list")) {
            return Lang.filter(holos.keySet(), args[1]);
        }
        if (args.length == 3 && (sub.equals("create") || sub.equals("text"))) {
            List<String> opts = new ArrayList<>();
            ConfigurationSection t = file.yaml().getConfigurationSection("templates");
            if (t != null) {
                for (String k : t.getKeys(false)) {
                    opts.add("template:" + k);
                }
            }
            return Lang.filter(opts, args[2]);
        }
        if (args.length == 3 && sub.equals("billboard")) {
            return Lang.filter(List.of("fixed", "vertical", "horizontal", "center"), args[2]);
        }
        if (args.length == 3 && (sub.equals("rotate") || sub.equals("turn"))) {
            return Lang.filter(sub.equals("turn") ? List.of("15", "45", "90", "-15", "-45", "-90") : List.of("0", "45", "90", "135", "180", "225", "270", "315"), args[2]);
        }
        return List.of();
    }
}
