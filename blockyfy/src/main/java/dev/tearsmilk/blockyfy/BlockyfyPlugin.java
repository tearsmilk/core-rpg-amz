package dev.tearsmilk.blockyfy;

import dev.tearsmilk.blockyfy.auction.AuctionModule;
import dev.tearsmilk.blockyfy.auth.AuthModule;
import dev.tearsmilk.blockyfy.charka.CharkaModule;
import dev.tearsmilk.blockyfy.chat.ChatGuardModule;
import dev.tearsmilk.blockyfy.core.ConfigFile;
import dev.tearsmilk.blockyfy.core.Database;
import dev.tearsmilk.blockyfy.core.Module;
import dev.tearsmilk.blockyfy.core.Placeholders;
import dev.tearsmilk.blockyfy.core.Texts;
import dev.tearsmilk.blockyfy.economy.EconomyModule;
import dev.tearsmilk.blockyfy.ec.EnderChestModule;
import dev.tearsmilk.blockyfy.groups.GroupsModule;
import dev.tearsmilk.blockyfy.hud.HudModule;
import dev.tearsmilk.blockyfy.kits.KitsModule;
import dev.tearsmilk.blockyfy.menus.MenusModule;
import dev.tearsmilk.blockyfy.mines.MinesModule;
import dev.tearsmilk.blockyfy.regions.RegionsModule;
import dev.tearsmilk.blockyfy.top.TopModule;
import dev.tearsmilk.blockyfy.traders.TradersModule;
import dev.tearsmilk.blockyfy.warps.WarpsModule;
import dev.tearsmilk.blockyfy.worlds.WorldsModule;
import dev.tearsmilk.blockyfy.hud.Fx;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

public final class BlockyfyPlugin extends JavaPlugin implements TabExecutor {

    private final Map<Class<? extends Module>, Module> modules = new LinkedHashMap<>();
    private final Placeholders placeholders = new Placeholders();
    private ConfigFile config;
    private ConfigFile messages;
    private Texts texts;
    private Database db;

