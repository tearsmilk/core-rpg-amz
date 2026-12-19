package dev.tearsmilk.prisonyfy.charka;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.hud.Fx;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public final class AutoRepair implements Listener {

    private final NamespacedKey key;
    private final Supplier<YamlConfiguration> cfg;

    AutoRepair(PrisonyfyPlugin plugin, Supplier<YamlConfiguration> cfg) {
        this.key = new NamespacedKey("blockyfy", "autorepair");
        this.cfg = cfg;
    }

    private YamlConfiguration y() {
        return cfg.get();
    }

    int maxCharges() {
        return Math.max(1, y().getInt("autorepair.charges", 10));
    }

    boolean fits(ItemStack item) {
        if (item == null || item.getType().isAir() || item.getType().getMaxDurability() <= 0) {
            return false;
        }
        ItemMeta m = item.getItemMeta();
        return m != null && !m.isUnbreakable();
    }

    int charges(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return 0;
        }
        Integer v = item.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.INTEGER);
        return v == null ? 0 : v;
    }

    void setCharges(ItemStack item, int n) {
        ItemMeta m = item.getItemMeta();
        if (n <= 0) {
            m.getPersistentDataContainer().remove(key);
        } else {
            m.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, n);
        }
        String marker = y().getString("autorepair.marker", "Авто-починка");
        List<Component> lore = new ArrayList<>();
        int at = -1;
        if (m.lore() != null) {
            for (Component c : m.lore()) {
                if (PlainTextComponentSerializer.plainText().serialize(c).contains(marker)) {
                    if (at < 0) {
                        at = lore.size();
                    }
                    continue;
                }
                lore.add(c);
            }
        }
        if (n > 0) {
            Component line = Fx.item(Fx.fill(y().getString("autorepair.lore", "<gray>Авто-починка <white><left>/<max></white></gray>"),
                    "left", String.valueOf(n), "max", String.valueOf(maxCharges())));
            lore.add(at < 0 ? 0 : Math.min(at, lore.size()), line);
        }
        m.lore(lore.isEmpty() ? null : lore);
        item.setItemMeta(m);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    void onDamage(PlayerItemDamageEvent e) {
        ItemStack item = e.getItem();
        int left = charges(item);
        if (left <= 0 || !(item.getItemMeta() instanceof Damageable d)) {
            return;
        }
        int max = item.getType().getMaxDurability();
        if (d.hasMaxDamage()) {
            max = d.getMaxDamage();
        }
        int after = d.getDamage() + e.getDamage();
        if (after * 2 < max) {
            return;
        }
        e.setDamage(0);
        Damageable fixed = (Damageable) item.getItemMeta();
        fixed.setDamage(0);
        item.setItemMeta(fixed);
        setCharges(item, left - 1);
        Fx.sound(e.getPlayer(), y().getString("autorepair.sound", "block.anvil.use 0.6 1.6"));
        String msg = left - 1 > 0 ? y().getString("messages.autorepair-used", "") : y().getString("messages.autorepair-empty", "");
        if (msg != null && !msg.isEmpty()) {
            e.getPlayer().sendActionBar(Fx.parse(Fx.fill(msg, "left", String.valueOf(left - 1), "max", String.valueOf(maxCharges()))));
        }
    }
}
