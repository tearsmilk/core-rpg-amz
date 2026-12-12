package dev.tearsmilk.shadersfy;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.text.SimpleDateFormat;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

public final class ShadersfyPlugin extends JavaPlugin implements Listener, TabExecutor {

    private final PackService packs = new PackService();
    private dev.tearsmilk.shadersfy.text.TextFx text;
    private dev.tearsmilk.shadersfy.titles.Titles titles;
    private dev.tearsmilk.shadersfy.styles.Styles nicks;
    private dev.tearsmilk.shadersfy.styles.Styles chats;
    private BukkitTask checkTask;
    private ZoneId zone = ZoneId.of("Europe/Moscow");
    private DateTimeFormatter timeFormat = DateTimeFormatter.ofPattern("HH:mm");
    private DateTimeFormatter dateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    @Override
    public void onEnable() {
        saveDefaultConfig();
        applyConfig();
        Bukkit.getPluginManager().registerEvents(this, this);
        var cmd = getCommand("shadersfy");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        text = new dev.tearsmilk.shadersfy.text.TextFx(this);
        text.enable();
        titles = new dev.tearsmilk.shadersfy.titles.Titles(this);
        titles.enable();
        nicks = new dev.tearsmilk.shadersfy.styles.Styles(this, "nick", "nicks");
        nicks.enable();
        chats = new dev.tearsmilk.shadersfy.styles.Styles(this, "chat", "chatcolor");
        chats.enable();
        hookBlockyfy();
        schedule();
        update(null);
        getLogger().info("Shadersfy aurum-199 запущен");
    }

    @Override
    public void onDisable() {
        if (text != null) {
            text.disable();
        }
        if (nicks != null) {
            nicks.disable();
        }
        if (chats != null) {
            chats.disable();
        }
        if (checkTask != null) {
            checkTask.cancel();
        }
    }

    private void applyConfig() {
        try {
            zone = ZoneId.of(getConfig().getString("placeholders.time-zone", "Europe/Moscow"));
        } catch (RuntimeException e) {
            getLogger().warning("Неверный часовой пояс, беру Europe/Moscow");
            zone = ZoneId.of("Europe/Moscow");
        }
        try {
            timeFormat = DateTimeFormatter.ofPattern(getConfig().getString("placeholders.time-format", "HH:mm"));
            dateFormat = DateTimeFormatter.ofPattern(getConfig().getString("placeholders.date-format", "dd.MM.yyyy"));
        } catch (RuntimeException e) {
            getLogger().warning("Неверный формат времени: " + e.getMessage());
        }
    }

    private void schedule() {
        if (checkTask != null) {
            checkTask.cancel();
            checkTask = null;
        }
        long minutes = getConfig().getLong("pack.check-minutes", 10);
        if (minutes > 0) {
            long ticks = minutes * 60L * 20L;
            checkTask = Bukkit.getScheduler().runTaskTimer(this, () -> update(null), ticks, ticks);
        }
    }

    private String url() {
        return PackService.sourceUrl(getConfig().getString("pack.url", ""),
                getConfig().getString("pack.github.repo", "tearsmilk/core-rpg-amz"),
                getConfig().getString("pack.github.branch", "main"),
                getConfig().getString("pack.github.path", "shadersfy/dist/Shadersfy.zip"));
    }

    private void update(CommandSender who) {
        if (!getConfig().getBoolean("pack.enabled", true)) {
            return;
        }
        if (who != null) {
            msg(who, "updating");
        }
        String url = url();
        packs.fetch(url).whenComplete((pack, err) -> Bukkit.getScheduler().runTask(this, () -> {
            if (err != null) {
                String e = PackService.unwrap(err).getMessage();
                getLogger().warning("Пак не скачан с " + url + ": " + e);
                if (who != null) {
                    msg(who, "update-failed", "error", e);
                }
                return;
            }
            boolean first = packs.pack() == null;
            boolean changed = packs.set(pack);
            if (changed) {
                getLogger().info("Пак " + pack.hash() + " (" + PackService.size(pack.size()) + ") с " + url);
            }
            int count = 0;
            if (changed && (first || getConfig().getBoolean("pack.resend-on-update", true))) {
                count = sendAll();
            }
            if (who != null) {
                if (changed) {
                    msg(who, "updated", "hash", pack.hash().substring(0, 12), "count", String.valueOf(count));
                } else {
                    msg(who, "same", "hash", pack.hash().substring(0, 12));
                }
            }
        }));
    }

