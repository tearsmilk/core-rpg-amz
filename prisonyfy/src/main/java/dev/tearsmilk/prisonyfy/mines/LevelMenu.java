package dev.tearsmilk.prisonyfy.mines;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.hud.Fx;
import dev.tearsmilk.prisonyfy.regions.Region;
import dev.tearsmilk.prisonyfy.regions.RegionsModule;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

final class LevelMenu implements Listener, TabExecutor {

    private static final class Holder implements InventoryHolder {
        Inventory inv;

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private final PrisonyfyPlugin plugin;
    private final MinesModule mines;
    private final ConfigFile file;

    LevelMenu(PrisonyfyPlugin plugin, MinesModule mines, ConfigFile file) {
        this.plugin = plugin;
        this.mines = mines;
        this.file = file;
    }

    private YamlConfiguration y() {
        return file.yaml();
    }

    private String s(String key, String def) {
        return y().getString("level-menu." + key, def);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!(sender instanceof Player p)) {
            plugin.texts().send(sender, "only-players");
            return true;
        }
        open(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        return List.of();
    }

    void open(Player p) {
        Holder h = new Holder();
        int rows = Math.max(3, Math.min(6, y().getInt("level-menu.rows", 5)));
        Inventory inv = Bukkit.createInventory(h, rows * 9, Fx.parse(s("title", "Уровни")));
        h.inv = inv;
        Material fill = Material.matchMaterial(s("fill", "BLACK_STAINED_GLASS_PANE"));
        if (fill != null && fill.isItem() && !fill.isAir()) {
            ItemStack f = new ItemStack(fill);
            ItemMeta m = f.getItemMeta();
            m.displayName(Component.text(" "));
            m.setHideTooltip(true);
            f.setItemMeta(m);
            for (int i = 0; i < inv.getSize(); i++) {
                inv.setItem(i, f);
            }
        }
        long[] th = mines.thresholds();
        long blocks = mines.blocks(p.getUniqueId());
        int level = mines.level(blocks);
        int head = y().getInt("level-menu.head-slot", 4);
        if (head >= 0 && head < inv.getSize()) {
            inv.setItem(head, head(p, blocks, level, th));
        }
        List<Integer> slots = y().getIntegerList("level-menu.slots");
        if (slots.isEmpty()) {
            slots = List.of(11, 12, 13, 14, 15, 20, 21, 22, 23, 24, 29, 30, 31, 32, 33, 38, 39, 40, 41, 42);
        }
        for (int i = 0; i < th.length && i < slots.size(); i++) {
            int slot = slots.get(i);
            if (slot >= 0 && slot < inv.getSize()) {
                inv.setItem(slot, levelIcon(i + 1, th, blocks, level));
            }
        }
        p.openInventory(inv);
        Fx.sound(p, s("open-sound", ""));
    }

    private ItemStack head(Player p, long blocks, int level, long[] th) {
        ItemStack i = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta m = (SkullMeta) i.getItemMeta();
        m.setOwningPlayer(p);
        m.displayName(Fx.item(Fx.fill(s("head.name", "<player>"), "player", p.getName())));
        List<Component> lore = new ArrayList<>();
        String next = level >= th.length ? s("max", "макс.") : String.valueOf(th[level]);
        for (String line : y().getStringList("level-menu.head.lore")) {
            lore.add(Fx.item(Fx.fill(line, "blocks", String.valueOf(blocks), "level", String.valueOf(level), "next", next,
                    "bar", level >= th.length ? bar(1, 1) : bar(blocks - (level == 0 ? 0 : th[level - 1]),
                            th[level] - (level == 0 ? 0 : th[level - 1])))));
        }
        m.lore(lore);
        i.setItemMeta(m);
        return i;
    }

    private ItemStack levelIcon(int lvl, long[] th, long blocks, int level) {
        String state = lvl <= level ? "reached" : lvl == level + 1 ? "next" : "locked";
        Material mat = Material.matchMaterial(s(state + ".material", "GRAY_DYE"));
        ItemStack i = new ItemStack(mat == null || !mat.isItem() ? Material.PAPER : mat, Math.max(1, Math.min(64, lvl)));
        ItemMeta m = i.getItemMeta();
        m.displayName(Fx.item(Fx.fill(s(state + ".name", "<level>"), "level", String.valueOf(lvl))));
        List<Component> lore = new ArrayList<>();
        long need = th[lvl - 1];
        long prev = lvl == 1 ? 0 : th[lvl - 2];
        for (String line : y().getStringList("level-menu.lore")) {
            lore.add(Fx.item(Fx.fill(line, "need", String.valueOf(need))));
        }
        List<String> unlocks = unlocks(lvl);
        if (!unlocks.isEmpty()) {
            lore.add(Fx.item(s("unlocks-header", "<gray>Открывает:</gray>")));
            for (String u : unlocks) {
                lore.add(Fx.item(Fx.fill(s("unlocks-line", " <white><name></white>"), "name", u)));
            }
        }
        lore.add(Component.empty());
        String status = s(state + ".status", "");
        for (String part : status.split("<newline>")) {
            lore.add(Fx.item(Fx.fill(part, "left", String.valueOf(Math.max(0, need - blocks)),
                    "bar", bar(blocks - prev, need - prev))));
        }
        m.lore(lore);
        if (state.equals("reached")) {
            m.setEnchantmentGlintOverride(true);
        }
        m.addItemFlags(ItemFlag.values());
        i.setItemMeta(m);
        return i;
    }

    private List<String> unlocks(int lvl) {
        List<String> out = new ArrayList<>();
        for (Mine m : mines.all()) {
            if (m.level == lvl) {
                out.add(m.display());
            }
        }
        ConfigurationSection rs = y().getConfigurationSection("levels.regions");
        if (rs != null) {
            RegionsModule rg = plugin.module(RegionsModule.class);
            for (String k : rs.getKeys(false)) {
                if (rs.getInt(k) == lvl) {
                    Region r = rg == null ? null : rg.region(k);
                    out.add(r == null ? k : r.display());
                }
            }
        }
        ConfigurationSection extra = y().getConfigurationSection("levels.unlocks");
        if (extra != null) {
            out.addAll(extra.getStringList(String.valueOf(lvl)));
        }
        return out;
    }

    private String bar(long have, long total) {
        int len = Math.max(5, y().getInt("level-menu.bar.length", 20));
        double f = total <= 0 ? 1 : Math.max(0, Math.min(1, (double) have / total));
        int done = (int) Math.round(f * len);
        String sym = s("bar.symbol", "|");
        return s("bar.done", "<green>") + sym.repeat(done) + s("bar.rest", "<dark_gray>") + sym.repeat(len - done)
                + " <gray>" + (int) Math.round(f * 100) + "%</gray>";
    }

    @EventHandler
    void onClick(InventoryClickEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) {
            e.setCancelled(true);
        }
    }
}
