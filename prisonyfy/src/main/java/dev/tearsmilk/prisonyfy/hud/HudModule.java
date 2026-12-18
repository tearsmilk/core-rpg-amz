package dev.tearsmilk.prisonyfy.hud;

import com.destroystokyo.paper.profile.ProfileProperty;
import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.groups.GroupsModule;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.object.ObjectContents;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class HudModule implements Module, Listener {

    private static final String OBJECTIVE = "bf_side";
    private static final java.util.regex.Pattern LINK = java.util.regex.Pattern.compile(
            "(?i)(?:https?://|www\\.)[^\\s<>\"]+|\\b(?:discord\\.gg|discord\\.com|t\\.me|youtu\\.be|youtube\\.com|vk\\.com)/[^\\s<>\"]*");
    private static final net.kyori.adventure.text.TextReplacementConfig LINKS = net.kyori.adventure.text.TextReplacementConfig.builder()
            .match(LINK)
            .replacement((m, b) -> {
                String url = m.group();
                String open = url.regionMatches(true, 0, "http", 0, 4) ? url : "https://" + url;
                return b.clickEvent(net.kyori.adventure.text.event.ClickEvent.openUrl(open))
                        .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(Component.text("Открыть ссылку", net.kyori.adventure.text.format.NamedTextColor.GRAY)))
                        .decorate(net.kyori.adventure.text.format.TextDecoration.UNDERLINED);
            })
            .build();

    private static final MiniMessage CHAT_MM = MiniMessage.builder()
            .tags(TagResolver.resolver(StandardTags.color(), StandardTags.decorations(), StandardTags.gradient(),
                    StandardTags.rainbow(), StandardTags.reset()))
            .build();

    private record ChatCache(String format, boolean formatting) {
    }

    private record TeamSpec(String name, String entry, String prefix, String suffix) {
    }

    private final class Board {
        final Scoreboard scoreboard;
        final List<String> lines = new ArrayList<>();
        final Map<String, String> teams = new HashMap<>();
        String title;
        String header;
        String footer;
        String listName;

        Board(Scoreboard scoreboard) {
            this.scoreboard = scoreboard;
        }
    }

    private final PrisonyfyPlugin plugin;
    private final Map<UUID, Board> boards = new HashMap<>();
    private final HotbarHud hotbar = new HotbarHud();
    private final Map<UUID, ChatCache> chat = new ConcurrentHashMap<>();
    private ConfigFile file;
    private Texts texts;
    private BukkitTask task;
    private long frame;

    public HudModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "hud";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "hud.yml");
        texts = new Texts(file);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        GroupsModule groups = plugin.module(GroupsModule.class);
        if (groups != null) {
            groups.onChange(p -> {
                if (boards.containsKey(p.getUniqueId())) {
                    updatePlayer(p);
                    updateTeams();
                }
            });
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            setup(p);
        }
        startTask();
    }

    @Override
    public void reload() {
        file.load();
        for (Player p : Bukkit.getOnlinePlayers()) {
            reset(p);
            setup(p);
        }
        startTask();
    }

    @Override
    public void disable() {
        if (task != null) {
            task.cancel();
        }
        HandlerList.unregisterAll(this);
        for (Player p : Bukkit.getOnlinePlayers()) {
            reset(p);
            hotbar.hide(p);
        }
        boards.clear();
        chat.clear();
    }

    private YamlConfiguration y() {
        return file.yaml();
    }

    private void startTask() {
        if (task != null) {
            task.cancel();
        }
        long period = Math.max(1, y().getLong("update-interval", 10));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, period, period);
    }

    private String text(Player p, String raw) {
        if (raw == null) {
            return "";
        }
        String s = plugin.placeholders().apply(p, raw);
        return Animation.apply(s, frame, y().getDouble("animation.phase-step", 0.08));
    }

    private String joined(String path) {
        if (y().isList(path)) {
            return String.join("\n", y().getStringList(path));
        }
        return y().getString(path, "");
    }

    private void setup(Player p) {
        Board b = new Board(Bukkit.getScoreboardManager().getNewScoreboard());
        boards.put(p.getUniqueId(), b);
        if (y().getBoolean("sidebar.enabled", true) || y().getBoolean("nametag.enabled", true)) {
            p.setScoreboard(b.scoreboard);
        }
        updatePlayer(p);
        updateTeams();
    }

    private void reset(Player p) {
        Board b = boards.remove(p.getUniqueId());
        chat.remove(p.getUniqueId());
        if (b != null && p.getScoreboard() == b.scoreboard) {
            p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        }
        p.sendPlayerListHeaderAndFooter(Component.empty(), Component.empty());
        p.playerListName(null);
    }

    private void tick() {
        frame++;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (boards.containsKey(p.getUniqueId())) {
                updatePlayer(p);
            }
        }
        updateTeams();
    }

    private void updatePlayer(Player p) {
        Board b = boards.get(p.getUniqueId());
        if (b == null) {
            return;
        }
        if (y().getBoolean("chat.enabled", true)) {
            chat.put(p.getUniqueId(), new ChatCache(text(p, y().getString("chat.format", "%player%: <message>")),
                    p.hasPermission(y().getString("chat.format-permission", "prisonyfy.chat.format"))));
        }
        if (y().getBoolean("tab.enabled", true)) {
            String header = text(p, joined("tab.header"));
            String footer = text(p, joined("tab.footer"));
            if (!header.equals(b.header) || !footer.equals(b.footer)) {
                b.header = header;
                b.footer = footer;
                p.sendPlayerListHeaderAndFooter(Fx.parse(header), Fx.parse(footer));
            }
            String name = text(p, y().getString("tab.player-name", "%player%"));
            String head = y().getBoolean("tab.head", true) ? headKey(p) : "";
            if (!(head + name).equals(b.listName)) {
                b.listName = head + name;
                Component list = Fx.parse(name);
                if (!head.isEmpty()) {
                    list = Component.object(ObjectContents.playerHead(p.getPlayerProfile())).append(Component.space()).append(list);
                }
                p.playerListName(list);
            }
            if (y().getBoolean("tab.sort-by-weight", true)) {
                GroupsModule g = plugin.module(GroupsModule.class);
                dev.tearsmilk.prisonyfy.factions.FactionsModule fm = plugin.module(dev.tearsmilk.prisonyfy.factions.FactionsModule.class);
                int rank = fm == null ? 9 : fm.rank(p);
                int order = (10 - rank) * 100000 + Math.max(0, Math.min(99999, g == null ? 0 : g.weight(p)));
                if (p.getPlayerListOrder() != order) {
                    p.setPlayerListOrder(order);
                }
            }
        }
        if (y().getBoolean("sidebar.enabled", true)) {
            updateSidebar(p, b);
        }
        hotbar.update(p, y().getConfigurationSection("bossbar"), this::text);
    }

    private void updateSidebar(Player p, Board b) {
        Objective o = b.scoreboard.getObjective(OBJECTIVE);
        List<String> raw = y().getStringList("sidebar.lines");
        List<String> mineLines = y().getStringList("sidebar.mine-lines");
        boolean inMine = false;
        if (!mineLines.isEmpty()) {
            dev.tearsmilk.prisonyfy.mines.MinesModule mm = plugin.module(dev.tearsmilk.prisonyfy.mines.MinesModule.class);
            if (mm != null && mm.mineNear(p.getLocation()) != null) {
                raw = mineLines;
                inMine = true;
            }
        }
        if (raw.isEmpty() || (!inMine && y().getBoolean("sidebar.only-mines", false))) {
            if (o != null) {
                o.unregister();
            }
            b.lines.clear();
            b.title = null;
            return;
        }
        String title = text(p, y().getString("sidebar.title", "Prisonyfy"));
        if (o == null) {
            o = b.scoreboard.registerNewObjective(OBJECTIVE, Criteria.DUMMY, Fx.parse(title));
            o.setDisplaySlot(DisplaySlot.SIDEBAR);
            o.numberFormat(NumberFormat.blank());
            b.title = title;
            b.lines.clear();
        } else if (!title.equals(b.title)) {
            o.displayName(Fx.parse(title));
            b.title = title;
        }
        int n = Math.min(raw.size(), 15);
        boolean resize = n != b.lines.size();
        for (int i = 0; i < n; i++) {
            String line = text(p, raw.get(i));
            String entry = "bf#" + i;
            if (!resize && i < b.lines.size() && line.equals(b.lines.get(i))) {
                continue;
            }
            Score s = o.getScore(entry);
            s.setScore(n - i);
            s.customName(Fx.parse(line));
            if (i < b.lines.size()) {
                b.lines.set(i, line);
            } else {
                b.lines.add(line);
            }
        }
        while (b.lines.size() > n) {
            int i = b.lines.size() - 1;
            b.scoreboard.resetScores("bf#" + i);
            b.lines.remove(i);
        }
    }

    private void updateTeams() {
        if (!y().getBoolean("nametag.enabled", true) && !y().getBoolean("tab.sort-by-weight", true)) {
            return;
        }
        GroupsModule g = plugin.module(GroupsModule.class);
        List<TeamSpec> specs = new ArrayList<>();
        boolean tags = y().getBoolean("nametag.enabled", true);
        for (Player p : Bukkit.getOnlinePlayers()) {
            int w = g == null ? 0 : g.weight(p);
            dev.tearsmilk.prisonyfy.factions.FactionsModule fm = plugin.module(dev.tearsmilk.prisonyfy.factions.FactionsModule.class);
            int rank = fm == null ? 9 : fm.rank(p);
            specs.add(new TeamSpec(Animation.teamName(rank, w, p.getName()), p.getName(),
                    tags ? text(p, y().getString("nametag.prefix", "")) : "",
                    tags ? text(p, y().getString("nametag.suffix", "")) : ""));
        }
        Set<String> wanted = new HashSet<>();
        specs.forEach(s -> wanted.add(s.name()));
        for (Board b : boards.values()) {
            for (Team t : List.copyOf(b.scoreboard.getTeams())) {
                String name = t.getName();
                if (name.startsWith("bf") && !wanted.contains(name)) {
                    t.unregister();
                    b.teams.remove(name);
                }
            }
            for (TeamSpec s : specs) {
                Team t = b.scoreboard.getTeam(s.name());
                if (t == null) {
                    t = b.scoreboard.registerNewTeam(s.name());
                    b.teams.remove(s.name());
                }
                if (!t.hasEntry(s.entry())) {
                    t.addEntry(s.entry());
                }
                String key = s.prefix() + '\u0000' + s.suffix();
                if (!key.equals(b.teams.get(s.name()))) {
                    t.prefix(Fx.parse(s.prefix()));
                    t.suffix(Fx.parse(s.suffix()));
                    b.teams.put(s.name(), key);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        setup(p);
        hideXp(p);
        String key;
        if (!p.hasPlayedBefore()) {
            key = "join.first-message";
        } else if (p.hasPermission(y().getString("join.announce-permission", "prisonyfy.join.announce"))) {
            key = "join.announce-message";
        } else {
            key = "join.message";
        }
        String msg = y().getString(key, "");
        e.joinMessage(msg.isEmpty() ? null : Fx.parse(text(p, msg)));
        Fx.title(p, text(p, y().getString("join.title", "")), text(p, y().getString("join.subtitle", "")), 10, 50, 15);
        Fx.sound(p, y().getString("join.sound"));
        String welcome = y().getString("join.welcome", "");
        if (!welcome.isEmpty()) {
            p.sendMessage(Fx.parse(text(p, welcome).replace("<prefix>", plugin.texts().prefix())));
        }
    }

    private void hideXp(Player p) {
        if (y().getBoolean("hide-xp", false)) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline()) {
                    p.sendExperienceChange(0f, 0);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onExp(org.bukkit.event.player.PlayerExpChangeEvent e) {
        hideXp(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLevel(org.bukkit.event.player.PlayerLevelChangeEvent e) {
        hideXp(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(org.bukkit.event.player.PlayerRespawnEvent e) {
        hideXp(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorld(org.bukkit.event.player.PlayerChangedWorldEvent e) {
        hideXp(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        String msg = y().getString("quit.message", "");
        e.quitMessage(msg.isEmpty() ? null : Fx.parse(text(p, msg)));
        boards.remove(p.getUniqueId());
        chat.remove(p.getUniqueId());
        hotbar.forget(p.getUniqueId());
        Bukkit.getScheduler().runTask(plugin, this::updateTeams);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onChatFormat(AsyncChatEvent e) {
        ChatCache c = chat.get(e.getPlayer().getUniqueId());
        if (c != null && c.formatting()) {
            e.message(CHAT_MM.deserialize(PlainTextComponentSerializer.plainText().serialize(e.message())));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        ChatCache c = chat.get(e.getPlayer().getUniqueId());
        if (c == null) {
            return;
        }
        String format = c.format();
        ChatRenderer renderer = (source, displayName, msg, viewer) ->
                MiniMessage.miniMessage().deserialize(format, Placeholder.component("message", msg.replaceText(LINKS)));
        e.renderer(renderer);
    }

    public Texts texts() {
        return texts;
    }

    private static String headKey(Player p) {
        String tex = "";
        for (ProfileProperty pp : p.getPlayerProfile().getProperties()) {
            if ("textures".equals(pp.getName())) {
                tex = pp.getValue();
            }
        }
        return "head:" + tex.hashCode() + ":";
    }

}
