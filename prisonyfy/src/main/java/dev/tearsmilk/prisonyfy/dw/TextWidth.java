package dev.tearsmilk.prisonyfy.dw;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextDecoration;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

final class TextWidth {

    private final Map<Integer, Integer> widths = new HashMap<>();
    private final Map<Integer, Integer> custom = new HashMap<>();
    private Key customFont;

    TextWidth(InputStream in) {
        if (in == null) {
            return;
        }
        try (InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
            for (var e : o.entrySet()) {
                widths.put(e.getKey().codePointAt(0), e.getValue().getAsInt());
            }
        } catch (Exception ignored) {
        }
    }

    void custom(Key font, Map<Integer, Integer> advances) {
        customFont = font;
        custom.clear();
        custom.putAll(advances);
    }

    int width(Component c) {
        return width(c, false, null);
    }

    private int width(Component c, boolean boldIn, Key fontIn) {
        TextDecoration.State st = c.style().decoration(TextDecoration.BOLD);
        boolean bold = st == TextDecoration.State.TRUE || (st == TextDecoration.State.NOT_SET && boldIn);
        Key font = c.style().font() != null ? c.style().font() : fontIn;
        int w = 0;
        if (c instanceof TextComponent tc) {
            String s = tc.content();
            boolean own = font != null && font.equals(customFont);
            for (int i = 0; i < s.length(); ) {
                int cp = s.codePointAt(i);
                i += Character.charCount(cp);
                if (own) {
                    w += custom.getOrDefault(cp, 10);
                } else {
                    w += widths.getOrDefault(cp, 7) + (bold ? 1 : 0);
                }
            }
        }
        for (Component child : c.children()) {
            w += width(child, bold, font);
        }
        return w;
    }
}
