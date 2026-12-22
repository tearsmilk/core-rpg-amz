package dev.tearsmilk.prisonyfy.regions;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.economy.Lang;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public final class RegionsModule implements Module, TabExecutor {

    public static final String GLOBAL = "__global__";
    private static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1,32}");

    private final PrisonyfyPlugin plugin;
    private final NamespacedKey wandKey;
    private final Map<String, Region> regions = new LinkedHashMap<>();
    private final Map<String, List<Region>> byWorld = new HashMap<>();
    private final Map<UUID, Selection> selections = new HashMap<>();
    private final Set<UUID> bypassOff = new HashSet<>();
    private final EnumMap<Flag, Boolean> globalFlags = new EnumMap<>(Flag.class);
    private final Map<String, EnumMap<Flag, Boolean>> worldFlags = new HashMap<>();
    private ConfigFile file;
    private Lang lang;
    private RegionListener listener;
    private WandListener wandListener;
    private BukkitTask particleTask;

    public static final class Selection {
        String world;
        int[] p1;
        int[] p2;

        public Cuboid cuboid() {
            if (world == null || p1 == null || p2 == null) {
                return null;
            }
            return Cuboid.of(world, p1[0], p1[1], p1[2], p2[0], p2[1], p2[2]);
        }
    }

    public RegionsModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
        this.wandKey = new NamespacedKey("blockyfy", "wand");
    }

    @Override
    public String name() {
        return "regions";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "regions.yml");
        lang = new Lang(plugin, file);
        readConfig();
        plugin.db().schema("CREATE TABLE IF NOT EXISTS rg_regions (name TEXT PRIMARY KEY, world TEXT NOT NULL, "
                + "x1 INTEGER NOT NULL, y1 INTEGER NOT NULL, z1 INTEGER NOT NULL, x2 INTEGER NOT NULL, y2 INTEGER NOT NULL, z2 INTEGER NOT NULL, "
                + "priority INTEGER NOT NULL DEFAULT 0, flags TEXT NOT NULL DEFAULT '', greeting TEXT, farewell TEXT, display TEXT)");
        List<Region> loaded = plugin.db().query("SELECT * FROM rg_regions", rs -> {
            Region r = new Region(rs.getString("name"), Cuboid.of(rs.getString("world"), rs.getInt("x1"), rs.getInt("y1"), rs.getInt("z1"),
                    rs.getInt("x2"), rs.getInt("y2"), rs.getInt("z2")));
            r.priority(rs.getInt("priority"));
            r.parseFlags(rs.getString("flags"));
            r.greeting(rs.getString("greeting"));
            r.farewell(rs.getString("farewell"));
            r.display(rs.getString("display"));
            return r;
        });
        for (Region r : loaded) {
            regions.put(r.name(), r);
        }
        rebuild();
        listener = new RegionListener(this);
        wandListener = new WandListener(this);
        Bukkit.getPluginManager().registerEvents(listener, plugin);
        Bukkit.getPluginManager().registerEvents(wandListener, plugin);
        plugin.bind("rg", this);
        plugin.placeholders().register("region", p -> {
            Region r = regionAt(p.getLocation());
            return r == null ? file.yaml().getString("wilderness", "") : r.display();
        });
        startParticles();
        plugin.getLogger().info("Регионов загружено: " + regions.size());
    }

    @Override
    public void reload() {
        file.load();
        readConfig();
        startParticles();
    }

    @Override
    public void disable() {
        if (listener != null) {
            HandlerList.unregisterAll(listener);
        }
        if (wandListener != null) {
            HandlerList.unregisterAll(wandListener);
        }
        if (particleTask != null) {
            particleTask.cancel();
        }
    }

    private void readConfig() {
        globalFlags.clear();
        globalFlags.putAll(readFlags(file.yaml().getConfigurationSection("global")));
        worldFlags.clear();
        ConfigurationSection w = file.yaml().getConfigurationSection("worlds");
        if (w != null) {
            for (String k : w.getKeys(false)) {
                worldFlags.put(k, readFlags(w.getConfigurationSection(k)));
            }
        }
    }

    private EnumMap<Flag, Boolean> readFlags(ConfigurationSection s) {
        EnumMap<Flag, Boolean> m = new EnumMap<>(Flag.class);
        if (s == null) {
            return m;
        }
        for (String k : s.getKeys(false)) {
            Flag f = Flag.byId(k);
            Boolean v = Flag.parseState(s.getString(k));
            if (f == null || v == null) {
                plugin.getLogger().warning("regions.yml: неизвестный флаг или значение " + s.getCurrentPath() + "." + k);
                continue;
            }
            m.put(f, v);
        }
        return m;
    }

    private void startParticles() {
        if (particleTask != null) {
            particleTask.cancel();
            particleTask = null;
        }
        if (!file.yaml().getBoolean("wand.particles", true)) {
            return;
        }
        particleTask = Bukkit.getScheduler().runTaskTimer(plugin, this::drawSelections, 20L, 10L);
    }

    private void drawSelections() {
        Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(0x7CFC00), 0.9f);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!isWand(p.getInventory().getItemInMainHand())) {
                continue;
            }
            Selection s = selections.get(p.getUniqueId());
            Cuboid c = s == null ? null : s.cuboid();
            if (c == null || !c.world().equals(p.getWorld().getName())) {
                continue;
            }
            if (p.getLocation().distanceSquared(new Location(p.getWorld(), c.centerX(), c.minY(), c.centerZ())) > 160 * 160) {
                continue;
            }
            double x1 = c.minX(), y1 = c.minY(), z1 = c.minZ(), x2 = c.maxX() + 1, y2 = c.maxY() + 1, z2 = c.maxZ() + 1;
            double[][] corners = {{x1, y1, z1}, {x2, y1, z1}, {x2, y1, z2}, {x1, y1, z2}, {x1, y2, z1}, {x2, y2, z1}, {x2, y2, z2}, {x1, y2, z2}};
            int[][] edges = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
            for (int[] e : edges) {
                double[] a = corners[e[0]];
                double[] b = corners[e[1]];
                double len = Math.max(Math.abs(b[0] - a[0]), Math.max(Math.abs(b[1] - a[1]), Math.abs(b[2] - a[2])));
                int steps = (int) Math.max(1, Math.min(40, len));
                for (int i = 0; i <= steps; i++) {
                    double t = (double) i / steps;
                    p.spawnParticle(Particle.DUST, a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t, 1, 0, 0, 0, 0, dust);
                }
            }
        }
    }

    private void rebuild() {
        byWorld.clear();
        for (Region r : regions.values()) {
            byWorld.computeIfAbsent(r.box().world(), k -> new ArrayList<>()).add(r);
        }
        for (List<Region> l : byWorld.values()) {
            l.sort(FlagResolver.ORDER);
        }
    }

    private void save(Region r) {
        Cuboid c = r.box();
        plugin.db().updateAsync("INSERT OR REPLACE INTO rg_regions (name, world, x1, y1, z1, x2, y2, z2, priority, flags, greeting, farewell, display) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                r.name(), c.world(), c.minX(), c.minY(), c.minZ(), c.maxX(), c.maxY(), c.maxZ(), r.priority(), r.serializeFlags(),
                r.greeting(), r.farewell(), r.rawDisplay());
    }

    Lang lang() {
        return lang;
    }

    PrisonyfyPlugin plugin() {
        return plugin;
    }

    ConfigFile file() {
        return file;
    }

    public List<Region> regionsAt(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return List.of();
        }
        List<Region> l = byWorld.get(loc.getWorld().getName());
        if (l == null || l.isEmpty()) {
            return List.of();
        }
        return FlagResolver.at(l, loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    public Region regionAt(Location loc) {
        List<Region> l = regionsAt(loc);
        return l.isEmpty() ? null : l.get(0);
    }

    public Region region(String name) {
        return name == null ? null : regions.get(name.toLowerCase(Locale.ROOT));
    }

    public Collection<Region> regions() {
        return Collections.unmodifiableCollection(regions.values());
    }

    public boolean test(Location loc, Flag flag) {
        if (loc == null || loc.getWorld() == null) {
            return true;
        }
        Map<Flag, Boolean> wf = worldFlags.getOrDefault(loc.getWorld().getName(), new EnumMap<>(Flag.class));
        return FlagResolver.resolve(regionsAt(loc), wf, globalFlags, flag);
    }

    public boolean bypass(Player p) {
        return p.hasPermission("prisonyfy.rg.bypass") && !bypassOff.contains(p.getUniqueId());
    }

    public boolean can(Player p, Location loc, Flag flag) {
        if (flag.bypassable() && bypass(p)) {
            return true;
        }
        return test(loc, flag);
    }

    public Cuboid selection(Player p) {
        Selection s = selections.get(p.getUniqueId());
        return s == null ? null : s.cuboid();
    }

    void forget(UUID id) {
        selections.remove(id);
    }

    public ItemStack wand() {
        Material m = Material.matchMaterial(file.yaml().getString("wand.material", "WOODEN_AXE"));
        ItemStack i = new ItemStack(m == null || !m.isItem() ? Material.WOODEN_AXE : m);
        ItemMeta meta = i.getItemMeta();
        meta.displayName(Texts.parse(file.yaml().getString("wand.name", "Wand")).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        List<Component> lore = new ArrayList<>();
        for (String l : file.yaml().getStringList("wand.lore")) {
            lore.add(Texts.parse(l).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        }
        meta.lore(lore);
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
        i.setItemMeta(meta);
        return i;
    }

    public boolean isWand(ItemStack i) {
        return i != null && i.hasItemMeta() && i.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }

    void setPos(Player p, int which, Location loc) {
        Selection s = selections.computeIfAbsent(p.getUniqueId(), k -> new Selection());
        String w = loc.getWorld().getName();
        if (s.world != null && !s.world.equals(w)) {
            s.p1 = null;
            s.p2 = null;
        }
        s.world = w;
        int[] pos = {loc.getBlockX(), loc.getBlockY(), loc.getBlockZ()};
        if (which == 1) {
            s.p1 = pos;
        } else {
            s.p2 = pos;
        }
        Cuboid c = s.cuboid();
        lang.send(p, which == 1 ? "pos1" : "pos2", "x", String.valueOf(pos[0]), "y", String.valueOf(pos[1]), "z", String.valueOf(pos[2]),
                "volume", c == null ? "-" : String.valueOf(c.volume()));
        lang.sound(p, "select");
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.rg")) {
            lang.noPermission(sender);
            return true;
        }
        if (args.length == 0) {
            lang.send(sender, "help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "wand" -> {
                if (!(sender instanceof Player p)) {
                    lang.onlyPlayers(sender);
                    return true;
                }
                p.getInventory().addItem(wand()).values().forEach(r -> p.getWorld().dropItem(p.getLocation(), r));
                lang.ok(p, "wand-given");
            }
            case "pos1", "pos2" -> {
                if (!(sender instanceof Player p)) {
                    lang.onlyPlayers(sender);
                    return true;
                }
                setPos(p, sub.equals("pos1") ? 1 : 2, p.getLocation());
            }
            case "create", "redefine" -> createOrRedefine(sender, sub.equals("create"), args);
            case "delete", "remove" -> {
                Region r = needRegion(sender, args, 1);
                if (r == null) {
                    return true;
                }
                regions.remove(r.name());
                rebuild();
                plugin.db().updateAsync("DELETE FROM rg_regions WHERE name = ?", r.name());
                lang.ok(sender, "deleted", "name", r.name());
            }
            case "list" -> {
                String world = args.length > 1 ? args[1] : null;
                List<Region> list = new ArrayList<>();
                for (Region r : regions.values()) {
                    if (world == null || r.box().world().equalsIgnoreCase(world)) {
                        list.add(r);
                    }
                }
                if (list.isEmpty()) {
                    lang.send(sender, "list-empty");
                    return true;
                }
                list.sort(FlagResolver.ORDER);
                lang.send(sender, "list-header", "count", String.valueOf(list.size()));
                for (Region r : list) {
                    lang.send(sender, "list-entry", "name", r.name(), "world", r.box().world(), "priority", String.valueOf(r.priority()),
                            "volume", String.valueOf(r.box().volume()));
                }
            }
            case "info" -> info(sender, args);
            case "flag" -> flag(sender, args);
            case "flags" -> {
                List<String> ids = new ArrayList<>();
                for (Flag f : Flag.values()) {
                    ids.add(f.id());
                }
                lang.send(sender, "flags-list", "flags", String.join(", ", ids) + ", greeting, farewell");
            }
            case "priority" -> {
                Region r = needRegion(sender, args, 1);
                if (r == null) {
                    return true;
                }
                if (args.length < 3) {
                    lang.fail(sender, "usage-priority");
                    return true;
                }
                Integer n = parseInt(args[2]);
                if (n == null) {
                    lang.fail(sender, "bad-number", "value", args[2]);
                    return true;
                }
                r.priority(n);
                rebuild();
                save(r);
                lang.ok(sender, "priority-set", "name", r.name(), "priority", String.valueOf(n));
            }
            case "display" -> {
                Region r = needRegion(sender, args, 1);
                if (r == null) {
                    return true;
                }
                String text = args.length > 2 ? String.join(" ", Arrays.copyOfRange(args, 2, args.length)) : "";
                r.display(text.equalsIgnoreCase("reset") ? null : text);
                save(r);
                lang.ok(sender, "display-set", "name", r.name());
            }
            case "tp" -> {
                if (!(sender instanceof Player p)) {
                    lang.onlyPlayers(sender);
                    return true;
                }
                Region r = needRegion(sender, args, 1);
                if (r == null) {
                    return true;
                }
                World w = Bukkit.getWorld(r.box().world());
                if (w == null) {
                    lang.fail(sender, "world-not-found", "world", r.box().world());
                    return true;
                }
                int cx = (int) Math.floor(r.box().centerX());
                int cz = (int) Math.floor(r.box().centerZ());
                int y = Math.min(w.getHighestBlockYAt(cx, cz) + 1, r.box().maxY() + 1);
                y = Math.max(y, r.box().minY());
                p.teleportAsync(new Location(w, cx + 0.5, y, cz + 0.5, p.getLocation().getYaw(), p.getLocation().getPitch()),
                        PlayerTeleportEvent.TeleportCause.COMMAND);
                lang.ok(p, "teleported", "name", r.name());
            }
            case "expand" -> expand(sender, args);
            case "bypass" -> {
                if (!(sender instanceof Player p)) {
                    lang.onlyPlayers(sender);
                    return true;
                }
                if (!p.hasPermission("prisonyfy.rg.bypass")) {
                    lang.noPermission(p);
                    return true;
                }
                if (bypassOff.remove(p.getUniqueId())) {
                    lang.ok(p, "bypass-on");
                } else {
                    bypassOff.add(p.getUniqueId());
                    lang.ok(p, "bypass-off");
                }
            }
            default -> lang.send(sender, "help");
        }
        return true;
    }

    private void createOrRedefine(CommandSender sender, boolean create, String[] args) {
        if (args.length < 2) {
            lang.fail(sender, create ? "usage-create" : "usage-redefine");
            return;
        }
        String name = args[1].toLowerCase(Locale.ROOT);
        Cuboid box;
        if (args.length >= 9) {
            box = parseBox(sender, args, 2);
            if (box == null) {
                return;
            }
        } else {
            if (!(sender instanceof Player p)) {
                lang.fail(sender, create ? "usage-create" : "usage-redefine");
                return;
            }
            box = selection(p);
            if (box == null) {
                lang.fail(sender, "no-selection");
                return;
            }
        }
        if (create) {
            if (!NAME.matcher(name).matches() || name.equals(GLOBAL)) {
                lang.fail(sender, "invalid-name", "name", name);
                return;
            }
            if (regions.containsKey(name)) {
                lang.fail(sender, "exists", "name", name);
                return;
            }
            Region r = new Region(name, box);
            regions.put(name, r);
            rebuild();
            save(r);
            lang.ok(sender, "created", "name", name, "world", box.world(), "box", box.describe(), "volume", String.valueOf(box.volume()));
        } else {
            Region r = regions.get(name);
            if (r == null) {
                lang.fail(sender, "not-found", "name", name);
                return;
            }
            r.box(box);
            rebuild();
            save(r);
            lang.ok(sender, "redefined", "name", name, "box", box.describe(), "volume", String.valueOf(box.volume()));
        }
    }

    public Cuboid parseBox(CommandSender sender, String[] args, int from) {
        World w = Bukkit.getWorld(args[from]);
        if (w == null) {
            lang.fail(sender, "world-not-found", "world", args[from]);
            return null;
        }
        int[] v = new int[6];
        for (int i = 0; i < 6; i++) {
            Integer n = parseInt(args[from + 1 + i]);
            if (n == null) {
                lang.fail(sender, "bad-number", "value", args[from + 1 + i]);
                return null;
            }
            v[i] = n;
        }
        return Cuboid.of(w.getName(), v[0], v[1], v[2], v[3], v[4], v[5]);
    }

    private void info(CommandSender sender, String[] args) {
        Region r;
        if (args.length > 1) {
            if (args[1].equalsIgnoreCase(GLOBAL)) {
                lang.send(sender, "info-global", "flags", flagText(globalFlags));
                return;
            }
            r = needRegion(sender, args, 1);
            if (r == null) {
                return;
            }
        } else if (sender instanceof Player p) {
            r = regionAt(p.getLocation());
            if (r == null) {
                lang.send(sender, "info-none");
                return;
            }
        } else {
            lang.fail(sender, "usage-info");
            return;
        }
        Cuboid c = r.box();
        lang.send(sender, "info-header", "name", r.name());
        lang.send(sender, "info-box", "world", c.world(), "box", c.describe(), "volume", String.valueOf(c.volume()));
        lang.send(sender, "info-priority", "priority", String.valueOf(r.priority()), "display", r.display());
        lang.send(sender, "info-flags", "flags", r.flags().isEmpty() ? "-" : flagText(r.flags()));
        if (r.greeting() != null) {
            lang.send(sender, "info-greeting", "text", r.greeting());
        }
        if (r.farewell() != null) {
            lang.send(sender, "info-farewell", "text", r.farewell());
        }
    }

    private static String flagText(Map<Flag, Boolean> m) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<Flag, Boolean> e : m.entrySet()) {
            parts.add(e.getKey().id() + "=" + Flag.state(e.getValue()));
        }
        return parts.isEmpty() ? "-" : String.join(", ", parts);
    }

    private void flag(CommandSender sender, String[] args) {
        if (args.length < 4) {
            lang.fail(sender, "usage-flag");
            return;
        }
        String fid = args[2].toLowerCase(Locale.ROOT);
        String value = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
        boolean reset = value.equalsIgnoreCase("reset") || value.equalsIgnoreCase("none");
        if (args[1].equalsIgnoreCase(GLOBAL)) {
            Flag f = Flag.byId(fid);
            if (f == null) {
                lang.fail(sender, "unknown-flag", "flag", fid);
                return;
            }
            Boolean v = reset ? null : Flag.parseState(value);
            if (!reset && v == null) {
                lang.fail(sender, "bad-value", "value", value);
                return;
            }
            file.yaml().set("global." + f.id(), v == null ? null : Flag.state(v));
            file.save();
            readConfig();
            lang.ok(sender, "flag-set", "name", GLOBAL, "flag", f.id(), "value", reset ? "reset" : Flag.state(v));
            return;
        }
        Region r = needRegion(sender, args, 1);
        if (r == null) {
            return;
        }
        if (fid.equals("greeting") || fid.equals("farewell")) {
            String text = reset ? null : value;
            if (fid.equals("greeting")) {
                r.greeting(text);
            } else {
                r.farewell(text);
            }
            save(r);
            lang.ok(sender, "flag-set", "name", r.name(), "flag", fid, "value", reset ? "reset" : value);
            return;
        }
        Flag f = Flag.byId(fid);
        if (f == null) {
            lang.fail(sender, "unknown-flag", "flag", fid);
            return;
        }
        Boolean v = reset ? null : Flag.parseState(value);
        if (!reset && v == null) {
            lang.fail(sender, "bad-value", "value", value);
            return;
        }
        r.flag(f, v);
        save(r);
        lang.ok(sender, "flag-set", "name", r.name(), "flag", f.id(), "value", reset ? "reset" : Flag.state(v));
    }

    private void expand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) {
            lang.onlyPlayers(sender);
            return;
        }
        Selection s = selections.get(p.getUniqueId());
        Cuboid c = s == null ? null : s.cuboid();
        if (c == null) {
            lang.fail(sender, "no-selection");
            return;
        }
        Cuboid n;
        if (args.length >= 2 && args[1].equalsIgnoreCase("vert")) {
            World w = Bukkit.getWorld(c.world());
            if (w == null) {
                return;
            }
            n = c.withY(w.getMinHeight(), w.getMaxHeight() - 1);
        } else if (args.length >= 3) {
            Integer amount = parseInt(args[1]);
            if (amount == null || amount < 0) {
                lang.fail(sender, "bad-number", "value", args[1]);
                return;
            }
            n = switch (args[2].toLowerCase(Locale.ROOT)) {
                case "up" -> c.expand(0, amount, 0);
                case "down" -> c.expand(0, -amount, 0);
                case "north" -> c.expand(0, 0, -amount);
                case "south" -> c.expand(0, 0, amount);
                case "east" -> c.expand(amount, 0, 0);
                case "west" -> c.expand(-amount, 0, 0);
                default -> null;
            };
            if (n == null) {
                lang.fail(sender, "usage-expand");
                return;
            }
        } else {
            lang.fail(sender, "usage-expand");
            return;
        }
        s.p1 = new int[]{n.minX(), n.minY(), n.minZ()};
        s.p2 = new int[]{n.maxX(), n.maxY(), n.maxZ()};
        lang.ok(sender, "expanded", "box", n.describe(), "volume", String.valueOf(n.volume()));
    }

    private Region needRegion(CommandSender sender, String[] args, int idx) {
        if (args.length <= idx) {
            lang.fail(sender, "need-name");
            return null;
        }
        Region r = region(args[idx]);
        if (r == null) {
            lang.fail(sender, "not-found", "name", args[idx]);
        }
        return r;
    }

    static Integer parseInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.rg")) {
            return List.of();
        }
        List<String> subs = List.of("wand", "pos1", "pos2", "create", "redefine", "delete", "list", "info", "flag", "flags",
                "priority", "display", "tp", "expand", "bypass");
        if (args.length == 1) {
            return Lang.filter(subs, args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        List<String> names = new ArrayList<>(regions.keySet());
        if (args.length == 2) {
            return switch (sub) {
                case "delete", "remove", "redefine", "priority", "display", "tp" -> Lang.filter(names, args[1]);
                case "info", "flag" -> {
                    names.add(GLOBAL);
                    yield Lang.filter(names, args[1]);
                }
                case "list" -> Lang.filter(worldNames(), args[1]);
                case "expand" -> Lang.filter(List.of("vert", "1", "5", "10"), args[1]);
                default -> List.of();
            };
        }
        if (sub.equals("flag") && args.length == 3) {
            List<String> ids = new ArrayList<>();
            for (Flag f : Flag.values()) {
                ids.add(f.id());
            }
            if (!args[1].equalsIgnoreCase(GLOBAL)) {
                ids.add("greeting");
                ids.add("farewell");
            }
            return Lang.filter(ids, args[2]);
        }
        if (sub.equals("flag") && args.length == 4) {
            String f = args[2].toLowerCase(Locale.ROOT);
            if (f.equals("greeting") || f.equals("farewell")) {
                return Lang.filter(List.of("reset"), args[3]);
            }
            return Lang.filter(List.of("allow", "deny", "reset"), args[3]);
        }
        if (sub.equals("expand") && args.length == 3) {
            return Lang.filter(List.of("up", "down", "north", "south", "east", "west"), args[2]);
        }
        if (sub.equals("create") || sub.equals("redefine")) {
            if (args.length == 3) {
                return Lang.filter(worldNames(), args[2]);
            }
            if (args.length >= 4 && args.length <= 9 && sender instanceof Player p) {
                Location l = p.getLocation();
                int[] c = {l.getBlockX(), l.getBlockY(), l.getBlockZ()};
                return List.of(String.valueOf(c[(args.length - 4) % 3]));
            }
        }
        return List.of();
    }

    static List<String> worldNames() {
        List<String> l = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) {
            l.add(w.getName());
        }
        return l;
    }
}
