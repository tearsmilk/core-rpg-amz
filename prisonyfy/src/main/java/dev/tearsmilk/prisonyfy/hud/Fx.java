package dev.tearsmilk.prisonyfy.hud;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.Texts;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Registry;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class Fx {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final Map<String, Key> SOUND_NAMES = new ConcurrentHashMap<>();

    private Fx() {
    }

    public static String fill(String template, String... vars) {
        if (template == null) {
            return "";
        }
        String out = template;
        for (int i = 0; i + 1 < vars.length; i += 2) {
            out = out.replace("<" + vars[i] + ">", vars[i + 1] == null ? "" : vars[i + 1]);
        }
        return out;
    }

    public static String raw(PrisonyfyPlugin plugin, Texts texts, String key, String... vars) {
        String raw = texts.raw(key);
        if (raw.equals(key)) {
            String shortKey = key.startsWith("messages.") ? key.substring(9) : key;
            String shared = plugin.texts().raw(shortKey);
            raw = shared.equals(shortKey) ? key : shared;
        }
        String prefix = texts.prefix().isEmpty() ? plugin.texts().prefix() : texts.prefix();
        return fill(raw.replace("<prefix>", prefix), vars);
    }

    public static Component msg(PrisonyfyPlugin plugin, Texts texts, String key, String... vars) {
        return parse(raw(plugin, texts, key, vars));
    }

    public static void send(PrisonyfyPlugin plugin, Texts texts, CommandSender to, String key, String... vars) {
        String r = raw(plugin, texts, key, vars);
        if (r.isEmpty()) {
            return;
        }
        to.sendMessage(parse(r));
    }

    public static Component parse(String text) {
        if (text == null || text.isEmpty()) {
            return Component.empty();
        }
        try {
            return MM.deserialize(text);
        } catch (RuntimeException e) {
            return Component.text(text);
        }
    }

    public static Component item(String text) {
        return parse(text).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public static void sound(Player p, String spec) {
        if (p == null || spec == null || spec.isBlank()) {
            return;
        }
        String[] parts = spec.trim().split("\\s+");
        float volume = 1f;
        float pitch = 1f;
        try {
            if (parts.length > 1) {
                volume = Float.parseFloat(parts[1]);
            }
            if (parts.length > 2) {
                pitch = Float.parseFloat(parts[2]);
            }
            Key key = soundKey(parts[0]);
            if (key != null) {
                p.playSound(Sound.sound(key, Sound.Source.MASTER, volume, pitch));
            }
        } catch (RuntimeException ignored) {
        }
    }

    private static Key soundKey(String name) {
        if (name.contains(".") || name.contains(":")) {
            return Key.key(name.toLowerCase(Locale.ROOT));
        }
        String upper = name.toUpperCase(Locale.ROOT);
        Key cached = SOUND_NAMES.get(upper);
        if (cached != null) {
            return cached;
        }
        for (org.bukkit.NamespacedKey nk : Registry.SOUNDS.keyStream().toList()) {
            if (nk.getKey().replace('.', '_').toUpperCase(Locale.ROOT).equals(upper)) {
                SOUND_NAMES.put(upper, nk);
                return nk;
            }
        }
        return null;
    }

    public static void title(Player p, String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        if ((title == null || title.isEmpty()) && (subtitle == null || subtitle.isEmpty())) {
            return;
        }
        p.showTitle(Title.title(parse(title), parse(subtitle), Title.Times.times(
                Duration.ofMillis(fadeIn * 50L), Duration.ofMillis(stay * 50L), Duration.ofMillis(fadeOut * 50L))));
    }

    public static boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9_\\-]{1,32}");
    }

    public static java.util.List<String> filter(java.util.Collection<String> options, String typed) {
        String t = typed.toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(t)).sorted().toList();
    }
}