    @Override
    public void onEnable() {
        config = new ConfigFile(this, "config.yml");
        messages = new ConfigFile(this, "messages.yml");
        texts = new Texts(messages);
        Texts.shared(texts);
        try {
            db = new Database(new File(getDataFolder(), config.yaml().getString("database.file", "data.db")), getLogger());
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Не удалось открыть базу данных SQLite: " + e.getMessage(), e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        add(new AuthModule(this));
        add(new WorldsModule(this));
        add(new GroupsModule(this));
        add(new EconomyModule(this));
        add(new RegionsModule(this));
        add(new MinesModule(this));
        add(new TradersModule(this));
        add(new KitsModule(this));
        add(new CharkaModule(this));
        add(new AuctionModule(this));
        add(new TopModule(this));
        add(new dev.tearsmilk.blockyfy.portals.PortalsModule(this));
        add(new dev.tearsmilk.blockyfy.holo.HologramsModule(this));
        add(new dev.tearsmilk.blockyfy.util.UtilModule(this));
        add(new dev.tearsmilk.blockyfy.motd.MotdModule(this));
        add(new dev.tearsmilk.blockyfy.skins.SkinsModule(this));
        add(new dev.tearsmilk.blockyfy.we.WorldEditModule(this));
        add(new ChatGuardModule(this));
        add(new dev.tearsmilk.blockyfy.mod.ModerationModule(this));
        add(new dev.tearsmilk.blockyfy.util.FixModule(this));
        add(new dev.tearsmilk.blockyfy.backpack.BackpackModule(this));
        add(new dev.tearsmilk.blockyfy.cases.CasesModule(this));
        add(new dev.tearsmilk.blockyfy.pass.BattlePassModule(this));
        add(new dev.tearsmilk.blockyfy.pass.QuestsModule(this));
        add(new WarpsModule(this));
        add(new EnderChestModule(this));
        add(new MenusModule(this));
        add(new HudModule(this));
        for (Module m : modules.values()) {
            try {
                m.enable();
            } catch (Exception e) {
                getLogger().log(Level.SEVERE, "Модуль " + m.name() + " не запущен: " + e.getMessage(), e);
            }
        }
        bind("blockyfy", this);
        getLogger().info("Blockyfy запущен, модулей: " + modules.size());
    }

    @Override
    public void onDisable() {
        List<Module> list = new ArrayList<>(modules.values());
        for (int i = list.size() - 1; i >= 0; i--) {
            try {
                list.get(i).disable();
            } catch (Exception e) {
                getLogger().log(Level.SEVERE, "Ошибка при выключении модуля " + list.get(i).name() + ": " + e.getMessage(), e);
            }
        }
        modules.clear();
        if (db != null) {
            db.close();
        }
    }

    private void add(Module m) {
        modules.put(m.getClass(), m);
    }

    public void moved(java.util.UUID from, java.util.UUID to) {
        for (Module m : modules.values()) {
            try {
                m.moved(from, to);
            } catch (RuntimeException e) {
                getLogger().warning("Перенос данных " + from + " -> " + to + " в модуле " + m.name() + ": " + e.getMessage());
            }
        }
    }

    public <T extends Module> T module(Class<T> type) {
        return type.cast(modules.get(type));
    }

    public void bind(String command, TabExecutor executor) {
        PluginCommand c = getCommand(command);
        if (c == null) {
            getLogger().severe("Команда " + command + " не описана в plugin.yml");
            return;
        }
        c.setExecutor(executor);
        c.setTabCompleter(executor);
    }

    public ConfigFile settings() {
        return config;
    }

    public Texts texts() {
        return texts;
    }

    public Database db() {
        return db;
    }

    public Placeholders placeholders() {
        return placeholders;
    }

    public int reloadAll() {
        config.load();
        messages.load();
        int failed = 0;
        for (Module m : modules.values()) {
            try {
                m.reload();
            } catch (Exception e) {
                failed++;
                getLogger().log(Level.SEVERE, "Модуль " + m.name() + " не перезагружен: " + e.getMessage(), e);
            }
        }
        return failed;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("blockyfy.admin")) {
                texts.send(sender, "no-permission");
                return true;
            }
            long t = System.currentTimeMillis();
            int failed = reloadAll();
            if (failed == 0) {
                texts.send(sender, "reloaded", "ms", String.valueOf(System.currentTimeMillis() - t));
            } else {
                texts.send(sender, "reload-failed", "count", String.valueOf(failed));
            }
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("restart")) {
            if (!sender.hasPermission("blockyfy.admin")) {
                texts.send(sender, "no-permission");
                return true;
            }
            int sec = 5;
            if (args.length > 1) {
                try {
                    sec = Math.max(1, Math.min(60, Integer.parseInt(args[1])));
                } catch (NumberFormatException ignored) {
                }
            }
            restart(sec);
            return true;
        }
        texts.send(sender, "help", "version", getPluginMeta().getVersion());
        return true;
    }

    private BukkitTask restartTask;

    public void restart(int seconds) {
        if (restartTask != null) {
            return;
        }
        getLogger().info("Перезагрузка через " + seconds + " с");
        int[] left = {seconds};
        restartTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (left[0] <= 0) {
                restartTask.cancel();
                Component kick = texts.get("restart-kick");
                for (Player p : Bukkit.getOnlinePlayers()) {
                    p.kick(kick);
                }
                Bukkit.shutdown();
                return;
            }
            String sec = String.valueOf(left[0]);
            for (Player p : Bukkit.getOnlinePlayers()) {
                Fx.title(p, texts.raw("restart-title").replace("<sec>", sec), texts.raw("restart-subtitle").replace("<sec>", sec), 0, 25, 5);
                Fx.sound(p, texts.raw("restart-sound"));
            }
            left[0]--;
        }, 0L, 20L);
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (args.length == 1 && sender.hasPermission("blockyfy.admin")) {
            return List.of("reload", "restart");
        }
        return List.of();
    }
}
