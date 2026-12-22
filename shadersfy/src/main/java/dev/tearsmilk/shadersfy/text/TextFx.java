package dev.tearsmilk.shadersfy.text;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

public final class TextFx {

    private final JavaPlugin host;
    private final File file;
    private FileConfiguration config;
    private Msg msg;
    private Choices choices;
    private Menu menu;
    private final Set<UUID> tabbed = ConcurrentHashMap.newKeySet();
    private final Set<UUID> named = ConcurrentHashMap.newKeySet();

    public TextFx(JavaPlugin host) {
        this.host = host;
        this.file = new File(host.getDataFolder(), "text.yml");
    }

    public void enable() {
        load();
        msg = new Msg(config);
        choices = new Choices(host.getName());
        menu = new Menu(this);
        TextFxApi.bind(choices);
        registerPermissions();
        PluginManager pm = Bukkit.getPluginManager();
        pm.registerEvents(menu, host);
        pm.registerEvents(new ChatListener(this), host);
        PluginCommand cmd = host.getCommand("fx");
        if (cmd != null) {
            Commands c = new Commands(this);
            cmd.setExecutor(c);
            cmd.setTabCompleter(c);
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            choices.load(p);
            applyNick(p);
        }
        getLogger().info("Эффекты текста: " + Effect.visible().size() + ", цветов: " + Palette.values().length);
    }

    public void disable() {
        TextFxApi.bind(null);
    }

    private void load() {
        if (!file.isFile()) {
            host.saveResource("text.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(file);
        var in = host.getResource("text.yml");
        if (in != null) {
            config.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
        }
    }

    public JavaPlugin host() {
        return host;
    }

    public FileConfiguration getConfig() {
        return config;
    }

    public Logger getLogger() {
        return host.getLogger();
    }

    public String getName() {
        return host.getName();
    }

    private void registerPermissions() {
        PluginManager pm = Bukkit.getPluginManager();
        PermissionDefault def = config.getBoolean("effects-default", false) ? PermissionDefault.TRUE : PermissionDefault.OP;
        Map<String, Boolean> children = new LinkedHashMap<>();
        for (Effect e : Effect.visible()) {
            children.put(e.permission(), true);
            Permission existing = pm.getPermission(e.permission());
            if (existing != null) {
                existing.setDefault(def);
            } else {
                pm.addPermission(new Permission(e.permission(), "Эффект текста " + e.key(), def));
            }
        }
        Permission all = pm.getPermission("shadersfy.text.effect.*");
        if (all == null) {
            pm.addPermission(new Permission("shadersfy.text.effect.*", "Все эффекты текста", def, children));
        } else {
            all.setDefault(def);
            all.getChildren().putAll(children);
            all.recalculatePermissibles();
        }
    }

    public void reload() {
        load();
        msg.reload(config);
        registerPermissions();
        for (Player p : Bukkit.getOnlinePlayers()) {
            applyNick(p);
        }
    }

    public Msg msg() {
        return msg;
    }

    public Choices choices() {
        return choices;
    }

    public Menu menu() {
        return menu;
    }

    public void apply(Player p, Choices.Target target, FxSpec spec, boolean notify) {
        choices.set(p, target, spec);
        if (target == Choices.Target.NICK) {
            applyNick(p);
        }
        if (!notify) {
            return;
        }
        if (spec == null) {
            msg.send(p, "effect-off", "target", target.title());
        } else {
            String sample = target == Choices.Target.NICK ? p.getName() : config.getString("menu-sample", "Привет всем!");
            msg.send(p, "effect-set", "target", target.title(), "effect", spec.effect().title(),
                    "colour", spec.palette().title(), "sample", FxText.render(sample, spec));
        }
    }

    public FxSpec active(Player p, Choices.Target target) {
        FxSpec spec = choices.get(p.getUniqueId(), target);
        boolean ok = spec != null && p.hasPermission("shadersfy.text.use") && p.hasPermission(spec.effect().permission());
        return ok ? spec : null;
    }

    public String nickMiniMessage(Player p) {
        FxSpec spec = active(p, Choices.Target.NICK);
        return spec == null ? null : FxText.miniMessage(p.getName(), spec);
    }

    public void applyNick(Player p) {
        FxSpec spec = active(p, Choices.Target.NICK);
        Component name = spec != null ? FxText.render(p.getName(), spec) : null;
        UUID id = p.getUniqueId();
        if (name != null && config.getBoolean("nick.tab", false)) {
            p.playerListName(name);
            tabbed.add(id);
        } else if (tabbed.remove(id)) {
            p.playerListName(null);
        }
        if (name != null && config.getBoolean("nick.display-name", false)) {
            p.displayName(name);
            named.add(id);
        } else if (named.remove(id)) {
            p.displayName(null);
        }
    }

    public void forgetNick(UUID id) {
        tabbed.remove(id);
        named.remove(id);
    }
}
