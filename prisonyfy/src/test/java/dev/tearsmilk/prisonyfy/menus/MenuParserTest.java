package dev.tearsmilk.prisonyfy.menus;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenuParserTest {

    @Test
    void slotFormats() {
        List<String> errors = new ArrayList<>();
        assertEquals(List.of(5), MenuParser.slots(5, 27, "x", errors));
        assertEquals(List.of(0, 1, 2, 3), MenuParser.slots("0-3", 27, "x", errors));
        assertEquals(List.of(3, 4, 5), MenuParser.slots("5-3", 27, "x", errors));
        assertEquals(List.of(0, 1, 2, 8, 9), MenuParser.slots(List.of("0-2", 8, "9", 8), 27, "x", errors));
        assertEquals(List.of(1, 2, 7), MenuParser.slots("1, 2, 7", 27, "x", errors));
        assertTrue(errors.isEmpty());
        assertEquals(List.of(26), MenuParser.slots("26-27", 27, "x", errors));
        assertEquals(1, errors.size());
        assertTrue(MenuParser.slots("abc", 27, "x", errors).isEmpty());
        assertEquals(2, errors.size());
    }

    @Test
    void actionParsing() {
        MenuAction a = MenuAction.parse("[player] /warp dirt");
        assertEquals(MenuAction.Type.PLAYER, a.type());
        assertEquals("warp dirt", a.arg());
        assertEquals(MenuAction.Type.CONSOLE, MenuAction.parse("[CONSOLE] give %player% dirt 1").type());
        assertEquals("give %player% dirt 1", MenuAction.parse("[console] give %player% dirt 1").arg());
        assertEquals(MenuAction.Type.CLOSE, MenuAction.parse("[close]").type());
        assertEquals("", MenuAction.parse("[close]").arg());
        assertEquals("donate", MenuAction.parse("  [open]   donate ").arg());
        assertEquals("https://example.org/a?b=c", MenuAction.parse("[url] https://example.org/a?b=c").arg());
        assertNull(MenuAction.parse("[explode] now"));
        assertNull(MenuAction.parse("warp dirt"));
    }

    @Test
    void menuParsing() throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString("""
                title: "<green>Test"
                rows: 3
                fill: GRAY_STAINED_GLASS_PANE
                items:
                  a:
                    material: DIRT
                    slot: 4
                    priority: 5
                    actions: ["[close]", "[bad] x"]
                    right-actions: ["[message] hi"]
                  b:
                    material: STONE
                    slots: [4, 10-11]
                  c:
                    material: STONE
                """);
        MenuDef d = MenuParser.parse("test", y);
        assertEquals(27, d.size());
        assertEquals("<green>Test", d.title());
        assertNotNull(d.fill());
        assertEquals("GRAY_STAINED_GLASS_PANE", d.fill().material());
        assertEquals(2, d.items().size());
        assertEquals("b", d.items().get(0).key());
        assertEquals(List.of(4, 10, 11), d.items().get(0).slots());
        MenuDef.ItemDef a = d.items().get(1);
        assertEquals(1, a.actions().size());
        assertEquals(MenuAction.Type.CLOSE, a.actionsFor(false).get(0).type());
        assertEquals(MenuAction.Type.MESSAGE, a.actionsFor(true).get(0).type());
        assertEquals(2, d.errors().size());
    }

    @Test
    void rowsClamped() throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString("rows: 9\n");
        MenuDef d = MenuParser.parse("x", y);
        assertEquals(6, d.rows());
        assertFalse(d.errors().isEmpty());
    }

    @Test
    void shippedMenusAreValid() throws Exception {
        for (String name : List.of("menu", "donate")) {
            YamlConfiguration y = new YamlConfiguration();
            try (InputStreamReader r = new InputStreamReader(Objects.requireNonNull(getClass().getResourceAsStream("/menus/" + name + ".yml")), StandardCharsets.UTF_8)) {
                y.load(r);
            }
            MenuDef d = MenuParser.parse(name, y);
            assertTrue(d.errors().isEmpty(), name + ": " + d.errors());
            assertFalse(d.items().isEmpty());
            for (MenuDef.ItemDef i : d.items()) {
                assertNotNull(org.bukkit.Material.matchMaterial(i.material()), name + ": " + i.material());
                for (MenuAction a : i.actions()) {
                    if (a.type() == MenuAction.Type.OPEN) {
                        assertNotNull(getClass().getResource("/menus/" + a.arg() + ".yml"), "menu " + a.arg());
                    }
                }
            }
        }
    }
}
