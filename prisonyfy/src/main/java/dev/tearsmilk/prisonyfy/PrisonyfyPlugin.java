package dev.tearsmilk.prisonyfy;

import dev.tearsmilk.prisonyfy.auction.AuctionModule;
import dev.tearsmilk.prisonyfy.auth.AuthModule;
import dev.tearsmilk.prisonyfy.charka.CharkaModule;
import dev.tearsmilk.prisonyfy.chat.ChatGuardModule;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Database;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Placeholders;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.economy.EconomyModule;
import dev.tearsmilk.prisonyfy.ec.EnderChestModule;
import dev.tearsmilk.prisonyfy.groups.GroupsModule;
import dev.tearsmilk.prisonyfy.hud.HudModule;
import dev.tearsmilk.prisonyfy.kits.KitsModule;
import dev.tearsmilk.prisonyfy.menus.MenusModule;
import dev.tearsmilk.prisonyfy.mines.MinesModule;
import dev.tearsmilk.prisonyfy.regions.RegionsModule;
import dev.tearsmilk.prisonyfy.top.TopModule;
import dev.tearsmilk.prisonyfy.traders.TradersModule;
import dev.tearsmilk.prisonyfy.warps.WarpsModule;
import dev.tearsmilk.prisonyfy.worlds.WorldsModule;
import dev.tearsmilk.prisonyfy.hud.Fx;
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

public final class PrisonyfyPlugin extends JavaPlugin implements TabExecutor {

    private final Map<Class<? extends Module>, Module> modules = new LinkedHashMap<>();
    private final Placeholders placeholders = new Placeholders();
    private ConfigFile config;
    private ConfigFile messages;
    private Texts texts;
    private Database db;

    @Override
    public void onLoad() {
        dev.tearsmilk.prisonyfy.core.Legacy.migrate(this);
    }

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
        add(new dev.tearsmilk.prisonyfy.portals.PortalsModule(this));
        add(new dev.tearsmilk.prisonyfy.holo.HologramsModule(this));
        add(new dev.tearsmilk.prisonyfy.npc.NpcModule(this));
        add(new dev.tearsmilk.prisonyfy.dw.DialogsModule(this));
        add(new dev.tearsmilk.prisonyfy.util.UtilModule(this));
        add(new dev.tearsmilk.prisonyfy.motd.MotdModule(this));
        add(new dev.tearsmilk.prisonyfy.skins.SkinsModule(this));
        add(new dev.tearsmilk.prisonyfy.we.WorldEditModule(this));
        add(new ChatGuardModule(this));
        add(new dev.tearsmilk.prisonyfy.mod.ModerationModule(this));
        add(new dev.tearsmilk.prisonyfy.util.FixModule(this));
        add(new dev.tearsmilk.prisonyfy.backpack.BackpackModule(this));
        add(new dev.tearsmilk.prisonyfy.cases.CasesModule(this));
        add(new dev.tearsmilk.prisonyfy.factions.FactionsModule(this));
        add(new dev.tearsmilk.prisonyfy.reagent.ReagentModule(this));
        add(new dev.tearsmilk.prisonyfy.pass.BattlePassModule(this));
        add(new dev.tearsmilk.prisonyfy.pass.QuestsModule(this));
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
        bind("prisonyfy", this);
        getLogger().info("Prisonyfy запущен, модулей: " + modules.size());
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
            if (!sender.hasPermission("prisonyfy.admin")) {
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
            if (!sender.hasPermission("prisonyfy.admin")) {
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
        if (args.length == 1 && sender.hasPermission("prisonyfy.admin")) {
            return List.of("reload", "restart");
        }
        return List.of();
    }
}
