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

public final class UtilModule implements Module, TabExecutor, org.bukkit.event.Listener {

    private static final class Trash implements org.bukkit.inventory.InventoryHolder {
        org.bukkit.inventory.Inventory inv;

        @Override
        public @NotNull org.bukkit.inventory.Inventory getInventory() {
            return inv;
        }
    }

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
        plugin.bind("trash", this);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @Override
    public void reload() {
        file.load();
    }

    @Override
    public void disable() {
        org.bukkit.event.HandlerList.unregisterAll(this);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (command.getName().equalsIgnoreCase("bc")) {
            return broadcast(sender, args);
        }
        if (command.getName().equalsIgnoreCase("trash")) {
            return trash(sender);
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

    private boolean trash(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            plugin.texts().send(sender, "only-players");
            return true;
        }
        Trash h = new Trash();
        int rows = Math.max(1, Math.min(6, file.yaml().getInt("trash.rows", 6)));
        h.inv = Bukkit.createInventory(h, rows * 9, Fx.parse(file.yaml().getString("trash.title", "Мусорка")));
        p.openInventory(h.inv);
        Fx.sound(p, file.yaml().getString("trash.open-sound"));
        return true;
    }

    @org.bukkit.event.EventHandler
    public void onTrashClose(org.bukkit.event.inventory.InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof Trash) || !(e.getPlayer() instanceof Player p)) {
            return;
        }
        int n = 0;
        for (org.bukkit.inventory.ItemStack it : e.getInventory().getContents()) {
            if (it != null && !it.getType().isAir()) {
                n += it.getAmount();
            }
        }
        e.getInventory().clear();
        if (n > 0) {
            lang.ok(p, "trash-done", "count", String.valueOf(n));
            Fx.sound(p, file.yaml().getString("trash.sound"));
        }
    }

}
