package dev.tearsmilk.prisonyfy.util;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Durations;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.Lang;
import dev.tearsmilk.prisonyfy.groups.GroupsModule;
import dev.tearsmilk.prisonyfy.hud.Fx;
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

    private final PrisonyfyPlugin plugin;
    private final Map<UUID, Long> bcUsed = new HashMap<>();
    private ConfigFile file;
    private Lang lang;
    private org.bukkit.scheduler.BukkitTask clearTask;
    private org.bukkit.scheduler.BukkitTask postTask;
    private int postIndex;
    private long clearLeft;

    public UtilModule(PrisonyfyPlugin plugin) {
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
        plugin.bind("discord", this);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        startClear();
        startPost();
    }

    @Override
    public void reload() {
        file.load();
        startClear();
        startPost();
    }

    @Override
    public void disable() {
        org.bukkit.event.HandlerList.unregisterAll(this);
        if (clearTask != null) {
            clearTask.cancel();
            clearTask = null;
        }
        if (postTask != null) {
            postTask.cancel();
            postTask = null;
        }
    }

    private void startPost() {
        if (postTask != null) {
            postTask.cancel();
            postTask = null;
        }
        if (!file.yaml().getBoolean("autopost.enabled", true)) {
            return;
        }
        long sec = Durations.parseSeconds(file.yaml().getString("autopost.interval", "15m"));
        if (sec <= 0) {
            return;
        }
        postTask = Bukkit.getScheduler().runTaskTimer(plugin, this::post, sec * 20L, sec * 20L);
    }

    private void post() {
        List<?> all = file.yaml().getList("autopost.messages", List.of());
        if (all.isEmpty() || Bukkit.getOnlinePlayers().isEmpty()) {
            return;
        }
        int i;
        if (file.yaml().getBoolean("autopost.random", false)) {
            i = java.util.concurrent.ThreadLocalRandom.current().nextInt(all.size());
        } else {
            i = postIndex++ % all.size();
        }
        Object o = all.get(i);
        List<String> lines = new java.util.ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object x : l) {
                lines.add(String.valueOf(x));
            }
        } else if (o != null) {
            lines.addAll(List.of(String.valueOf(o).split("\n", -1)));
        }
        String sound = file.yaml().getString("autopost.sound");
        for (Player p : Bukkit.getOnlinePlayers()) {
            for (String line : lines) {
                p.sendMessage(Fx.parse(plugin.placeholders().apply(p, line)));
            }
            Fx.sound(p, sound);
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (command.getName().equalsIgnoreCase("bc")) {
            return broadcast(sender, args);
        }
        if (command.getName().equalsIgnoreCase("trash")) {
            return trash(sender);
        }
        if (command.getName().equalsIgnoreCase("discord")) {
            sender.sendMessage(lang.format(lang.raw("discord").replace("<url>", file.yaml().getString("discord.url", ""))));
            return true;
        }
        return mobkill(sender, args);
    }

    private boolean broadcast(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.bc")) {
            lang.fail(sender, "bc-no-permission");
            return true;
        }
        if (args.length == 0) {
            lang.fail(sender, "bc-usage");
            return true;
        }
        if (sender instanceof Player p && !p.hasPermission("prisonyfy.bc.bypass")) {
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
        if (!sender.hasPermission("prisonyfy.chat.format")) {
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
        if (!sender.hasPermission("prisonyfy.mobkill")) {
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
        if (command.getName().equalsIgnoreCase("mobkill") && args.length == 1 && sender.hasPermission("prisonyfy.mobkill")) {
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


    private long clearInterval() {
        return Math.max(30, Durations.parseSeconds(file.yaml().getString("clear-items.interval", "10m")));
    }

    private void startClear() {
        if (clearTask != null) {
            clearTask.cancel();
            clearTask = null;
        }
        if (!file.yaml().getBoolean("clear-items.enabled", true)) {
            return;
        }
        clearLeft = clearInterval();
        clearTask = Bukkit.getScheduler().runTaskTimer(plugin, this::clearTick, 20L, 20L);
    }

    private void clearTick() {
        clearLeft--;
        if (clearLeft <= 0) {
            int n = clearItems();
            Bukkit.broadcast(lang.get("clear-done", "count", String.valueOf(n)));
            clearLeft = clearInterval();
            return;
        }
        if (file.yaml().getLongList("clear-items.warn-seconds").contains(clearLeft)) {
            Bukkit.broadcast(lang.get("clear-warn", "time", String.valueOf(clearLeft)));
            String snd = file.yaml().getString("clear-items.warn-sound");
            for (Player p : Bukkit.getOnlinePlayers()) {
                Fx.sound(p, snd);
            }
        }
    }

    private int clearItems() {
        boolean keepCoins = file.yaml().getBoolean("clear-items.keep-coins", true);
        List<String> worlds = file.yaml().getStringList("clear-items.worlds");
        dev.tearsmilk.prisonyfy.economy.EconomyModule eco = plugin.module(dev.tearsmilk.prisonyfy.economy.EconomyModule.class);
        int n = 0;
        for (World w : Bukkit.getWorlds()) {
            if (!worlds.isEmpty() && !worlds.contains(w.getName())) {
                continue;
            }
            for (org.bukkit.entity.Item it : w.getEntitiesByClass(org.bukkit.entity.Item.class)) {
                if (keepCoins && eco != null && (eco.isCoin(it.getItemStack())
                        || (eco.sapphires() != null && eco.sapphires().isToken(it.getItemStack())))) {
                    continue;
                }
                n += it.getItemStack().getAmount();
                it.remove();
            }
        }
        return n;
    }

}
