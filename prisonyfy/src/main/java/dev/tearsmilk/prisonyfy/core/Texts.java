package dev.tearsmilk.prisonyfy.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.List;

public final class Texts {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static volatile Texts shared;
    private final ConfigFile file;

    public Texts(ConfigFile file) {
        this.file = file;
    }

    public static MiniMessage mm() {
        return MM;
    }

    public String raw(String key) {
        String s = file.yaml().getString(key);
        return s == null ? key : s;
    }

    public static void shared(Texts texts) {
        shared = texts;
    }

    public String prefix() {
        String s = file.yaml().getString("prefix");
        if ((s == null || s.isEmpty()) && shared != null && shared != this) {
            return shared.prefix();
        }
        return s == null ? "" : s;
    }

    public Component get(String key, String... vars) {
        return parse(raw(key).replace("<prefix>", prefix()), vars);
    }

    public static Component parse(String text, String... vars) {
        List<TagResolver> r = new ArrayList<>();
        for (int i = 0; i + 1 < vars.length; i += 2) {
            r.add(Placeholder.unparsed(vars[i], vars[i + 1]));
        }
        return MM.deserialize(text, TagResolver.resolver(r));
    }

    public void send(CommandSender to, String key, String... vars) {
        to.sendMessage(get(key, vars));
    }
}
