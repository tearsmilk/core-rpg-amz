package dev.tearsmilk.prisonyfy.groups;

import org.bukkit.configuration.ConfigurationSection;

import java.util.List;
import java.util.Locale;

public record GroupDef(String name, String display, String prefix, String suffix, String chatColor, int weight,
                       List<String> permissions, List<String> inherits) {

    public static GroupDef of(String name, ConfigurationSection s) {
        String id = name.toLowerCase(Locale.ROOT);
        if (s == null) {
            return new GroupDef(id, name, "", "", "", 0, List.of(), List.of());
        }
        return new GroupDef(id,
                s.getString("display", name),
                s.getString("prefix", ""),
                s.getString("suffix", ""),
                s.getString("chat-color", ""),
                s.getInt("weight", 0),
                List.copyOf(s.getStringList("permissions")),
                s.getStringList("inherits").stream().map(x -> x.toLowerCase(Locale.ROOT)).toList());
    }
}
