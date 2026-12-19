package dev.tearsmilk.taczyfy.gun;

import dev.tearsmilk.taczyfy.TaCZyfyPlugin;
import dev.tearsmilk.taczyfy.data.Bolt;
import dev.tearsmilk.taczyfy.data.FireMode;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.UseEffects;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import io.papermc.paper.persistence.PersistentDataContainerView;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@SuppressWarnings("UnstableApiUsage")
public final class GunItems {

    private final TaCZyfyPlugin plugin;
    private final NamespacedKey gunKey;
    private final NamespacedKey uidKey;
    private final NamespacedKey ammoCountKey;
    private final NamespacedKey barrelKey;
    private final NamespacedKey modeKey;
    private final NamespacedKey ammoKey;

    public GunItems(TaCZyfyPlugin plugin) {
        this.plugin = plugin;
        this.gunKey = new NamespacedKey(plugin, "gun");
        this.uidKey = new NamespacedKey(plugin, "uid");
        this.ammoCountKey = new NamespacedKey(plugin, "ammo_count");
        this.barrelKey = new NamespacedKey(plugin, "barrel");
        this.modeKey = new NamespacedKey(plugin, "fire_mode");
        this.ammoKey = new NamespacedKey(plugin, "ammo");
    }

    private static Component mm(String raw) {
        return MiniMessage.miniMessage().deserialize(raw).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    private Material base() {
        Material m = Material.matchMaterial(plugin.getConfig().getString("item.base", "minecraft:paper"));
        return m == null || !m.isItem() ? Material.PAPER : m;
    }

    public ItemStack createGun(GunDefinition gun, boolean loaded) {
        ItemStack item = ItemStack.of(base());
        item.setData(DataComponentTypes.ITEM_MODEL, Key.key(gun.model()));
        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        item.setData(DataComponentTypes.ITEM_NAME, mm(gun.name()));
        item.setData(DataComponentTypes.CONSUMABLE, Consumable.consumable()
                .consumeSeconds(3600f)
                .animation(ItemUseAnimation.NONE)
                .sound(Key.key("minecraft:intentionally_empty"))
                .hasConsumeParticles(false)
                .build());
        item.setData(DataComponentTypes.USE_COOLDOWN, io.papermc.paper.datacomponent.item.UseCooldown.useCooldown(0.0001f).cooldownGroup(cooldownGroup(gun)).build());
        item.setData(DataComponentTypes.ATTACK_ANIMATION, io.papermc.paper.datacomponent.item.SwingAnimation.swingAnimation()
                .type(io.papermc.paper.datacomponent.item.SwingAnimation.Animation.NONE).build());
        item.setData(DataComponentTypes.USE_EFFECTS, UseEffects.useEffects()
                .canSprint(plugin.getConfig().getBoolean("item.can-sprint-while-firing", false))
                .speedMultiplier((float) plugin.getConfig().getDouble("item.speed-while-firing", 1.0))
                .interactVibrations(false)
                .build());
        List<Component> lore = new ArrayList<>();
        for (String line : gun.lore()) {
            lore.add(mm(line));
        }
        for (String line : plugin.getConfig().getStringList("item.gun-lore")) {
            lore.add(mm(line
                    .replace("<capacity>", String.valueOf(gun.data().ammoAmount))
                    .replace("<rpm>", String.valueOf(gun.data().rpm))
                    .replace("<damage>", fmt(gun.data().bullet.damage))
                    .replace("<ammo>", ammoName(gun.data().ammo))));
        }
        if (!lore.isEmpty()) {
            item.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        }
        int startAmmo = loaded ? gun.data().ammoAmount : 0;
        boolean barrel = false;
        if (loaded && gun.data().bolt != Bolt.OPEN_BOLT && startAmmo > 0) {
            barrel = true;
            startAmmo--;
        }
        int ammoCount = startAmmo;
        boolean barrelFinal = barrel;
        item.editPersistentDataContainer(pdc -> {
            pdc.set(gunKey, PersistentDataType.STRING, gun.id());
            pdc.set(uidKey, PersistentDataType.STRING, UUID.randomUUID().toString());
            pdc.set(ammoCountKey, PersistentDataType.INTEGER, ammoCount);
            pdc.set(barrelKey, PersistentDataType.BOOLEAN, barrelFinal);
            pdc.set(modeKey, PersistentDataType.STRING, gun.data().fireModes.getFirst().name());
        });
        return item;
    }

    private String ammoName(String id) {
        AmmoDefinition def = plugin.registry().ammo(id);
        if (def == null) {
            return id == null ? "-" : id;
        }
        return MiniMessage.miniMessage().stripTags(def.name());
    }

    private static String fmt(float v) {
        if (v == Math.floor(v)) {
            return String.valueOf((int) v);
        }
        return String.format(Locale.ROOT, "%.1f", v);
    }

    public static Key cooldownGroup(GunDefinition gun) {
        return Key.key("taczyfy", "gun_" + gun.id().replace(':', '_').toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_./-]", "_"));
    }

    public ItemStack createAmmo(AmmoDefinition ammo, int amount) {
        ItemStack item = ItemStack.of(base());
        item.setData(DataComponentTypes.ITEM_MODEL, Key.key(ammo.model()));
        item.setData(DataComponentTypes.MAX_STACK_SIZE, ammo.stackSize());
        item.setData(DataComponentTypes.ITEM_NAME, mm(ammo.name()));
        List<Component> lore = new ArrayList<>();
        for (String line : ammo.lore()) {
            lore.add(mm(line));
        }
        if (!lore.isEmpty()) {
            item.setData(DataComponentTypes.LORE, ItemLore.lore(lore));
        }
        item.editPersistentDataContainer(pdc -> pdc.set(ammoKey, PersistentDataType.STRING, ammo.id()));
        item.setAmount(Math.max(1, Math.min(amount, ammo.stackSize())));
        return item;
    }

    public String gunId(ItemStack item) {
        if (item == null || item.isEmpty()) {
            return null;
        }
        return item.getPersistentDataContainer().get(gunKey, PersistentDataType.STRING);
    }

    public String ammoId(ItemStack item) {
        if (item == null || item.isEmpty()) {
            return null;
        }
        return item.getPersistentDataContainer().get(ammoKey, PersistentDataType.STRING);
    }

    public GunState readState(ItemStack item, GunDefinition gun) {
        PersistentDataContainerView pdc = item.getPersistentDataContainer();
        String uid = pdc.get(uidKey, PersistentDataType.STRING);
        if (uid == null) {
            uid = UUID.randomUUID().toString();
            String fresh = uid;
            item.editPersistentDataContainer(c -> c.set(uidKey, PersistentDataType.STRING, fresh));
        }
        int count = pdc.getOrDefault(ammoCountKey, PersistentDataType.INTEGER, 0);
        boolean barrel = pdc.getOrDefault(barrelKey, PersistentDataType.BOOLEAN, false);
        FireMode mode;
        try {
            mode = FireMode.valueOf(pdc.getOrDefault(modeKey, PersistentDataType.STRING, gun.data().fireModes.getFirst().name()));
        } catch (IllegalArgumentException e) {
            mode = gun.data().fireModes.getFirst();
        }
        if (!gun.data().fireModes.contains(mode)) {
            mode = gun.data().fireModes.getFirst();
        }
        return new GunState(uid, gun, Math.max(0, count), barrel, mode);
    }

    public String uid(ItemStack item) {
        if (item == null || item.isEmpty()) {
            return null;
        }
        return item.getPersistentDataContainer().get(uidKey, PersistentDataType.STRING);
    }

    public void writeState(ItemStack item, GunState state) {
        item.editPersistentDataContainer(pdc -> {
            pdc.set(ammoCountKey, PersistentDataType.INTEGER, state.magazine);
            pdc.set(barrelKey, PersistentDataType.BOOLEAN, state.barrel);
            pdc.set(modeKey, PersistentDataType.STRING, state.mode.name());
        });
    }

    public int countAmmo(Player player, String ammoId) {
        int total = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (ammoId.equals(ammoId(item))) {
                total += item.getAmount();
            }
        }
        return total;
    }

    public int takeAmmo(Player player, String ammoId, int needed) {
        int taken = 0;
        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int i = 0; i < contents.length && taken < needed; i++) {
            ItemStack item = contents[i];
            if (!ammoId.equals(ammoId(item))) {
                continue;
            }
            int take = Math.min(item.getAmount(), needed - taken);
            item.setAmount(item.getAmount() - take);
            taken += take;
        }
        return taken;
    }
}
