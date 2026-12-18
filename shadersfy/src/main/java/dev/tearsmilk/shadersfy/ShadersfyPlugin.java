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
    private final PackHost host = new PackHost();
    private volatile byte[] baseZip;
    private volatile String baseUrl;
    private dev.tearsmilk.shadersfy.core.CoreShaders core;
    private dev.tearsmilk.shadersfy.text.TextFx text;
    private dev.tearsmilk.shadersfy.titles.Titles titles;
    private dev.tearsmilk.shadersfy.styles.Styles nicks;
    private dev.tearsmilk.shadersfy.styles.Styles chats;
    private BukkitTask checkTask;
    private dev.tearsmilk.shadersfy.items.CustomItems items;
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
        items = new dev.tearsmilk.shadersfy.items.CustomItems(this);
        items.enable();
        if (getConfig().getBoolean("coreshaders.enabled", false)) {
            core = new dev.tearsmilk.shadersfy.core.CoreShaders(this, this::rebuild);
            core.enable();
        } else {
            var cs = getCommand("coreshaders");
            if (cs != null) {
                cs.setExecutor((sender, c, l, a) -> {
                    msg(sender, "coreshaders-off");
                    return true;
                });
                cs.setTabCompleter((sender, c, l, a) -> List.of());
            }
        }
        hookPrisonyfy();
        startHost();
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
        if (core != null) {
            core.disable();
        }
        if (checkTask != null) {
            checkTask.cancel();
        }
        host.stop();
    }

    private void startHost() {
        host.stop();
        if (!getConfig().getBoolean("pack.host.enabled", false)) {
            return;
        }
        String bind = getConfig().getString("pack.host.bind", "0.0.0.0");
        int port = getConfig().getInt("pack.host.port", 0);
        if (port <= 0 || hostUrl().isEmpty()) {
            getLogger().warning("pack.host: не задан port или public-url, свой хостинг пака выключен");
            return;
        }
        try {
            host.start(bind, port);
            getLogger().info("Хостинг пака: " + bind + ":" + port + " -> " + hostUrl());
        } catch (java.io.IOException | RuntimeException e) {
            getLogger().warning("Не удалось открыть порт " + port + " для пака: " + e.getMessage());
        }
    }

    private String hostUrl() {
        String u = getConfig().getString("pack.host.public-url", "").trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    private record Built(PackService.Pack pack, byte[] hosted, int extras) {
    }

    private Built build(String url, byte[] base) {
        java.util.Map<String, byte[]> extras;
        try {
            extras = PackHost.extras(getDataFolder().toPath().resolve("pack"));
        } catch (java.io.IOException e) {
            getLogger().warning("Не прочитать plugins/Shadersfy/pack: " + e.getMessage());
            extras = java.util.Map.of();
        }
        if (extras.isEmpty() || !host.running()) {
            return new Built(PackService.of(url, base), null, extras.size());
        }
        try {
            byte[] merged = PackHost.merge(base, extras);
            return new Built(PackService.of(hostUrl() + "/Shadersfy.zip", merged), merged, extras.size());
        } catch (java.io.IOException e) {
            getLogger().warning("Не удалось собрать пак со своими файлами: " + e.getMessage());
            return new Built(PackService.of(url, base), null, extras.size());
        }
    }

    public void rebuild(CommandSender who) {
        byte[] base = baseZip;
        String url = baseUrl;
        if (base == null || url == null) {
            update(who);
            return;
        }
        java.util.concurrent.CompletableFuture.supplyAsync(() -> build(url, base))
                .whenComplete((b, err) -> Bukkit.getScheduler().runTask(this, () -> {
                    if (err != null) {
                        getLogger().warning("Пересборка пака: " + err.getMessage());
                        return;
                    }
                    apply(who, b);
                }));
    }

    private void apply(CommandSender who, Built b) {
        PackService.Pack pack = b.pack();
        if (b.extras() > 0 && b.hosted() == null) {
            getLogger().warning("Своих файлов пака: " + b.extras() + ", но pack.host выключен: они не попадут к игрокам");
            if (who != null) {
                msg(who, "host-off", "count", String.valueOf(b.extras()));
            }
        }
        if (b.hosted() != null) {
            host.set(b.hosted());
        }
        boolean first = packs.pack() == null;
        boolean changed = packs.set(pack);
        if (changed) {
            getLogger().info("Пак " + pack.hash() + " (" + PackService.size(pack.size()) + ") " + pack.url());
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
        packs.download(url).thenApply(body -> {
            baseZip = body;
            baseUrl = url;
            return build(url, body);
        }).whenComplete((b, err) -> Bukkit.getScheduler().runTask(this, () -> {
            if (err != null) {
                String e = PackService.unwrap(err).getMessage();
                getLogger().warning("Пак не скачан с " + url + ": " + e);
                if (who != null) {
                    msg(who, "update-failed", "error", e);
                }
                return;
            }
            apply(who, b);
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

    private final java.util.Map<String, String> factionCache = new java.util.concurrent.ConcurrentHashMap<>();

    private String factionFx(dev.tearsmilk.prisonyfy.factions.FactionsModule fm, Player p) {
        if (!getConfig().getBoolean("factions.enabled", true)) {
            return null;
        }
        var f = fm.of(p.getUniqueId());
        if (f == null) {
            return null;
        }
        String base = "factions.styles." + f.id();
        String text = getConfig().getString(base + ".text");
        String fx = getConfig().getString(base + ".fx");
        if (text == null || fx == null) {
            return null;
        }
        String format = getConfig().getString("factions.format", "<faction> <dark_gray>|</dark_gray> ");
        return factionCache.computeIfAbsent(f.id() + "\u0000" + text + "\u0000" + fx + "\u0000" + format, k -> {
            var spec = dev.tearsmilk.shadersfy.text.FxSpec.parse(fx);
            String rendered = spec == null ? MiniMessage.miniMessage().escapeTags(text) : dev.tearsmilk.shadersfy.text.FxText.miniMessage(text, spec);
            return format.replace("<faction>", rendered);
        });
    }

    private void hookPrisonyfy() {
        Plugin bp = Bukkit.getPluginManager().getPlugin("Prisonyfy");
        if (bp == null || !bp.isEnabled()) {
            getLogger().info("Prisonyfy не найден, плейсхолдеры не добавлены");
            return;
        }
        try {
            var ph = ((dev.tearsmilk.prisonyfy.PrisonyfyPlugin) bp).placeholders();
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
            var factionPrefix = ph.all().get("faction");
            var factionsModule = ((dev.tearsmilk.prisonyfy.PrisonyfyPlugin) bp).module(dev.tearsmilk.prisonyfy.factions.FactionsModule.class);
            if (factionsModule != null) {
                ph.register("faction", p -> {
                    String fx = factionFx(factionsModule, p);
                    if (fx != null) {
                        return fx;
                    }
                    return factionPrefix == null ? "" : factionPrefix.apply(p);
                });
            }
            getLogger().info("Плейсхолдеры для Prisonyfy: %tps%, %time%, %date%, %mspt%, %nick_fx%, %title%, %title_or_prefix%, %chat_style%");
        } catch (LinkageError | ClassCastException e) {
            getLogger().warning("Не удалось подключиться к Prisonyfy: " + e.getMessage());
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
                if (core != null) {
                    core.reload();
                }
                items.load();
                startHost();
                schedule();
                msg(sender, "reloaded");
                update(sender);
            }
            case "update" -> update(sender);
            case "menu" -> {
                if (sender instanceof Player p) {
                    items.open(p);
                } else {
                    msg(sender, "players-only");
                }
            }
            case "give" -> {
                if (args.length < 3) {
                    msg(sender, "usage");
                    return true;
                }
                Player p = Bukkit.getPlayerExact(args[1]);
                if (p == null) {
                    msg(sender, "player-not-found");
                    return true;
                }
                String gcmd = items.command(args[2]);
                if (gcmd != null) {
                    String amount = args.length > 3 ? args[3] : "1";
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), gcmd.replace("{player}", p.getName()).replace("{amount}", amount));
                    msg(sender, "item-given", "item", args[2], "player", p.getName());
                    return true;
                }
                org.bukkit.inventory.ItemStack it = items.item(args[2]);
                if (it == null) {
                    msg(sender, "unknown-item", "item", args[2]);
                    return true;
                }
                p.getInventory().addItem(it).values().forEach(left -> p.getWorld().dropItemNaturally(p.getLocation(), left));
                msg(sender, "item-given", "item", args[2], "player", p.getName());
            }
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
            return filter(List.of("info", "update", "send", "reload", "menu", "give"), args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                names.add(p.getName());
            }
            return filter(names, args[1]);
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("give")) {
            return filter(items.ids(), args[2]);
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
