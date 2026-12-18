package dev.tearsmilk.modyfy;

import dev.tearsmilk.modyfy.core.Module;
import dev.tearsmilk.modyfy.voice.VoiceModule;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

public final class ModyfyPlugin extends JavaPlugin implements TabExecutor {

    private final Map<String, Module> modules = new LinkedHashMap<>();
    private final Set<String> active = new java.util.HashSet<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        modules.put("voice", new VoiceModule(this));
        startModules();
        PluginCommand cmd = getCommand("modyfy");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        getLogger().info("Modyfy запущен, модулей включено: " + active.size() + "/" + modules.size());
    }

    @Override
    public void onDisable() {
        stopModules();
    }

    private void startModules() {
        for (Module m : modules.values()) {
            if (!getConfig().getBoolean("modules." + m.name() + ".enabled", false)) {
                continue;
            }
            if (!m.available()) {
                getLogger().warning("Модуль " + m.name() + " включен, но нужный плагин не найден");
                continue;
            }
            try {
                m.enable();
                active.add(m.name());
            } catch (Exception e) {
                getLogger().log(Level.SEVERE, "Модуль " + m.name() + " не запустился: " + e.getMessage(), e);
            }
        }
    }

    private void stopModules() {
        for (Module m : modules.values()) {
            if (active.remove(m.name())) {
                m.disable();
            }
        }
    }

    public <T extends Module> T module(Class<T> type) {
        for (Module m : modules.values()) {
            if (type.isInstance(m) && active.contains(m.name())) {
                return type.cast(m);
            }
        }
        return null;
    }

    private void send(CommandSender to, String key, String... vars) {
        String raw = getConfig().getString("messages." + key, key);
        raw = raw.replace("<prefix>", getConfig().getString("messages.prefix", ""));
        for (int i = 0; i + 1 < vars.length; i += 2) {
            raw = raw.replace("<" + vars[i] + ">", vars[i + 1]);
        }
        to.sendMessage(MiniMessage.miniMessage().deserialize(raw));
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!sender.hasPermission("modyfy.admin")) {
            send(sender, "no-permission");
            return true;
        }
        String sub = args.length == 0 ? "status" : args[0].toLowerCase(java.util.Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                stopModules();
                reloadConfig();
                startModules();
                send(sender, "reloaded");
            }
            case "status" -> {
                send(sender, "status-header");
                for (Module m : modules.values()) {
                    String key = active.contains(m.name()) ? "state-on" : !m.available() ? "state-missing" : "state-off";
                    String state = getConfig().getString("messages." + key, "");
                    send(sender, "status-line", "module", m.name(), "state", state);
                }
            }
            default -> send(sender, "usage");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (args.length != 1 || !sender.hasPermission("modyfy.admin")) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String s : List.of("status", "reload")) {
            if (s.startsWith(args[0].toLowerCase(java.util.Locale.ROOT))) {
                out.add(s);
            }
        }
        return out;
    }
}
