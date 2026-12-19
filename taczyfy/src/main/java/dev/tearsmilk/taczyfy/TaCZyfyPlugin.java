package dev.tearsmilk.taczyfy;

import dev.tearsmilk.taczyfy.bullet.BulletManager;
import dev.tearsmilk.taczyfy.gun.AmmoDefinition;
import dev.tearsmilk.taczyfy.gun.GunController;
import dev.tearsmilk.taczyfy.gun.GunDefinition;
import dev.tearsmilk.taczyfy.gun.GunItems;
import dev.tearsmilk.taczyfy.gun.GunRegistry;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class TaCZyfyPlugin extends JavaPlugin implements TabExecutor {

    private static final List<String> DEFAULT_PACK = List.of(
            "gunpacks/taczyfy_default/pack.yml",
            "gunpacks/taczyfy_default/animations.json",
            "gunpacks/taczyfy_default/guns/glock_17.json",
            "gunpacks/taczyfy_default/guns/usp.json",
            "gunpacks/taczyfy_default/guns/deagle.json",
            "gunpacks/taczyfy_default/guns/ak47.json",
            "gunpacks/taczyfy_default/guns/awp.json"
    );

    private GunRegistry registry;
    private GunItems items;
    private BulletManager bullets;
    private GunController controller;
    private BukkitTask task;
    private Object pose;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        for (String path : DEFAULT_PACK) {
            if (!new File(getDataFolder(), path).exists()) {
                saveResource(path, false);
            }
        }
        registry = new GunRegistry(this);
        items = new GunItems(this);
        bullets = new BulletManager(this);
        controller = new GunController(this);
        registry.load();
        getServer().getPluginManager().registerEvents(controller, this);
        getServer().getPluginManager().registerEvents(bullets, this);
        PluginCommand cmd = getCommand("taczyfy");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        if (getServer().getPluginManager().getPlugin("ProtocolLib") != null) {
            try {
                dev.tearsmilk.taczyfy.gun.ThirdPersonPose p = new dev.tearsmilk.taczyfy.gun.ThirdPersonPose(this);
                p.enable();
                pose = p;
            } catch (Throwable t) {
                getLogger().warning("Поза от третьего лица не включена: " + t.getMessage());
            }
        }
        long[] counter = {0};
        task = Bukkit.getScheduler().runTaskTimer(this, () -> {
            controller.tick();
            bullets.tick();
            if (++counter[0] % 10 == 0) {
                controller.idleFlush();
            }
        }, 1L, 1L);
        getLogger().info("TaCZyfy запущен. Порт TaCZ, GPL 3.0, авторы в CREDITS.md");
    }

    @Override
    public void onDisable() {
        if (task != null) {
            task.cancel();
        }
        if (pose instanceof dev.tearsmilk.taczyfy.gun.ThirdPersonPose p) {
            p.disable();
        }
        if (controller != null) {
            controller.flushAll();
        }
        if (bullets != null) {
            bullets.clear();
        }
    }

    public GunRegistry registry() {
        return registry;
    }

    public GunItems items() {
        return items;
    }

    public BulletManager bullets() {
        return bullets;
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
        if (!sender.hasPermission("taczyfy.admin")) {
            send(sender, "no-permission");
            return true;
        }
        String sub = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                controller.flushAll();
                reloadConfig();
                registry.load();
                send(sender, "reloaded", "guns", String.valueOf(registry.guns().size()), "ammo", String.valueOf(registry.ammo().size()));
            }
            case "list" -> {
                send(sender, "list-header");
                for (GunDefinition gun : registry.guns()) {
                    send(sender, "list-gun", "id", gun.id(), "name", gun.name(), "ammo", String.valueOf(gun.data().ammo));
                }
                for (AmmoDefinition ammo : registry.ammo()) {
                    send(sender, "list-ammo", "id", ammo.id(), "name", ammo.name());
                }
            }
            case "give" -> {
                if (args.length < 3) {
                    send(sender, "usage");
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    send(sender, "player-not-found", "player", args[1]);
                    return true;
                }
                int amount = 1;
                if (args.length >= 4) {
                    try {
                        amount = Math.max(1, Integer.parseInt(args[3]));
                    } catch (NumberFormatException e) {
                        send(sender, "usage");
                        return true;
                    }
                }
                String id = resolve(args[2]);
                GunDefinition gun = registry.gun(id);
                AmmoDefinition ammo = registry.ammo(id);
                List<ItemStack> out = new ArrayList<>();
                if (gun != null) {
                    for (int i = 0; i < Math.min(amount, 36); i++) {
                        out.add(items.createGun(gun, true));
                    }
                } else if (ammo != null) {
                    int left = Math.min(amount, 64 * 36);
                    while (left > 0) {
                        ItemStack stack = items.createAmmo(ammo, left);
                        left -= stack.getAmount();
                        out.add(stack);
                    }
                } else {
                    send(sender, "unknown-id", "id", args[2]);
                    return true;
                }
                Map<Integer, ItemStack> rest = target.getInventory().addItem(out.toArray(new ItemStack[0]));
                for (ItemStack r : rest.values()) {
                    target.getWorld().dropItemNaturally(target.getLocation(), r);
                }
                send(sender, "given", "player", target.getName(), "id", id, "amount", String.valueOf(amount));
            }
            default -> send(sender, "usage");
        }
        return true;
    }

    private String resolve(String raw) {
        if (raw.contains(":")) {
            return raw;
        }
        for (String id : registry.ids()) {
            if (id.endsWith(":" + raw)) {
                return id;
            }
        }
        return raw;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("taczyfy.admin")) {
            return List.of();
        }
        List<String> options = switch (args.length) {
            case 1 -> List.of("give", "list", "reload");
            case 2 -> args[0].equalsIgnoreCase("give") ? Bukkit.getOnlinePlayers().stream().map(Player::getName).toList() : List.of();
            case 3 -> args[0].equalsIgnoreCase("give") ? registry.ids() : List.of();
            case 4 -> args[0].equalsIgnoreCase("give") ? List.of("1", "30", "64") : List.of();
            default -> List.of();
        };
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String s : options) {
            if (s.toLowerCase(Locale.ROOT).startsWith(prefix) || s.toLowerCase(Locale.ROOT).contains(":" + prefix)) {
                out.add(s);
            }
        }
        return out;
    }
}
