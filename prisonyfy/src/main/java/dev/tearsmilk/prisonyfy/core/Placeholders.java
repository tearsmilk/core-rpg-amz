package dev.tearsmilk.prisonyfy.core;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Placeholders {

    private static final Pattern P = Pattern.compile("%([a-z0-9_]+)%");
    private final Map<String, Function<Player, String>> map = new LinkedHashMap<>();

    public Placeholders() {
        register("player", Player::getName);
        register("online", p -> String.valueOf(Bukkit.getOnlinePlayers().size()));
        register("max_online", p -> String.valueOf(Bukkit.getMaxPlayers()));
        register("world", p -> p.getWorld().getName());
        register("ping", p -> String.valueOf(p.getPing()));
        register("health", p -> String.valueOf((int) Math.ceil(p.getHealth())));
        register("x", p -> String.valueOf(p.getLocation().getBlockX()));
        register("y", p -> String.valueOf(p.getLocation().getBlockY()));
        register("z", p -> String.valueOf(p.getLocation().getBlockZ()));
    }

    public void register(String key, Function<Player, String> value) {
        map.put(key, value);
    }

    public Map<String, Function<Player, String>> all() {
        return map;
    }

    public String apply(Player p, String text) {
        if (text == null || text.indexOf('%') < 0) {
            return text;
        }
        Matcher m = P.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            Function<Player, String> f = map.get(m.group(1));
            String v;
            if (f == null || p == null) {
                v = m.group();
            } else {
                try {
                    v = f.apply(p);
                } catch (RuntimeException e) {
                    v = "?";
                }
                if (v == null) {
                    v = "";
                }
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(v));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
