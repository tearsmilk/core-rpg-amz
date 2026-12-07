package dev.tearsmilk.blockyfy.core;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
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
                y.setDefaults(YamlConfiguration.loadConfiguration(r));
            } catch (IOException ignored) {
            }
        }
        yaml = y;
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
