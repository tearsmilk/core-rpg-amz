package dev.tearsmilk.prisonyfy.core;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.logging.Level;

public final class ConfigFile {

    private final JavaPlugin plugin;
    private final String path;
    private final File file;
    private YamlConfiguration yaml = new YamlConfiguration();

    public ConfigFile(JavaPlugin plugin, String path) {
        this.plugin = plugin;
        this.path = path;
        this.file = new File(plugin.getDataFolder(), path);
        load();
    }

    public void load() {
        if (!file.exists() && plugin.getResource(path) != null) {
            plugin.saveResource(path, false);
        }
        YamlConfiguration y = new YamlConfiguration();
        try {
            if (file.exists()) {
                y.load(file);
            }
        } catch (Exception e) {
            plugin.getLogger().log(Level.SEVERE, "Ошибка в " + path + ": " + e.getMessage());
        }
        InputStream in = plugin.getResource(path);
        if (in != null) {
            try (InputStreamReader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                YamlConfiguration def = YamlConfiguration.loadConfiguration(r);
                y.setDefaults(def);
                merge(y, def);
            } catch (IOException ignored) {
            }
        }
        yaml = y;
    }

    private static final Set<String> SETTINGS = Set.of("settings", "messages", "sounds", "placeholders", "levels", "level-menu",
            "tab", "nametag", "sidebar", "chat", "join", "quit", "animation", "menu", "sapphires");

    private static void merge(YamlConfiguration y, YamlConfiguration def) {
        Set<String> missingTop = new HashSet<>();
        for (String top : def.getKeys(false)) {
            if (!y.isSet(top)) {
                missingTop.add(top);
            }
        }
        for (String key : def.getKeys(true)) {
            int dot = key.indexOf('.');
            String top = dot < 0 ? key : key.substring(0, dot);
            if (!missingTop.contains(top) && !SETTINGS.contains(top)) {
                continue;
            }
            if (y.isSet(key) || !parentIsSection(y, key)) {
                continue;
            }
            if (def.isConfigurationSection(key)) {
                y.createSection(key);
            } else {
                y.set(key, def.get(key));
            }
        }
    }

    private static boolean parentIsSection(YamlConfiguration y, String key) {
        int i = key.lastIndexOf('.');
        while (i > 0) {
            String parent = key.substring(0, i);
            if (y.isSet(parent)) {
                return y.isConfigurationSection(parent);
            }
            i = parent.lastIndexOf('.');
        }
        return true;
    }

    public void save() {
        try {
            file.getParentFile().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Не удалось сохранить " + path + ": " + e.getMessage());
        }
    }

    public YamlConfiguration yaml() {
        return yaml;
    }

    public File file() {
        return file;
    }

    public String path() {
        return path;
    }
}
