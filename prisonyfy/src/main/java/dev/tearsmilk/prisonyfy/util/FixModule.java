package dev.tearsmilk.prisonyfy.util;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Durations;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.Lang;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class FixModule implements Module, TabExecutor {

    private final PrisonyfyPlugin plugin;
    private final Map<String, Long> used = new ConcurrentHashMap<>();
    private ConfigFile file;
    private Lang lang;

    public FixModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "fix";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "fix.yml");
        lang = new Lang(plugin, file);
        plugin.db().schema("CREATE TABLE IF NOT EXISTS fix_cooldowns (uuid TEXT NOT NULL, kind TEXT NOT NULL, until INTEGER NOT NULL, PRIMARY KEY (uuid, kind))");
        plugin.bind("fix", this);
        plugin.bind("fixall", this);
    }

    @Override
    public void reload() {
        file.load();
    }

    @Override
    public void moved(UUID from, UUID to) {
        for (String kind : List.of("fix", "fixall")) {
            Long v = used.remove(from + ":" + kind);
            if (v != null) {
                used.put(to + ":" + kind, v);
            }
        }
    }

    private long cooldown(Player p, String kind) {
        long best = Durations.parseSeconds(file.yaml().getString(kind + ".cooldown", "10m"));
        ConfigurationSection groups = file.yaml().getConfigurationSection(kind + ".groups");
        if (groups != null) {
            for (String g : groups.getKeys(false)) {
                if (p.hasPermission("prisonyfy." + kind + ".cd." + g)) {
                    long s = Durations.parseSeconds(groups.getString(g));
                    if (s >= 0 && (best < 0 || s < best)) {
                        best = s;
                    }
                }
            }
        }
        return Math.max(0, best);
    }

    private long until(Player p, String kind) {
        String k = p.getUniqueId() + ":" + kind;
        Long v = used.get(k);
        if (v == null) {
            try {
                v = plugin.db().first("SELECT until FROM fix_cooldowns WHERE uuid = ? AND kind = ?", rs -> rs.getLong(1), p.getUniqueId().toString(), kind);
            } catch (SQLException e) {
                v = null;
            }
            v = v == null ? 0L : v;
            used.put(k, v);
        }
        return v;
    }

    private void mark(Player p, String kind, long seconds) {
        if (seconds <= 0) {
            return;
        }
        long u = System.currentTimeMillis() + seconds * 1000L;
        used.put(p.getUniqueId() + ":" + kind, u);
        plugin.db().updateAsync("INSERT OR REPLACE INTO fix_cooldowns (uuid, kind, until) VALUES (?, ?, ?)", p.getUniqueId().toString(), kind, u);
    }

    private static boolean repair(ItemStack it) {
        if (it == null || it.getType().isAir() || it.getType().getMaxDurability() <= 0) {
            return false;
        }
        ItemMeta meta = it.getItemMeta();
        if (!(meta instanceof Damageable d) || !d.hasDamage() || d.getDamage() <= 0) {
            return false;
        }
        d.setDamage(0);
        it.setItemMeta(meta);
        return true;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!(sender instanceof Player p)) {
            lang.onlyPlayers(sender);
            return true;
        }
        String kind = command.getName().equalsIgnoreCase("fixall") ? "fixall" : "fix";
        if (!p.hasPermission("prisonyfy." + kind)) {
            lang.fail(p, kind + "-no-permission");
            return true;
        }
        boolean bypass = p.hasPermission("prisonyfy.fix.bypass");
        long left = until(p, kind) - System.currentTimeMillis();
        if (!bypass && left > 0) {
            lang.fail(p, "cooldown", "time", Durations.format((left + 999) / 1000));
            return true;
        }
        int fixed = 0;
        if (kind.equals("fix")) {
            ItemStack it = p.getInventory().getItemInMainHand();
            if (it.getType().isAir()) {
                lang.fail(p, "empty-hand");
                return true;
            }
            if (it.getType().getMaxDurability() <= 0) {
                lang.fail(p, "not-repairable");
                return true;
            }
            if (repair(it)) {
                p.getInventory().setItemInMainHand(it);
                fixed = 1;
            }
        } else {
            PlayerInventory inv = p.getInventory();
            for (int i = 0; i < inv.getSize(); i++) {
                ItemStack it = inv.getItem(i);
                if (repair(it)) {
                    inv.setItem(i, it);
                    fixed++;
                }
            }
        }
        if (fixed == 0) {
            lang.fail(p, kind.equals("fix") ? "already-fixed" : "nothing-to-fix");
            return true;
        }
        long cd = cooldown(p, kind);
        if (!bypass) {
            mark(p, kind, cd);
        }
        String key = kind.equals("fix") ? "fixed" : "fixed-all";
        lang.ok(p, bypass || cd <= 0 ? key + "-free" : key, "count", String.valueOf(fixed), "time", Durations.format(cd));
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        return List.of();
    }
}
