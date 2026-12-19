package dev.tearsmilk.prisonyfy.hud;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HudLogicTest {

    @Test
    void phaseStaysInRange() {
        for (long f = -50; f < 500; f++) {
            double v = Animation.phase(f, 0.08);
            assertTrue(v >= -1.0 && v < 1.0, "frame " + f + " -> " + v);
        }
        assertEquals("<gradient:a:b:-1.00>", Animation.apply("<gradient:a:b:{phase}>", 0, 0.1));
        assertEquals("plain", Animation.apply("plain", 3, 0.1));
        assertEquals("b", Animation.frame(List.of("a", "b"), 3));
        assertEquals("", Animation.frame(List.of(), 3));
    }

    @Test
    void teamNamesSortByWeight() {
        String admin = Animation.teamName(100, "Zed");
        String vip = Animation.teamName(10, "Alex");
        String player = Animation.teamName(0, "Bob");
        assertTrue(admin.compareTo(vip) < 0);
        assertTrue(vip.compareTo(player) < 0);
        assertTrue(Animation.teamName(10, "a").compareTo(Animation.teamName(10, "b")) < 0);
        assertEquals(Animation.teamName(99999, "x"), Animation.teamName(9999, "x"));
    }

    @Test
    void fillAndNames() {
        assertEquals("a 1 b", Fx.fill("a <n> b", "n", "1"));
        assertEquals("<x>", Fx.fill("<x>", "n", "1"));
        assertTrue(Fx.validName("dirt_mine-1"));
        assertFalse(Fx.validName("bad name"));
        assertFalse(Fx.validName(""));
        assertEquals(List.of("set", "setspawn"), Fx.filter(List.of("setspawn", "set", "add"), "SE"));
    }

    @Test
    void ownedFilesHaveNoForbiddenDashes() throws IOException {
        Path root = Path.of(System.getProperty("prisonyfy.root", "."));
        List<Path> files = new ArrayList<>();
        for (String pkg : List.of("worlds", "groups", "warps", "ec", "menus", "hud")) {
            try (Stream<Path> s = Files.walk(root.resolve("src/main/java/dev/tearsmilk/prisonyfy/" + pkg))) {
                s.filter(Files::isRegularFile).forEach(files::add);
            }
        }
        for (String res : List.of("worlds.yml", "warps.yml", "groups.yml", "hud.yml", "ec.yml", "menus.yml", "menus/menu.yml", "menus/donate.yml")) {
            files.add(root.resolve("src/main/resources/" + res));
        }
        for (Path f : files) {
            String text = Files.readString(f, StandardCharsets.UTF_8);
            assertFalse(text.contains("\u2014") || text.contains("\u2013"), "dash in " + f);
            if (f.toString().endsWith(".java")) {
                assertFalse(text.contains("//") && text.lines().anyMatch(l -> l.trim().startsWith("//")), "comment in " + f);
                assertFalse(text.contains("/*"), "comment in " + f);
            } else {
                YamlConfiguration y = new YamlConfiguration();
                try {
                    y.loadFromString(text);
                } catch (Exception e) {
                    throw new AssertionError("bad yaml " + f + ": " + e.getMessage());
                }
            }
        }
    }
}
