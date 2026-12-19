package dev.tearsmilk.modyfy.voice;

import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatApi;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.CreateGroupEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.JoinGroupEvent;
import de.maxhenkel.voicechat.api.events.LeaveGroupEvent;
import de.maxhenkel.voicechat.api.events.PlayerConnectedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import dev.tearsmilk.modyfy.ModyfyPlugin;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

final class FactionVoice implements VoicechatPlugin, Listener {

    private final ModyfyPlugin plugin;
    private final FactionSource source = new FactionSource();
    private final Map<String, Group> groups = new ConcurrentHashMap<>();
    private final Map<UUID, String> groupFaction = new ConcurrentHashMap<>();
    private final Map<UUID, String> members = new ConcurrentHashMap<>();
    private final Set<UUID> bypass = ConcurrentHashMap.newKeySet();
    private final Set<UUID> optedOut = ConcurrentHashMap.newKeySet();

    private volatile VoicechatServerApi api;
    private volatile boolean running;
    private volatile boolean allowLeave;
    private volatile boolean hidden;
    private volatile Group.Type type = Group.Type.NORMAL;
    private volatile String nameFormat = "<faction>";
    private final String passwordSecret = UUID.randomUUID().toString();
    private boolean warnedSource;
    private BukkitTask task;

    FactionVoice(ModyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getPluginId() {
        return "modyfy";
    }

    @Override
    public void initialize(VoicechatApi voicechat) {
        if (voicechat instanceof VoicechatServerApi s) {
            api = s;
        }
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(VoicechatServerStartedEvent.class, e -> {
            api = e.getVoicechat();
            later(this::syncAll);
        });
        registration.registerEvent(PlayerConnectedEvent.class, e -> {
            VoicechatConnection c = e.getConnection();
            if (c == null) {
                return;
            }
            UUID id = c.getPlayer().getUuid();
            optedOut.remove(id);
            later(() -> {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    sync(p);
                }
            });
        });
        registration.registerEvent(JoinGroupEvent.class, this::onJoinGroup);
        registration.registerEvent(LeaveGroupEvent.class, this::onLeaveGroup);
        registration.registerEvent(CreateGroupEvent.class, this::onCreateGroup);
    }

    boolean hasApi() {
        return api != null;
    }

