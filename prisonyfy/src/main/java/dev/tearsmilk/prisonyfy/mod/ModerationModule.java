package dev.tearsmilk.prisonyfy.mod;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.chat.ChatGuardModule;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Durations;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.Lang;
import dev.tearsmilk.prisonyfy.hud.Fx;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ModerationModule implements Module, TabExecutor, Listener {

    private record Target(UUID id, String name, Player online) {
    }

    private record Pun(long id, String uuid, String name, String type, String reason, String by, long created, long until) {
        boolean expired() {
            return until > 0 && until <= System.currentTimeMillis();
        }
    }

    private record Report(long id, String reporter, String target, String targetName, String reason, long created) {
    }

    private static final class ReportsHolder implements InventoryHolder {
        final int page;
        final Map<Integer, Report> slots = new HashMap<>();
        Inventory inv;

        ReportsHolder(int page) {
            this.page = page;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private static final List<String> COMMANDS = List.of("warn", "unwarn", "mute", "unmute", "ban", "unban", "vanish", "0", "3", "report", "reports");

    private final PrisonyfyPlugin plugin;
    private final Map<UUID, Pun> mutes = new ConcurrentHashMap<>();
    private final Set<UUID> vanished = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> reportUsed = new ConcurrentHashMap<>();
    private final Map<UUID, long[]> closing = new ConcurrentHashMap<>();
    private ConfigFile file;
    private Lang lang;
    private NamespacedKey vanishKey;

    public ModerationModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "moderation";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "moderation.yml");
        lang = new Lang(plugin, file);
        vanishKey = new NamespacedKey("blockyfy", "vanish");
        plugin.db().schema(
                "CREATE TABLE IF NOT EXISTS mod_punishments (id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT NOT NULL, name TEXT NOT NULL, "
                        + "type TEXT NOT NULL, reason TEXT NOT NULL, by_name TEXT NOT NULL, created INTEGER NOT NULL, until INTEGER NOT NULL, "
                        + "active INTEGER NOT NULL DEFAULT 1)",
                "CREATE INDEX IF NOT EXISTS mod_punishments_uuid ON mod_punishments (uuid, type, active)",
                "CREATE TABLE IF NOT EXISTS mod_reports (id INTEGER PRIMARY KEY AUTOINCREMENT, reporter TEXT NOT NULL, reporter_name TEXT NOT NULL, "
                        + "target TEXT NOT NULL, target_name TEXT NOT NULL, reason TEXT NOT NULL, created INTEGER NOT NULL, "
                        + "open INTEGER NOT NULL DEFAULT 1, closed_by TEXT)");
        for (String c : COMMANDS) {
            plugin.bind(c, this);
        }
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.placeholders().register("online", p -> String.valueOf(visibleOnline()));
        for (Player p : Bukkit.getOnlinePlayers()) {
            loadMute(p.getUniqueId(), p.getName());
            if (p.getPersistentDataContainer().has(vanishKey, PersistentDataType.BYTE)) {
                vanished.add(p.getUniqueId());
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            refreshVisibility(p);
        }
    }

    @Override
    public void reload() {
        file.load();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof ReportsHolder) {
                p.closeInventory();
            }
        }
    }

    @Override
    public void moved(UUID from, UUID to) {
        Pun m = mutes.remove(from);
        if (m != null) {
            mutes.put(to, m);
        }
        if (vanished.remove(from)) {
            vanished.add(to);
        }
    }

    public boolean isVanished(Player p) {
        return vanished.contains(p.getUniqueId());
    }

    public int visibleOnline() {
        int n = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!vanished.contains(p.getUniqueId())) {
                n++;
            }
        }
        return n;
    }

    private String s(String path, String def) {
        return file.yaml().getString("settings." + path, def);
    }

    private String timeText(long until) {
        if (until <= 0) {
            return lang.raw("forever");
        }
        return Durations.format(Math.max(1, (until - System.currentTimeMillis() + 999) / 1000));
    }

    private static UUID offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    private Target target(String name) {
        Player on = Bukkit.getPlayerExact(name);
        if (on == null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().equalsIgnoreCase(name)) {
                    on = p;
                    break;
                }
            }
        }
        if (on != null) {
            return new Target(on.getUniqueId(), on.getName(), on);
        }
        OfflinePlayer o = Bukkit.getOfflinePlayerIfCached(name);
        if (o != null && o.getName() != null) {
            return new Target(o.getUniqueId(), o.getName(), null);
        }
        if (!Fx.validName(name) || name.length() > 16) {
            return null;
        }
        return new Target(offlineUuid(name), name, null);
    }

    private static String byName(CommandSender sender) {
        return sender instanceof Player p ? p.getName() : "Консоль";
    }

    private boolean protectedTarget(CommandSender sender, Target t) {
        if (sender instanceof Player p && p.getUniqueId().equals(t.id())) {
            lang.fail(sender, "self");
            return true;
        }
        if (sender instanceof Player && t.online() != null && t.online().hasPermission("prisonyfy.mod.exempt")) {
            lang.fail(sender, "exempt", "player", t.name());
            return true;
        }
        return false;
    }

    private Pun active(String type, UUID id, String name) {
        try {
            return plugin.db().first("SELECT * FROM mod_punishments WHERE type = ? AND active = 1 AND (until = 0 OR until > ?) "
                            + "AND (uuid = ? OR lower(name) = ?) ORDER BY id DESC LIMIT 1",
                    rs -> new Pun(rs.getLong("id"), rs.getString("uuid"), rs.getString("name"), rs.getString("type"),
                            rs.getString("reason"), rs.getString("by_name"), rs.getLong("created"), rs.getLong("until")),
                    type, System.currentTimeMillis(), id.toString(), name.toLowerCase(Locale.ROOT));
        } catch (SQLException e) {
            plugin.getLogger().warning("Модерация: ошибка базы: " + e.getMessage());
            return null;
        }
    }

    private void loadMute(UUID id, String name) {
        Pun m = active("mute", id, name);
        if (m == null) {
            mutes.remove(id);
        } else {
            mutes.put(id, m);
        }
    }

    private Pun insert(String type, Target t, String reason, String by, long until) {
        long now = System.currentTimeMillis();
        try {
            plugin.db().update("INSERT INTO mod_punishments (uuid, name, type, reason, by_name, created, until, active) VALUES (?, ?, ?, ?, ?, ?, ?, 1)",
                    t.id().toString(), t.name(), type, reason, by, now, until);
            Long id = plugin.db().first("SELECT last_insert_rowid()", rs -> rs.getLong(1));
            return new Pun(id == null ? 0 : id, t.id().toString(), t.name(), type, reason, by, now, until);
        } catch (SQLException e) {
            plugin.getLogger().warning("Модерация: ошибка базы: " + e.getMessage());
            return null;
        }
    }

    private int deactivate(String type, Target t) {
        try {
            return plugin.db().update("UPDATE mod_punishments SET active = 0 WHERE type = ? AND active = 1 AND (uuid = ? OR lower(name) = ?)",
                    type, t.id().toString(), t.name().toLowerCase(Locale.ROOT));
        } catch (SQLException e) {
            plugin.getLogger().warning("Модерация: ошибка базы: " + e.getMessage());
            return 0;
        }
    }

    private void announce(CommandSender sender, Target t, String key, String... vars) {
        if (file.yaml().getBoolean("settings.broadcast", true)) {
            Bukkit.broadcast(lang.get(key, vars));
        } else {
            lang.send(sender, key, vars);
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (o != sender && o.hasPermission("prisonyfy.mod.notify")) {
                    lang.send(o, key, vars);
                }
            }
        }
        lang.sound(sender, "success");
    }

    private Component banScreen(Pun b) {
        return lang.get("ban-screen", "reason", b.reason(), "by", b.by(), "time", timeText(b.until()));
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return;
        }
        UUID id = e.getPlayerProfile().getId() != null ? e.getPlayerProfile().getId() : e.getUniqueId();
        Pun b = active("ban", id, e.getName());
        if (b != null) {
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, banScreen(b));
            return;
        }
        loadMute(id, e.getName());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        Pun m = mutes.get(p.getUniqueId());
        if (m == null) {
            return;
        }
        if (m.expired()) {
            mutes.remove(p.getUniqueId());
            return;
        }
        e.setCancelled(true);
        lang.fail(p, "muted", "time", timeText(m.until()), "reason", m.reason());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Pun m = mutes.get(e.getPlayer().getUniqueId());
        if (m == null || m.expired()) {
            return;
        }
        String label = e.getMessage().substring(1).split(" ", 2)[0].toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) {
            label = label.substring(colon + 1);
        }
        if (file.yaml().getStringList("settings.mute-blocked-commands").contains(label)) {
            e.setCancelled(true);
            lang.fail(e.getPlayer(), "muted", "time", timeText(m.until()), "reason", m.reason());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (p.getPersistentDataContainer().has(vanishKey, PersistentDataType.BYTE)) {
            vanished.add(p.getUniqueId());
            e.joinMessage(null);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) {
                    lang.send(p, "vanish-still");
                }
            });
        }
        refreshVisibility(p);
        for (UUID v : vanished) {
            Player vp = Bukkit.getPlayer(v);
            if (vp != null && vp != p) {
                applyVisibility(vp, p);
            }
        }
        if (p.hasPermission("prisonyfy.mod.reports")) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                int n = openReports();
                if (p.isOnline() && n > 0) {
                    lang.send(p, "reports-pending", "count", String.valueOf(n));
                }
            }, 40L);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (vanished.remove(id)) {
            e.quitMessage(null);
        }
        mutes.remove(id);
        closing.remove(id);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (e.getTarget() instanceof Player p && vanished.contains(p.getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && vanished.contains(p.getUniqueId())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPing(PaperServerListPingEvent e) {
        if (vanished.isEmpty()) {
            return;
        }
        int hidden = 0;
        for (UUID v : vanished) {
            if (Bukkit.getPlayer(v) != null) {
                hidden++;
            }
        }
        e.setNumPlayers(Math.max(0, e.getNumPlayers() - hidden));
        e.getListedPlayers().removeIf(info -> vanished.contains(info.id()));
    }

    private void applyVisibility(Player vanishedPlayer, Player viewer) {
        if (vanished.contains(vanishedPlayer.getUniqueId()) && !viewer.hasPermission("prisonyfy.mod.vanish.see")) {
            viewer.hidePlayer(plugin, vanishedPlayer);
        } else {
            viewer.showPlayer(plugin, vanishedPlayer);
        }
    }

    private void refreshVisibility(Player p) {
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o != p) {
                applyVisibility(p, o);
            }
        }
    }

    private void setVanish(Player p, boolean on) {
        if (on) {
            vanished.add(p.getUniqueId());
            p.getPersistentDataContainer().set(vanishKey, PersistentDataType.BYTE, (byte) 1);
        } else {
            vanished.remove(p.getUniqueId());
            p.getPersistentDataContainer().remove(vanishKey);
        }
        refreshVisibility(p);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "warn" -> warn(sender, args);
            case "unwarn" -> unwarn(sender, args);
            case "mute" -> punish(sender, args, "mute");
            case "ban" -> punish(sender, args, "ban");
            case "unmute" -> unmute(sender, args);
            case "unban" -> unban(sender, args);
            case "vanish" -> vanish(sender, args);
            case "0" -> gamemode(sender, args, GameMode.SURVIVAL);
            case "3" -> gamemode(sender, args, GameMode.SPECTATOR);
            case "report" -> report(sender, args);
            case "reports" -> reports(sender, args);
            default -> {
            }
        }
        return true;
    }

    private String reason(String[] args, int from) {
        String r = args.length > from ? String.join(" ", java.util.Arrays.copyOfRange(args, from, args.length)).trim() : "";
        if (r.isEmpty()) {
            r = s("default-reason", "Нарушение правил");
        }
        return r.length() > 150 ? r.substring(0, 150) : r;
    }

    private void punish(CommandSender sender, String[] args, String type) {
        String perm = "prisonyfy.mod." + type;
        if (!sender.hasPermission(perm)) {
            lang.noPermission(sender);
            return;
        }
        if (args.length < 1) {
            lang.send(sender, "usage-" + type);
            return;
        }
        Target t = target(args[0]);
        if (t == null) {
            lang.playerNotFound(sender, args[0]);
            return;
        }
        if (protectedTarget(sender, t)) {
            return;
        }
        long seconds = args.length > 1 ? Durations.parseSeconds(args[1]) : -1;
        int reasonFrom = seconds > 0 ? 2 : 1;
        boolean permanentAllowed = sender.hasPermission(perm + ".perm");
        if (seconds <= 0 && !permanentAllowed) {
            seconds = Math.max(60, Durations.parseSeconds(s("default-" + type, "1h")));
        }
        long max = Durations.parseSeconds(s("max-" + type, ""));
        if (!permanentAllowed && max > 0 && seconds > max) {
            seconds = max;
        }
        if (active(type, t.id(), t.name()) != null) {
            deactivate(type, t);
        }
        long until = seconds > 0 ? System.currentTimeMillis() + seconds * 1000L : 0;
        Pun p = insert(type, t, reason(args, reasonFrom), byName(sender), until);
        if (p == null) {
            lang.fail(sender, "db-error");
            return;
        }
        String time = timeText(until);
        if (type.equals("ban")) {
            if (t.online() != null) {
                t.online().kick(banScreen(p));
            }
            announce(sender, t, "broadcast-ban", "player", t.name(), "by", p.by(), "time", time, "reason", p.reason());
        } else {
            mutes.put(t.id(), p);
            if (t.online() != null) {
                lang.fail(t.online(), "muted-you", "by", p.by(), "time", time, "reason", p.reason());
            }
            announce(sender, t, "broadcast-mute", "player", t.name(), "by", p.by(), "time", time, "reason", p.reason());
        }
        plugin.getLogger().info("[" + type + "] " + t.name() + " от " + p.by() + " на " + time + ": " + p.reason());
    }

    private void unmute(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.mod.unmute") && !sender.hasPermission("prisonyfy.chat.unmute")) {
            lang.noPermission(sender);
            return;
        }
        if (args.length < 1) {
            lang.send(sender, "usage-unmute");
            return;
        }
        Target t = target(args[0]);
        if (t == null) {
            lang.playerNotFound(sender, args[0]);
            return;
        }
        int n = deactivate("mute", t);
        boolean auto = false;
        ChatGuardModule g = plugin.module(ChatGuardModule.class);
        if (g != null) {
            auto = g.clearMute(t.id());
        }
        mutes.remove(t.id());
        if (n == 0 && !auto) {
            lang.fail(sender, "not-muted", "player", t.name());
            return;
        }
        lang.ok(sender, "unmuted", "player", t.name());
        if (t.online() != null && t.online() != sender) {
            lang.ok(t.online(), "unmuted-you");
        }
        plugin.getLogger().info("[unmute] " + t.name() + " от " + byName(sender));
    }

    private void unban(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.mod.unban")) {
            lang.noPermission(sender);
            return;
        }
        if (args.length < 1) {
            lang.send(sender, "usage-unban");
            return;
        }
        Target t = target(args[0]);
        if (t == null) {
            lang.playerNotFound(sender, args[0]);
            return;
        }
        if (deactivate("ban", t) == 0) {
            lang.fail(sender, "not-banned", "player", t.name());
            return;
        }
        lang.ok(sender, "unbanned", "player", t.name());
        plugin.getLogger().info("[unban] " + t.name() + " от " + byName(sender));
    }

    private int activeWarns(Target t) {
        long expire = Durations.parseSeconds(s("warn-expire", "7d"));
        long from = expire > 0 ? System.currentTimeMillis() - expire * 1000L : 0;
        try {
            Integer n = plugin.db().first("SELECT COUNT(*) FROM mod_punishments WHERE type = 'warn' AND active = 1 AND created > ? AND (uuid = ? OR lower(name) = ?)",
                    rs -> rs.getInt(1), from, t.id().toString(), t.name().toLowerCase(Locale.ROOT));
            return n == null ? 0 : n;
        } catch (SQLException e) {
            return 0;
        }
    }

    private void warn(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.mod.warn")) {
            lang.noPermission(sender);
            return;
        }
        if (args.length < 1) {
            lang.send(sender, "usage-warn");
            return;
        }
        Target t = target(args[0]);
        if (t == null) {
            lang.playerNotFound(sender, args[0]);
            return;
        }
        if (protectedTarget(sender, t)) {
            return;
        }
        Pun w = insert("warn", t, reason(args, 1), byName(sender), 0);
        if (w == null) {
            lang.fail(sender, "db-error");
            return;
        }
        int limit = Math.max(1, file.yaml().getInt("settings.warn-limit", 3));
        int count = activeWarns(t);
        announce(sender, t, "broadcast-warn", "player", t.name(), "by", w.by(), "reason", w.reason(),
                "count", String.valueOf(count), "limit", String.valueOf(limit));
        if (t.online() != null) {
            lang.fail(t.online(), "warned-you", "by", w.by(), "reason", w.reason(), "count", String.valueOf(count), "limit", String.valueOf(limit));
        }
        plugin.getLogger().info("[warn] " + t.name() + " от " + w.by() + " (" + count + "/" + limit + "): " + w.reason());
        if (count < limit) {
            return;
        }
        deactivate("warn", t);
        String action = s("warn-action", "mute").toLowerCase(Locale.ROOT);
        if (!action.equals("mute") && !action.equals("ban")) {
            return;
        }
        long sec = Durations.parseSeconds(s("warn-action-time", "1h"));
        long until = sec > 0 ? System.currentTimeMillis() + sec * 1000L : 0;
        deactivate(action, t);
        Pun p = insert(action, t, lang.raw("warn-limit-reason").replace("<limit>", String.valueOf(limit)), "Система", until);
        if (p == null) {
            return;
        }
        String time = timeText(until);
        if (action.equals("ban")) {
            if (t.online() != null) {
                t.online().kick(banScreen(p));
            }
            announce(sender, t, "broadcast-ban", "player", t.name(), "by", p.by(), "time", time, "reason", p.reason());
        } else {
            mutes.put(t.id(), p);
            if (t.online() != null) {
                lang.fail(t.online(), "muted-you", "by", p.by(), "time", time, "reason", p.reason());
            }
            announce(sender, t, "broadcast-mute", "player", t.name(), "by", p.by(), "time", time, "reason", p.reason());
        }
    }

    private void unwarn(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.mod.unwarn")) {
            lang.noPermission(sender);
            return;
        }
        if (args.length < 1) {
            lang.send(sender, "usage-unwarn");
            return;
        }
        Target t = target(args[0]);
        if (t == null) {
            lang.playerNotFound(sender, args[0]);
            return;
        }
        int n;
        try {
            n = plugin.db().update("UPDATE mod_punishments SET active = 0 WHERE id = (SELECT id FROM mod_punishments WHERE type = 'warn' AND active = 1 "
                    + "AND (uuid = ? OR lower(name) = ?) ORDER BY id DESC LIMIT 1)", t.id().toString(), t.name().toLowerCase(Locale.ROOT));
        } catch (SQLException e) {
            lang.fail(sender, "db-error");
            return;
        }
        if (n == 0) {
            lang.fail(sender, "not-warned", "player", t.name());
            return;
        }
        int left = activeWarns(t);
        lang.ok(sender, "unwarned", "player", t.name(), "count", String.valueOf(left));
        if (t.online() != null && t.online() != sender) {
            lang.ok(t.online(), "unwarned-you", "count", String.valueOf(left));
        }
    }

    private void vanish(CommandSender sender, String[] args) {
        Player p;
        if (args.length >= 1) {
            if (!sender.hasPermission("prisonyfy.mod.vanish.others")) {
                lang.noPermission(sender);
                return;
            }
            p = Bukkit.getPlayerExact(args[0]);
            if (p == null) {
                lang.playerNotFound(sender, args[0]);
                return;
            }
        } else if (sender instanceof Player self) {
            p = self;
        } else {
            lang.onlyPlayers(sender);
            return;
        }
        boolean on = !vanished.contains(p.getUniqueId());
        if (on && !sender.hasPermission("prisonyfy.mod.vanish")) {
            lang.noPermission(sender);
            return;
        }
        setVanish(p, on);
        lang.ok(p, on ? "vanish-on" : "vanish-off");
        if (p != sender) {
            lang.ok(sender, on ? "vanish-on-other" : "vanish-off-other", "player", p.getName());
        }
    }

    private void gamemode(CommandSender sender, String[] args, GameMode mode) {
        if (!sender.hasPermission("prisonyfy.mod.gamemode")) {
            lang.noPermission(sender);
            return;
        }
        Player p;
        if (args.length >= 1) {
            p = Bukkit.getPlayerExact(args[0]);
            if (p == null) {
                lang.playerNotFound(sender, args[0]);
                return;
            }
        } else if (sender instanceof Player self) {
            p = self;
        } else {
            lang.onlyPlayers(sender);
            return;
        }
        p.setGameMode(mode);
        String name = lang.raw("gamemode-" + mode.name().toLowerCase(Locale.ROOT));
        lang.ok(p, "gamemode-set", "mode", name);
        if (p != sender) {
            lang.ok(sender, "gamemode-set-other", "player", p.getName(), "mode", name);
        }
    }

    private int openReports() {
        try {
            Integer n = plugin.db().first("SELECT COUNT(*) FROM mod_reports WHERE open = 1", rs -> rs.getInt(1));
            return n == null ? 0 : n;
        } catch (SQLException e) {
            return 0;
        }
    }

    private void report(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) {
            lang.onlyPlayers(sender);
            return;
        }
        if (!p.hasPermission("prisonyfy.report")) {
            lang.noPermission(p);
            return;
        }
        if (args.length < 2) {
            lang.send(p, "usage-report");
            return;
        }
        Target t = target(args[0]);
        if (t == null || (t.online() == null && Bukkit.getOfflinePlayerIfCached(t.name()) == null)) {
            lang.playerNotFound(p, args[0]);
            return;
        }
        if (t.id().equals(p.getUniqueId())) {
            lang.fail(p, "report-self");
            return;
        }
        long cd = Math.max(0, Durations.parseSeconds(s("report-cooldown", "60s")));
        long now = System.currentTimeMillis();
        Long last = reportUsed.get(p.getUniqueId());
        if (cd > 0 && last != null && now - last < cd * 1000L && !p.hasPermission("prisonyfy.mod.reports")) {
            lang.fail(p, "report-cooldown", "time", Durations.format((cd * 1000L - (now - last)) / 1000L + 1));
            return;
        }
        String reason = String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)).trim();
        int maxLen = file.yaml().getInt("settings.report-max-reason", 120);
        if (reason.length() > maxLen) {
            reason = reason.substring(0, maxLen);
        }
        try {
            plugin.db().update("INSERT INTO mod_reports (reporter, reporter_name, target, target_name, reason, created, open) VALUES (?, ?, ?, ?, ?, ?, 1)",
                    p.getUniqueId().toString(), p.getName(), t.id().toString(), t.name(), reason, now);
        } catch (SQLException e) {
            lang.fail(p, "db-error");
            return;
        }
        reportUsed.put(p.getUniqueId(), now);
        lang.ok(p, "report-sent", "player", t.name());
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.hasPermission("prisonyfy.mod.reports")) {
                lang.send(o, "report-staff", "reporter", p.getName(), "player", t.name(), "reason", reason);
                lang.sound(o, "report");
            }
        }
        plugin.getLogger().info("[report] " + p.getName() + " -> " + t.name() + ": " + reason);
    }

    private List<Report> loadReports() {
        try {
            return plugin.db().query("SELECT * FROM mod_reports WHERE open = 1 ORDER BY id DESC",
                    rs -> new Report(rs.getLong("id"), rs.getString("reporter_name"), rs.getString("target"), rs.getString("target_name"),
                            rs.getString("reason"), rs.getLong("created")));
        } catch (SQLException e) {
            return List.of();
        }
    }

    private void reports(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.mod.reports")) {
            lang.noPermission(sender);
            return;
        }
        if (!(sender instanceof Player p)) {
            lang.onlyPlayers(sender);
            return;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("cancel")) {
            closing.remove(p.getUniqueId());
            lang.send(p, "report-close-cancelled");
            return;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("close")) {
            long id;
            try {
                id = Long.parseLong(args[1]);
            } catch (NumberFormatException e) {
                lang.fail(p, "report-not-found");
                return;
            }
            long[] pending = closing.get(p.getUniqueId());
            if (pending == null || pending[0] != id || System.currentTimeMillis() - pending[1] > 60_000L) {
                askClose(p, id);
                return;
            }
            closing.remove(p.getUniqueId());
            int n;
            try {
                n = plugin.db().update("UPDATE mod_reports SET open = 0, closed_by = ? WHERE id = ? AND open = 1", p.getName(), id);
            } catch (SQLException e) {
                lang.fail(p, "db-error");
                return;
            }
            if (n == 0) {
                lang.fail(p, "report-not-found");
                return;
            }
            lang.ok(p, "report-closed", "id", String.valueOf(id));
            return;
        }
        int page = 0;
        if (args.length >= 1) {
            try {
                page = Math.max(0, Integer.parseInt(args[0]) - 1);
            } catch (NumberFormatException ignored) {
            }
        }
        open(p, page);
    }

    private void askClose(Player p, long id) {
        try {
            Integer exists = plugin.db().first("SELECT 1 FROM mod_reports WHERE id = ? AND open = 1", rs -> rs.getInt(1), id);
            if (exists == null) {
                lang.fail(p, "report-not-found");
                return;
            }
        } catch (SQLException e) {
            lang.fail(p, "db-error");
            return;
        }
        closing.put(p.getUniqueId(), new long[]{id, System.currentTimeMillis()});
        p.sendMessage(lang.format(lang.raw("report-close-confirm").replace("<id>", String.valueOf(id))));
        lang.sound(p, "click");
    }

    private ItemStack named(Material m, String name, List<String> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Fx.item(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) {
            l.add(Fx.item(s));
        }
        meta.lore(l);
        it.setItemMeta(meta);
        return it;
    }

    private void open(Player p, int page) {
        List<Report> all = loadReports();
        int per = 45;
        int pages = Math.max(1, (all.size() + per - 1) / per);
        page = Math.min(page, pages - 1);
        ReportsHolder h = new ReportsHolder(page);
        h.inv = Bukkit.createInventory(h, 54, lang.get("gui-title", "count", String.valueOf(all.size()),
                "page", String.valueOf(page + 1), "pages", String.valueOf(pages)));
        long now = System.currentTimeMillis();
        for (int i = 0; i < per && page * per + i < all.size(); i++) {
            Report r = all.get(page * per + i);
            UUID tid;
            try {
                tid = UUID.fromString(r.target());
            } catch (IllegalArgumentException e) {
                tid = offlineUuid(r.targetName());
            }
            Player online = Bukkit.getPlayer(tid);
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) head.getItemMeta();
            meta.setOwningPlayer(Bukkit.getOfflinePlayer(tid));
            String[] vars = {"<id>", String.valueOf(r.id()), "<player>", r.targetName(), "<reporter>", r.reporter(),
                    "<reason>", net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().escapeTags(r.reason()), "<ago>", Durations.format(Math.max(1, (now - r.created()) / 1000)),
                    "<status>", lang.raw(online != null ? "gui-online" : "gui-offline")};
            meta.displayName(Fx.item(fill(file.yaml().getString("gui.name", "<id>"), vars)));
            List<Component> lore = new ArrayList<>();
            for (String line : file.yaml().getStringList("gui.lore")) {
                lore.add(Fx.item(fill(line, vars)));
            }
            meta.lore(lore);
            head.setItemMeta(meta);
            h.inv.setItem(i, head);
            h.slots.put(i, r);
        }
        if (all.isEmpty()) {
            h.inv.setItem(22, named(Material.LIME_STAINED_GLASS_PANE, lang.raw("gui-empty"), List.of()));
        }
        ItemStack filler = named(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int s = 45; s < 54; s++) {
            h.inv.setItem(s, filler);
        }
        if (page > 0) {
            h.inv.setItem(45, named(Material.ARROW, lang.raw("gui-prev"), List.of()));
        }
        h.inv.setItem(49, named(Material.BOOK, lang.raw("gui-info").replace("<count>", String.valueOf(all.size())),
                file.yaml().getStringList("gui.info-lore")));
        if (page < pages - 1) {
            h.inv.setItem(53, named(Material.ARROW, lang.raw("gui-next"), List.of()));
        }
        p.openInventory(h.inv);
    }

    private static String fill(String s, String[] vars) {
        for (int i = 0; i + 1 < vars.length; i += 2) {
            s = s.replace(vars[i], vars[i + 1]);
        }
        return s;
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof ReportsHolder) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof ReportsHolder h) || !(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        e.setCancelled(true);
        if (e.getClickedInventory() != e.getView().getTopInventory()) {
            return;
        }
        int slot = e.getRawSlot();
        if (slot == 45 && h.page > 0) {
            open(p, h.page - 1);
            return;
        }
        if (slot == 53) {
            open(p, h.page + 1);
            return;
        }
        if (slot == 49) {
            open(p, h.page);
            return;
        }
        Report r = h.slots.get(slot);
        if (r == null) {
            return;
        }
        if (e.getClick() == ClickType.RIGHT || e.getClick() == ClickType.SHIFT_RIGHT) {
            p.closeInventory();
            askClose(p, r.id());
            return;
        }
        if (e.getClick() != ClickType.LEFT && e.getClick() != ClickType.SHIFT_LEFT) {
            return;
        }
        UUID tid;
        try {
            tid = UUID.fromString(r.target());
        } catch (IllegalArgumentException ex) {
            tid = offlineUuid(r.targetName());
        }
        Player t = Bukkit.getPlayer(tid);
        if (t == null) {
            t = Bukkit.getPlayerExact(r.targetName());
        }
        if (t == null) {
            lang.fail(p, "report-target-offline", "player", r.targetName());
            return;
        }
        p.closeInventory();
        if (!vanished.contains(p.getUniqueId())) {
            setVanish(p, true);
            lang.send(p, "vanish-on");
        }
        p.teleportAsync(t.getLocation());
        lang.ok(p, "report-teleported", "player", t.getName());
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        String c = command.getName().toLowerCase(Locale.ROOT);
        if (args.length == 1 && !c.equals("reports")) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (!vanished.contains(p.getUniqueId()) || sender.hasPermission("prisonyfy.mod.vanish.see")) {
                    names.add(p.getName());
                }
            }
            return Lang.filter(names, args[0]);
        }
        if (args.length == 2 && (c.equals("mute") || c.equals("ban"))) {
            return Lang.filter(List.of("30m", "1h", "3h", "1d", "7d", "30d"), args[1]);
        }
        return List.of();
    }
}
