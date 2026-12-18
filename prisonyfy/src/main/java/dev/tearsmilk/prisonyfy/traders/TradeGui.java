package dev.tearsmilk.prisonyfy.traders;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public final class TradeGui {

    private static final Key FONT = Key.key("shadersfy", "trade");
    private static final int CENTER = 187;
    private static final int XL = -46, WL = 46, XC = 56, WC = 170, XR = 276, WR = 46;
    private static Map<Integer, Integer> widths;

    private TradeGui() {
    }

    private static synchronized Map<Integer, Integer> widths() {
        if (widths != null) {
            return widths;
        }
        Map<Integer, Integer> m = new HashMap<>();
        try (InputStream in = TradeGui.class.getClassLoader().getResourceAsStream("font-widths.txt")) {
            if (in != null) {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                String l;
                while ((l = r.readLine()) != null) {
                    String[] p = l.trim().split(" ");
                    if (p.length == 2) {
                        m.put(Integer.parseInt(p[0], 16), Integer.parseInt(p[1]));
                    }
                }
            }
        } catch (Exception ignored) {
        }
        widths = m;
        return m;
    }

    public static int width(Component c, boolean bold) {
        TextDecoration.State s = c.decoration(TextDecoration.BOLD);
        boolean b = s == TextDecoration.State.TRUE || (s == TextDecoration.State.NOT_SET && bold);
        int w = 0;
        if (c instanceof TextComponent t) {
            Map<Integer, Integer> m = widths();
            String str = t.content();
            for (int i = 0; i < str.length(); ) {
                int cp = str.codePointAt(i);
                w += m.getOrDefault(cp, 6) + (b ? 1 : 0);
                i += Character.charCount(cp);
            }
        }
        for (Component ch : c.children()) {
            w += width(ch, b);
        }
        return w;
    }

    private static String shift(int n) {
        StringBuilder b = new StringBuilder();
        int a = Math.abs(n);
        int base = n < 0 ? 0xF810 : 0xF830;
        for (int i = 9; i >= 0; i--) {
            while (a >= (1 << i)) {
                b.append((char) (base + i));
                a -= 1 << i;
            }
        }
        return b.toString();
    }

    private static Component glyphs(String s) {
        return Component.text(s).font(FONT).color(NamedTextColor.WHITE).shadowColor(ShadowColor.none());
    }

    public static Component title(Component t) {
        int tw = width(t, false);
        String pre = shift(XL - CENTER) + '' + shift(XC - (XL + WL + 1)) + ''
                + shift(XR - (XC + WC + 1)) + '' + shift(CENTER - tw / 2 - (XR + WR + 1));
        return Component.empty().append(glyphs(pre)).append(t).append(glyphs(shift(tw / 2 - tw)));
    }

    public static Component overlay(char glyph, int width) {
        int half = width / 2;
        return glyphs(shift(-half) + glyph + shift(half - width - 1));
    }
}
