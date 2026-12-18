package dev.tearsmilk.prisonyfy.portals;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.Lang;
import dev.tearsmilk.prisonyfy.hud.Fx;
import dev.tearsmilk.prisonyfy.regions.Cuboid;
import dev.tearsmilk.prisonyfy.regions.RegionsModule;
import dev.tearsmilk.prisonyfy.warps.Point;
import dev.tearsmilk.prisonyfy.warps.WarpsModule;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.entity.EntityPortalEnterEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class PortalsModule implements Module, TabExecutor, Listener {

    private static final class Portal {
        final String id;
        Cuboid box;
        String dest;
        String particle;

        Portal(String id, Cuboid box, String dest, String particle) {
            this.id = id;
            this.box = box;
            this.dest = dest;
            this.particle = particle;
        }
    }

    private final PrisonyfyPlugin plugin;
    private final Map<String, Portal> portals = new LinkedHashMap<>();
    private final Map<UUID, Long> cooldown = new HashMap<>();
    private final Map<UUID, String> inside = new HashMap<>();
    private ConfigFile file;
    private Lang lang;
    private BukkitTask task;

    public PortalsModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "portals";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "portals.yml");
        lang = new Lang(plugin, file);
        plugin.db().schema("CREATE TABLE IF NOT EXISTS portals (id TEXT PRIMARY KEY, world TEXT NOT NULL, "
                + "x1 INTEGER NOT NULL, y1 INTEGER NOT NULL, z1 INTEGER NOT NULL, x2 INTEGER NOT NULL, y2 INTEGER NOT NULL, z2 INTEGER NOT NULL, "
                + "dest TEXT NOT NULL, particle TEXT)");
        portals.clear();
        plugin.db().query("SELECT id, world, x1, y1, z1, x2, y2, z2, dest, particle FROM portals", rs -> {
            String id = rs.getString(1);
            portals.put(id, new Portal(id, Cuboid.of(rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5),
                    rs.getInt(6), rs.getInt(7), rs.getInt(8)), rs.getString(9), rs.getString(10)));
            return null;
        });
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.bind("portal", this);
        schedule();
        plugin.getLogger().info("Порталов загружено: " + portals.size());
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
    }

    private void schedule() {
        if (task != null) {
            task.cancel();
        }
        long period = Math.max(2, file.yaml().getLong("settings.particle-period", 5));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::particles, 20L, period);
    }

    private Portal at(Location l) {
        String w = l.getWorld().getName();
        for (Portal p : portals.values()) {
            if (p.box.contains(w, l.getX(), l.getY(), l.getZ())) {
                return p;
            }
        }
        return null;
    }

    private Portal atBlock(String w, int x, int y, int z) {
        for (Portal p : portals.values()) {
            if (p.box.contains(w, x, y, z)) {
                return p;
            }
        }
        return null;
    }

    private void particles() {
        double range = file.yaml().getDouble("settings.particle-range", 48);
        double density = file.yaml().getDouble("settings.particle-density", 1.5);
        int max = file.yaml().getInt("settings.particle-max", 60);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (Portal p : portals.values()) {
            if (p.particle == null || p.particle.isBlank() || p.particle.equalsIgnoreCase("off")) {
                continue;
            }
            World w = Bukkit.getWorld(p.box.world());
            if (w == null) {
                continue;
            }
            Location center = new Location(w, (p.box.minX() + p.box.maxX() + 1) / 2.0,
                    (p.box.minY() + p.box.maxY() + 1) / 2.0, (p.box.minZ() + p.box.maxZ() + 1) / 2.0);
            List<Player> viewers = new ArrayList<>();
            for (Player pl : w.getPlayers()) {
                if (pl.getLocation().distanceSquared(center) <= range * range) {
                    viewers.add(pl);
                }
            }
            if (viewers.isEmpty()) {
                continue;
            }
            Spec spec = spec(p.particle);
            if (spec == null) {
                continue;
            }
            int count = (int) Math.min(max, Math.max(4, p.box.volume() * density));
            for (int i = 0; i < count; i++) {
                double x = p.box.minX() + r.nextDouble() * p.box.sizeX();
                double y = p.box.minY() + r.nextDouble() * p.box.sizeY();
                double z = p.box.minZ() + r.nextDouble() * p.box.sizeZ();
                for (Player pl : viewers) {
                    pl.spawnParticle(spec.type, x, y, z, 1, 0, 0, 0, spec.speed, spec.data);
                }
            }
        }
    }

    private record Spec(Particle type, Object data, double speed) {
    }

    private Spec spec(String raw) {
        String[] parts = raw.split(":", 2);
        Particle type;
        try {
            type = Particle.valueOf(parts[0].toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
        Class<?> need = type.getDataType();
        if (need == Void.class) {
            return new Spec(type, null, 0.02);
        }
        Color color = Color.fromRGB(0xB388FF);
        if (parts.length > 1) {
            try {
                color = Color.fromRGB(Integer.parseInt(parts[1].replace("#", ""), 16));
            } catch (NumberFormatException ignored) {
            }
        }
        if (need == Particle.DustOptions.class) {
            return new Spec(type, new Particle.DustOptions(color, 1.0f), 0);
        }
        if (need == Color.class) {
            return new Spec(type, color, 0);
        }
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        if (e.getFrom().getBlockX() == to.getBlockX() && e.getFrom().getBlockY() == to.getBlockY()
                && e.getFrom().getBlockZ() == to.getBlockZ() && e.getFrom().getWorld() == to.getWorld()) {
            return;
        }
        Player pl = e.getPlayer();
        Portal p = at(to);
        if (p == null) {
            inside.remove(pl.getUniqueId());
            return;
        }
        if (p.id.equals(inside.get(pl.getUniqueId()))) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = cooldown.get(pl.getUniqueId());
        if (last != null && now - last < file.yaml().getLong("settings.cooldown-ms", 1500)) {
            return;
        }
        cooldown.put(pl.getUniqueId(), now);
        inside.put(pl.getUniqueId(), p.id);
        Bukkit.getScheduler().runTask(plugin, () -> use(pl, p));
    }

    private void use(Player pl, Portal p) {
        if (!pl.isOnline()) {
            return;
        }
        String dest = p.dest;
        if (dest.toLowerCase(Locale.ROOT).startsWith("cmd:")) {
            pl.performCommand(dest.substring(4).trim().replaceFirst("^/", "").replace("<player>", pl.getName()));
            return;
        }
        WarpsModule w = plugin.module(WarpsModule.class);
        Location target = null;
        String display = dest;
        if (w != null) {
            if (dest.equalsIgnoreCase("spawn")) {
                target = w.spawn();
                display = lang.raw("spawn-name");
            } else {
                String name = dest.toLowerCase(Locale.ROOT).startsWith("warp:") ? dest.substring(5) : dest;
                Point pt = w.warps().get(name.toLowerCase(Locale.ROOT));
                if (pt == null) {
                    pt = w.warps().get(name);
                }
                if (pt != null) {
                    target = pt.location();
                    display = name;
                }
            }
        }
        if (target == null || target.getWorld() == null) {
            lang.fail(pl, "broken", "dest", dest);
            pushBack(pl, p);
            return;
        }
        pl.teleport(target);
        inside.put(pl.getUniqueId(), "");
        lang.sound(pl, "teleport");
        lang.actionbar(pl, "teleported", "dest", display);
    }

    private void pushBack(Player pl, Portal p) {
        Location l = pl.getLocation();
        double cx = (p.box.minX() + p.box.maxX() + 1) / 2.0;
        double cz = (p.box.minZ() + p.box.maxZ() + 1) / 2.0;
        org.bukkit.util.Vector v = new org.bukkit.util.Vector(l.getX() - cx, 0.3, l.getZ() - cz);
        if (v.lengthSquared() < 0.01) {
            v = l.getDirection().multiply(-1).setY(0.3);
        }
        pl.setVelocity(v.normalize().multiply(0.6));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        cooldown.remove(e.getPlayer().getUniqueId());
        inside.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void onVanillaPortal(PlayerPortalEvent e) {
        if (at(e.getFrom()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPortalEnter(EntityPortalEnterEvent e) {
        if (!(e.getEntity() instanceof Player) && at(e.getLocation()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPhysics(BlockPhysicsEvent e) {
        Material t = e.getBlock().getType();
        if (t != Material.NETHER_PORTAL && t != Material.END_GATEWAY && t != Material.END_PORTAL) {
            return;
        }
        if (atBlock(e.getBlock().getWorld().getName(), e.getBlock().getX(), e.getBlock().getY(), e.getBlock().getZ()) != null) {
            e.setCancelled(true);
        }
    }

    private void save(Portal p) {
        plugin.db().updateAsync("INSERT OR REPLACE INTO portals (id, world, x1, y1, z1, x2, y2, z2, dest, particle) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                p.id, p.box.world(), p.box.minX(), p.box.minY(), p.box.minZ(), p.box.maxX(), p.box.maxY(), p.box.maxZ(), p.dest, p.particle);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.portal.admin")) {
            lang.noPermission(sender);
            return true;
        }
        if (args.length == 0) {
            lang.send(sender, "help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "create", "redefine" -> {
                if (!(sender instanceof Player pl)) {
                    lang.onlyPlayers(sender);
                    return true;
                }
                if (args.length < (sub.equals("create") ? 3 : 2)) {
                    lang.fail(sender, "usage-" + sub);
                    return true;
                }
                String id = args[1].toLowerCase(Locale.ROOT);
                if (!id.matches("[a-z0-9_-]{1,32}")) {
                    lang.fail(sender, "invalid-id", "id", args[1]);
                    return true;
                }
                RegionsModule rg = plugin.module(RegionsModule.class);
                Cuboid c = rg == null ? null : rg.selection(pl);
                if (c == null) {
                    lang.fail(sender, "no-selection");
                    return true;
                }
                if (c.volume() > file.yaml().getLong("settings.max-volume", 4096)) {
                    lang.fail(sender, "too-big", "max", String.valueOf(file.yaml().getLong("settings.max-volume", 4096)));
                    return true;
                }
                Portal p = portals.get(id);
                if (sub.equals("create")) {
                    if (p != null) {
                        lang.fail(sender, "exists", "id", id);
                        return true;
                    }
                    p = new Portal(id, c, String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)),
                            file.yaml().getString("settings.default-particle", "PORTAL"));
                    portals.put(id, p);
                } else {
                    if (p == null) {
                        lang.fail(sender, "not-found", "id", id);
                        return true;
                    }
                    p.box = c;
                }
                save(p);
                lang.ok(sender, sub.equals("create") ? "created" : "redefined", "id", id, "dest", p.dest,
                        "size", c.sizeX() + "x" + c.sizeY() + "x" + c.sizeZ());
            }
            case "dest" -> {
                if (args.length < 3) {
                    lang.fail(sender, "usage-dest");
                    return true;
                }
                Portal p = portals.get(args[1].toLowerCase(Locale.ROOT));
                if (p == null) {
                    lang.fail(sender, "not-found", "id", args[1]);
                    return true;
                }
                p.dest = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length));
                save(p);
                lang.ok(sender, "dest-set", "id", p.id, "dest", p.dest);
            }
            case "particle" -> {
                if (args.length < 3) {
                    lang.fail(sender, "usage-particle");
                    return true;
                }
                Portal p = portals.get(args[1].toLowerCase(Locale.ROOT));
                if (p == null) {
                    lang.fail(sender, "not-found", "id", args[1]);
                    return true;
                }
                String v = args[2];
                if (!v.equalsIgnoreCase("off") && spec(v) == null) {
                    lang.fail(sender, "bad-particle", "particle", v);
                    return true;
                }
                p.particle = v.toUpperCase(Locale.ROOT);
                save(p);
                lang.ok(sender, "particle-set", "id", p.id, "particle", p.particle);
            }
            case "remove", "delete" -> {
                if (args.length < 2) {
                    lang.fail(sender, "usage-remove");
                    return true;
                }
                Portal p = portals.remove(args[1].toLowerCase(Locale.ROOT));
                if (p == null) {
                    lang.fail(sender, "not-found", "id", args[1]);
                    return true;
                }
                plugin.db().updateAsync("DELETE FROM portals WHERE id = ?", p.id);
                lang.ok(sender, "removed", "id", p.id);
            }
            case "list" -> {
                if (portals.isEmpty()) {
                    lang.send(sender, "list-empty");
                    return true;
                }
                lang.send(sender, "list-header");
                for (Portal p : portals.values()) {
                    lang.send(sender, "list-line", "id", p.id, "dest", p.dest, "particle", p.particle == null ? "OFF" : p.particle,
                            "where", p.box.world() + " " + p.box.minX() + " " + p.box.minY() + " " + p.box.minZ()
                                    + " -> " + p.box.maxX() + " " + p.box.maxY() + " " + p.box.maxZ());
                }
            }
            case "tp" -> {
                if (!(sender instanceof Player pl) || args.length < 2) {
                    lang.fail(sender, "usage-tp");
                    return true;
                }
                Portal p = portals.get(args[1].toLowerCase(Locale.ROOT));
                if (p == null) {
                    lang.fail(sender, "not-found", "id", args[1]);
                    return true;
                }
                World w = Bukkit.getWorld(p.box.world());
                if (w != null) {
                    inside.put(pl.getUniqueId(), p.id);
                    pl.teleport(new Location(w, (p.box.minX() + p.box.maxX() + 1) / 2.0, p.box.maxY() + 1.0,
                            (p.box.minZ() + p.box.maxZ() + 1) / 2.0, pl.getLocation().getYaw(), pl.getLocation().getPitch()));
                }
            }
            default -> lang.send(sender, "help");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.portal.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            return Lang.filter(List.of("create", "redefine", "dest", "particle", "remove", "list", "tp"), args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && !sub.equals("create") && !sub.equals("list")) {
            return Lang.filter(portals.keySet(), args[1]);
        }
        if (args.length == 3 && (sub.equals("create") || sub.equals("dest"))) {
            List<String> opts = new ArrayList<>();
            opts.add("spawn");
            WarpsModule w = plugin.module(WarpsModule.class);
            if (w != null) {
                opts.addAll(w.warps().keySet());
            }
            opts.add("cmd:");
            return Lang.filter(opts, args[2]);
        }
        if (args.length == 3 && sub.equals("particle")) {
            List<String> opts = new ArrayList<>(List.of("off", "PORTAL", "REVERSE_PORTAL", "END_ROD", "ENCHANT", "WITCH",
                    "SOUL_FIRE_FLAME", "FLAME", "HAPPY_VILLAGER", "TOTEM_OF_UNDYING", "GLOW", "DUST:#B388FF"));
            return Lang.filter(opts, args[2]);
        }
        return List.of();
    }
}
