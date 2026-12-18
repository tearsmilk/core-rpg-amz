package dev.tearsmilk.prisonyfy.we;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.Lang;
import dev.tearsmilk.prisonyfy.hud.Fx;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

public final class WorldEditModule implements Module, TabExecutor, Listener {

    private static final Pattern FILE = Pattern.compile("^[A-Za-z0-9_\\-.]{1,48}$");
    private static final List<String> SUBS = List.of("wand", "pos1", "pos2", "hpos1", "hpos2", "sel", "size", "count",
            "set", "replace", "walls", "outline", "expand", "contract", "shift", "copy", "cut", "paste", "rotate", "flip",
            "move", "stack", "undo", "redo", "sphere", "hsphere", "cyl", "hcyl", "schem", "cancel", "help");
    private static final List<String> DIRS = List.of("me", "up", "down", "north", "south", "east", "west");

    private static final class Session {
        World world;
        int[] p1;
        int[] p2;
        Clipboard clip;
        final Deque<Edit> undo = new ArrayDeque<>();
        final Deque<Edit> redo = new ArrayDeque<>();
    }

    private static final class Edit {
        final World world;
        long[] pos = new long[1024];
        BlockData[] to = new BlockData[1024];
        BlockData[] old;
        int size;

        Edit(World world) {
            this.world = world;
        }

        void add(int x, int y, int z, BlockData b) {
            if (size == pos.length) {
                pos = Arrays.copyOf(pos, size * 2);
                to = Arrays.copyOf(to, size * 2);
            }
            pos[size] = pack(x, y, z);
            to[size] = b;
            size++;
        }

        Edit replay() {
            Edit e = new Edit(world);
            e.pos = Arrays.copyOf(pos, size);
            e.to = Arrays.copyOf(to, size);
            e.size = size;
            return e;
        }

        Edit inverse() {
            Edit e = new Edit(world);
            e.pos = Arrays.copyOf(pos, size);
            e.to = Arrays.copyOf(old, size);
            e.size = size;
            return e;
        }
    }

    private static final class Job {
        final Player player;
        final Edit edit;
        final boolean record;
        final String doneKey;
        int at;

        Job(Player player, Edit edit, boolean record, String doneKey) {
            this.player = player;
            this.edit = edit;
            this.record = record;
            this.doneKey = doneKey;
        }
    }

    private interface Pat {
        BlockData next();
    }

    private interface Mask {
        boolean test(BlockData b);
    }

    private final PrisonyfyPlugin plugin;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Deque<Job> jobs = new ArrayDeque<>();
    private ConfigFile file;
    private Lang lang;
    private NamespacedKey wandKey;
    private BukkitTask worker;
    private BukkitTask particles;

