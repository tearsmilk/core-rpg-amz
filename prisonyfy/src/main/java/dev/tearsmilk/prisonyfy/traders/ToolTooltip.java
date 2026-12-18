package dev.tearsmilk.prisonyfy.traders;

import dev.tearsmilk.prisonyfy.core.Texts;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ToolTooltip {

    private static final Key FONT = Key.key("shadersfy", "tip");
    private static final List<String> TYPES = List.of("PICKAXE", "SHOVEL", "AXE", "HOE");
    private static final List<String> TIERS = List.of("WOODEN", "STONE", "IRON", "GOLDEN", "DIAMOND", "NETHERITE");
    private static final Map<String, Integer> SPEED = Map.of("WOODEN", 2, "STONE", 4, "IRON", 6, "GOLDEN", 12, "DIAMOND", 8, "NETHERITE", 9);

    private ToolTooltip() {
    }

    public static boolean isTool(Material m) {
        return icon(m) >= 0;
    }

    static int icon(Material m) {
        if (m == Material.SHEARS) {
            return 24;
        }
        String n = m.name();
        int u = n.indexOf('_');
        if (u < 0) {
            return -1;
        }
        int tier = TIERS.indexOf(n.substring(0, u));
        int type = TYPES.indexOf(n.substring(u + 1));
        return tier < 0 || type < 0 ? -1 : type * 6 + tier;
    }

    private static String iconChar(ItemSpec s, int icon) {
        if (s.icon() != null && !s.icon().isEmpty()) {
            return s.icon();
        }
        return String.valueOf((char) (0xE010 + icon));
    }

    private static Component glyph(String s) {
        return Component.text(s).font(FONT).color(NamedTextColor.WHITE).shadowColor(ShadowColor.none())
                .decoration(TextDecoration.ITALIC, false);
    }

    private static Component row(String g, Component text) {
        return Component.empty().append(glyph(g)).append(text);
    }

    private static Component line(Component c) {
        return c.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    private static String t(ConfigurationSection c, String key, String def) {
        return c == null ? def : c.getString(key, def);
    }

    private static String num(long v) {
        String s = Long.toString(v);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) {
                b.append(' ');
            }
            b.append(s.charAt(i));
        }
        return b.toString();
    }

    private static String roman(int n) {
        String[] r = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return n >= 0 && n < r.length ? r[n] : String.valueOf(n);
    }

    public static void apply(ItemMeta meta, Material m, ItemSpec s, ConfigurationSection c) {
        int icon = icon(m);
        if (icon < 0) {
            return;
        }
        String style = t(c, "style", "shadersfy:miner");
        NamespacedKey sk = NamespacedKey.fromString(style);
        if (sk != null) {
            meta.setTooltipStyle(sk);
        }
        Component name = s.name() != null ? Texts.parse(s.name()) : Component.translatable(m.translationKey());
        meta.displayName(line(Component.empty()
                .append(glyph("" + iconChar(s, icon) + ""))
                .append(name)));

        List<Component> lore = new ArrayList<>();
        lore.add(line(row("", Texts.parse(t(c, "subtitle", "<#8c8c96>Инструмент шахтёра")))));
        lore.add(line(glyph("")));
        lore.add(line(row(" ", Texts.parse(t(c, "stats", "<#d0d0d8>Характеристики:")))));
        String bullet = " ";
        String tier = m.name().contains("_") ? m.name().substring(0, m.name().indexOf('_')) : "";
        int eff = s.enchants().getOrDefault("efficiency", 0);
        if (eff > 0) {
            int base = SPEED.getOrDefault(tier, 6);
            long pct = Math.round((eff * eff + 1) * 100.0 / base);
            lore.add(line(row(" ", Texts.parse(t(c, "speed", "<#b4b4bc>Скорость добычи: <#7CFC00>+{v}%").replace("{v}", String.valueOf(pct))))));
        }
        int unb = s.enchants().getOrDefault("unbreaking", 0);
        int max = m.getMaxDurability();
        if (s.unbreakable()) {
            lore.add(line(row(" ", Texts.parse(t(c, "unbreakable", "<#b4b4bc>Прочность: <white>вечная")))));
        } else if (max > 0) {
            lore.add(line(row(" ", Texts.parse(t(c, "durability", "<#b4b4bc>Прочность: <white>{v}")
                    .replace("{v}", num((long) max * (unb + 1)))))));
        }
        for (Map.Entry<String, Integer> e : s.enchants().entrySet()) {
            String k = e.getKey().toLowerCase(Locale.ROOT);
            if (k.equals("efficiency") || k.equals("unbreaking")) {
                continue;
            }
            Enchantment en = io.papermc.paper.registry.RegistryAccess.registryAccess()
                    .getRegistry(io.papermc.paper.registry.RegistryKey.ENCHANTMENT).get(NamespacedKey.minecraft(k));
            if (en == null) {
                continue;
            }
            Component ename = en.description().color(NamedTextColor.WHITE);
            if (en.getMaxLevel() > 1 || e.getValue() > 1) {
                ename = ename.append(Component.text(" " + roman(e.getValue())));
            }
            lore.add(line(row(bullet, Component.text("").color(NamedTextColor.WHITE).append(ename))));
        }
        if (!s.lore().isEmpty()) {
            lore.add(line(row(" ", Texts.parse(t(c, "features", "<#d0d0d8>Особенности:")))));
            for (String l : s.lore()) {
                lore.add(line(row(" ", Texts.parse(l))));
            }
        }
        lore.add(line(glyph("")));
        meta.lore(lore);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS, ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_UNBREAKABLE);
    }
}