    void start() {
        FileConfiguration cfg = plugin.getConfig();
        allowLeave = cfg.getBoolean("modules.voice.allow-leave", false);
        hidden = cfg.getBoolean("modules.voice.hidden", true);
        nameFormat = cfg.getString("modules.voice.group-name", "<faction>");
        type = parseType(cfg.getString("modules.voice.group-type", "normal"));
        long interval = Math.max(1L, cfg.getLong("modules.voice.poll-seconds", 3L)) * 20L;
        warnedSource = false;
        running = true;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::syncAll, 40L, interval);
        if (api == null) {
            plugin.getLogger().info("Голосовой модуль ждет запуска сервера Simple Voice Chat");
        }
        if (!source.ready()) {
            plugin.getLogger().warning("Голосовой модуль: фракции Prisonyfy недоступны, игроки остаются на обычной голосовой связи");
            warnedSource = true;
        }
    }

    void stop() {
        running = false;
        if (task != null) {
            task.cancel();
            task = null;
        }
        HandlerList.unregisterAll(this);
        VoicechatServerApi a = api;
        if (a != null) {
            for (UUID id : groupFaction.keySet()) {
                try {
                    a.removeGroup(id);
                } catch (RuntimeException e) {
                    plugin.getLogger().warning("Не удалось удалить голосовую группу фракции: " + e.getMessage());
                }
            }
        }
        groups.clear();
        groupFaction.clear();
        members.clear();
        optedOut.clear();
        bypass.clear();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        optedOut.remove(id);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Player p = Bukkit.getPlayer(id);
            if (p != null && running) {
                sync(p);
            }
        }, 40L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        members.remove(id);
        optedOut.remove(id);
    }

    private void later(Runnable r) {
        if (!plugin.isEnabled()) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (running) {
                r.run();
            }
        });
    }

    private void syncAll() {
        if (!running || api == null) {
            return;
        }
        if (!source.ready()) {
            if (!warnedSource) {
                plugin.getLogger().warning("Голосовой модуль: фракции Prisonyfy недоступны, игроки остаются на обычной голосовой связи");
                warnedSource = true;
            }
            return;
        }
        warnedSource = false;
        for (Player p : Bukkit.getOnlinePlayers()) {
            sync(p);
        }
    }

    private void sync(Player p) {
        VoicechatServerApi a = api;
        if (!running || a == null || !source.ready()) {
            return;
        }
        UUID id = p.getUniqueId();
        FactionSource.Info f = source.of(id);
        String prev = f == null ? members.remove(id) : members.put(id, f.id());
        if (f != null && !f.id().equals(prev)) {
            optedOut.remove(id);
        }
        VoicechatConnection c = a.getConnectionOf(id);
        if (c == null || !c.isInstalled()) {
            return;
        }
        Group current = c.getGroup();
        if (f == null) {
            if (current != null && groupFaction.containsKey(current.getId())) {
                move(c, id, null);
                send(p, "left", "faction", "");
            }
            return;
        }
        Group target = group(f);
        if (current != null && current.getId().equals(target.getId())) {
            return;
        }
        if (allowLeave && optedOut.contains(id)) {
            return;
        }
        move(c, id, target);
        Group now = c.getGroup();
        if (now != null && now.getId().equals(target.getId())) {
            send(p, "joined", "faction", f.display());
        }
    }

    private void move(VoicechatConnection c, UUID id, Group g) {
        bypass.add(id);
        try {
            c.setGroup(g);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Не удалось перенести игрока в голосовую группу: " + e.getMessage());
        } finally {
            bypass.remove(id);
        }
    }

    private Group group(FactionSource.Info f) {
        return groups.computeIfAbsent(f.id(), k -> {
            UUID gid = UUID.nameUUIDFromBytes(("modyfy:voice:" + k).getBytes(StandardCharsets.UTF_8));
            String plain = MiniMessage.miniMessage().stripTags(f.display());
            String name = nameFormat.replace("<faction>", plain).replace("<id>", k);
            Group g = api.groupBuilder()
                    .setId(gid)
                    .setName(name)
                    .setPassword(passwordSecret + k)
                    .setPersistent(true)
                    .setHidden(hidden)
                    .setType(type)
                    .build();
            groupFaction.put(gid, k);
            return g;
        });
    }

    private UUID uuid(VoicechatConnection c) {
        return c == null || c.getPlayer() == null ? null : c.getPlayer().getUuid();
    }

    private String factionOf(UUID id) {
        String f = members.get(id);
        if (f != null) {
            return f;
        }
        FactionSource.Info i = source.of(id);
        return i == null ? null : i.id();
    }

    private void onJoinGroup(JoinGroupEvent e) {
        if (!running) {
            return;
        }
        UUID id = uuid(e.getConnection());
        Group g = e.getGroup();
        if (id == null || g == null || bypass.contains(id)) {
            return;
        }
        String groupOwner = groupFaction.get(g.getId());
        String mine = factionOf(id);
        if (groupOwner != null) {
            if (groupOwner.equals(mine)) {
                optedOut.remove(id);
                return;
            }
            e.cancel();
            send(id, "denied");
            return;
        }
        if (mine != null && !allowLeave) {
            e.cancel();
            send(id, "locked");
        }
    }

    private void onCreateGroup(CreateGroupEvent e) {
        if (!running) {
            return;
        }
        UUID id = uuid(e.getConnection());
        if (id == null || bypass.contains(id) || allowLeave) {
            return;
        }
        if (factionOf(id) != null) {
            e.cancel();
            send(id, "locked");
        }
    }

    private void onLeaveGroup(LeaveGroupEvent e) {
        if (!running) {
            return;
        }
        VoicechatConnection c = e.getConnection();
        UUID id = uuid(c);
        if (id == null || bypass.contains(id)) {
            return;
        }
        Group g = e.getGroup() != null ? e.getGroup() : c.getGroup();
        if (g == null) {
            return;
        }
        String groupOwner = groupFaction.get(g.getId());
        if (groupOwner == null || !groupOwner.equals(factionOf(id))) {
            return;
        }
        if (allowLeave) {
            optedOut.add(id);
            return;
        }
        e.cancel();
        send(id, "locked");
    }

    private Group.Type parseType(String raw) {
        return switch (raw == null ? "" : raw.toLowerCase(Locale.ROOT)) {
            case "isolated" -> Group.Type.ISOLATED;
            case "open" -> Group.Type.OPEN;
            default -> Group.Type.NORMAL;
        };
    }

    private void send(UUID id, String key) {
        Player p = Bukkit.getPlayer(id);
        if (p != null) {
            send(p, key, "faction", "");
        }
    }

    private void send(Player p, String key, String... vars) {
        String raw = plugin.getConfig().getString("modules.voice.messages." + key, "");
        if (raw.isEmpty()) {
            return;
        }
        raw = raw.replace("<prefix>", plugin.getConfig().getString("messages.prefix", ""));
        for (int i = 0; i + 1 < vars.length; i += 2) {
            raw = raw.replace("<" + vars[i] + ">", vars[i + 1]);
        }
        p.sendMessage(MiniMessage.miniMessage().deserialize(raw));
    }
}