    private int sendAll() {
        int n = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            send(p);
            n++;
        }
        return n;
    }

    private void send(Player p) {
        if (!getConfig().getBoolean("pack.enabled", true) || packs.pack() == null) {
            return;
        }
        packs.send(p, getConfig().getBoolean("pack.required", false), text("prompt"));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        long delay = Math.max(1, getConfig().getLong("pack.delay-ticks", 20));
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (p.isOnline()) {
                send(p);
            }
        }, delay);
    }

    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent e) {
        if (!PackService.id().equals(e.getID())) {
            return;
        }
        Player p = e.getPlayer();
        switch (e.getStatus()) {
            case DECLINED -> {
                if (getConfig().getBoolean("pack.kick-on-decline", false)) {
                    p.kick(text("kick"));
                } else {
                    msg(p, "declined");
                }
            }
            case FAILED_DOWNLOAD, INVALID_URL, FAILED_RELOAD -> {
                getLogger().warning("Пак у " + p.getName() + ": " + e.getStatus());
                msg(p, "failed");
            }
            default -> {
            }
        }
    }

    private void hookBlockyfy() {
        Plugin bp = Bukkit.getPluginManager().getPlugin("Blockyfy");
        if (bp == null || !bp.isEnabled()) {
            getLogger().info("Blockyfy не найден, плейсхолдеры не добавлены");
            return;
        }
        try {
            var ph = ((dev.tearsmilk.blockyfy.BlockyfyPlugin) bp).placeholders();
            ph.register("tps", p -> tps());
            ph.register("time", p -> ZonedDateTime.now(zone).format(timeFormat));
            ph.register("date", p -> ZonedDateTime.now(zone).format(dateFormat));
            ph.register("mspt", p -> String.format(Locale.ROOT, "%.1f", Bukkit.getAverageTickTime()));
            ph.register("nick_fx", p -> {
                var st = nicks == null ? null : nicks.current(p);
                if (st != null) {
                    return nicks.render(st, p.getName());
                }
                String mm = text == null ? null : text.nickMiniMessage(p);
                return mm == null ? "<white>" + p.getName() + "</white>" : mm;
            });
            var groupPrefix = ph.all().get("prefix");
            var groupChat = ph.all().get("chat_color");
            ph.register("chat_style", p -> {
                var st = chats == null ? null : chats.current(p);
                if (st != null) {
                    return chats.opening(st);
                }
                return groupChat == null ? "" : groupChat.apply(p);
            });
            ph.register("title", p -> {
                String t = titles == null ? null : titles.prefix(p);
                return t == null ? "" : t;
            });
            ph.register("title_or_prefix", p -> {
                String t = titles == null ? null : titles.prefix(p);
                if (t != null) {
                    return t;
                }
                return groupPrefix == null ? "" : groupPrefix.apply(p);
            });
            getLogger().info("Плейсхолдеры для Blockyfy: %tps%, %time%, %date%, %mspt%, %nick_fx%, %title%, %title_or_prefix%, %chat_style%");
        } catch (LinkageError | ClassCastException e) {
            getLogger().warning("Не удалось подключиться к Blockyfy: " + e.getMessage());
        }
    }

    private static String tps() {
        double t = Math.min(20.0, Bukkit.getTPS()[0]);
        return String.format(Locale.ROOT, "%.1f", t);
    }

    private Component text(String key, String... vars) {
        String raw = getConfig().getString("messages." + key, key);
        List<TagResolver> r = new ArrayList<>();
        for (int i = 0; i + 1 < vars.length; i += 2) {
            r.add(Placeholder.unparsed(vars[i], vars[i + 1]));
        }
        return MiniMessage.miniMessage().deserialize(raw, TagResolver.resolver(r));
    }

    private void msg(CommandSender to, String key, String... vars) {
        String raw = getConfig().getString("messages." + key, "");
        if (!raw.isEmpty()) {
            to.sendMessage(text(key, vars));
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        String sub = args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                reloadConfig();
                applyConfig();
                if (titles != null) {
                    titles.load();
                }
                if (nicks != null) {
                    nicks.load();
                }
                if (chats != null) {
                    chats.load();
                }
                schedule();
                msg(sender, "reloaded");
                update(sender);
            }
            case "update" -> update(sender);
            case "send" -> {
                if (packs.pack() == null) {
                    msg(sender, "not-ready");
                    return true;
                }
                if (args.length < 2 || args[1].equalsIgnoreCase("all")) {
                    msg(sender, "sent", "count", String.valueOf(sendAll()));
                    return true;
                }
                Player p = Bukkit.getPlayerExact(args[1]);
                if (p == null) {
                    msg(sender, "player-not-found");
                    return true;
                }
                send(p);
                msg(sender, "sent", "count", "1");
            }
            case "info" -> {
                PackService.Pack p = packs.pack();
                if (p == null) {
                    msg(sender, "not-ready");
                    return true;
                }
                String checked = new SimpleDateFormat("dd.MM HH:mm:ss").format(new java.util.Date(p.checkedAt()));
                msg(sender, "info", "url", p.url(), "hash", p.hash(), "size", PackService.size(p.size()), "checked", checked);
            }
            default -> msg(sender, "usage");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (args.length == 1) {
            return filter(List.of("info", "update", "send", "reload"), args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("send")) {
            List<String> names = new ArrayList<>();
            names.add("all");
            for (Player p : Bukkit.getOnlinePlayers()) {
                names.add(p.getName());
            }
            return filter(names, args[1]);
        }
        return List.of();
    }

    private static List<String> filter(Collection<String> options, String typed) {
        String t = typed.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String o : options) {
            if (o.toLowerCase(Locale.ROOT).startsWith(t)) {
                out.add(o);
            }
        }
        return out;
    }
}
