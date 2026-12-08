package dev.tearsmilk.blockyfy.chat;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.ConfigFile;
import dev.tearsmilk.blockyfy.core.Durations;
import dev.tearsmilk.blockyfy.core.Module;
import dev.tearsmilk.blockyfy.economy.Lang;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ChatGuardModule implements Module, TabExecutor, Listener {

    private static final class Streak {
        String last = "";
        int count;
    }

    private final BlockyfyPlugin plugin;
    private final Map<UUID, Streak> streaks = new ConcurrentHashMap<>();
    private final Map<UUID, Long> mutes = new ConcurrentHashMap<>();
    private ConfigFile file;
    private Lang lang;

    public ChatGuardModule(BlockyfyPlugin plugin) {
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
        plugin.bind("unmute", this);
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
        if (p.hasPermission("blockyfy.chat.bypass")) {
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
                    if (o != p && o.hasPermission("blockyfy.chat.unmute")) {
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

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!sender.hasPermission("blockyfy.chat.unmute")) {
            lang.noPermission(sender);
            return true;
        }
        if (args.length < 1) {
            lang.send(sender, "usage-unmute");
            return true;
        }
        Player online = Bukkit.getPlayerExact(args[0]);
        OfflinePlayer t = online != null ? online : Bukkit.getOfflinePlayerIfCached(args[0]);
        if (t == null) {
            lang.playerNotFound(sender, args[0]);
            return true;
        }
        if (mutes.remove(t.getUniqueId()) == null) {
            lang.fail(sender, "not-muted", "player", String.valueOf(t.getName()));
            return true;
        }
        streaks.remove(t.getUniqueId());
        lang.ok(sender, "unmuted", "player", String.valueOf(t.getName()));
        if (online != null && online != sender) {
            lang.ok(online, "unmuted-you");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (args.length == 1 && sender.hasPermission("blockyfy.chat.unmute")) {
            List<String> names = new ArrayList<>();
            for (UUID id : mutes.keySet()) {
                OfflinePlayer o = Bukkit.getOfflinePlayer(id);
                if (o.getName() != null && left(id) > 0) {
                    names.add(o.getName());
                }
            }
            return Lang.filter(names, args[0]);
        }
        return List.of();
    }
}
