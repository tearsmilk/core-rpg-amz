package dev.tearsmilk.prisonyfy.economy;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EconomyLogicTest {

    private static final File ROOT = new File(System.getProperty("prisonyfy.root", "."));

    @Test
    void parseAmount() {
        assertEquals(5, EconomyModule.parseAmount("5"));
        assertEquals(-1, EconomyModule.parseAmount("0"));
        assertEquals(-1, EconomyModule.parseAmount("-3"));
        assertEquals(-1, EconomyModule.parseAmount("abc"));
        assertEquals(-1, EconomyModule.parseAmount("999999999999"));
    }

    @Test
    void configsValidAndClean() throws Exception {
        for (String name : List.of("economy.yml", "regions.yml", "mines.yml", "traders.yml")) {
            File f = new File(ROOT, "src/main/resources/" + name);
            String text = Files.readString(f.toPath());
            assertFalse(text.indexOf(0x2014) >= 0 || text.indexOf(0x2013) >= 0, name);
            YamlConfiguration y = new YamlConfiguration();
            y.loadFromString(text);
            assertNotNull(y.getConfigurationSection("messages"), name);
            assertTrue(y.getConfigurationSection("messages").getKeys(false).size() > 3, name);
        }
    }
}
