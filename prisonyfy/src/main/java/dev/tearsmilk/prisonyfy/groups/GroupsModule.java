package dev.tearsmilk.prisonyfy.groups;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Durations;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.hud.Fx;
import org.bukkit.Bukkit;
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
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;

public final class GroupsModule implements Module, TabExecutor, Listener {

    public record Membership(String group, Long expiresAt) {
        public boolean expired(long now) {
            return expiresAt != null && expiresAt <= now;
        }
    }

    private record Target(UUID uuid, String name) {
    }

    private static final String NODE = "prisonyfy.internal.player.";
    private static final List<String> SUBS = List.of("add", "set", "take", "info", "list", "reload");

    private final PrisonyfyPlugin plugin;
    private final Map<String, GroupDef> groups = new LinkedHashMap<>();
    private final Map<UUID, List<Membership>> cache = new ConcurrentHashMap<>();
    private final Map<UUID, PermissionAttachment> attachments = new HashMap<>();
    private final List<Consumer<Player>> changeListeners = new ArrayList<>();
    private ConfigFile file;
    private Texts texts;
    private String defaultGroup = "default";
    private BukkitTask task;

    public GroupsModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "groups";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "groups.yml");
        texts = new Texts(file);
        plugin.db().schema(
                "CREATE TABLE IF NOT EXISTS group_players (uuid TEXT PRIMARY KEY, name TEXT NOT NULL, name_lower TEXT NOT NULL)",
                "CREATE INDEX IF NOT EXISTS group_players_name ON group_players (name_lower)",
                "CREATE TABLE IF NOT EXISTS group_members (uuid TEXT NOT NULL, grp TEXT NOT NULL, expires_at INTEGER, PRIMARY KEY (uuid, grp))");
        loadGroups();
        registerPlaceholders();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.bind("group", this);
        for (Player p : Bukkit.getOnlinePlayers()) {
            cache.put(p.getUniqueId(), loadMemberships(p.getUniqueId()));
            apply(p);
        }
        startTask();
    }

    @Override
    public void reload() {
        file.load();
        loadGroups();
        startTask();
        for (Player p : Bukkit.getOnlinePlayers()) {
            apply(p);
        }
    }

    @Override
    public void disable() {
        if (task != null) {
            task.cancel();
        }
        HandlerList.unregisterAll(this);
        for (Player p : Bukkit.getOnlinePlayers()) {
            detach(p);
        }
    }

    public void onChange(Consumer<Player> listener) {
        changeListeners.add(listener);
    }

    private void loadGroups() {
        groups.clear();
        defaultGroup = file.yaml().getString("default-group", "default").toLowerCase(Locale.ROOT);
        ConfigurationSection s = file.yaml().getConfigurationSection("groups");
        if (s != null) {
            for (String key : s.getKeys(false)) {
                GroupDef d = GroupDef.of(key, s.getConfigurationSection(key));
                groups.put(d.name(), d);
            }
        }
        groups.computeIfAbsent(defaultGroup, k -> GroupDef.of(k, null));
    }

    private void startTask() {
        if (task != null) {
            task.cancel();
        }
        long period = Math.max(1, file.yaml().getLong("expiry-check-seconds", 10)) * 20L;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::checkExpiry, period, period);
    }

    private void registerPlaceholders() {
        plugin.placeholders().register("group", this::primaryGroup);
        plugin.placeholders().register("group_display", p -> primaryDef(p).display());
        plugin.placeholders().register("prefix", this::prefix);
        plugin.placeholders().register("suffix", this::suffix);
        plugin.placeholders().register("chat_color", p -> primaryDef(p).chatColor());
        plugin.placeholders().register("group_weight", p -> String.valueOf(weight(p)));
        plugin.placeholders().register("group_expire", this::expireText);
    }

    public Map<String, GroupDef> groups() {
        return groups;
    }

    public GroupDef group(String name) {
        return name == null ? null : groups.get(name.toLowerCase(Locale.ROOT));
    }

    private List<String> names(List<Membership> list) {
        List<String> out = new ArrayList<>();
        out.add(defaultGroup);
        long now = System.currentTimeMillis();
        for (Membership m : list) {
            if (!m.expired(now)) {
                out.add(m.group());
            }
        }
        return out;
    }

    public List<Membership> memberships(Player p) {
        return cache.getOrDefault(p.getUniqueId(), List.of());
    }

    public GroupDef primaryDef(Player p) {
        GroupDef d = PermissionResolver.primary(groups, names(memberships(p)), defaultGroup);
        return d == null ? GroupDef.of(defaultGroup, null) : d;
    }

    public String primaryGroup(Player p) {
        return primaryDef(p).name();
    }

    public String prefix(Player p) {
        return primaryDef(p).prefix();
    }

    public String suffix(Player p) {
        return primaryDef(p).suffix();
    }

    public String chatColor(Player p) {
        return primaryDef(p).chatColor();
    }

    public int weight(Player p) {
        return primaryDef(p).weight();
    }

    private String expireText(Player p) {
        String g = primaryGroup(p);
        for (Membership m : memberships(p)) {
            if (m.group().equalsIgnoreCase(g) && m.expiresAt() != null) {
                return Durations.format(Math.max(0, (m.expiresAt() - System.currentTimeMillis()) / 1000));
            }
        }
        return texts.raw("messages.never");
    }

    private List<Membership> loadMemberships(UUID uuid) {
        try {
            long now = System.currentTimeMillis();
            List<Membership> list = plugin.db().query("SELECT grp, expires_at FROM group_members WHERE uuid = ?",
                    rs -> {
                        Object e = rs.getObject(2);
                        return new Membership(rs.getString(1).toLowerCase(Locale.ROOT), e instanceof Number n ? Long.valueOf(n.longValue()) : null);
                    }, uuid.toString());
            List<Membership> out = new ArrayList<>();
            for (Membership m : list) {
                if (!m.expired(now)) {
                    out.add(m);
                }
            }
            return out;
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Не удалось загрузить группы " + uuid + ": " + e.getMessage());
            return new ArrayList<>();
        }
    }

    public void apply(Player p) {
        Map<String, Boolean> raw = PermissionResolver.resolve(groups, names(memberships(p)));
        PluginManager pm = Bukkit.getPluginManager();
        List<String> known = new ArrayList<>();
        for (Permission perm : pm.getPermissions()) {
            if (!perm.getName().startsWith(NODE)) {
                known.add(perm.getName());
            }
        }
        Map<String, Boolean> eff = PermissionResolver.expand(raw, known);
        String node = NODE + p.getUniqueId();
        Permission perm = pm.getPermission(node);
        if (perm == null) {
            perm = new Permission(node, PermissionDefault.FALSE);
            pm.addPermission(perm);
        }
        perm.getChildren().clear();
        perm.getChildren().putAll(eff);
        PermissionAttachment att = attachments.get(p.getUniqueId());
        if (att == null) {
            att = p.addAttachment(plugin);
            attachments.put(p.getUniqueId(), att);
            att.setPermission(node, true);
        }
        perm.recalculatePermissibles();
        p.recalculatePermissions();
        p.updateCommands();
        for (Consumer<Player> l : changeListeners) {
            try {
                l.accept(p);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Ошибка обновления после смены группы", e);
            }
        }
    }

    private void detach(Player p) {
        PermissionAttachment att = attachments.remove(p.getUniqueId());
        if (att != null) {
            try {
                p.removeAttachment(att);
            } catch (IllegalArgumentException ignored) {
            }
        }
        Bukkit.getPluginManager().removePermission(NODE + p.getUniqueId());
    }

    private void checkExpiry() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            List<Membership> list = cache.get(p.getUniqueId());
            if (list == null) {
                continue;
            }
            List<Membership> expired = list.stream().filter(m -> m.expired(now)).toList();
            if (expired.isEmpty()) {
                continue;
            }
            List<Membership> left = new ArrayList<>(list);
            left.removeAll(expired);
            cache.put(p.getUniqueId(), left);
            for (Membership m : expired) {
                GroupDef d = group(m.group());
                send(p, "expired", "group", d == null ? m.group() : d.display());
                Fx.sound(p, file.yaml().getString("sounds.expired"));
            }
            apply(p);
        }
        plugin.db().updateAsync("DELETE FROM group_members WHERE expires_at IS NOT NULL AND expires_at <= ?", now);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            cache.put(e.getUniqueId(), loadMemberships(e.getUniqueId()));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        cache.computeIfAbsent(p.getUniqueId(), this::loadMemberships);
        apply(p);
        plugin.db().updateAsync("INSERT INTO group_players (uuid, name, name_lower) VALUES (?, ?, ?) "
                        + "ON CONFLICT(uuid) DO UPDATE SET name = excluded.name, name_lower = excluded.name_lower",
                p.getUniqueId().toString(), p.getName(), p.getName().toLowerCase(Locale.ROOT));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        detach(e.getPlayer());
        cache.remove(e.getPlayer().getUniqueId());
    }

    private void send(CommandSender s, String key, String... vars) {
        Fx.send(plugin, texts, s, "messages." + key, vars);
    }

    @SuppressWarnings("deprecation")
    private Target target(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return new Target(online.getUniqueId(), online.getName());
        }
        try {
            Target t = plugin.db().first("SELECT uuid, name FROM group_players WHERE name_lower = ?",
                    rs -> new Target(UUID.fromString(rs.getString(1)), rs.getString(2)), name.toLowerCase(Locale.ROOT));
            if (t != null) {
                return t;
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Ошибка поиска игрока " + name + ": " + e.getMessage());
        }
        if (!name.matches("[A-Za-z0-9_]{1,16}")) {
            return null;
        }
        OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(name);
        if (op == null) {
            op = Bukkit.getOfflinePlayer(name);
        }
        return new Target(op.getUniqueId(), op.getName() == null ? name : op.getName());
    }

    private void remember(Target t) throws Exception {
        plugin.db().update("INSERT INTO group_players (uuid, name, name_lower) VALUES (?, ?, ?) "
                        + "ON CONFLICT(uuid) DO UPDATE SET name = excluded.name, name_lower = excluded.name_lower",
                t.uuid().toString(), t.name(), t.name().toLowerCase(Locale.ROOT));
    }

    private List<Membership> stored(UUID uuid) {
        return loadMemberships(uuid);
    }

    private void refresh(Target t) {
        Player p = Bukkit.getPlayer(t.uuid());
        if (p != null) {
            cache.put(p.getUniqueId(), loadMemberships(p.getUniqueId()));
            apply(p);
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.group")) {
            plugin.texts().send(sender, "no-permission");
            return true;
        }
        if (args.length == 0) {
            send(sender, "help", "label", label);
            return true;
        }
        try {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "add" -> add(sender, args, false);
                case "set" -> add(sender, args, true);
                case "take", "remove" -> take(sender, args);
                case "info" -> info(sender, args);
                case "list" -> list(sender);
                case "reload" -> {
                    reload();
                    send(sender, "reloaded", "count", String.valueOf(groups.size()));
                }
                default -> send(sender, "help", "label", label);
            }
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Ошибка команды /group: " + e.getMessage(), e);
            send(sender, "error");
        }
        return true;
    }

    private void add(CommandSender s, String[] args, boolean replace) throws Exception {
        if (args.length < 3) {
            send(s, replace ? "usage-set" : "usage-add");
            return;
        }
        Target t = target(args[1]);
        if (t == null) {
            plugin.texts().send(s, "player-not-found", "player", args[1]);
            return;
        }
        GroupDef g = group(args[2]);
        if (g == null) {
            send(s, "unknown-group", "group", args[2]);
            return;
        }
        long seconds = -1;
        if (args.length > 3) {
            seconds = Durations.parseSeconds(String.join("", java.util.Arrays.copyOfRange(args, 3, args.length)));
            if (seconds <= 0) {
                send(s, "invalid-time", "time", args[3]);
                return;
            }
        }
        remember(t);
        long now = System.currentTimeMillis();
        String uuid = t.uuid().toString();
        String time = seconds > 0 ? Durations.format(seconds) : "";
        if (replace) {
            plugin.db().update("DELETE FROM group_members WHERE uuid = ?", uuid);
            if (!g.name().equals(defaultGroup)) {
                plugin.db().update("INSERT INTO group_members (uuid, grp, expires_at) VALUES (?, ?, ?)",
                        uuid, g.name(), seconds > 0 ? now + seconds * 1000L : null);
            }
            send(s, seconds > 0 ? "set-temp" : "set", "player", t.name(), "group", g.display(), "time", time);
            notify(t, seconds > 0 ? "notify-set-temp" : "notify-set", g, time);
            refresh(t);
            return;
        }
        if (g.name().equals(defaultGroup)) {
            send(s, "default-implicit", "group", g.display());
            return;
        }
        Membership existing = null;
        for (Membership m : stored(t.uuid())) {
            if (m.group().equals(g.name())) {
                existing = m;
            }
        }
        if (existing != null && existing.expiresAt() == null) {
            send(s, "already-has", "player", t.name(), "group", g.display());
            return;
        }
        if (seconds > 0) {
            long base = existing != null ? Math.max(existing.expiresAt(), now) : now;
            long until = base + seconds * 1000L;
            plugin.db().update("INSERT INTO group_members (uuid, grp, expires_at) VALUES (?, ?, ?) "
                    + "ON CONFLICT(uuid, grp) DO UPDATE SET expires_at = excluded.expires_at", uuid, g.name(), until);
            String left = Durations.format((until - now) / 1000);
            send(s, existing != null ? "extended" : "added-temp", "player", t.name(), "group", g.display(), "time", time, "left", left);
            notify(t, "notify-added-temp", g, left);
        } else {
            plugin.db().update("INSERT INTO group_members (uuid, grp, expires_at) VALUES (?, ?, NULL) "
                    + "ON CONFLICT(uuid, grp) DO UPDATE SET expires_at = NULL", uuid, g.name());
            send(s, "added", "player", t.name(), "group", g.display());
            notify(t, "notify-added", g, "");
        }
        refresh(t);
    }

    private void notify(Target t, String key, GroupDef g, String time) {
        Player p = Bukkit.getPlayer(t.uuid());
        if (p != null) {
            send(p, key, "group", g.display(), "time", time);
            Fx.sound(p, file.yaml().getString("sounds.received"));
        }
    }

    private void take(CommandSender s, String[] args) throws Exception {
        if (args.length < 3) {
            send(s, "usage-take");
            return;
        }
        Target t = target(args[1]);
        if (t == null) {
            plugin.texts().send(s, "player-not-found", "player", args[1]);
            return;
        }
        GroupDef g = group(args[2]);
        String gname = g == null ? args[2].toLowerCase(Locale.ROOT) : g.name();
        String display = g == null ? args[2] : g.display();
        if (gname.equals(defaultGroup)) {
            send(s, "cannot-take-default", "group", display);
            return;
        }
        int n = plugin.db().update("DELETE FROM group_members WHERE uuid = ? AND grp = ?", t.uuid().toString(), gname);
        if (n == 0) {
            send(s, "not-in-group", "player", t.name(), "group", display);
            return;
        }
        send(s, "taken", "player", t.name(), "group", display);
        Player p = Bukkit.getPlayer(t.uuid());
        if (p != null) {
            send(p, "notify-removed", "group", display);
        }
        refresh(t);
    }

    private void info(CommandSender s, String[] args) {
        if (args.length < 2) {
            send(s, "usage-info");
            return;
        }
        Target t = target(args[1]);
        if (t == null) {
            plugin.texts().send(s, "player-not-found", "player", args[1]);
            return;
        }
        List<Membership> list = stored(t.uuid());
        List<String> names = names(list);
        GroupDef primary = PermissionResolver.primary(groups, names, defaultGroup);
        Player online = Bukkit.getPlayer(t.uuid());
        send(s, "info-header", "player", t.name(), "status", texts.raw(online != null ? "messages.online" : "messages.offline"));
        send(s, "info-primary", "group", primary == null ? defaultGroup : primary.display(),
                "gprefix", primary == null ? "" : primary.prefix());
        GroupDef def = group(defaultGroup);
        send(s, "info-line", "group", def == null ? defaultGroup : def.display(), "id", defaultGroup, "time", texts.raw("messages.never"));
        long now = System.currentTimeMillis();
        list.sort(Comparator.comparingInt(m -> group(m.group()) == null ? 0 : -group(m.group()).weight()));
        for (Membership m : list) {
            GroupDef d = group(m.group());
            String time = m.expiresAt() == null ? texts.raw("messages.never") : Durations.format((m.expiresAt() - now) / 1000);
            send(s, d == null ? "info-line-unknown" : "info-line", "group", d == null ? m.group() : d.display(), "id", m.group(), "time", time);
        }
    }

    private void list(CommandSender s) {
        send(s, "list-header", "count", String.valueOf(groups.size()));
        groups.values().stream().sorted(Comparator.comparingInt(GroupDef::weight).reversed()).forEach(g ->
                send(s, "list-line", "group", g.display(), "id", g.name(), "weight", String.valueOf(g.weight()),
                        "gprefix", g.prefix(), "perms", String.valueOf(g.permissions().size()),
                        "inherits", g.inherits().isEmpty() ? "-" : String.join(", ", g.inherits())));
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.group")) {
            return List.of();
        }
        if (args.length == 1) {
            return Fx.filter(SUBS, args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (!List.of("add", "set", "take", "remove", "info").contains(sub)) {
            return List.of();
        }
        if (args.length == 2) {
            return Fx.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        }
        if (args.length == 3 && !sub.equals("info")) {
            return Fx.filter(groups.keySet(), args[2]);
        }
        if (args.length == 4 && (sub.equals("add") || sub.equals("set"))) {
            return Fx.filter(List.of("1h", "1d", "7d", "30d", "90d"), args[3]);
        }
        return List.of();
    }
}
