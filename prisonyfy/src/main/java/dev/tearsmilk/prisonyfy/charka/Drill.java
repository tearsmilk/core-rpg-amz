package dev.tearsmilk.prisonyfy.charka;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.hud.Fx;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

public final class Drill implements Listener {

    private final NamespacedKey key;
    private final Supplier<YamlConfiguration> cfg;
    private final Set<UUID> busy = new HashSet<>();

    Drill(PrisonyfyPlugin plugin, Supplier<YamlConfiguration> cfg) {
        this.key = new NamespacedKey("blockyfy", "drill");
        this.cfg = cfg;
    }

    private YamlConfiguration y() {
        return cfg.get();
    }

    boolean isTool(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return false;
        }
        String n = item.getType().name();
        for (String t : y().getStringList("drill.tools")) {
            String s = t.toUpperCase(Locale.ROOT);
            if (n.equals(s) || n.endsWith("_" + s)) {
                return true;
            }
        }
        return false;
    }

    boolean has(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return false;
        }
        Byte b = item.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.BYTE);
        return b != null && b == 1;
    }

    void apply(ItemStack item) {
        ItemMeta m = item.getItemMeta();
        m.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        List<Component> lore = m.lore() == null ? new ArrayList<>() : new ArrayList<>(m.lore());
        lore.add(0, Fx.item(y().getString("drill.lore", "<gray>Бур</gray>")));
        m.lore(lore);
        m.setEnchantmentGlintOverride(true);
        item.setItemMeta(m);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (!y().getBoolean("drill.enabled", true) || busy.contains(p.getUniqueId()) || p.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        if (p.isSneaking() && y().getBoolean("drill.sneak-single", true)) {
            return;
        }
        ItemStack tool = p.getInventory().getItemInMainHand();
        if (!has(tool)) {
            return;
        }
        Block center = e.getBlock();
        RayTraceResult hit = p.rayTraceBlocks(7);
        BlockFace face = hit == null || hit.getHitBlockFace() == null ? BlockFace.UP : hit.getHitBlockFace();
        int[][] offs;
        switch (face) {
            case UP, DOWN -> offs = new int[][]{{1, 0, 0}, {0, 0, 1}};
            case NORTH, SOUTH -> offs = new int[][]{{1, 0, 0}, {0, 1, 0}};
            default -> offs = new int[][]{{0, 0, 1}, {0, 1, 0}};
        }
        busy.add(p.getUniqueId());
        try {
            for (int a = -1; a <= 1; a++) {
                for (int b = -1; b <= 1; b++) {
                    if (a == 0 && b == 0) {
                        continue;
                    }
                    Block t = center.getRelative(offs[0][0] * a + offs[1][0] * b, offs[0][1] * a + offs[1][1] * b,
                            offs[0][2] * a + offs[1][2] * b);
                    Material m = t.getType();
                    if (m.isAir() || t.isLiquid() || m.getHardness() < 0 || !t.isPreferredTool(p.getInventory().getItemInMainHand())) {
                        continue;
                    }
                    if (!has(p.getInventory().getItemInMainHand())) {
                        return;
                    }
                    p.breakBlock(t);
                }
            }
        } finally {
            busy.remove(p.getUniqueId());
        }
    }
}
