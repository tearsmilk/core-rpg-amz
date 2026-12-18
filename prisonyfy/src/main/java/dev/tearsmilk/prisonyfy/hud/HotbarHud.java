package dev.tearsmilk.prisonyfy.hud;

import dev.tearsmilk.prisonyfy.traders.TradeGui;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;

final class HotbarHud {

    private record Bar(BossBar bar, String key) {
    }

    private final Map<UUID, Bar> bars = new HashMap<>();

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

    private static String panel(int w) {
        StringBuilder b = new StringBuilder();
        b.append('\ue400').append(shift(-1));
        int m = Math.max(0, w - 6);
        for (int i = 7; i >= 0; i--) {
            while (m >= (1 << i)) {
                b.append((char) (0xE410 + i)).append(shift(-1));
                m -= 1 << i;
            }
        }
        b.append('\ue401').append(shift(-1));
        return b.toString();
    }

    void update(Player p, ConfigurationSection sec, BiFunction<Player, String, String> text) {
        if (sec == null || !sec.getBoolean("enabled", true)) {
            hide(p);
            return;
        }
        Key font = Key.key(sec.getString("font", "shadersfy:hud"));
        TextColor plain = TextColor.fromHexString(sec.getString("icon-color", "#D6F400"));
        int gap = sec.getInt("gap", 8);
        int pad = sec.getInt("padding", 5);
        int iconAdvance = sec.getInt("icon-advance", 9);
        Component content = Component.empty();
        int cw = 0;
        StringBuilder key = new StringBuilder();
        List<Map<?, ?>> items = sec.getMapList("items");
        for (int i = 0; i < items.size(); i++) {
            Map<?, ?> it = items.get(i);
            String icon = String.valueOf(it.get("icon") == null ? "" : it.get("icon"));
            String value = text.apply(p, String.valueOf(it.get("text") == null ? "" : it.get("text")));
            TextColor color = TextColor.fromHexString(String.valueOf(it.get("color") == null ? "#D6F400" : it.get("color")));
            key.append(value).append('|');
            if (i > 0) {
                content = content.append(Component.text(shift(gap)).font(font));
                cw += gap;
            }
            if (!icon.isEmpty()) {
                content = content.append(Component.text(icon + shift(2)).font(font).color(plain));
                cw += iconAdvance + 2;
            }
            Component v = Component.text(value).color(color);
            content = content.append(v);
            cw += TradeGui.width(v, false);
        }
        String k = key.toString();
        Bar cur = bars.get(p.getUniqueId());
        if (cur != null && cur.key().equals(k)) {
            return;
        }
        int w = cw + pad * 2;
        Component title = Component.empty().shadowColor(ShadowColor.none())
                .append(Component.text(panel(w)).font(font).color(plain))
                .append(Component.text(shift(-w + pad)).font(font))
                .append(content)
                .append(Component.text(shift(w - pad - cw)).font(font));
        if (cur == null) {
            BossBar bar = BossBar.bossBar(title, 0f, BossBar.Color.WHITE, BossBar.Overlay.PROGRESS);
            p.showBossBar(bar);
            bars.put(p.getUniqueId(), new Bar(bar, k));
        } else {
            cur.bar().name(title);
            bars.put(p.getUniqueId(), new Bar(cur.bar(), k));
        }
    }

    void hide(Player p) {
        Bar b = bars.remove(p.getUniqueId());
        if (b != null) {
            p.hideBossBar(b.bar());
        }
    }

    void forget(UUID id) {
        bars.remove(id);
    }
}
