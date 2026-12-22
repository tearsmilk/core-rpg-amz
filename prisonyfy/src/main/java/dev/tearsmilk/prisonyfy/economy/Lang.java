package dev.tearsmilk.prisonyfy.economy;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Texts;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class Lang {

    private static final Set<String> RICH = Set.of("mine", "display", "trader", "region", "currency", "balances", "item", "case", "reward", "fallback", "balance", "amount", "price", "items");

    private final PrisonyfyPlugin plugin;
    private final ConfigFile file;

    public Lang(PrisonyfyPlugin plugin, ConfigFile file) {
        this.plugin = plugin;
        this.file = file;
    }

    public String raw(String key) {
        String s = file.yaml().getString("messages." + key);
        return s == null ? key : s;
    }

    public boolean has(String key) {
        String s = file.yaml().getString("messages." + key);
        return s != null && !s.isEmpty();
    }

    public Component get(String key, String... vars) {
        return format(raw(key), vars);
    }

    public Component format(String text, String... vars) {
        List<TagResolver> r = new ArrayList<>();
        for (int i = 0; i + 1 < vars.length; i += 2) {
            r.add(RICH.contains(vars[i]) ? Placeholder.parsed(vars[i], vars[i + 1]) : Placeholder.unparsed(vars[i], vars[i + 1]));
        }
        return Texts.mm().deserialize(text.replace("<prefix>", plugin.texts().prefix()), TagResolver.resolver(r));
    }

    public void send(CommandSender to, String key, String... vars) {
        if (has(key)) {
            to.sendMessage(get(key, vars));
        }
    }

    public void ok(CommandSender to, String key, String... vars) {
        send(to, key, vars);
        sound(to, "success");
    }

    public void fail(CommandSender to, String key, String... vars) {
        send(to, key, vars);
        sound(to, "fail");
    }

    public void actionbar(Player p, String key, String... vars) {
        if (has(key)) {
            p.sendActionBar(get(key, vars));
        }
    }

    public void title(Player p, String titleKey, String subKey, String... vars) {
        Component t = has(titleKey) ? get(titleKey, vars) : Component.empty();
        Component s = has(subKey) ? get(subKey, vars) : Component.empty();
        p.showTitle(Title.title(t, s, Title.Times.times(Duration.ofMillis(250), Duration.ofMillis(1800), Duration.ofMillis(500))));
    }

    public void sound(CommandSender to, String key) {
        if (!(to instanceof Player p)) {
            return;
        }
        String s = file.yaml().getString("sounds." + key);
        if (s == null || s.isEmpty()) {
            return;
        }
        p.playSound(p.getLocation(), s, 1f, 1f);
    }

    public void noPermission(CommandSender to) {
        plugin.texts().send(to, "no-permission");
        sound(to, "fail");
    }

    public void onlyPlayers(CommandSender to) {
        plugin.texts().send(to, "only-players");
    }

    public void playerNotFound(CommandSender to, String name) {
        plugin.texts().send(to, "player-not-found", "player", name);
        sound(to, "fail");
    }

    public static java.util.List<String> filter(java.util.Collection<String> options, String typed) {
        String t = typed.toLowerCase(java.util.Locale.ROOT);
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String o : options) {
            if (o.toLowerCase(java.util.Locale.ROOT).startsWith(t)) {
                out.add(o);
            }
        }
        return out;
    }
}
