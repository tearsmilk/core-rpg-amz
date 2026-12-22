package dev.tearsmilk.prisonyfy.menus;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public final class MenuParser {

    private MenuParser() {
    }

    public static MenuDef parse(String id, ConfigurationSection root) {
        List<String> errors = new ArrayList<>();
        int rows = Math.max(1, Math.min(6, root.getInt("rows", 3)));
        if (root.getInt("rows", 3) != rows) {
            errors.add("rows должно быть от 1 до 6");
        }
        int size = rows * 9;
        MenuDef.ItemDef fill = null;
        if (root.isConfigurationSection("fill")) {
            fill = item("fill", root.getConfigurationSection("fill"), size, errors);
        } else if (root.isString("fill")) {
            fill = new MenuDef.ItemDef("fill", root.getString("fill"), List.of(), 1, " ", List.of(), false, 0, null,
                    null, null, null, 0, List.of(), List.of(), List.of());
        }
        List<MenuDef.ItemDef> items = new ArrayList<>();
        ConfigurationSection s = root.getConfigurationSection("items");
        if (s != null) {
            for (String key : s.getKeys(false)) {
                ConfigurationSection is = s.getConfigurationSection(key);
                if (is == null) {
                    errors.add("items." + key + " должно быть секцией");
                    continue;
                }
                MenuDef.ItemDef d = item(key, is, size, errors);
                if (d.slots().isEmpty()) {
                    errors.add("items." + key + ": не указан slot или slots");
                    continue;
                }
                items.add(d);
            }
        }
        items.sort((a, b) -> Integer.compare(a.priority(), b.priority()));
        return new MenuDef(id, root.getString("title", id), rows, root.getString("permission"),
                Math.max(0, root.getInt("update", 0)), root.getString("open-sound"), fill, List.copyOf(items), errors);
    }

    private static MenuDef.ItemDef item(String key, ConfigurationSection s, int size, List<String> errors) {
        List<Integer> slots = new ArrayList<>();
        if (s.contains("slot")) {
            slots.addAll(slots(s.get("slot"), size, key, errors));
        }
        if (s.contains("slots")) {
            for (Integer i : slots(s.get("slots"), size, key, errors)) {
                if (!slots.contains(i)) {
                    slots.add(i);
                }
            }
        }
        return new MenuDef.ItemDef(key,
                s.getString("material", "STONE"),
                List.copyOf(slots),
                Math.max(1, Math.min(99, s.getInt("amount", 1))),
                s.getString("name"),
                List.copyOf(s.getStringList("lore")),
                s.getBoolean("glow", false),
                s.getInt("custom-model-data", 0),
                s.getString("item-model"),
                s.getString("head"),
                s.getString("head-texture"),
                s.getString("view-permission"),
                s.getInt("priority", 0),
                actions(s.getStringList("actions"), key, errors),
                actions(s.getStringList("left-actions"), key, errors),
                actions(s.getStringList("right-actions"), key, errors));
    }

    public static List<MenuAction> actions(List<String> lines, String key, List<String> errors) {
        List<MenuAction> out = new ArrayList<>();
        for (String line : lines) {
            MenuAction a = MenuAction.parse(line);
            if (a == null) {
                errors.add("items." + key + ": неизвестное действие '" + line + "'");
            } else {
                out.add(a);
            }
        }
        return List.copyOf(out);
    }

    public static List<Integer> slots(Object value, int size, String key, List<String> errors) {
        List<Integer> out = new ArrayList<>();
        if (value == null) {
            return out;
        }
        if (value instanceof Collection<?> c) {
            for (Object o : c) {
                for (Integer i : slots(o, size, key, errors)) {
                    if (!out.contains(i)) {
                        out.add(i);
                    }
                }
            }
            return out;
        }
        String str = String.valueOf(value).trim();
        if (str.contains(",")) {
            return slots(List.of(str.split(",")), size, key, errors);
        }
        try {
            int from;
            int to;
            int dash = str.indexOf('-', 1);
            if (dash > 0) {
                from = Integer.parseInt(str.substring(0, dash).trim());
                to = Integer.parseInt(str.substring(dash + 1).trim());
            } else {
                from = Integer.parseInt(str);
                to = from;
            }
            if (from > to) {
                int t = from;
                from = to;
                to = t;
            }
            for (int i = from; i <= to; i++) {
                if (i < 0 || i >= size) {
                    errors.add("items." + key + ": слот " + i + " вне меню (0-" + (size - 1) + ")");
                    continue;
                }
                out.add(i);
            }
        } catch (NumberFormatException e) {
            errors.add("items." + key + ": неверный слот '" + str + "'");
        }
        return out;
    }
}
