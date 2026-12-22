package dev.tearsmilk.prisonyfy.traders;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public record ItemSpec(boolean coin, String material, int amount, String name, List<String> lore, Map<String, Integer> enchants,
                       String potion, boolean unbreakable, boolean glint, String currency, List<String> only, String model, String icon) {

    public static ItemSpec parse(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof String s) {
            return parseString(s);
        }
        if (o instanceof Map<?, ?> m) {
            return parseMap(m);
        }
        throw new IllegalArgumentException("неверный предмет: " + o);
    }

    static ItemSpec parseString(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            throw new IllegalArgumentException("пустой предмет");
        }
        String mat = s;
        int amount = 1;
        int i = s.lastIndexOf(':');
        if (i < 0) {
            i = s.lastIndexOf(' ');
        }
        if (i > 0) {
            String tail = s.substring(i + 1).trim();
            if (tail.matches("\\d+")) {
                amount = Integer.parseInt(tail);
                mat = s.substring(0, i).trim();
            }
        }
        if (mat.startsWith("minecraft:")) {
            mat = mat.substring("minecraft:".length());
        }
        if (mat.isEmpty() || mat.contains(" ")) {
            throw new IllegalArgumentException("неверный предмет: " + raw);
        }
        if (amount <= 0) {
            throw new IllegalArgumentException("количество должно быть больше 0: " + raw);
        }
        String currency = null;
        boolean coin = mat.equals("coin") || mat.equals("coins");
        if (mat.equals("dollar") || mat.equals("dollars") || mat.equals("$") || mat.equals("money")) {
            return new ItemSpec(true, "paper", amount, null, List.of(), Map.of(), null, false, false, "dollar", List.of(), null, null);
        }
        if (!coin && mat.matches("coins?[.:].*")) {
            coin = true;
            currency = mat.replaceFirst("^coins?[.:]", "");
            if (currency.isEmpty() || !currency.matches("[a-z0-9_-]+")) {
                throw new IllegalArgumentException("неверная валюта: " + raw);
            }
        }
        return new ItemSpec(coin, coin ? "sunflower" : mat, amount, null, List.of(), Map.of(), null, false, false, currency, List.of(), null, null);
    }

    static ItemSpec parseMap(Map<?, ?> m) {
        Object matObj = m.containsKey("material") ? m.get("material") : m.get("item");
        if (matObj == null) {
            throw new IllegalArgumentException("нет material: " + m);
        }
        ItemSpec base = parseString(String.valueOf(matObj));
        int amount = base.amount();
        Object a = m.get("amount");
        if (a != null) {
            try {
                amount = Integer.parseInt(String.valueOf(a).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("неверное amount: " + a);
            }
            if (amount <= 0) {
                throw new IllegalArgumentException("неверное amount: " + a);
            }
        }
        String name = m.get("name") == null ? null : String.valueOf(m.get("name"));
        List<String> lore = new ArrayList<>();
        Object l = m.get("lore");
        if (l instanceof List<?> list) {
            for (Object x : list) {
                lore.add(String.valueOf(x));
            }
        } else if (l != null) {
            lore.add(String.valueOf(l));
        }
        Map<String, Integer> ench = new LinkedHashMap<>();
        Object e = m.get("enchants");
        if (e instanceof Map<?, ?> em) {
            for (Map.Entry<?, ?> en : em.entrySet()) {
                ench.put(key(String.valueOf(en.getKey())), level(String.valueOf(en.getValue())));
            }
        } else if (e instanceof List<?> el) {
            for (Object x : el) {
                String s = String.valueOf(x).trim();
                int i = s.lastIndexOf(':');
                if (i > 0 && s.substring(i + 1).matches("\\d+")) {
                    ench.put(key(s.substring(0, i)), level(s.substring(i + 1)));
                } else {
                    ench.put(key(s), 1);
                }
            }
        }
        String potion = m.get("potion") == null ? null : key(String.valueOf(m.get("potion")));
        boolean unbreakable = Boolean.parseBoolean(String.valueOf(m.get("unbreakable")));
        boolean glint = Boolean.parseBoolean(String.valueOf(m.get("glint")));
        List<String> only = new ArrayList<>();
        Object o = m.get("only");
        if (o instanceof List<?> ol) {
            for (Object x : ol) {
                only.add(String.valueOf(x).trim().toUpperCase(java.util.Locale.ROOT));
            }
        } else if (o != null) {
            for (String x : String.valueOf(o).split(",")) {
                only.add(x.trim().toUpperCase(java.util.Locale.ROOT));
            }
        }
        return new ItemSpec(base.coin(), base.material(), amount, name, List.copyOf(lore), Map.copyOf(ench), potion, unbreakable, glint, base.currency(), List.copyOf(only),
                m.get("model") == null ? null : String.valueOf(m.get("model")), m.get("icon") == null ? null : String.valueOf(m.get("icon")));
    }

    private static String key(String s) {
        String k = s.trim().toLowerCase(Locale.ROOT);
        return k.startsWith("minecraft:") ? k.substring("minecraft:".length()) : k;
    }

    private static int level(String s) {
        try {
            int v = Integer.parseInt(s.trim());
            if (v <= 0 || v > 255) {
                throw new IllegalArgumentException("неверный уровень чар: " + s);
            }
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("неверный уровень чар: " + s);
        }
    }
}
