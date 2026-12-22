package dev.tearsmilk.prisonyfy.charka;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.hud.Fx;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public final class Poison implements Listener {

    private final NamespacedKey key;
    private final Supplier<YamlConfiguration> cfg;

    Poison(PrisonyfyPlugin plugin, Supplier<YamlConfiguration> cfg) {
        this.key = new NamespacedKey("blockyfy", "poison");
        this.cfg = cfg;
    }

    private YamlConfiguration y() {
        return cfg.get();
    }

    boolean isTool(ItemStack item) {
        return item != null && item.getType().name().endsWith("_SWORD");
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
        lore.add(0, Fx.item(y().getString("poison.lore", "<dark_green>Яд</dark_green>")));
        m.lore(lore);
        m.setEnchantmentGlintOverride(true);
        item.setItemMeta(m);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void onHit(EntityDamageByEntityEvent e) {
        if (!y().getBoolean("poison.enabled", true) || e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) {
            return;
        }
        if (!(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity target)) {
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!isTool(hand) || !has(hand)) {
            return;
        }
        if (y().getBoolean("poison.players-only", true) && !(target instanceof Player)) {
            return;
        }
        int ticks = Math.max(1, y().getInt("poison.seconds", 3)) * 20;
        int amp = Math.max(0, y().getInt("poison.level", 1) - 1);
        target.addPotionEffect(new PotionEffect(PotionEffectType.POISON, ticks, amp));
    }
}
