package dev.tearsmilk.prisonyfy.traders;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TradeSpecTest {

    @Test
    void stringItems() {
        ItemSpec a = ItemSpec.parse("dirt:32");
        assertFalse(a.coin());
        assertEquals("dirt", a.material());
        assertEquals(32, a.amount());
        ItemSpec c = ItemSpec.parse("coin:5");
        assertTrue(c.coin());
        assertEquals(5, c.amount());
        ItemSpec h = ItemSpec.parse("coin.heart:32");
        assertTrue(h.coin());
        assertEquals("heart", h.currency());
        assertEquals(32, h.amount());
        assertEquals("armor", ItemSpec.parse("coins:armor:2").currency());
        assertEquals(null, c.currency());
        ItemSpec one = ItemSpec.parse("minecraft:diamond_sword");
        assertEquals("diamond_sword", one.material());
        assertEquals(1, one.amount());
        assertEquals(16, ItemSpec.parse("arrow 16").amount());
        assertThrows(IllegalArgumentException.class, () -> ItemSpec.parse("dirt:0"));
        assertThrows(IllegalArgumentException.class, () -> ItemSpec.parse(""));
    }

    @Test
    void mapItem() {
        ItemSpec s = ItemSpec.parse(Map.of("material", "iron_sword", "name", "<red>Клинок", "lore", List.of("a", "b"),
                "enchants", Map.of("minecraft:sharpness", 2, "unbreaking", "3")));
        assertEquals("iron_sword", s.material());
        assertEquals("<red>Клинок", s.name());
        assertEquals(List.of("a", "b"), s.lore());
        assertEquals(2, s.enchants().get("sharpness"));
        assertEquals(3, s.enchants().get("unbreaking"));
        ItemSpec p = ItemSpec.parse(Map.of("material", "splash_potion", "potion", "healing", "amount", 2));
        assertEquals("healing", p.potion());
        assertEquals(2, p.amount());
        assertThrows(IllegalArgumentException.class, () -> ItemSpec.parse(Map.of("name", "x")));
        assertThrows(IllegalArgumentException.class, () -> ItemSpec.parse(Map.of("material", "x", "enchants", Map.of("a", 0))));
    }

    @Test
    void trades() {
        TradeSpec t = TradeSpec.parse(Map.of("in", "dirt:32", "out", "coin:1"));
        assertEquals("dirt", t.in1().material());
        assertNull(t.in2());
        assertTrue(t.out().coin());
        assertFalse(t.limited());
        TradeSpec two = TradeSpec.parse(Map.of("in", List.of("coin:64", "coin:32"), "out", "diamond_chestplate", "max-uses", 3));
        assertEquals(64, two.in1().amount());
        assertEquals(32, two.in2().amount());
        assertEquals(3, two.maxUses());
        assertTrue(two.limited());
        TradeSpec sep = TradeSpec.parse(Map.of("in", "coin:1", "in2", "dirt:1", "out", "stone", "max-uses", "unlimited"));
        assertNotNull(sep.in2());
        assertFalse(sep.limited());
        assertThrows(IllegalArgumentException.class, () -> TradeSpec.parse(Map.of("out", "dirt")));
        assertThrows(IllegalArgumentException.class, () -> TradeSpec.parse(Map.of("in", "dirt")));
        assertThrows(IllegalArgumentException.class, () -> TradeSpec.parse(Map.of("in", List.of("a", "b", "c"), "out", "dirt")));
    }

    @Test
    void shippedProfilesParse() {
        File f = new File(System.getProperty("prisonyfy.root", "."), "src/main/resources/traders.yml");
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        var profiles = y.getConfigurationSection("profiles");
        assertNotNull(profiles);
        assertTrue(profiles.getKeys(false).containsAll(List.of("dirt", "sand", "stone", "sulfur", "copper", "gear", "arena")));
        for (String id : profiles.getKeys(false)) {
            List<Map<?, ?>> list = profiles.getMapList(id + ".trades");
            assertFalse(list.isEmpty(), id);
            for (Map<?, ?> m : list) {
                TradeSpec t = TradeSpec.parse(m);
                assertTrue(t.in1().amount() <= 64, id);
                if (t.in2() != null) {
                    assertTrue(t.in2().amount() <= 64, id);
                }
            }
        }
    }
}