    public WorldEditModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "worldedit";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "worldedit.yml");
        lang = new Lang(plugin, file);
        wandKey = new NamespacedKey("blockyfy", "we_wand");
        folder().mkdirs();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.bind("we", this);
        worker = Bukkit.getScheduler().runTaskTimer(plugin, this::work, 1L, 1L);
        particles = Bukkit.getScheduler().runTaskTimer(plugin, this::showSelections, 20L, 10L);
    }

    @Override
    public void reload() {
        file.load();
        folder().mkdirs();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        if (worker != null) {
            worker.cancel();
        }
        if (particles != null) {
            particles.cancel();
        }
        while (!jobs.isEmpty()) {
            Job j = jobs.poll();
            apply(j, Integer.MAX_VALUE);
        }
    }

    private File folder() {
        return new File(plugin.getDataFolder(), file.yaml().getString("schematics-folder", "schematics"));
    }

    private Session session(Player p) {
        return sessions.computeIfAbsent(p.getUniqueId(), k -> new Session());
    }

    private static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    private static int ux(long p) {
        return (int) (p >> 38);
    }

    private static int uy(long p) {
        return (int) (p << 52 >> 52);
    }

    private static int uz(long p) {
        return (int) (p << 26 >> 38);
    }

    private long maxBlocks(Player p) {
        return p.hasPermission("prisonyfy.we.unlimited") ? Long.MAX_VALUE : file.yaml().getLong("max-blocks", 2_000_000L);
    }

    private ItemStack wand() {
        Material m = Material.matchMaterial(file.yaml().getString("wand.material", "WOODEN_AXE"));
        ItemStack i = new ItemStack(m == null ? Material.WOODEN_AXE : m);
        ItemMeta meta = i.getItemMeta();
        meta.displayName(Fx.item(file.yaml().getString("wand.name", "<gold>Топор выделения</gold>")));
        List<net.kyori.adventure.text.Component> lore = new ArrayList<>();
        for (String s : file.yaml().getStringList("wand.lore")) {
            lore.add(Fx.item(s));
        }
        meta.lore(lore);
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
        i.setItemMeta(meta);
        return i;
    }

    private boolean isWand(ItemStack i) {
        return i != null && i.hasItemMeta() && i.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onWand(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !isWand(e.getItem()) || e.getClickedBlock() == null) {
            return;
        }
        Player p = e.getPlayer();
        if (!p.hasPermission("prisonyfy.we")) {
            return;
        }
        e.setCancelled(true);
        Block b = e.getClickedBlock();
        if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
            setPos(p, 1, b.getLocation());
        } else if (e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            setPos(p, 2, b.getLocation());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onWandBreak(BlockBreakEvent e) {
        if (isWand(e.getPlayer().getInventory().getItemInMainHand()) && e.getPlayer().hasPermission("prisonyfy.we")) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (!file.yaml().getBoolean("keep-session", true)) {
            sessions.remove(e.getPlayer().getUniqueId());
        }
    }

    private void setPos(Player p, int n, Location l) {
        Session s = session(p);
        if (s.world != null && !s.world.equals(l.getWorld())) {
            s.p1 = null;
            s.p2 = null;
        }
        s.world = l.getWorld();
        int[] v = {l.getBlockX(), l.getBlockY(), l.getBlockZ()};
        if (n == 1) {
            s.p1 = v;
        } else {
            s.p2 = v;
        }
        String size = s.p1 != null && s.p2 != null ? String.valueOf(volume(s)) : "-";
        lang.send(p, n == 1 ? "pos1" : "pos2", "x", String.valueOf(v[0]), "y", String.valueOf(v[1]), "z", String.valueOf(v[2]), "size", size);
    }

    private static long volume(Session s) {
        return (long) (Math.abs(s.p1[0] - s.p2[0]) + 1) * (Math.abs(s.p1[1] - s.p2[1]) + 1) * (Math.abs(s.p1[2] - s.p2[2]) + 1);
    }

    private int[] min(Session s) {
        return new int[]{Math.min(s.p1[0], s.p2[0]), Math.min(s.p1[1], s.p2[1]), Math.min(s.p1[2], s.p2[2])};
    }

    private int[] max(Session s) {
        return new int[]{Math.max(s.p1[0], s.p2[0]), Math.max(s.p1[1], s.p2[1]), Math.max(s.p1[2], s.p2[2])};
    }

    private Session needSel(Player p) {
        Session s = session(p);
        if (s.p1 == null || s.p2 == null || s.world == null) {
            lang.fail(p, "no-selection");
            return null;
        }
        if (!s.world.equals(p.getWorld())) {
            lang.fail(p, "other-world");
            return null;
        }
        if (volume(s) > maxBlocks(p)) {
            lang.fail(p, "too-big", "max", String.valueOf(maxBlocks(p)));
            return null;
        }
        return s;
    }

    private void showSelections() {
        if (!file.yaml().getBoolean("show-selection", true)) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!isWand(p.getInventory().getItemInMainHand())) {
                continue;
            }
            Session s = sessions.get(p.getUniqueId());
            if (s == null || s.p1 == null || s.p2 == null || !p.getWorld().equals(s.world)) {
                continue;
            }
            int[] a = min(s);
            int[] b = max(s);
            double x1 = a[0];
            double y1 = a[1];
            double z1 = a[2];
            double x2 = b[0] + 1;
            double y2 = b[1] + 1;
            double z2 = b[2] + 1;
            double len = (x2 - x1) * 4 + (y2 - y1) * 4 + (z2 - z1) * 4;
            double step = Math.max(0.5, len / 400.0);
            Particle.DustOptions dust = new Particle.DustOptions(org.bukkit.Color.fromRGB(255, 170, 40), 0.9f);
            double[][] edges = {
                    {x1, y1, z1, x2, y1, z1}, {x1, y2, z1, x2, y2, z1}, {x1, y1, z2, x2, y1, z2}, {x1, y2, z2, x2, y2, z2},
                    {x1, y1, z1, x1, y2, z1}, {x2, y1, z1, x2, y2, z1}, {x1, y1, z2, x1, y2, z2}, {x2, y1, z2, x2, y2, z2},
                    {x1, y1, z1, x1, y1, z2}, {x2, y1, z1, x2, y1, z2}, {x1, y2, z1, x1, y2, z2}, {x2, y2, z1, x2, y2, z2}};
            for (double[] e : edges) {
                double d = Math.max(Math.abs(e[3] - e[0]), Math.max(Math.abs(e[4] - e[1]), Math.abs(e[5] - e[2])));
                for (double t = 0; t <= d; t += step) {
                    double f = d == 0 ? 0 : t / d;
                    Location l = new Location(s.world, e[0] + (e[3] - e[0]) * f, e[1] + (e[4] - e[1]) * f, e[2] + (e[5] - e[2]) * f);
                    if (l.distanceSquared(p.getLocation()) < 96 * 96) {
                        p.spawnParticle(Particle.DUST, l, 1, 0, 0, 0, 0, dust);
                    }
                }
            }
        }
    }

    private void work() {
        int budget = Math.max(100, file.yaml().getInt("blocks-per-tick", 20000));
        while (budget > 0 && !jobs.isEmpty()) {
            Job j = jobs.peek();
            budget -= apply(j, budget);
            if (j.at >= j.edit.size) {
                jobs.poll();
                finish(j);
            }
        }
    }

    private int apply(Job j, int budget) {
        Edit e = j.edit;
        if (j.record && e.old == null) {
            e.old = new BlockData[e.size];
        }
        int done = 0;
        while (j.at < e.size && done < budget) {
            long p = e.pos[j.at];
            Block b = e.world.getBlockAt(ux(p), uy(p), uz(p));
            if (j.record) {
                e.old[j.at] = b.getBlockData();
            }
            b.setBlockData(e.to[j.at], false);
            j.at++;
            done++;
        }
        return done;
    }

    private void finish(Job j) {
        Session s = j.player == null ? null : sessions.get(j.player.getUniqueId());
        if (s != null && j.record) {
            s.undo.push(j.edit);
            int max = Math.max(1, file.yaml().getInt("history", 15));
            while (s.undo.size() > max) {
                s.undo.removeLast();
            }
        }
        if (j.player != null && j.player.isOnline() && j.doneKey != null) {
            lang.ok(j.player, j.doneKey, "count", String.valueOf(j.edit.size));
        }
    }

    private void submit(Player p, Edit e, String doneKey) {
        if (e.size == 0) {
            lang.fail(p, "nothing-changed");
            return;
        }
        Session s = session(p);
        s.redo.clear();
        jobs.add(new Job(p, e, true, doneKey));
        if (e.size > file.yaml().getInt("blocks-per-tick", 20000)) {
            lang.send(p, "queued", "count", String.valueOf(e.size));
        }
    }

    private static List<String> splitTop(String s) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        StringBuilder cur = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '[') {
                depth++;
            } else if (c == ']') {
                depth--;
            }
            if (c == ',' && depth == 0) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out;
    }

    private BlockData block(String s) {
        String t = s.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) {
            return null;
        }
        try {
            BlockData b = Bukkit.createBlockData(t.contains(":") ? t : "minecraft:" + t);
            return b.getMaterial().isBlock() ? b : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Pat pattern(Player p, String spec) {
        List<BlockData> items = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        double total = 0;
        for (String part : splitTop(spec)) {
            double w = 1;
            String b = part;
            int pc = part.indexOf('%');
            if (pc > 0) {
                try {
                    w = Double.parseDouble(part.substring(0, pc));
                } catch (NumberFormatException e) {
                    lang.fail(p, "bad-block", "block", part);
                    return null;
                }
                b = part.substring(pc + 1);
            }
            BlockData d = block(b);
            if (d == null || w <= 0) {
                lang.fail(p, "bad-block", "block", b);
                return null;
            }
            items.add(d);
            weights.add(w);
            total += w;
        }
        if (items.size() == 1) {
            BlockData only = items.get(0);
            return () -> only;
        }
        double sum = total;
        return () -> {
            double r = ThreadLocalRandom.current().nextDouble(sum);
            for (int i = 0; i < items.size(); i++) {
                r -= weights.get(i);
                if (r < 0) {
                    return items.get(i);
                }
            }
            return items.get(items.size() - 1);
        };
    }

    private Mask mask(Player p, String spec) {
        List<Mask> parts = new ArrayList<>();
        for (String part : splitTop(spec)) {
            String t = part.trim().toLowerCase(Locale.ROOT);
            if (t.equals("*") || t.equals("any")) {
                parts.add(b -> !b.getMaterial().isAir());
                continue;
            }
            BlockData d = block(t);
            if (d == null) {
                lang.fail(p, "bad-block", "block", part);
                return null;
            }
            if (t.contains("[")) {
                parts.add(b -> b.matches(d));
            } else {
                Material m = d.getMaterial();
                parts.add(b -> b.getMaterial() == m);
            }
        }
        return b -> {
            for (Mask m : parts) {
                if (m.test(b)) {
                    return true;
                }
            }
            return false;
        };
    }

    private BlockFace dir(Player p, String arg) {
        String a = arg == null ? "me" : arg.toLowerCase(Locale.ROOT);
        switch (a) {
            case "up", "u":
                return BlockFace.UP;
            case "down", "d":
                return BlockFace.DOWN;
            case "north", "n":
                return BlockFace.NORTH;
            case "south", "s":
                return BlockFace.SOUTH;
            case "east", "e":
                return BlockFace.EAST;
            case "west", "w":
                return BlockFace.WEST;
            default:
                float pitch = p.getLocation().getPitch();
                if (pitch < -55) {
                    return BlockFace.UP;
                }
                if (pitch > 55) {
                    return BlockFace.DOWN;
                }
                float yaw = (p.getLocation().getYaw() % 360 + 360) % 360;
                if (yaw >= 45 && yaw < 135) {
                    return BlockFace.WEST;
                }
                if (yaw >= 135 && yaw < 225) {
                    return BlockFace.NORTH;
                }
                if (yaw >= 225 && yaw < 315) {
                    return BlockFace.EAST;
                }
                return BlockFace.SOUTH;
        }
    }

    private static Integer num(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!(sender instanceof Player p)) {
            lang.onlyPlayers(sender);
            return true;
        }
        if (!p.hasPermission("prisonyfy.we")) {
            lang.noPermission(p);
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            lang.send(p, "help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "wand" -> {
                p.getInventory().addItem(wand());
                lang.ok(p, "wand");
            }
            case "pos1" -> setPos(p, 1, p.getLocation());
            case "pos2" -> setPos(p, 2, p.getLocation());
            case "hpos1", "hpos2" -> {
                Block t = p.getTargetBlockExact(200);
                if (t == null) {
                    lang.fail(p, "no-target");
                    return true;
                }
                setPos(p, sub.equals("hpos1") ? 1 : 2, t.getLocation());
            }
            case "sel", "clear" -> {
                Session s = session(p);
                s.p1 = null;
                s.p2 = null;
                lang.ok(p, "sel-cleared");
            }
            case "size" -> {
                Session s = session(p);
                if (s.p1 == null || s.p2 == null) {
                    lang.fail(p, "no-selection");
                    return true;
                }
                int[] a = min(s);
                int[] b = max(s);
                lang.send(p, "size", "w", String.valueOf(b[0] - a[0] + 1), "h", String.valueOf(b[1] - a[1] + 1),
                        "l", String.valueOf(b[2] - a[2] + 1), "count", String.valueOf(volume(s)));
            }
            case "count" -> {
                if (args.length < 2) {
                    lang.fail(p, "usage", "usage", "/we count <блок>");
                    return true;
                }
                Session s = needSel(p);
                Mask m = s == null ? null : mask(p, args[1]);
                if (m == null) {
                    return true;
                }
                int[] a = min(s);
                int[] b = max(s);
                long n = 0;
                for (int y = a[1]; y <= b[1]; y++) {
                    for (int z = a[2]; z <= b[2]; z++) {
                        for (int x = a[0]; x <= b[0]; x++) {
                            if (m.test(s.world.getBlockAt(x, y, z).getBlockData())) {
                                n++;
                            }
                        }
                    }
                }
                lang.send(p, "counted", "count", String.valueOf(n));
            }
            case "set" -> {
                if (args.length < 2) {
                    lang.fail(p, "usage", "usage", "/we set <блок>");
                    return true;
                }
                region(p, args[1], null, 0);
            }
            case "replace" -> {
                if (args.length < 3) {
                    lang.fail(p, "usage", "usage", "/we replace <что> <на что>");
                    return true;
                }
                Mask m = mask(p, args[1]);
                if (m != null) {
                    region(p, args[2], m, 0);
                }
            }
            case "walls" -> {
                if (args.length < 2) {
                    lang.fail(p, "usage", "usage", "/we walls <блок>");
                    return true;
                }
                region(p, args[1], null, 1);
            }
            case "outline", "faces" -> {
                if (args.length < 2) {
                    lang.fail(p, "usage", "usage", "/we outline <блок>");
                    return true;
                }
                region(p, args[1], null, 2);
            }
            case "expand", "contract", "shift" -> resize(p, sub, args);
            case "copy", "cut" -> copy(p, sub.equals("cut"), args.length > 1 ? args[1] : null);
            case "paste" -> paste(p, args);
            case "rotate" -> {
                Session s = session(p);
                Integer deg = args.length > 1 ? num(args[1]) : null;
                if (s.clip == null) {
                    lang.fail(p, "no-clipboard");
                    return true;
                }
                if (deg == null || deg % 90 != 0) {
                    lang.fail(p, "usage", "usage", "/we rotate <90|180|270|-90>");
                    return true;
                }
                s.clip = s.clip.rotate(deg);
                lang.ok(p, "rotated", "deg", String.valueOf(deg));
            }
            case "flip" -> {
                Session s = session(p);
                if (s.clip == null) {
                    lang.fail(p, "no-clipboard");
                    return true;
                }
                BlockFace f = dir(p, args.length > 1 ? args[1] : null);
                char axis = f.getModY() != 0 ? 'y' : f.getModX() != 0 ? 'x' : 'z';
                s.clip = s.clip.flip(axis);
                lang.ok(p, "flipped", "axis", String.valueOf(axis));
            }
            case "move" -> moveStack(p, args, false);
            case "stack" -> moveStack(p, args, true);
            case "undo" -> history(p, true, args);
            case "redo" -> history(p, false, args);
            case "sphere", "hsphere", "cyl", "hcyl" -> shape(p, sub, args);
            case "schem", "schematic" -> schem(p, args);
            case "cancel" -> {
                int n = 0;
                for (Job j : new ArrayList<>(jobs)) {
                    if (j.player != null && j.player.getUniqueId().equals(p.getUniqueId()) && j.at == 0) {
                        jobs.remove(j);
                        n++;
                    }
                }
                lang.ok(p, "cancelled", "count", String.valueOf(n));
            }
            default -> lang.send(p, "help");
        }
        return true;
    }

    private void region(Player p, String spec, Mask m, int mode) {
        Session s = needSel(p);
        if (s == null) {
            return;
        }
        Pat pat = pattern(p, spec);
        if (pat == null) {
            return;
        }
        int[] a = min(s);
        int[] b = max(s);
        Edit e = new Edit(s.world);
        for (int y = a[1]; y <= b[1]; y++) {
            for (int z = a[2]; z <= b[2]; z++) {
                for (int x = a[0]; x <= b[0]; x++) {
                    boolean side = x == a[0] || x == b[0] || z == a[2] || z == b[2];
                    if (mode == 1 && !side) {
                        continue;
                    }
                    if (mode == 2 && !side && y != a[1] && y != b[1]) {
                        continue;
                    }
                    if (m != null && !m.test(s.world.getBlockAt(x, y, z).getBlockData())) {
                        continue;
                    }
                    e.add(x, y, z, pat.next());
                }
            }
        }
        submit(p, e, "done");
    }

    private void resize(Player p, String sub, String[] args) {
        Session s = session(p);
        if (s.p1 == null || s.p2 == null) {
            lang.fail(p, "no-selection");
            return;
        }
        Integer n = args.length > 1 ? num(args[1]) : null;
        if (n == null && !(sub.equals("expand") && args.length > 1 && args[1].equalsIgnoreCase("vert"))) {
            lang.fail(p, "usage", "usage", "/we " + sub + " <кол-во> [направление]");
            return;
        }
        if (n == null) {
            s.p1[1] = s.world.getMinHeight();
            s.p2[1] = s.world.getMaxHeight() - 1;
            lang.ok(p, "resized", "count", String.valueOf(volume(s)));
            return;
        }
        BlockFace f = dir(p, args.length > 2 ? args[2] : null);
        int[][] pts = {s.p1, s.p2};
        int axis = f.getModX() != 0 ? 0 : f.getModY() != 0 ? 1 : 2;
        int sign = f.getModX() + f.getModY() + f.getModZ();
        if (sub.equals("shift")) {
            for (int[] pt : pts) {
                pt[axis] += sign * n;
            }
        } else {
            int[] target = sign > 0 ? (s.p1[axis] >= s.p2[axis] ? s.p1 : s.p2) : (s.p1[axis] <= s.p2[axis] ? s.p1 : s.p2);
            int[] other = target == s.p1 ? s.p2 : s.p1;
            if (sub.equals("expand")) {
                target[axis] += sign * n;
            } else {
                int nv = target[axis] - sign * n;
                if ((sign > 0 && nv < other[axis]) || (sign < 0 && nv > other[axis])) {
                    nv = other[axis];
                }
                target[axis] = nv;
            }
        }
        lang.ok(p, "resized", "count", String.valueOf(volume(s)));
    }

    private void copy(Player p, boolean cut, String fill) {
        Session s = needSel(p);
        if (s == null) {
            return;
        }
        int[] a = min(s);
        int[] b = max(s);
        int w = b[0] - a[0] + 1;
        int h = b[1] - a[1] + 1;
        int l = b[2] - a[2] + 1;
        BlockData[] data = new BlockData[w * h * l];
        Location o = p.getLocation();
        Clipboard c = new Clipboard(w, h, l, a[0] - o.getBlockX(), a[1] - o.getBlockY(), a[2] - o.getBlockZ(), data);
        for (int y = 0; y < h; y++) {
            for (int z = 0; z < l; z++) {
                for (int x = 0; x < w; x++) {
                    data[c.index(x, y, z)] = s.world.getBlockAt(a[0] + x, a[1] + y, a[2] + z).getBlockData();
                }
            }
        }
        s.clip = c;
        if (cut) {
            Pat pat = fill == null ? () -> Material.AIR.createBlockData() : pattern(p, fill);
            if (pat == null) {
                return;
            }
            Edit e = new Edit(s.world);
            for (int y = a[1]; y <= b[1]; y++) {
                for (int z = a[2]; z <= b[2]; z++) {
                    for (int x = a[0]; x <= b[0]; x++) {
                        e.add(x, y, z, pat.next());
                    }
                }
            }
            submit(p, e, "cut");
        } else {
            lang.ok(p, "copied", "count", String.valueOf(c.volume()));
        }
    }

    private void paste(Player p, String[] args) {
        Session s = session(p);
        if (s.clip == null) {
            lang.fail(p, "no-clipboard");
            return;
        }
        boolean skipAir = false;
        boolean atOrigin = false;
        for (int i = 1; i < args.length; i++) {
            if (args[i].equalsIgnoreCase("-a")) {
                skipAir = true;
            } else if (args[i].equalsIgnoreCase("-o")) {
                atOrigin = true;
            }
        }
        Clipboard c = s.clip;
        if (c.volume() > maxBlocks(p)) {
            lang.fail(p, "too-big", "max", String.valueOf(maxBlocks(p)));
            return;
        }
        Location o = p.getLocation();
        int bx = o.getBlockX() + c.ox;
        int by = o.getBlockY() + c.oy;
        int bz = o.getBlockZ() + c.oz;
        if (atOrigin && s.p1 != null && s.p2 != null) {
            int[] a = min(s);
            bx = a[0];
            by = a[1];
            bz = a[2];
        }
        World w = p.getWorld();
        Edit e = new Edit(w);
        for (int y = 0; y < c.h; y++) {
            int wy = by + y;
            if (wy < w.getMinHeight() || wy >= w.getMaxHeight()) {
                continue;
            }
            for (int z = 0; z < c.l; z++) {
                for (int x = 0; x < c.w; x++) {
                    BlockData d = c.data[c.index(x, y, z)];
                    if (d == null || (skipAir && d.getMaterial().isAir())) {
                        continue;
                    }
                    e.add(bx + x, wy, bz + z, d);
                }
            }
        }
        s.world = w;
        s.p1 = new int[]{bx, by, bz};
        s.p2 = new int[]{bx + c.w - 1, by + c.h - 1, bz + c.l - 1};
        submit(p, e, "pasted");
    }

    private void moveStack(Player p, String[] args, boolean stack) {
        Session s = needSel(p);
        if (s == null) {
            return;
        }
        Integer n = args.length > 1 ? num(args[1]) : 1;
        if (n == null || n < 1) {
            lang.fail(p, "usage", "usage", "/we " + (stack ? "stack" : "move") + " <кол-во> [направление]");
            return;
        }
        BlockFace f = dir(p, args.length > 2 ? args[2] : null);
        int[] a = min(s);
        int[] b = max(s);
        int sx = b[0] - a[0] + 1;
        int sy = b[1] - a[1] + 1;
        int sz = b[2] - a[2] + 1;
        int dx = f.getModX() * (stack ? sx : n);
        int dy = f.getModY() * (stack ? sy : n);
        int dz = f.getModZ() * (stack ? sz : n);
        int times = stack ? n : 1;
        if (volume(s) * times > maxBlocks(p)) {
            lang.fail(p, "too-big", "max", String.valueOf(maxBlocks(p)));
            return;
        }
        Map<Long, BlockData> src = new LinkedHashMap<>();
        for (int y = a[1]; y <= b[1]; y++) {
            for (int z = a[2]; z <= b[2]; z++) {
                for (int x = a[0]; x <= b[0]; x++) {
                    src.put(pack(x, y, z), s.world.getBlockAt(x, y, z).getBlockData());
                }
            }
        }
        Map<Long, BlockData> out = new LinkedHashMap<>();
        if (!stack) {
            BlockData air = Material.AIR.createBlockData();
            for (Long k : src.keySet()) {
                out.put(k, air);
            }
        }
        for (int t = 1; t <= times; t++) {
            for (Map.Entry<Long, BlockData> en : src.entrySet()) {
                long k = en.getKey();
                out.put(pack(ux(k) + dx * t, uy(k) + dy * t, uz(k) + dz * t), en.getValue());
            }
        }
        Edit e = new Edit(s.world);
        for (Map.Entry<Long, BlockData> en : out.entrySet()) {
            long k = en.getKey();
            int y = uy(k);
            if (y >= s.world.getMinHeight() && y < s.world.getMaxHeight()) {
                e.add(ux(k), y, uz(k), en.getValue());
            }
        }
        if (!stack) {
            for (int[] pt : new int[][]{s.p1, s.p2}) {
                pt[0] += dx;
                pt[1] += dy;
                pt[2] += dz;
            }
        }
        submit(p, e, stack ? "stacked" : "moved");
    }

    private void history(Player p, boolean undo, String[] args) {
        Session s = session(p);
        Integer n = args.length > 1 ? num(args[1]) : 1;
        if (n == null || n < 1) {
            n = 1;
        }
        int done = 0;
        for (int i = 0; i < n; i++) {
            Deque<Edit> from = undo ? s.undo : s.redo;
            Edit e = from.poll();
            if (e == null) {
                break;
            }
            if (e.old == null) {
                continue;
            }
            Edit run = undo ? e.inverse() : e.replay();
            jobs.add(new Job(p, run, false, null));
            (undo ? s.redo : s.undo).push(e);
            done++;
        }
        if (done == 0) {
            lang.fail(p, undo ? "nothing-undo" : "nothing-redo");
        } else {
            lang.ok(p, undo ? "undone" : "redone", "count", String.valueOf(done));
        }
    }

    private void shape(Player p, String sub, String[] args) {
        boolean cyl = sub.endsWith("cyl");
        boolean hollow = sub.startsWith("h");
        if (args.length < 3) {
            lang.fail(p, "usage", "usage", "/we " + sub + " <блок> <радиус>" + (cyl ? " [высота]" : ""));
            return;
        }
        Pat pat = pattern(p, args[1]);
        Integer r = num(args[2]);
        Integer hh = cyl && args.length > 3 ? num(args[3]) : Integer.valueOf(1);
        if (pat == null) {
            return;
        }
        if (r == null || r < 1 || r > file.yaml().getInt("max-radius", 64) || hh == null || hh < 1) {
            lang.fail(p, "usage", "usage", "/we " + sub + " <блок> <радиус 1-" + file.yaml().getInt("max-radius", 64) + ">" + (cyl ? " [высота]" : ""));
            return;
        }
        Location c = p.getLocation();
        int cx = c.getBlockX();
        int cy = c.getBlockY();
        int cz = c.getBlockZ();
        double rr = (r + 0.5) * (r + 0.5);
        double inner = (r - 0.5) * (r - 0.5);
        World w = p.getWorld();
        Edit e = new Edit(w);
        int ymin = cyl ? 0 : -r;
        int ymax = cyl ? hh - 1 : r;
        for (int y = ymin; y <= ymax; y++) {
            int wy = cy + y;
            if (wy < w.getMinHeight() || wy >= w.getMaxHeight()) {
                continue;
            }
            for (int z = -r; z <= r; z++) {
                for (int x = -r; x <= r; x++) {
                    double d = cyl ? x * x + z * z : x * x + y * y + z * z;
                    if (d > rr) {
                        continue;
                    }
                    if (hollow && d < inner) {
                        continue;
                    }
                    e.add(cx + x, wy, cz + z, pat.next());
                }
            }
        }
        submit(p, e, "done");
    }

    private void schem(Player p, String[] args) {
        if (args.length < 2) {
            lang.fail(p, "usage", "usage", "/we schem <save|load|list|delete> [имя]");
            return;
        }
        String op = args[1].toLowerCase(Locale.ROOT);
        if (op.equals("list")) {
            String[] names = folder().list((d, n) -> n.endsWith(".schem") || n.endsWith(".schematic"));
            if (names == null || names.length == 0) {
                lang.send(p, "schem-empty");
                return;
            }
            Arrays.sort(names);
            lang.send(p, "schem-list", "count", String.valueOf(names.length), "list", String.join(", ", names));
            return;
        }
        if (args.length < 3 || !FILE.matcher(args[2]).matches()) {
            lang.fail(p, "usage", "usage", "/we schem " + op + " <имя>");
            return;
        }
        String name = args[2].endsWith(".schem") || args[2].endsWith(".schematic") ? args[2] : args[2] + ".schem";
        File f = new File(folder(), name);
        Session s = session(p);
        switch (op) {
            case "save" -> {
                if (s.clip == null) {
                    lang.fail(p, "no-clipboard");
                    return;
                }
                if (f.exists() && !(args.length > 3 && args[3].equalsIgnoreCase("-f"))) {
                    lang.fail(p, "schem-exists", "name", name);
                    return;
                }
                Clipboard c = s.clip;
                int dv = Bukkit.getUnsafe().getDataVersion();
                Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                    try {
                        c.save(f, dv);
                        Bukkit.getScheduler().runTask(plugin, () -> lang.ok(p, "schem-saved", "name", name));
                    } catch (Exception ex) {
                        Bukkit.getScheduler().runTask(plugin, () -> lang.fail(p, "schem-error", "name", name));
                    }
                });
            }
            case "load" -> {
                if (!f.exists()) {
                    lang.fail(p, "schem-missing", "name", name);
                    return;
                }
                Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                    try {
                        Clipboard c = Clipboard.load(f);
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            s.clip = c;
                            lang.ok(p, "schem-loaded", "name", name, "count", String.valueOf(c.volume()));
                            if (c.unknown > 0) {
                                lang.send(p, "schem-unknown", "count", String.valueOf(c.unknown));
                            }
                        });
                    } catch (java.io.IOException ex) {
                        String key = "legacy".equals(ex.getMessage()) ? "schem-legacy" : "schem-error";
                        Bukkit.getScheduler().runTask(plugin, () -> lang.fail(p, key, "name", name));
                    } catch (Exception ex) {
                        Bukkit.getScheduler().runTask(plugin, () -> lang.fail(p, "schem-error", "name", name));
                    }
                });
            }
            case "delete" -> {
                if (!f.exists()) {
                    lang.fail(p, "schem-missing", "name", name);
                    return;
                }
                if (f.delete()) {
                    lang.ok(p, "schem-deleted", "name", name);
                } else {
                    lang.fail(p, "schem-error", "name", name);
                }
            }
            default -> lang.fail(p, "usage", "usage", "/we schem <save|load|list|delete> [имя]");
        }
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.we")) {
            return List.of();
        }
        if (args.length == 1) {
            return Lang.filter(SUBS, args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        String last = args[args.length - 1];
        if (sub.equals("schem") || sub.equals("schematic")) {
            if (args.length == 2) {
                return Lang.filter(List.of("save", "load", "list", "delete"), last);
            }
            if (args.length == 3 && (args[1].equalsIgnoreCase("load") || args[1].equalsIgnoreCase("delete"))) {
                String[] names = folder().list((d, n) -> n.endsWith(".schem") || n.endsWith(".schematic"));
                return names == null ? List.of() : Lang.filter(Arrays.asList(names), last);
            }
            return List.of();
        }
        if (sub.equals("rotate") && args.length == 2) {
            return Lang.filter(List.of("90", "180", "270", "-90"), last);
        }
        if (sub.equals("paste")) {
            return Lang.filter(List.of("-a", "-o"), last);
        }
        if (sub.equals("flip") && args.length == 2) {
            return Lang.filter(DIRS, last);
        }
        if ((sub.equals("expand") || sub.equals("contract") || sub.equals("shift") || sub.equals("move") || sub.equals("stack")) && args.length == 3) {
            return Lang.filter(DIRS, last);
        }
        if (sub.equals("expand") && args.length == 2) {
            return Lang.filter(List.of("vert", "5", "10"), last);
        }
        boolean blockArg = (List.of("set", "walls", "outline", "faces", "count", "sphere", "hsphere", "cyl", "hcyl").contains(sub) && args.length == 2)
                || (sub.equals("replace") && (args.length == 2 || args.length == 3)) || (sub.equals("cut") && args.length == 2);
        if (blockArg) {
            int comma = Math.max(last.lastIndexOf(','), last.lastIndexOf('%'));
            String prefix = comma >= 0 ? last.substring(0, comma + 1) : "";
            String typed = last.substring(prefix.length()).toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (Material m : Material.values()) {
                if (m.isBlock() && !m.isLegacy()) {
                    String n = m.name().toLowerCase(Locale.ROOT);
                    if (n.startsWith(typed)) {
                        out.add(prefix + n);
                        if (out.size() > 60) {
                            break;
                        }
                    }
                }
            }
            return out;
        }
        return List.of();
    }
}
