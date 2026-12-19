package dev.tearsmilk.shadersfy.items;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class CustomItems implements Listener {

    private final JavaPlugin plugin;
    private final NamespacedKey idKey;
    private final Map<String, ItemStack> items = new LinkedHashMap<>();
    private final Map<String, String> commands = new LinkedHashMap<>();
    private YamlConfiguration config;

    public CustomItems(JavaPlugin plugin) {
        this.plugin = plugin;
        this.idKey = new NamespacedKey(plugin, "item");
    }

    public void enable() {
        load();
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public void load() {
        File file = new File(plugin.getDataFolder(), "items.yml");
        if (!file.exists()) {
            plugin.saveResource("items.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(file);
        InputStream in = plugin.getResource("items.yml");
        if (in != null) {
            config.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
        }
        items.clear();
        commands.clear();
        ConfigurationSection s = config.getConfigurationSection("items");
        if (s != null) {
            for (String id : s.getKeys(false)) {
                ItemStack it = build(id, s.getConfigurationSection(id));
                if (it != null) {
                    items.put(id.toLowerCase(Locale.ROOT), it);
                    String cmd = s.getString(id + ".command");
                    if (cmd != null && !cmd.isBlank()) {
                        commands.put(id.toLowerCase(Locale.ROOT), cmd);
                    }
                }
            }
        }
        plugin.getLogger().info("Кастомных предметов: " + items.size());
    }

    private ItemStack build(String id, ConfigurationSection c) {
        if (c == null) {
            return null;
        }
        Material m = Material.matchMaterial(c.getString("material", "PAPER"));
        if (m == null || !m.isItem()) {
            plugin.getLogger().warning("items.yml: неверный материал у " + id);
            return null;
        }
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        String model = c.getString("model");
        if (model != null) {
            NamespacedKey key = NamespacedKey.fromString(model);
            if (key != null) {
                meta.setItemModel(key);
            }
        }
        if (c.isString("name")) {
            meta.itemName(mm(c.getString("name")));
        }
        List<Component> lore = new ArrayList<>();
        for (String line : c.getStringList("lore")) {
            lore.add(mm(line).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        }
        if (!lore.isEmpty()) {
            meta.lore(lore);
        }
        ConfigurationSection ench = c.getConfigurationSection("enchants");
        if (ench != null) {
            for (String e : ench.getKeys(false)) {
                NamespacedKey ek = NamespacedKey.fromString(e.toLowerCase(Locale.ROOT));
                Enchantment en = ek == null ? null : Registry.ENCHANTMENT.get(ek);
                if (en != null) {
                    meta.addEnchant(en, ench.getInt(e), true);
                }
            }
        }
        String style = c.getString("tooltip-style");
        if (style != null) {
            NamespacedKey sk = NamespacedKey.fromString(style);
            if (sk != null) {
                meta.setTooltipStyle(sk);
            }
        }
        if (c.getBoolean("hide-enchants", false)) {
            meta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ENCHANTS, org.bukkit.inventory.ItemFlag.HIDE_ATTRIBUTES);
        }
        if (c.getBoolean("unbreakable", false)) {
            meta.setUnbreakable(true);
        }
        meta.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, id.toLowerCase(Locale.ROOT));
        it.setItemMeta(meta);
        ConfigurationSection eq = c.getConfigurationSection("equip");
        if (eq != null) {
            org.bukkit.inventory.EquipmentSlot slot;
            try {
                slot = org.bukkit.inventory.EquipmentSlot.valueOf(eq.getString("slot", "HEAD").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning("items.yml: неверный слот у " + id);
                return it;
            }
            io.papermc.paper.datacomponent.item.Equippable.Builder b = io.papermc.paper.datacomponent.item.Equippable.equippable(slot)
                    .equipSound(net.kyori.adventure.key.Key.key(eq.getString("sound", "minecraft:item.armor.equip_diamond")))
                    .damageOnHurt(false);
            String asset = eq.getString("asset");
            if (asset != null && !asset.isBlank()) {
                b.assetId(net.kyori.adventure.key.Key.key(asset));
            }
            it.setData(io.papermc.paper.datacomponent.DataComponentTypes.EQUIPPABLE, b.build());
            it.setData(io.papermc.paper.datacomponent.DataComponentTypes.MAX_STACK_SIZE, 1);
        }
        return it;
    }

    private static Component mm(String s) {
        return MiniMessage.miniMessage().deserialize(s);
    }

    public List<String> ids() {
        return new ArrayList<>(items.keySet());
    }

    public String command(String id) {
        return commands.get(id.toLowerCase(Locale.ROOT));
    }

    public ItemStack item(String id) {
        ItemStack it = items.get(id.toLowerCase(Locale.ROOT));
        return it == null ? null : it.clone();
    }

    public void open(Player p) {
        open(p, 0);
    }

    private ItemStack arrow(String name) {
        ItemStack it = new ItemStack(Material.ARROW);
        ItemMeta meta = it.getItemMeta();
        meta.itemName(mm(name));
        it.setItemMeta(meta);
        return it;
    }

    public void open(Player p, int page) {
        List<Map.Entry<String, ItemStack>> all = new ArrayList<>(items.entrySet());
        int per = all.size() <= 54 ? 54 : 45;
        int pages = Math.max(1, (all.size() + per - 1) / per);
        page = Math.max(0, Math.min(pages - 1, page));
        int count = Math.min(per, all.size() - page * per);
        int rows = pages > 1 ? 6 : Math.max(1, Math.min(6, (count + 8) / 9));
        Holder h = new Holder();
        h.page = page;
        String title = config.getString("menu.title", "Кастомные предметы");
        if (pages > 1) {
            title = title + config.getString("menu.page", " <dark_gray>(<page>/<pages>)</dark_gray>")
                    .replace("<page>", String.valueOf(page + 1)).replace("<pages>", String.valueOf(pages));
        }
        Inventory inv = Bukkit.createInventory(h, rows * 9, mm(title));
        h.inv = inv;
        for (int i = 0; i < count; i++) {
            Map.Entry<String, ItemStack> e = all.get(page * per + i);
            h.ids.put(i, e.getKey());
            inv.setItem(i, e.getValue().clone());
        }
        if (pages > 1) {
            if (page > 0) {
                inv.setItem(45, arrow(config.getString("menu.prev", "<gray>Назад</gray>")));
                h.prev = 45;
            }
            if (page < pages - 1) {
                inv.setItem(53, arrow(config.getString("menu.next", "<gray>Далее</gray>")));
                h.next = 53;
            }
        }
        p.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder h)) {
            return;
        }
        e.setCancelled(true);
        if (e.getClickedInventory() != e.getView().getTopInventory() || !(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        if (e.getSlot() == h.prev) {
            open(p, h.page - 1);
            return;
        }
        if (e.getSlot() == h.next) {
            open(p, h.page + 1);
            return;
        }
        String id = h.ids.get(e.getSlot());
        ItemStack it = id == null ? null : item(id);
        if (it == null) {
            return;
        }
        String cmd = commands.get(id);
        if (cmd != null) {
            int amount = e.isShiftClick() ? 64 : 1;
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("{player}", p.getName()).replace("{amount}", String.valueOf(amount)));
            return;
        }
        if (e.isShiftClick()) {
            it.setAmount(it.getMaxStackSize());
        }
        for (ItemStack left : p.getInventory().addItem(it).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
        String msg = config.getString("menu.given", "");
        if (!msg.isEmpty()) {
            p.sendMessage(MiniMessage.miniMessage().deserialize(msg, net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.component("item", it.effectiveName())));
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Holder) {
            e.setCancelled(true);
        }
    }

    private static final class Holder implements InventoryHolder {
        private Inventory inv;
        private int page;
        private int prev = -1;
        private int next = -1;
        private final Map<Integer, String> ids = new LinkedHashMap<>();

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }
}
