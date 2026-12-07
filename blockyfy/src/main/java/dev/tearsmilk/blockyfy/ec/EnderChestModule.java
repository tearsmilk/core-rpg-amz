package dev.tearsmilk.blockyfy.ec;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.ConfigFile;
import dev.tearsmilk.blockyfy.core.Module;
import dev.tearsmilk.blockyfy.core.Texts;
import dev.tearsmilk.blockyfy.hud.Fx;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.List;

public final class EnderChestModule implements Module, TabExecutor {

    private final BlockyfyPlugin plugin;
    private ConfigFile file;
    private Texts texts;

    public EnderChestModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "ec";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "ec.yml");
        texts = new Texts(file);
        plugin.bind("ec", this);
    }

    @Override
    public void reload() {
        file.load();
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!(sender instanceof Player p)) {
            plugin.texts().send(sender, "only-players");
            return true;
        }
        if (!p.hasPermission("blockyfy.ec")) {
            plugin.texts().send(p, "no-permission");
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase(p.getName())) {
            p.openInventory(p.getEnderChest());
            Fx.sound(p, file.yaml().getString("sounds.open"));
            Fx.send(plugin, texts, p, "messages.opened");
            return true;
        }
        if (!p.hasPermission("blockyfy.ec.others")) {
            plugin.texts().send(p, "no-permission");
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            plugin.texts().send(p, "player-not-found", "player", args[0]);
            return true;
        }
        p.openInventory(target.getEnderChest());
        Fx.sound(p, file.yaml().getString("sounds.open"));
        Fx.send(plugin, texts, p, "messages.opened-other", "player", target.getName());
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (args.length == 1 && sender.hasPermission("blockyfy.ec.others")) {
            return Fx.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[0]);
        }
        return List.of();
    }
}
