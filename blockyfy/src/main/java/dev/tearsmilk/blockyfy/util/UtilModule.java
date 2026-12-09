package dev.tearsmilk.blockyfy.util;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.ConfigFile;
import dev.tearsmilk.blockyfy.core.Durations;
import dev.tearsmilk.blockyfy.core.Module;
import dev.tearsmilk.blockyfy.economy.Lang;
import dev.tearsmilk.blockyfy.groups.GroupsModule;
import dev.tearsmilk.blockyfy.hud.Fx;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class UtilModule implements Module, TabExecutor {

    private final BlockyfyPlugin plugin;
    private final Map<UUID, Long> bcUsed = new HashMap<>();
    private ConfigFile file;
    private Lang lang;

    public UtilModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "util";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "utils.yml");
        lang = new Lang(plugin, file);
        plugin.bind("bc", this);
        plugin.bind("mobkill", this);
    }

    @Override
    public void reload() {
        file.load();
    }

    @Override
    public void disable() {
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (command.getName().equalsIgnoreCase("bc")) {
            return broadcast(sender, args);
        }
        return mobkill(sender, args);
    }

    private boolean broadcast(CommandSender sender, String[] args) {
        if (!sender.hasPermission("blockyfy.bc")) {
            lang.fail(sender, "bc-no-permission");
            return true;
        }
        if (args.length == 0) {
            lang.fail(sender, "bc-usage");
            return true;
        }
        if (sender instanceof Player p && !p.hasPermission("blockyfy.bc.bypass")) {
            long cd = Durations.parseSeconds(file.yaml().getString("bc.cooldown", "5m"));
            long now = System.currentTimeMillis();
            Long last = bcUsed.get(p.getUniqueId());
            if (last != null && now - last < cd * 1000L) {
                lang.fail(sender, "bc-cooldown", "time", Durations.format((cd * 1000L - (now - last)) / 1000L + 1));
                return true;
            }
            bcUsed.put(p.getUniqueId(), now);
        }
        String text = String.join(" ", args);
        if (!sender.hasPermission("blockyfy.chat.format")) {
            text = MiniMessage.miniMessage().escapeTags(text);
        } else {
            text = text.replaceAll("(?i)</?(click|insert|insertion|hover|key|nbt|selector|score)[^>]*>", "");
        }
        int max = file.yaml().getInt("bc.max-length", 200);
        if (text.length() > max) {
            text = text.substring(0, max);
        }
        String author = sender instanceof Player p ? p.getName() : file.yaml().getString("bc.console-name", "Сервер");
        String prefix = "";
        GroupsModule g = plugin.module(GroupsModule.class);
        if (sender instanceof Player p && g != null) {
            prefix = g.prefix(p);
        }
        List<String> lines = file.yaml().getStringList("bc.format");
        for (Player o : Bukkit.getOnlinePlayers()) {
            for (String l : lines) {
                o.sendMessage(Fx.parse(l.replace("<author>", author).replace("<gprefix>", prefix).replace("<message>", text)));
            }
        }
        Bukkit.getConsoleSender().sendMessage(Component.text("[BC] " + author + ": " + String.join(" ", args)));
        for (Player o : Bukkit.getOnlinePlayers()) {
            Fx.sound(o, file.yaml().getString("bc.sound"));
        }
        return true;
    }

    private boolean mobkill(CommandSender sender, String[] args) {
        if (!sender.hasPermission("blockyfy.mobkill")) {
            lang.noPermission(sender);
            return true;
        }
        if (args.length == 0) {
            lang.fail(sender, "mobkill-usage");
            return true;
        }
        double radius = -1;
        if (!args[0].equalsIgnoreCase("all")) {
            if (!(sender instanceof Player)) {
                lang.fail(sender, "mobkill-usage");
                return true;
            }
            try {
                radius = Double.parseDouble(args[0]);
            } catch (NumberFormatException e) {
                lang.fail(sender, "mobkill-usage");
                return true;
            }
        }
        int killed = 0;
        for (World w : Bukkit.getWorlds()) {
            for (Entity en : w.getEntities()) {
                if (!(en instanceof Mob m) || m instanceof AbstractVillager) {
                    continue;
                }
                if (m instanceof Tameable t && t.isTamed()) {
                    continue;
                }
                if (radius >= 0) {
                    Player p = (Player) sender;
                    if (en.getWorld() != p.getWorld() || en.getLocation().distanceSquared(p.getLocation()) > radius * radius) {
                        continue;
                    }
                }
                m.remove();
                killed++;
            }
        }
        lang.ok(sender, "mobkill-done", "count", String.valueOf(killed));
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (command.getName().equalsIgnoreCase("mobkill") && args.length == 1 && sender.hasPermission("blockyfy.mobkill")) {
            return Lang.filter(List.of("all", "16", "32", "64", "128"), args[0]);
        }
        return List.of();
    }
}
