package dev.tearsmilk.prisonyfy.worlds;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.hud.Fx;
import dev.tearsmilk.prisonyfy.warps.WarpsModule;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;

public final class WorldsModule implements Module, TabExecutor {

    public record Known(String name, GenType type, World.Environment environment, boolean autoload) {
    }

    private static final List<String> SUBS = List.of("create", "import", "load", "tp", "list", "unload", "setspawn");

    private final PrisonyfyPlugin plugin;
    private final Map<String, Known> known = new LinkedHashMap<>();
    private ConfigFile file;
    private Texts texts;

    public WorldsModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "worlds";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "worlds.yml");
        texts = new Texts(file);
        plugin.db().schema("CREATE TABLE IF NOT EXISTS worlds (name TEXT PRIMARY KEY COLLATE NOCASE, generator TEXT NOT NULL, environment TEXT NOT NULL, autoload INTEGER NOT NULL DEFAULT 1, created_at INTEGER NOT NULL)");
        loadKnown();
        for (Known k : List.copyOf(known.values())) {
            if (!k.autoload()) {
                continue;
            }
            try {
                World w = load(k);
                if (w != null) {
                    plugin.getLogger().info("Мир " + k.name() + " загружен (" + k.type().id() + ")");
                }
            } catch (Exception e) {
                plugin.getLogger().log(Level.SEVERE, "Не удалось загрузить мир " + k.name() + ": " + e.getMessage(), e);
            }
        }
        plugin.bind("world", this);
    }

    @Override
    public void reload() {
        file.load();
        for (Known k : known.values()) {
            World w = Bukkit.getWorld(k.name());
            if (w != null) {
                applyRules(w, k.type());
            }
        }
    }

    private void loadKnown() throws Exception {
        known.clear();
        for (Known k : plugin.db().query("SELECT name, generator, environment, autoload FROM worlds ORDER BY created_at", rs -> new Known(
                rs.getString(1),
                GenType.parse(rs.getString(2)) == null ? GenType.NORMAL : GenType.parse(rs.getString(2)),
                env(rs.getString(3)) == null ? World.Environment.NORMAL : env(rs.getString(3)),
                rs.getInt(4) != 0))) {
            known.put(k.name().toLowerCase(Locale.ROOT), k);
        }
    }

    public Map<String, Known> known() {
        return known;
    }

    private static World.Environment env(String s) {
        if (s == null) {
            return null;
        }
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "normal", "overworld" -> World.Environment.NORMAL;
            case "nether", "the_nether" -> World.Environment.NETHER;
            case "end", "the_end" -> World.Environment.THE_END;
            default -> null;
        };
    }

    private static String envId(World.Environment e) {
        return switch (e) {
            case NETHER -> "nether";
            case THE_END -> "end";
            default -> "normal";
        };
    }

    private VoidGenerator voidGenerator() {
        Material center = Material.matchMaterial(file.yaml().getString("void.platform-center", "BEDROCK"));
        Material plat = Material.matchMaterial(file.yaml().getString("void.platform-block", "GLASS"));
        return new VoidGenerator(center, plat, file.yaml().getInt("void.platform-radius", 2));
    }

    private WorldCreator creator(String name, GenType type, World.Environment environment) {
        WorldCreator c = new WorldCreator(name).environment(environment);
        switch (type) {
            case VOID -> c.generator(voidGenerator()).generateStructures(false);
            case FLAT -> c.type(WorldType.FLAT).generateStructures(false);
            default -> {
            }
        }
        return c;
    }

    private World load(Known k) {
        World w = Bukkit.getWorld(k.name());
        if (w != null) {
            return w;
        }
        File folder = new File(Bukkit.getWorldContainer(), k.name());
        if (!WorldFolders.isWorldFolder(folder) && !WorldFolders.isDimension(Bukkit.getWorldContainer(), k.name())) {
            plugin.getLogger().warning("Папка мира " + k.name() + " не найдена, пропускаю");
            return null;
        }
        w = creator(k.name(), k.type(), k.environment()).createWorld();
        if (w != null) {
            applyRules(w, k.type());
        }
        return w;
    }

    @SuppressWarnings("unchecked")
    private void applyRules(World w, GenType type) {
        ConfigurationSection rules = file.yaml().getConfigurationSection("types." + type.id() + ".game-rules");
        if (rules != null) {
            for (String key : rules.getKeys(false)) {
                GameRule<?> rule = null;
                NamespacedKey nk = NamespacedKey.fromString(key.toLowerCase(Locale.ROOT));
                if (nk != null) {
                    rule = Registry.GAME_RULE.get(nk);
                }
                if (rule == null) {
                    NamespacedKey snake = NamespacedKey.fromString(key.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT));
                    rule = snake == null ? null : Registry.GAME_RULE.get(snake);
                }
                if (rule == null) {
                    plugin.getLogger().warning("worlds.yml: неизвестное правило игры " + key);
                    continue;
                }
                Object v = rules.get(key);
                try {
                    if (rule.getType() == Boolean.class) {
                        w.setGameRule((GameRule<Boolean>) rule, Boolean.parseBoolean(String.valueOf(v)));
                    } else if (rule.getType() == Integer.class) {
                        w.setGameRule((GameRule<Integer>) rule, Integer.parseInt(String.valueOf(v)));
                    }
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("worlds.yml: неверное значение " + key + ": " + v);
                }
            }
        }
        long time = file.yaml().getLong("types." + type.id() + ".time", -1);
        if (time >= 0) {
            w.setTime(time);
        }
    }

    private void save(Known k) {
        try {
            plugin.db().update("INSERT INTO worlds (name, generator, environment, autoload, created_at) VALUES (?, ?, ?, ?, ?) "
                            + "ON CONFLICT(name) DO UPDATE SET generator = excluded.generator, environment = excluded.environment, autoload = excluded.autoload",
                    k.name(), k.type().id(), envId(k.environment()), k.autoload() ? 1 : 0, System.currentTimeMillis());
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Не удалось сохранить мир " + k.name() + ": " + e.getMessage());
        }
        known.put(k.name().toLowerCase(Locale.ROOT), k);
    }

    private void send(CommandSender s, String key, String... vars) {
        Fx.send(plugin, texts, s, "messages." + key, vars);
    }

    private void fail(CommandSender s, String key, String... vars) {
        send(s, key, vars);
        if (s instanceof Player p) {
            Fx.sound(p, file.yaml().getString("sounds.fail"));
        }
    }

    private void ok(CommandSender s, String key, String... vars) {
        send(s, key, vars);
        if (s instanceof Player p) {
            Fx.sound(p, file.yaml().getString("sounds.success"));
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.world")) {
            plugin.texts().send(sender, "no-permission");
            return true;
        }
        if (args.length == 0) {
            send(sender, "help", "label", label);
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "create" -> create(sender, args);
            case "import" -> importWorld(sender, args);
            case "load" -> loadCmd(sender, args);
            case "tp" -> tp(sender, args);
            case "list" -> list(sender);
            case "unload" -> unload(sender, args);
            case "setspawn" -> setSpawn(sender);
            default -> send(sender, "help", "label", label);
        }
        return true;
    }

    private void create(CommandSender s, String[] args) {
        if (args.length < 2) {
            send(s, "usage-create");
            return;
        }
        String name = args[1];
        GenType type = args.length > 2 ? GenType.parse(args[2]) : GenType.VOID;
        World.Environment environment = args.length > 3 ? env(args[3]) : World.Environment.NORMAL;
        if (type == null || environment == null) {
            send(s, "usage-create");
            return;
        }
        if (!WorldFolders.validName(name)) {
            fail(s, "invalid-name", "name", name);
            return;
        }
        if (Bukkit.getWorld(name) != null || known.containsKey(name.toLowerCase(Locale.ROOT))) {
            fail(s, "already-exists", "name", name);
            return;
        }
        if (new File(Bukkit.getWorldContainer(), name).exists()) {
            fail(s, "folder-exists", "name", name);
            return;
        }
        send(s, "creating", "name", name, "type", type.id());
        World w;
        try {
            w = creator(name, type, environment).createWorld();
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Ошибка создания мира " + name, e);
            w = null;
        }
        if (w == null) {
            fail(s, "create-failed", "name", name);
            return;
        }
        if (type == GenType.VOID) {
            w.setSpawnLocation(new Location(w, 0.5, VoidGenerator.PLATFORM_Y + 1, 0.5));
        }
        applyRules(w, type);
        save(new Known(w.getName(), type, environment, true));
        ok(s, "created", "name", w.getName(), "type", type.id());
    }

    private void importWorld(CommandSender s, String[] args) {
        if (args.length < 2) {
            send(s, "usage-import");
            return;
        }
        String name = args[1];
        GenType type = args.length > 2 ? GenType.parse(args[2]) : GenType.parse(file.yaml().getString("import-generator", "void"));
        World.Environment environment = args.length > 3 ? env(args[3]) : World.Environment.NORMAL;
        if (type == null || environment == null) {
            send(s, "usage-import");
            return;
        }
        if (!WorldFolders.validName(name)) {
            fail(s, "invalid-name", "name", name);
            return;
        }
        if (Bukkit.getWorld(name) != null) {
            fail(s, "already-loaded", "name", name);
            return;
        }
        if (known.containsKey(name.toLowerCase(Locale.ROOT))) {
            fail(s, "already-known", "name", name);
            return;
        }
        File folder = new File(Bukkit.getWorldContainer(), name);
        if (!folder.isDirectory()) {
            fail(s, "folder-missing", "name", name);
            return;
        }
        if (!WorldFolders.isWorldFolder(folder)) {
            fail(s, "not-a-world", "name", name);
            return;
        }
        send(s, "importing", "name", name);
        World w;
        try {
            w = creator(name, type, environment).createWorld();
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Ошибка импорта мира " + name, e);
            w = null;
        }
        if (w == null) {
            fail(s, "import-failed", "name", name);
            return;
        }
        applyRules(w, type);
        save(new Known(w.getName(), type, environment, true));
        ok(s, "imported", "name", w.getName(), "type", type.id());
    }

    private void loadCmd(CommandSender s, String[] args) {
        if (args.length < 2) {
            send(s, "usage-load");
            return;
        }
        Known k = known.get(args[1].toLowerCase(Locale.ROOT));
        if (k == null) {
            fail(s, "unknown-world", "name", args[1]);
            return;
        }
        if (Bukkit.getWorld(k.name()) != null) {
            fail(s, "already-loaded", "name", k.name());
            return;
        }
        World w = load(k);
        if (w == null) {
            fail(s, "folder-missing", "name", k.name());
            return;
        }
        save(new Known(k.name(), k.type(), k.environment(), true));
        ok(s, "loaded", "name", k.name());
    }

    private void tp(CommandSender s, String[] args) {
        if (args.length < 2) {
            send(s, "usage-tp");
            return;
        }
        World w = Bukkit.getWorld(args[1]);
        if (w == null) {
            Known k = known.get(args[1].toLowerCase(Locale.ROOT));
            if (k != null) {
                w = load(k);
                if (w != null) {
                    save(new Known(k.name(), k.type(), k.environment(), true));
                }
            }
        }
        if (w == null) {
            fail(s, "unknown-world", "name", args[1]);
            return;
        }
        Player target;
        if (args.length > 2) {
            target = Bukkit.getPlayerExact(args[2]);
            if (target == null) {
                plugin.texts().send(s, "player-not-found", "player", args[2]);
                return;
            }
        } else if (s instanceof Player p) {
            target = p;
        } else {
            plugin.texts().send(s, "only-players");
            return;
        }
        String worldName = w.getName();
        target.teleportAsync(w.getSpawnLocation()).thenAccept(done -> {
            if (!done) {
                return;
            }
            Fx.sound(target, file.yaml().getString("sounds.teleport"));
            send(target, "teleported", "name", worldName);
            if (target != s) {
                send(s, "teleported-other", "name", worldName, "player", target.getName());
            }
        });
    }

    private void list(CommandSender s) {
        send(s, "list-header");
        for (World w : Bukkit.getWorlds()) {
            Known k = known.get(w.getName().toLowerCase(Locale.ROOT));
            String type = k == null ? texts.raw("messages.type-server") : texts.raw("messages.type-" + k.type().id());
            send(s, "list-loaded", "name", w.getName(), "type", type, "env", envId(w.getEnvironment()),
                    "players", String.valueOf(w.getPlayers().size()));
        }
        for (Known k : known.values()) {
            if (Bukkit.getWorld(k.name()) == null) {
                send(s, "list-unloaded", "name", k.name(), "type", texts.raw("messages.type-" + k.type().id()));
            }
        }
        List<String> exclude = new ArrayList<>(known.keySet());
        for (World w : Bukkit.getWorlds()) {
            exclude.add(w.getName());
        }
        for (String f : WorldFolders.scan(Bukkit.getWorldContainer(), exclude)) {
            send(s, "list-folder", "name", f);
        }
    }

    private void unload(CommandSender s, String[] args) {
        if (args.length < 2) {
            send(s, "usage-unload");
            return;
        }
        World w = Bukkit.getWorld(args[1]);
        if (w == null) {
            fail(s, "not-loaded", "name", args[1]);
            return;
        }
        World main = Bukkit.getWorlds().get(0);
        if (w.equals(main)) {
            fail(s, "cannot-unload-main", "name", w.getName());
            return;
        }
        Location fallback = main.getSpawnLocation();
        WarpsModule warps = plugin.module(WarpsModule.class);
        if (warps != null && warps.spawn() != null && !w.equals(warps.spawn().getWorld())) {
            fallback = warps.spawn();
        }
        for (Player p : List.copyOf(w.getPlayers())) {
            p.teleport(fallback);
            send(p, "moved-out", "name", w.getName());
        }
        String name = w.getName();
        if (!Bukkit.unloadWorld(w, true)) {
            fail(s, "unload-failed", "name", name);
            return;
        }
        Known k = known.get(name.toLowerCase(Locale.ROOT));
        if (k != null) {
            save(new Known(k.name(), k.type(), k.environment(), false));
        }
        ok(s, "unloaded", "name", name);
    }

    private void setSpawn(CommandSender s) {
        if (!(s instanceof Player p)) {
            plugin.texts().send(s, "only-players");
            return;
        }
        Location l = p.getLocation();
        p.getWorld().setSpawnLocation(l);
        ok(s, "spawn-set", "name", p.getWorld().getName(),
                "x", String.valueOf(l.getBlockX()), "y", String.valueOf(l.getBlockY()), "z", String.valueOf(l.getBlockZ()));
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.world")) {
            return List.of();
        }
        if (args.length == 1) {
            return Fx.filter(SUBS, args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        List<String> types = List.of("void", "normal", "flat");
        List<String> envs = List.of("normal", "nether", "end");
        if (args.length == 2) {
            return switch (sub) {
                case "tp" -> {
                    List<String> l = new ArrayList<>();
                    Bukkit.getWorlds().forEach(w -> l.add(w.getName()));
                    known.values().forEach(k -> {
                        if (!l.contains(k.name())) {
                            l.add(k.name());
                        }
                    });
                    yield Fx.filter(l, args[1]);
                }
                case "unload" -> Fx.filter(Bukkit.getWorlds().stream().skip(1).map(World::getName).toList(), args[1]);
                case "load" -> Fx.filter(known.values().stream().filter(k -> Bukkit.getWorld(k.name()) == null).map(Known::name).toList(), args[1]);
                case "import" -> {
                    List<String> exclude = new ArrayList<>(known.keySet());
                    Bukkit.getWorlds().forEach(w -> exclude.add(w.getName()));
                    yield Fx.filter(WorldFolders.scan(Bukkit.getWorldContainer(), exclude), args[1]);
                }
                case "create" -> List.of("<name>");
                default -> List.of();
            };
        }
        if (args.length == 3) {
            return switch (sub) {
                case "create", "import" -> Fx.filter(types, args[2]);
                case "tp" -> Fx.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[2]);
                default -> List.of();
            };
        }
        if (args.length == 4 && (sub.equals("create") || sub.equals("import"))) {
            return Fx.filter(envs, args[3]);
        }
        return List.of();
    }
}
