package dev.tearsmilk.shadersfy.core;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class CoreShaders {
    private final JavaPlugin host;
    private final Consumer<CommandSender> rebuild;
    private final File folder;
    private final File file;
    private YamlConfiguration config;
    private Settings settings;
    private Keys keys;
    private Wand wand;
    private Effects effects;
    private Triggers triggers;
    private ImageManager images;
    private BukkitTask verifyTask;

    public CoreShaders(JavaPlugin host, Consumer<CommandSender> rebuild) {
        this.host = host;
        this.rebuild = rebuild;
        this.folder = new File(host.getDataFolder(), "coreshaders");
        this.file = new File(host.getDataFolder(), "coreshaders.yml");
    }

    public void enable() {
        if (!file.exists()) {
            host.saveResource("coreshaders.yml", false);
        }
        loadConfig();
        upgradeConfig();
        settings = new Settings(config);
        keys = new Keys();
        wand = new Wand(keys);
        effects = new Effects(this, keys);
        triggers = new Triggers(this);
        images = new ImageManager(this);
        images.prepare();
        CoreCommand cmd = new CoreCommand(this);
        PluginCommand pc = host.getCommand("coreshaders");
        if (pc != null) {
            pc.setExecutor(cmd);
            pc.setTabCompleter(cmd);
        }
        Bukkit.getPluginManager().registerEvents(new WandListener(this), host);
        Bukkit.getPluginManager().registerEvents(triggers, host);
        Bukkit.getScheduler().runTaskLater(host, () -> {
            int n = effects.verifyAll(true);
            if (n > 0) {
                host.getLogger().info("Coreshaders: исправлено хитбоксов " + n);
            }
        }, 20L);
        verifyTask = Bukkit.getScheduler().runTaskTimer(host, () -> effects.verifyAll(false), 600L, 600L);
        host.getLogger().info("Coreshaders: картинок " + settings.images.size() + " (" + String.join(", ", settings.images) + ")");
    }

    public void disable() {
        if (verifyTask != null) {
            verifyTask.cancel();
            verifyTask = null;
        }
    }

    private void loadConfig() {
        config = YamlConfiguration.loadConfiguration(file);
        try (InputStream in = host.getResource("coreshaders.yml")) {
            if (in != null) {
                config.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
            }
        } catch (IOException e) {
            host.getLogger().warning("coreshaders.yml: " + e.getMessage());
        }
    }

    public void reload() {
        loadConfig();
        upgradeConfig();
        settings = new Settings(config);
    }

    private void upgradeConfig() {
        int before = config.getInt("config-version", 1);
        List<String> kept = new ArrayList<>();
        List<String> added = Settings.upgrade(config, kept);
        if (before >= Settings.CONFIG_VERSION) {
            return;
        }
        saveConfig();
        if (!kept.isEmpty()) {
            host.getLogger().info("coreshaders.yml: оставлены свои сообщения: " + String.join(", ", new LinkedHashSet<>(kept)));
        }
        if (!added.isEmpty()) {
            host.getLogger().info("coreshaders.yml: добавлены картинки: " + String.join(", ", added));
        }
    }

    public FileConfiguration getConfig() {
        return config;
    }

    public void saveConfig() {
        try {
            config.save(file);
        } catch (IOException e) {
            host.getLogger().warning("Не удалось сохранить coreshaders.yml: " + e.getMessage());
        }
    }

    public File getDataFolder() {
        return folder;
    }

    public File pluginsFolder() {
        return host.getDataFolder().getAbsoluteFile().getParentFile();
    }

    public Path extraPack() {
        return host.getDataFolder().toPath().resolve("pack");
    }

    public Logger getLogger() {
        return host.getLogger();
    }

    public String getName() {
        return host.getName() + "/coreshaders";
    }

    public JavaPlugin host() {
        return host;
    }

    public void rebuildPack(CommandSender sender) {
        rebuild.accept(sender);
    }

    public Settings settings() {
        return settings;
    }

    public Wand wand() {
        return wand;
    }

    public Effects effects() {
        return effects;
    }

    public Triggers triggers() {
        return triggers;
    }

    public ImageManager images() {
        return images;
    }
}
