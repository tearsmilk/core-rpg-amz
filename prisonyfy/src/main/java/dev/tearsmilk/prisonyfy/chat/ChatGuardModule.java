package dev.tearsmilk.prisonyfy.chat;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Durations;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.Lang;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ChatGuardModule implements Module, Listener {

    private static final class Streak {
        String last = "";
        int count;
    }

    private final PrisonyfyPlugin plugin;
    private final Map<UUID, Streak> streaks = new ConcurrentHashMap<>();
    private final Map<UUID, Long> mutes = new ConcurrentHashMap<>();
    private ConfigFile file;
    private Lang lang;

    public ChatGuardModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "chat-guard";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "chat.yml");
        lang = new Lang(plugin, file);
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    @Override
    public void reload() {
        file.load();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
    }

    private static String normalize(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toLowerCase(Locale.ROOT).toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private long left(UUID id) {
        Long until = mutes.get(id);
        if (until == null) {
            return 0;
        }
        long l = until - System.currentTimeMillis();
        if (l <= 0) {
            mutes.remove(id);
            return 0;
        }
        return l;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    void onChat(AsyncChatEvent e) {
        if (!file.yaml().getBoolean("settings.enabled", true)) {
            return;
        }
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        long l = left(id);
        if (l > 0) {
            e.setCancelled(true);
            lang.fail(p, "muted", "time", Durations.format((l + 999) / 1000));
            return;
        }
        if (p.hasPermission("prisonyfy.chat.bypass")) {
            return;
        }
        String text = normalize(PlainTextComponentSerializer.plainText().serialize(e.message()));
        if (text.isEmpty()) {
            text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        }
        Streak s = streaks.computeIfAbsent(id, k -> new Streak());
        synchronized (s) {
            if (text.equals(s.last)) {
                s.count++;
            } else {
                s.last = text;
                s.count = 1;
            }
            int limit = Math.max(2, file.yaml().getInt("settings.same-limit", 3));
            if (s.count < limit) {
                return;
            }
            s.count = 0;
            s.last = "";
        }
        e.setCancelled(true);
        long sec = Math.max(10, Durations.parseSeconds(file.yaml().getString("settings.mute-duration", "5m")));
        mutes.put(id, System.currentTimeMillis() + sec * 1000L);
        String time = Durations.format(sec);
        lang.fail(p, "auto-muted", "time", time);
        plugin.getLogger().info("Автомут " + p.getName() + " на " + time + " за повтор сообщений");
        if (file.yaml().getBoolean("settings.notify-staff", true)) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                for (Player o : Bukkit.getOnlinePlayers()) {
                    if (o != p && o.hasPermission("prisonyfy.chat.unmute")) {
                        lang.send(o, "staff-notice", "player", p.getName(), "time", time);
                    }
                }
            });
        }
    }

    @EventHandler
    void onQuit(PlayerQuitEvent e) {
        streaks.remove(e.getPlayer().getUniqueId());
    }

    public boolean clearMute(UUID id) {
        streaks.remove(id);
        return mutes.remove(id) != null;
    }
}
