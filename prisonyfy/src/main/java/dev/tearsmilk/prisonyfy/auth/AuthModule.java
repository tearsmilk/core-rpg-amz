package dev.tearsmilk.prisonyfy.auth;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Durations;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.hud.Fx;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.net.InetSocketAddress;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class AuthModule implements Module, TabExecutor, Listener {

    private static final class Account {
        final UUID uuid;
        String name;
        String hash;
        String regIp;
        long regDate;
        String sessionIp;
        long sessionUntil;
        long lastLogin;
        boolean premium;

        Account(UUID uuid, String name) {
            this.uuid = uuid;
            this.name = name;
        }
    }

    private final PrisonyfyPlugin plugin;
    private final Map<UUID, Account> cache = new ConcurrentHashMap<>();
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();
    private final Set<UUID> busy = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> attempts = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> reminders = new ConcurrentHashMap<>();
    private final Map<UUID, Long> joinedAt = new ConcurrentHashMap<>();
    private final Map<UUID, String> captcha = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> captchaFails = new ConcurrentHashMap<>();
    private final java.security.SecureRandom random = new java.security.SecureRandom();
    private final Set<UUID> premiumJoin = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> premiumConfirm = new ConcurrentHashMap<>();
    private boolean premiumHook;
    private ConfigFile file;
    private Texts texts;
    private boolean logFilter;

    public AuthModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "auth";
    }

    @Override
    public void enable() throws SQLException {
        file = new ConfigFile(plugin, "auth.yml");
        texts = new Texts(file);
        plugin.db().schema(
                "CREATE TABLE IF NOT EXISTS auth_accounts (uuid TEXT PRIMARY KEY, name TEXT NOT NULL, name_lower TEXT NOT NULL UNIQUE,"
                        + " hash TEXT NOT NULL, reg_ip TEXT, reg_date INTEGER NOT NULL DEFAULT 0, session_ip TEXT,"
                        + " session_until INTEGER NOT NULL DEFAULT 0, last_login INTEGER NOT NULL DEFAULT 0)",
                "CREATE INDEX IF NOT EXISTS auth_reg_ip ON auth_accounts(reg_ip)");
        try {
            plugin.db().schema("ALTER TABLE auth_accounts ADD COLUMN premium INTEGER NOT NULL DEFAULT 0");
        } catch (SQLException ignored) {
        }
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        hookPremium();
        for (String c : List.of("register", "login", "changepassword", "logout", "auth", "premium")) {
            plugin.bind(c, this);
        }
        if (!logFilter) {
            logFilter = LogFilter.install(plugin.getClass().getClassLoader());
            if (!logFilter) {
                plugin.getLogger().warning("Не удалось скрыть пароли из лога консоли.");
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            Account a = load(p.getUniqueId());
            if (a != null) {
                cache.put(p.getUniqueId(), a);
            }
        }
        plugin.placeholders().register("auth", p -> pending.contains(p.getUniqueId()) ? "нет" : "да");
    }

    @Override
    public void reload() {
        file.load();
    }

    @Override
    public void disable() {
        reminders.values().forEach(BukkitTask::cancel);
        reminders.clear();
        HandlerList.unregisterAll(this);
    }

    private YamlConfiguration cfg() {
        return file.yaml();
    }

    public boolean isLoggedIn(Player p) {
        return !pending.contains(p.getUniqueId());
    }

    private Account load(UUID uuid) {
        try {
            return plugin.db().first("SELECT * FROM auth_accounts WHERE uuid = ?", rs -> {
                Account a = new Account(UUID.fromString(rs.getString("uuid")), rs.getString("name"));
                a.hash = rs.getString("hash");
                a.regIp = rs.getString("reg_ip");
                a.regDate = rs.getLong("reg_date");
                a.sessionIp = rs.getString("session_ip");
                a.sessionUntil = rs.getLong("session_until");
                a.lastLogin = rs.getLong("last_login");
                a.premium = rs.getInt("premium") == 1;
                return a;
            }, uuid.toString());
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Авторизация: ошибка чтения базы: " + e.getMessage());
            return null;
        }
    }

    private Account loadByName(String name) {
        try {
            String id = plugin.db().first("SELECT uuid FROM auth_accounts WHERE name_lower = ?", rs -> rs.getString(1), name.toLowerCase(Locale.ROOT));
            return id == null ? null : load(UUID.fromString(id));
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Авторизация: ошибка чтения базы: " + e.getMessage());
            return null;
        }
    }

    private static String ip(Player p) {
        InetSocketAddress a = p.getAddress();
        return a == null || a.getAddress() == null ? "" : a.getAddress().getHostAddress();
    }

    private long sessionMillis() {
        long s = Durations.parseSeconds(cfg().getString("session.duration", "30d"));
        return (s <= 0 ? 30L * 86400L : s) * 1000L;
    }

    private boolean sessionValid(Account a, String ip) {
        if (a == null || !cfg().getBoolean("session.enabled", true)) {
            return false;
        }
        if (a.sessionUntil <= System.currentTimeMillis()) {
            return false;
        }
        return !cfg().getBoolean("session.same-ip", true) || ip.equals(a.sessionIp);
    }

    private void send(CommandSender to, String key, String... vars) {
        Fx.send(plugin, texts, to, "messages." + key, vars);
    }

    private String raw(String key, String... vars) {
        return Fx.raw(plugin, texts, "messages." + key, vars);
    }

    @SuppressWarnings("unchecked")
    private void hookPremium() {
        if (premiumHook) {
            return;
        }
        try {
            Class<? extends org.bukkit.event.Event> c = (Class<? extends org.bukkit.event.Event>) Class.forName("org.dreeam.leaf.event.AsyncPreAuthenticateEvent");
            java.lang.reflect.Method getName = c.getMethod("getUsername");
            plugin.getServer().getPluginManager().registerEvent(c, this, EventPriority.HIGH, (l, ev) -> {
                if (!c.isInstance(ev) || !(ev instanceof Cancellable cc)) {
                    return;
                }
                try {
                    String name = (String) getName.invoke(ev);
                    Account a = name == null ? null : loadByName(name);
                    if (a != null && a.premium) {
                        cc.setCancelled(false);
                    }
                } catch (ReflectiveOperationException ignored) {
                }
            }, plugin, false);
            premiumHook = true;
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("Ядро не поддерживает лицензионный вход (нужен Leaf): /premium выключен.");
        }
    }

    private static boolean onlineUuid(UUID id) {
        return id != null && id.version() == 4;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPremiumPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED || !onlineUuid(e.getUniqueId())) {
            return;
        }
        Account a = loadByName(e.getName());
        if (a == null || !a.premium) {
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Fx.parse(raw("premium-not-linked")));
            return;
        }
        if (cfg().getBoolean("premium.real-uuid", true)) {
            UUID real = e.getUniqueId();
            if (!a.uuid.equals(real) && !moveAccount(a, real)) {
                e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Fx.parse(raw("premium-move-failed")));
                return;
            }
            premiumJoin.add(real);
            return;
        }
        if (onlineUuid(a.uuid)) {
            UUID offline = offlineUuid(a.name);
            if (!moveAccount(a, offline)) {
                e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Fx.parse(raw("premium-move-failed")));
                return;
            }
            a = load(offline);
            if (a == null) {
                return;
            }
        }
        com.destroystokyo.paper.profile.PlayerProfile from = e.getPlayerProfile();
        com.destroystokyo.paper.profile.PlayerProfile to = Bukkit.createProfile(a.uuid, a.name);
        for (com.destroystokyo.paper.profile.ProfileProperty prop : from.getProperties()) {
            to.setProperty(prop);
        }
        e.setPlayerProfile(to);
        premiumJoin.add(a.uuid);
    }

    private static UUID offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private boolean moveAccount(Account a, UUID to) {
        UUID from = a.uuid;
        if (from.equals(to)) {
            return true;
        }
        if (Bukkit.getPlayer(from) != null || Bukkit.getPlayer(to) != null) {
            return false;
        }
        try {
            java.util.concurrent.CompletableFuture<Integer> rows = new java.util.concurrent.CompletableFuture<>();
            plugin.db().async(() -> {
                try {
                    rows.complete(plugin.db().replaceEverywhere(from.toString(), to.toString()));
                } catch (Exception ex) {
                    rows.completeExceptionally(ex);
                }
            });
            int n = rows.get(30, java.util.concurrent.TimeUnit.SECONDS);
            int files = Bukkit.getScheduler().callSyncMethod(plugin, () -> {
                plugin.moved(from, to);
                return moveFiles(from, to);
            }).get(30, java.util.concurrent.TimeUnit.SECONDS);
            cache.remove(from);
            cache.remove(to);
            plugin.getLogger().info("Аккаунт " + a.name + " перенесен " + from + " -> " + to + " (строк в базе: " + n + ", файлов: " + files + ")");
            return true;
        } catch (Exception ex) {
            plugin.getLogger().log(Level.SEVERE, "Не удалось перенести аккаунт " + a.name + " " + from + " -> " + to, ex);
            return false;
        }
    }

    private int moveFiles(UUID from, UUID to) throws java.io.IOException {
        if (Bukkit.getWorlds().isEmpty()) {
            return 0;
        }
        java.io.File root = Bukkit.getWorlds().get(0).getWorldFolder();
        String[][] kinds = {{"playerdata", ".dat"}, {"playerdata", ".dat_old"}, {"stats", ".json"}, {"advancements", ".json"}};
        int n = 0;
        for (String[] k : kinds) {
            java.io.File dir = new java.io.File(root, k[0]);
            java.io.File src = new java.io.File(dir, from + k[1]);
            if (!src.isFile()) {
                continue;
            }
            java.io.File dst = new java.io.File(dir, to + k[1]);
            if (dst.exists()) {
                java.nio.file.Files.move(dst.toPath(), new java.io.File(dir, to + k[1] + ".bak-" + System.currentTimeMillis()).toPath());
            }
            java.nio.file.Files.move(src.toPath(), dst.toPath());
            n++;
        }
        return n;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return;
        }
        String name = e.getName();
        UUID uid = e.getPlayerProfile().getId() != null ? e.getPlayerProfile().getId() : e.getUniqueId();
        Account byName = loadByName(name);
        if (byName != null && !byName.premium && onlineUuid(byName.uuid) && !onlineUuid(uid) && !byName.uuid.equals(uid)) {
            if (!moveAccount(byName, uid)) {
                e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Fx.parse(raw("premium-move-failed")));
                return;
            }
            byName = loadByName(name);
        }
        if (byName != null && byName.premium && !premiumJoin.contains(byName.uuid)) {
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Fx.parse(raw("premium-required", "name", byName.name)));
            return;
        }
        if (byName != null && !byName.uuid.equals(uid) && cfg().getBoolean("protect-name-case", true)) {
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Fx.parse(raw("kick-name-taken", "name", byName.name)));
            return;
        }
        Account a = load(uid);
        if (a != null) {
            cache.put(uid, a);
        } else {
            cache.remove(uid);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        Account a = cache.get(id);
        if (a == null) {
            a = load(id);
            if (a != null) {
                cache.put(id, a);
            }
        }
        attempts.remove(id);
        joinedAt.put(id, System.currentTimeMillis());
        if (premiumJoin.remove(id) && a != null && a.premium) {
            pending.remove(id);
            Account acc = a;
            startSession(acc, ip(p));
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) {
                    send(p, "premium-login");
                }
            });
            return;
        }
        if (sessionValid(a, ip(p))) {
            pending.remove(id);
            Account acc = a;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) {
                    send(p, "session-restored", "left", Durations.format((acc.sessionUntil - System.currentTimeMillis()) / 1000L));
                }
            });
            return;
        }
        lock(p, a != null);
    }

    private void lock(Player p, boolean registered) {
        UUID id = p.getUniqueId();
        pending.add(id);
        joinedAt.put(id, System.currentTimeMillis());
        if (cfg().getBoolean("lock.blindness", true)) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, PotionEffect.INFINITE_DURATION, 0, false, false, false));
        }
        BukkitTask old = reminders.remove(id);
        if (old != null) {
            old.cancel();
        }
        if (cfg().getBoolean("captcha.enabled", true)) {
            captcha.put(id, newCode());
            captchaFails.remove(id);
        }
        int every = Math.max(1, cfg().getInt("lock.remind-seconds", 5));
        long timeout = Math.max(10, cfg().getLong("lock.timeout-seconds", 90)) * 1000L;
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!p.isOnline() || !pending.contains(id)) {
                BukkitTask t = reminders.remove(id);
                if (t != null) {
                    t.cancel();
                }
                return;
            }
            long left = timeout - (System.currentTimeMillis() - joinedAt.getOrDefault(id, System.currentTimeMillis()));
            if (left <= 0) {
                p.kick(Fx.parse(raw("kick-timeout")));
                return;
            }
            String sec = String.valueOf((left + 999) / 1000);
            String code = captcha.get(id);
            if (code != null) {
                send(p, "captcha-remind", "seconds", sec, "code", "<bold>" + show(code) + "</bold>");
                Fx.title(p, raw("captcha-title", "code", show(code)), raw("captcha-subtitle", "seconds", sec), 0, every * 20 + 10, 5);
                return;
            }
            boolean reg = cache.containsKey(id);
            send(p, reg ? "remind-login" : "remind-register", "seconds", sec);
            Fx.title(p, raw(reg ? "title-login" : "title-register", "seconds", sec),
                    raw(reg ? "subtitle-login" : "subtitle-register", "seconds", sec), 0, every * 20 + 10, 5);
        }, 5L, every * 20L);
        reminders.put(id, task);
        Fx.sound(p, cfg().getString(registered ? "sounds.need-login" : "sounds.need-register"));
    }

    private String newCode() {
        int len = Math.max(3, Math.min(8, cfg().getInt("captcha.length", 4)));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) {
            sb.append(random.nextInt(10));
        }
        return sb.toString();
    }

    private String show(String code) {
        List<String> colors = cfg().getStringList("captcha.colors");
        if (colors.isEmpty()) {
            colors = List.of("<#7CFC00>", "<#FFD36E>", "<#4FA8FF>", "<#FF7AB6>", "<white>");
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < code.length(); i++) {
            if (i > 0) {
                sb.append(" ");
            }
            sb.append(colors.get(random.nextInt(colors.size()))).append(code.charAt(i));
        }
        return sb.toString();
    }

    private void captchaPassed(Player p) {
        UUID id = p.getUniqueId();
        captcha.remove(id);
        captchaFails.remove(id);
        joinedAt.put(id, System.currentTimeMillis());
        p.resetTitle();
        send(p, "captcha-ok");
        Fx.sound(p, cfg().getString("sounds.success"));
        boolean reg = cache.containsKey(id);
        send(p, reg ? "remind-login" : "remind-register", "seconds", String.valueOf(Math.max(10, cfg().getLong("lock.timeout-seconds", 90))));
        Fx.title(p, raw(reg ? "title-login" : "title-register", "seconds", ""), raw(reg ? "subtitle-login" : "subtitle-register", "seconds", ""), 0, 100, 5);
    }

    private void captchaFailed(Player p) {
        UUID id = p.getUniqueId();
        int fails = captchaFails.merge(id, 1, Integer::sum);
        int max = Math.max(1, cfg().getInt("captcha.max-attempts", 3));
        if (fails >= max) {
            p.kick(Fx.parse(raw("kick-captcha")));
            return;
        }
        String code = newCode();
        captcha.put(id, code);
        send(p, "captcha-wrong", "left", String.valueOf(max - fails), "code", "<bold>" + show(code) + "</bold>");
        Fx.sound(p, cfg().getString("sounds.fail"));
        Fx.title(p, raw("captcha-title", "code", show(code)), raw("captcha-subtitle", "seconds", ""), 0, 120, 5);
    }

    private void unlock(Player p, String key, String... vars) {
        UUID id = p.getUniqueId();
        pending.remove(id);
        attempts.remove(id);
        captcha.remove(id);
        captchaFails.remove(id);
        BukkitTask t = reminders.remove(id);
        if (t != null) {
            t.cancel();
        }
        if (cfg().getBoolean("lock.blindness", true)) {
            p.removePotionEffect(PotionEffectType.BLINDNESS);
        }
        p.resetTitle();
        send(p, key, vars);
        Fx.title(p, raw("title-welcome", "player", p.getName()), raw("subtitle-welcome", "player", p.getName()), 5, 40, 10);
        Fx.sound(p, cfg().getString("sounds.success"));
    }

    private void startSession(Account a, String ip) {
        long now = System.currentTimeMillis();
        a.sessionIp = ip;
        a.sessionUntil = now + sessionMillis();
        a.lastLogin = now;
        plugin.db().updateAsync("UPDATE auth_accounts SET session_ip = ?, session_until = ?, last_login = ?, name = ? WHERE uuid = ?",
                a.sessionIp, a.sessionUntil, a.lastLogin, a.name, a.uuid.toString());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        pending.remove(id);
        attempts.remove(id);
        busy.remove(id);
        joinedAt.remove(id);
        cache.remove(id);
        captcha.remove(id);
        captchaFails.remove(id);
        BukkitTask t = reminders.remove(id);
        if (t != null) {
            t.cancel();
        }
    }

    private boolean locked(Player p) {
        return p != null && pending.contains(p.getUniqueId());
    }

    private void deny(Player p, Cancellable e) {
        if (locked(p)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMove(PlayerMoveEvent e) {
        if (!locked(e.getPlayer())) {
            return;
        }
        Location from = e.getFrom();
        Location to = e.getTo();
        if (from.getX() != to.getX() || from.getZ() != to.getZ() || to.getY() > from.getY()) {
            Location back = from.clone();
            back.setYaw(to.getYaw());
            back.setPitch(to.getPitch());
            e.setTo(back);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        if (locked(e.getPlayer())) {
            e.setCancelled(true);
            Player p = e.getPlayer();
            String code = captcha.get(p.getUniqueId());
            if (code != null) {
                String typed = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                        .serialize(e.message()).replace(" ", "").trim();
                boolean ok = typed.equals(code);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!p.isOnline() || !code.equals(captcha.get(p.getUniqueId()))) {
                        return;
                    }
                    if (ok) {
                        captchaPassed(p);
                    } else {
                        captchaFailed(p);
                    }
                });
                return;
            }
            boolean reg = cache.containsKey(e.getPlayer().getUniqueId());
            send(e.getPlayer(), reg ? "need-login" : "need-register");
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (!locked(e.getPlayer())) {
            return;
        }
        String msg = e.getMessage();
        String first = msg.startsWith("/") ? msg.substring(1) : msg;
        int sp = first.indexOf(' ');
        if (sp >= 0) {
            first = first.substring(0, sp);
        }
        first = first.toLowerCase(Locale.ROOT);
        int colon = first.indexOf(':');
        if (colon >= 0) {
            first = first.substring(colon + 1);
        }
        if (captcha.containsKey(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
            send(e.getPlayer(), "captcha-first");
            return;
        }
        if (cfg().getStringList("lock.allowed-commands").contains(first)) {
            return;
        }
        e.setCancelled(true);
        boolean reg = cache.containsKey(e.getPlayer().getUniqueId());
        send(e.getPlayer(), reg ? "need-login" : "need-register");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        deny(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        deny(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent e) {
        deny(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent e) {
        deny(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent e) {
        deny(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        deny(e.getPlayer(), e);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p) {
            deny(p, e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p) {
            deny(p, e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p) {
            deny(p, e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onOpen(InventoryOpenEvent e) {
        if (e.getPlayer() instanceof Player p) {
            deny(p, e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) {
            deny(p, e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p) {
            deny(p, e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTarget(EntityTargetEvent e) {
        if (e.getTarget() instanceof Player p && locked(p)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFood(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p) {
            deny(p, e);
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        String cmd = command.getName();
        if (cmd.equals("auth")) {
            return admin(sender, args);
        }
        if (cmd.equals("premium")) {
            return premium(sender, args);
        }
        if (!(sender instanceof Player p)) {
            plugin.texts().send(sender, "only-players");
            return true;
        }
        UUID id = p.getUniqueId();
        if (busy.contains(id)) {
            send(p, "busy");
            return true;
        }
        switch (cmd) {
            case "register" -> register(p, args);
            case "login" -> login(p, args);
            case "changepassword" -> change(p, args);
            case "logout" -> logout(p);
            default -> {
            }
        }
        return true;
    }

    private void register(Player p, String[] args) {
        UUID id = p.getUniqueId();
        if (!locked(p)) {
            send(p, "already-logged");
            return;
        }
        if (cache.containsKey(id)) {
            send(p, "already-registered");
            return;
        }
        if (args.length != 2) {
            send(p, "usage-register");
            return;
        }
        if (!args[0].equals(args[1])) {
            send(p, "password-mismatch");
            Fx.sound(p, cfg().getString("sounds.fail"));
            return;
        }
        String problem = Passwords.problem(args[0], p.getName(), cfg().getInt("password.min-length", 6), cfg().getInt("password.max-length", 32));
        if (problem != null) {
            send(p, problem, "min", String.valueOf(cfg().getInt("password.min-length", 6)), "max", String.valueOf(cfg().getInt("password.max-length", 32)));
            Fx.sound(p, cfg().getString("sounds.fail"));
            return;
        }
        String password = args[0];
        String ip = ip(p);
        String name = p.getName();
        int limit = cfg().getInt("max-accounts-per-ip", 3);
        int iterations = Math.max(10000, cfg().getInt("password.iterations", 120000));
        busy.add(id);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String error = null;
            Account a = null;
            try {
                if (limit > 0 && !ip.isEmpty()) {
                    Integer n = plugin.db().first("SELECT COUNT(*) FROM auth_accounts WHERE reg_ip = ?", rs -> rs.getInt(1), ip);
                    if (n != null && n >= limit) {
                        error = "ip-limit";
                    }
                }
                if (error == null) {
                    a = new Account(id, name);
                    a.hash = Passwords.hash(password, iterations);
                    a.regIp = ip;
                    a.regDate = System.currentTimeMillis();
                    plugin.db().update("INSERT INTO auth_accounts (uuid, name, name_lower, hash, reg_ip, reg_date) VALUES (?, ?, ?, ?, ?, ?)",
                            id.toString(), name, name.toLowerCase(Locale.ROOT), a.hash, a.regIp, a.regDate);
                }
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Авторизация: не удалось сохранить аккаунт " + name + ": " + e.getMessage());
                error = "db-error";
            }
            String err = error;
            Account acc = a;
            Bukkit.getScheduler().runTask(plugin, () -> {
                busy.remove(id);
                if (!p.isOnline()) {
                    return;
                }
                if (err != null) {
                    send(p, err, "limit", String.valueOf(limit));
                    Fx.sound(p, cfg().getString("sounds.fail"));
                    return;
                }
                cache.put(id, acc);
                startSession(acc, ip);
                plugin.getLogger().info("Игрок " + name + " зарегистрировался.");
                unlock(p, "registered", "days", Durations.format(sessionMillis() / 1000L));
            });
        });
    }

    private void login(Player p, String[] args) {
        UUID id = p.getUniqueId();
        if (!locked(p)) {
            send(p, "already-logged");
            return;
        }
        Account a = cache.get(id);
        if (a == null) {
            send(p, "not-registered");
            return;
        }
        if (args.length != 1) {
            send(p, "usage-login");
            return;
        }
        String password = args[0];
        String ip = ip(p);
        busy.add(id);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = Passwords.verify(password, a.hash);
            Bukkit.getScheduler().runTask(plugin, () -> {
                busy.remove(id);
                if (!p.isOnline()) {
                    return;
                }
                if (!ok) {
                    int n = attempts.merge(id, 1, Integer::sum);
                    int max = cfg().getInt("max-attempts", 5);
                    if (n >= max) {
                        plugin.getLogger().warning("Игрок " + p.getName() + " (" + ip + ") ввел неверный пароль " + n + " раз и кикнут.");
                        p.kick(Fx.parse(raw("kick-attempts")));
                        return;
                    }
                    send(p, "wrong-password", "left", String.valueOf(max - n));
                    Fx.sound(p, cfg().getString("sounds.fail"));
                    return;
                }
                a.name = p.getName();
                startSession(a, ip);
                unlock(p, "logged-in", "days", Durations.format(sessionMillis() / 1000L));
            });
        });
    }

    private void change(Player p, String[] args) {
        UUID id = p.getUniqueId();
        if (locked(p)) {
            send(p, "need-login");
            return;
        }
        Account a = cache.get(id);
        if (a == null) {
            a = load(id);
        }
        if (a == null) {
            send(p, "not-registered");
            return;
        }
        if (args.length != 2) {
            send(p, "usage-change");
            return;
        }
        String problem = Passwords.problem(args[1], p.getName(), cfg().getInt("password.min-length", 6), cfg().getInt("password.max-length", 32));
        if (problem != null) {
            send(p, problem, "min", String.valueOf(cfg().getInt("password.min-length", 6)), "max", String.valueOf(cfg().getInt("password.max-length", 32)));
            return;
        }
        Account acc = a;
        String oldPass = args[0];
        String newPass = args[1];
        int iterations = Math.max(10000, cfg().getInt("password.iterations", 120000));
        busy.add(id);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = Passwords.verify(oldPass, acc.hash);
            String hash = ok ? Passwords.hash(newPass, iterations) : null;
            if (ok) {
                acc.hash = hash;
                plugin.db().updateAsync("UPDATE auth_accounts SET hash = ? WHERE uuid = ?", hash, id.toString());
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                busy.remove(id);
                if (!p.isOnline()) {
                    return;
                }
                if (ok) {
                    send(p, "password-changed");
                    Fx.sound(p, cfg().getString("sounds.success"));
                } else {
                    send(p, "wrong-old-password");
                    Fx.sound(p, cfg().getString("sounds.fail"));
                }
            });
        });
    }

    private void logout(Player p) {
        if (locked(p)) {
            send(p, "need-login");
            return;
        }
        Account a = cache.get(p.getUniqueId());
        if (a == null) {
            send(p, "not-registered");
            return;
        }
        a.sessionUntil = 0;
        plugin.db().updateAsync("UPDATE auth_accounts SET session_until = 0 WHERE uuid = ?", a.uuid.toString());
        send(p, "logged-out");
        lock(p, true);
    }

    private boolean admin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.auth.admin")) {
            plugin.texts().send(sender, "no-permission");
            return true;
        }
        if (args.length < 2) {
            send(sender, "admin-help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        String name = args[1];
        Account a = loadByName(name);
        if (a == null) {
            send(sender, "admin-not-found", "player", name);
            return true;
        }
        Player online = Bukkit.getPlayer(a.uuid);
        switch (sub) {
            case "info" -> {
                String session = a.sessionUntil > System.currentTimeMillis()
                        ? Durations.format((a.sessionUntil - System.currentTimeMillis()) / 1000L) : raw("admin-no-session");
                send(sender, "admin-info", "player", a.name, "uuid", a.uuid.toString(),
                        "reg_ip", a.regIp == null ? "-" : a.regIp,
                        "session_ip", a.sessionIp == null ? "-" : a.sessionIp,
                        "session", session,
                        "status", (online == null ? raw("admin-offline") : locked(online) ? raw("admin-not-logged") : raw("admin-logged"))
                                + (a.premium ? raw("admin-premium") : ""));
            }
            case "unregister" -> {
                plugin.db().updateAsync("DELETE FROM auth_accounts WHERE uuid = ?", a.uuid.toString());
                cache.remove(a.uuid);
                send(sender, "admin-unregistered", "player", a.name);
                if (online != null) {
                    online.kick(Fx.parse(raw("kick-unregistered")));
                }
            }
            case "setpassword" -> {
                if (args.length < 3) {
                    send(sender, "admin-help");
                    return true;
                }
                String problem = Passwords.problem(args[2], a.name, cfg().getInt("password.min-length", 6), cfg().getInt("password.max-length", 32));
                if (problem != null) {
                    send(sender, problem, "min", String.valueOf(cfg().getInt("password.min-length", 6)), "max", String.valueOf(cfg().getInt("password.max-length", 32)));
                    return true;
                }
                String pass = args[2];
                int iterations = Math.max(10000, cfg().getInt("password.iterations", 120000));
                Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                    String hash = Passwords.hash(pass, iterations);
                    plugin.db().updateAsync("UPDATE auth_accounts SET hash = ?, session_until = 0 WHERE uuid = ?", hash, a.uuid.toString());
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        Account cached = cache.get(a.uuid);
                        if (cached != null) {
                            cached.hash = hash;
                            cached.sessionUntil = 0;
                        }
                        send(sender, "admin-password-set", "player", a.name);
                    });
                });
            }
            case "unpremium", "cracked" -> {
                setPremium(a, false);
                send(sender, "premium-removed", "player", a.name);
            }
            case "premium" -> {
                setPremium(a, true);
                send(sender, "premium-set", "player", a.name);
                if (online != null) {
                    online.kick(Fx.parse(raw("premium-kick")));
                }
            }
            case "resetsession" -> {
                plugin.db().updateAsync("UPDATE auth_accounts SET session_until = 0 WHERE uuid = ?", a.uuid.toString());
                Account cached = cache.get(a.uuid);
                if (cached != null) {
                    cached.sessionUntil = 0;
                }
                send(sender, "admin-session-reset", "player", a.name);
            }
            default -> send(sender, "admin-help");
        }
        return true;
    }


    private void setPremium(Account a, boolean on) {
        a.premium = on;
        Account cached = cache.get(a.uuid);
        if (cached != null) {
            cached.premium = on;
        }
        plugin.db().updateAsync("UPDATE auth_accounts SET premium = ?, session_until = 0 WHERE uuid = ?", on ? 1 : 0, a.uuid.toString());
        if (!on && onlineUuid(a.uuid)) {
            Player online = Bukkit.getPlayer(a.uuid);
            if (online != null) {
                online.kick(Fx.parse(raw("premium-off-kick")));
            }
        }
    }

    private boolean premium(CommandSender sender, String[] args) {
        if (args.length >= 1 && (args[0].equalsIgnoreCase("remove") || args[0].equalsIgnoreCase("off"))) {
            if (!sender.hasPermission("prisonyfy.auth.admin")) {
                plugin.texts().send(sender, "no-permission");
                return true;
            }
            if (args.length < 2) {
                send(sender, "premium-usage-remove");
                return true;
            }
            Account a = loadByName(args[1]);
            if (a == null) {
                send(sender, "admin-not-found", "player", args[1]);
                return true;
            }
            if (!a.premium) {
                send(sender, "premium-not-set", "player", a.name);
                return true;
            }
            setPremium(a, false);
            send(sender, "premium-removed", "player", a.name);
            return true;
        }
        if (!(sender instanceof Player p)) {
            send(sender, "premium-usage-remove");
            return true;
        }
        if (!premiumHook) {
            send(p, "premium-unsupported");
            return true;
        }
        if (locked(p)) {
            send(p, "premium-login-first");
            return true;
        }
        Account a = cache.get(p.getUniqueId());
        if (a == null) {
            a = load(p.getUniqueId());
        }
        if (a == null) {
            send(p, "premium-login-first");
            return true;
        }
        if (a.premium) {
            send(p, "premium-already");
            return true;
        }
        if (args.length == 0 || !args[0].equalsIgnoreCase("confirm")) {
            premiumConfirm.put(p.getUniqueId(), System.currentTimeMillis());
            send(p, "premium-warn", "player", p.getName());
            return true;
        }
        Long asked = premiumConfirm.remove(p.getUniqueId());
        if (asked == null || System.currentTimeMillis() - asked > 60_000L) {
            send(p, "premium-warn", "player", p.getName());
            premiumConfirm.put(p.getUniqueId(), System.currentTimeMillis());
            return true;
        }
        Account acc = a;
        String name = p.getName();
        send(p, "premium-checking");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Boolean licensed = licensed(name);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!p.isOnline()) {
                    return;
                }
                if (licensed == null) {
                    send(p, "premium-api-error");
                    return;
                }
                if (!licensed) {
                    send(p, "premium-not-licensed", "name", name);
                    return;
                }
                setPremium(acc, true);
                plugin.getLogger().info("Лицензионный вход включен для " + name);
                p.kick(Fx.parse(raw("premium-kick")));
            });
        });
        return true;
    }

    private Boolean licensed(String name) {
        try {
            java.net.http.HttpClient http = java.net.http.HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(8)).build();
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder(java.net.URI.create(
                            cfg().getString("premium.profile-api", "https://api.mojang.com/users/profiles/minecraft/")
                                    + java.net.URLEncoder.encode(name, java.nio.charset.StandardCharsets.UTF_8)))
                    .timeout(java.time.Duration.ofSeconds(10)).header("User-Agent", "Prisonyfy").GET().build();
            int code = http.send(req, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
            if (code == 200) {
                return true;
            }
            if (code == 204 || code == 404) {
                return false;
            }
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (command.getName().equals("premium")) {
            if (args.length == 1) {
                return Fx.filter(sender.hasPermission("prisonyfy.auth.admin") ? List.of("confirm", "remove") : List.of("confirm"), args[0]);
            }
            if (args.length == 2 && args[0].equalsIgnoreCase("remove") && sender.hasPermission("prisonyfy.auth.admin")) {
                List<String> names = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    names.add(p.getName());
                }
                return Fx.filter(names, args[1]);
            }
            return List.of();
        }
        if (!command.getName().equals("auth") || !sender.hasPermission("prisonyfy.auth.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            return Fx.filter(List.of("info", "unregister", "setpassword", "resetsession", "premium", "unpremium"), args[0]);
        }
        if (args.length == 2) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                names.add(p.getName());
            }
            return Fx.filter(names, args[1]);
        }
        return List.of();
    }
}
