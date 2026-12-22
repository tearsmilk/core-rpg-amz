package dev.tearsmilk.prisonyfy.warps;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.hud.Fx;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.logging.Level;

public final class WarpsModule implements Module, TabExecutor, Listener {

    private static final String SPAWN_KEY = "main";

    private final PrisonyfyPlugin plugin;
    private final Map<String, Point> warps = new TreeMap<>();
    private final Map<UUID, BukkitTask> pending = new HashMap<>();
    private Point spawn;
    private ConfigFile file;
    private Texts texts;

    public WarpsModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "warps";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "warps.yml");
        texts = new Texts(file);
        plugin.db().schema("CREATE TABLE IF NOT EXISTS locations (kind TEXT NOT NULL, name TEXT NOT NULL COLLATE NOCASE, world TEXT NOT NULL, "
                + "x REAL NOT NULL, y REAL NOT NULL, z REAL NOT NULL, yaw REAL NOT NULL, pitch REAL NOT NULL, created_at INTEGER NOT NULL, PRIMARY KEY (kind, name))");
        load();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        for (String c : List.of("setwarp", "delwarp", "warp", "warps", "setspawn", "spawn")) {
            plugin.bind(c, this);
        }
    }

    @Override
    public void reload() throws Exception {
        file.load();
        load();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        pending.values().forEach(BukkitTask::cancel);
        pending.clear();
    }

    private void load() throws Exception {
        warps.clear();
        spawn = null;
        for (Object[] row : plugin.db().query("SELECT kind, name, world, x, y, z, yaw, pitch FROM locations", rs -> new Object[]{
                rs.getString(1), new Point(rs.getString(2), rs.getString(3), rs.getDouble(4), rs.getDouble(5), rs.getDouble(6),
                rs.getFloat(7), rs.getFloat(8))})) {
            Point p = (Point) row[1];
            if ("spawn".equals(row[0])) {
                spawn = p;
            } else {
                warps.put(p.name().toLowerCase(Locale.ROOT), p);
            }
        }
    }

    public Location spawn() {
        return spawn == null ? null : spawn.location();
    }

    public Map<String, Point> warps() {
        return warps;
    }

    private void store(String kind, Point p) throws Exception {
        plugin.db().update("INSERT INTO locations (kind, name, world, x, y, z, yaw, pitch, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(kind, name) DO UPDATE SET name = excluded.name, world = excluded.world, x = excluded.x, y = excluded.y, z = excluded.z, "
                        + "yaw = excluded.yaw, pitch = excluded.pitch",
                kind, p.name(), p.world(), p.x(), p.y(), p.z(), (double) p.yaw(), (double) p.pitch(), System.currentTimeMillis());
    }

    private YamlConfiguration y() {
        return file.yaml();
    }

    private void send(CommandSender s, String key, String... vars) {
        Fx.send(plugin, texts, s, "messages." + key, vars);
    }

    private void fail(CommandSender s, String key, String... vars) {
        send(s, key, vars);
        if (s instanceof Player p) {
            Fx.sound(p, y().getString("sounds.fail"));
        }
    }

    private boolean bypass(Player p) {
        return p.hasPermission("prisonyfy.warp.delay.bypass") || p.hasPermission("prisonyfy.admin");
    }

    public void teleport(Player p, Location to, String display) {
        cancel(p, false);
        int delay = y().getInt("teleport.delay", 3);
        if (delay <= 0 || bypass(p)) {
            finish(p, to, display);
            return;
        }
        int[] left = {delay};
        send(p, "teleport-start", "name", display, "seconds", String.valueOf(delay));
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!p.isOnline()) {
                cancel(p, false);
                return;
            }
            if (left[0] <= 0) {
                BukkitTask t = pending.remove(p.getUniqueId());
                if (t != null) {
                    t.cancel();
                }
                finish(p, to, display);
                return;
            }
            String sec = String.valueOf(left[0]);
            Fx.title(p, Fx.fill(y().getString("titles.countdown.title", ""), "seconds", sec, "name", display),
                    Fx.fill(y().getString("titles.countdown.subtitle", ""), "seconds", sec, "name", display), 0, 25, 5);
            Fx.sound(p, y().getString("sounds.tick"));
            left[0]--;
        }, 0L, 20L);
        pending.put(p.getUniqueId(), task);
    }

    private void finish(Player p, Location to, String display) {
        p.teleportAsync(to).thenAccept(ok -> {
            if (!ok) {
                return;
            }
            Fx.title(p, Fx.fill(y().getString("titles.arrived.title", ""), "name", display),
                    Fx.fill(y().getString("titles.arrived.subtitle", ""), "name", display), 5, 30, 10);
            Fx.sound(p, y().getString("sounds.teleport"));
            send(p, "teleported", "name", display);
        });
    }

    private void cancel(Player p, boolean notify) {
        BukkitTask t = pending.remove(p.getUniqueId());
        if (t != null) {
            t.cancel();
            if (notify) {
                p.clearTitle();
                send(p, "teleport-cancelled");
                Fx.sound(p, y().getString("sounds.fail"));
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (e.hasChangedBlock() && pending.containsKey(e.getPlayer().getUniqueId()) && y().getBoolean("teleport.cancel-on-move", true)) {
            cancel(e.getPlayer(), true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && pending.containsKey(p.getUniqueId()) && y().getBoolean("teleport.cancel-on-damage", true)) {
            cancel(p, true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        cancel(e.getPlayer(), false);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        boolean first = !p.hasPlayedBefore();
        if ((first && y().getBoolean("spawn.on-first-join", true)) || y().getBoolean("spawn.on-every-join", false)) {
            Location l = spawn();
            if (l != null) {
                p.teleport(l);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent e) {
        if (!y().getBoolean("spawn.on-respawn", true)) {
            return;
        }
        if (y().getBoolean("spawn.respect-bed", true) && (e.isBedSpawn() || e.isAnchorSpawn())) {
            return;
        }
        Location l = spawn();
        if (l != null) {
            e.setRespawnLocation(l);
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        try {
            switch (command.getName().toLowerCase(Locale.ROOT)) {
                case "setwarp" -> setWarp(sender, args);
                case "delwarp" -> delWarp(sender, args);
                case "warp" -> warp(sender, args);
                case "warps" -> list(sender);
                case "setspawn" -> setSpawn(sender, args);
                case "spawn" -> spawnCmd(sender, args);
                default -> {
                }
            }
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Ошибка команды /" + command.getName() + ": " + e.getMessage(), e);
            send(sender, "error");
        }
        return true;
    }

    private Point pointFrom(CommandSender s, String name, String[] args, int from) {
        if (args.length > from) {
            if (args.length < from + 4) {
                return null;
            }
            if (Bukkit.getWorld(args[from]) == null) {
                return null;
            }
            return Point.parse(name, Bukkit.getWorld(args[from]).getName(), Arrays.copyOfRange(args, from + 1, args.length));
        }
        if (s instanceof Player p) {
            return Point.of(name, p.getLocation());
        }
        return null;
    }

    private void setWarp(CommandSender s, String[] args) throws Exception {
        if (!s.hasPermission("prisonyfy.warp.manage")) {
            plugin.texts().send(s, "no-permission");
            return;
        }
        if (args.length < 1) {
            send(s, "usage-setwarp");
            return;
        }
        String name = args[0];
        if (!Fx.validName(name)) {
            fail(s, "invalid-name", "name", name);
            return;
        }
        Point p = pointFrom(s, name, args, 1);
        if (p == null) {
            send(s, s instanceof Player ? "usage-setwarp" : "usage-setwarp-console");
            return;
        }
        boolean existed = warps.containsKey(name.toLowerCase(Locale.ROOT));
        store("warp", p);
        warps.put(name.toLowerCase(Locale.ROOT), p);
        send(s, existed ? "warp-updated" : "warp-set", "name", name, "world", p.world(), "coords", p.coords());
        if (s instanceof Player pl) {
            Fx.sound(pl, y().getString("sounds.success"));
        }
    }

    private void delWarp(CommandSender s, String[] args) throws Exception {
        if (!s.hasPermission("prisonyfy.warp.manage")) {
            plugin.texts().send(s, "no-permission");
            return;
        }
        if (args.length < 1) {
            send(s, "usage-delwarp");
            return;
        }
        Point p = warps.remove(args[0].toLowerCase(Locale.ROOT));
        if (p == null) {
            fail(s, "unknown-warp", "name", args[0]);
            return;
        }
        plugin.db().update("DELETE FROM locations WHERE kind = 'warp' AND name = ?", p.name());
        send(s, "warp-deleted", "name", p.name());
        if (s instanceof Player pl) {
            Fx.sound(pl, y().getString("sounds.success"));
        }
    }

    private boolean canUse(CommandSender s, Point p) {
        return !y().getBoolean("per-warp-permission", false) || s.hasPermission("prisonyfy.warp." + p.name().toLowerCase(Locale.ROOT))
                || s.hasPermission("prisonyfy.warp.manage");
    }

    private void warp(CommandSender s, String[] args) {
        if (!s.hasPermission("prisonyfy.warp")) {
            plugin.texts().send(s, "no-permission");
            return;
        }
        if (args.length == 0) {
            list(s);
            return;
        }
        Point p = warps.get(args[0].toLowerCase(Locale.ROOT));
        if (p == null || !canUse(s, p)) {
            fail(s, "unknown-warp", "name", args[0]);
            return;
        }
        Player target;
        if (args.length > 1 && s.hasPermission("prisonyfy.warp.manage")) {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                plugin.texts().send(s, "player-not-found", "player", args[1]);
                return;
            }
        } else if (s instanceof Player pl) {
            target = pl;
        } else {
            plugin.texts().send(s, "only-players");
            return;
        }
        Location l = p.location();
        if (l == null) {
            fail(s, "world-not-loaded", "name", p.name(), "world", p.world());
            return;
        }
        if (target != s) {
            send(s, "sent-other", "name", p.name(), "player", target.getName());
            finish(target, l, p.name());
        } else {
            teleport(target, l, p.name());
        }
    }

    private void list(CommandSender s) {
        List<Point> visible = new ArrayList<>();
        for (Point p : warps.values()) {
            if (canUse(s, p)) {
                visible.add(p);
            }
        }
        if (visible.isEmpty()) {
            send(s, "list-empty");
            return;
        }
        send(s, "list-header", "count", String.valueOf(visible.size()));
        StringBuilder sb = new StringBuilder();
        String sep = texts.raw("messages.list-separator");
        for (int i = 0; i < visible.size(); i++) {
            Point p = visible.get(i);
            if (i > 0) {
                sb.append(sep);
            }
            sb.append(Fx.fill(texts.raw("messages.list-entry"), "name", p.name(), "world", p.world(), "coords", p.coords()));
        }
        s.sendMessage(Fx.parse(sb.toString()));
    }

    private void setSpawn(CommandSender s, String[] args) throws Exception {
        if (!s.hasPermission("prisonyfy.spawn.manage")) {
            plugin.texts().send(s, "no-permission");
            return;
        }
        Point p = pointFrom(s, SPAWN_KEY, args, 0);
        if (p == null) {
            send(s, "usage-setspawn-console");
            return;
        }
        store("spawn", p);
        spawn = p;
        Location l = p.location();
        if (l != null && y().getBoolean("spawn.set-world-spawn", true)) {
            l.getWorld().setSpawnLocation(l);
        }
        send(s, "spawn-set", "world", p.world(), "coords", p.coords());
        if (s instanceof Player pl) {
            Fx.sound(pl, y().getString("sounds.success"));
        }
    }

    private void spawnCmd(CommandSender s, String[] args) {
        if (!s.hasPermission("prisonyfy.spawn")) {
            plugin.texts().send(s, "no-permission");
            return;
        }
        Location l = spawn();
        if (l == null) {
            fail(s, "no-spawn");
            return;
        }
        String display = texts.raw("messages.spawn-name");
        if (args.length > 0 && s.hasPermission("prisonyfy.spawn.manage")) {
            Player t = Bukkit.getPlayerExact(args[0]);
            if (t == null) {
                plugin.texts().send(s, "player-not-found", "player", args[0]);
                return;
            }
            finish(t, l, display);
            send(s, "sent-other", "name", display, "player", t.getName());
            return;
        }
        if (!(s instanceof Player p)) {
            plugin.texts().send(s, "only-players");
            return;
        }
        teleport(p, l, display);
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        String c = command.getName().toLowerCase(Locale.ROOT);
        List<String> names = warps.values().stream().filter(p -> canUse(sender, p)).map(Point::name).toList();
        List<String> players = Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        switch (c) {
            case "warp" -> {
                if (args.length == 1) {
                    return Fx.filter(names, args[0]);
                }
                if (args.length == 2 && sender.hasPermission("prisonyfy.warp.manage")) {
                    return Fx.filter(players, args[1]);
                }
            }
            case "delwarp" -> {
                if (args.length == 1 && sender.hasPermission("prisonyfy.warp.manage")) {
                    return Fx.filter(names, args[0]);
                }
            }
            case "setwarp" -> {
                if (!sender.hasPermission("prisonyfy.warp.manage")) {
                    return List.of();
                }
                if (args.length == 1) {
                    return Fx.filter(names, args[0]);
                }
                if (args.length == 2 && !(sender instanceof Player)) {
                    return Fx.filter(Bukkit.getWorlds().stream().map(w -> w.getName()).toList(), args[1]);
                }
            }
            case "spawn" -> {
                if (args.length == 1 && sender.hasPermission("prisonyfy.spawn.manage")) {
                    return Fx.filter(players, args[0]);
                }
            }
            case "setspawn" -> {
                if (args.length == 1 && !(sender instanceof Player) && sender.hasPermission("prisonyfy.spawn.manage")) {
                    return Fx.filter(Bukkit.getWorlds().stream().map(w -> w.getName()).toList(), args[0]);
                }
            }
            default -> {
            }
        }
        return List.of();
    }
}
