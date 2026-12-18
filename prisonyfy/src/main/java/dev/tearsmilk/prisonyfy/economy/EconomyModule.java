package dev.tearsmilk.prisonyfy.economy;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class EconomyModule implements Module, TabExecutor {

    public record Currency(String id, String display, ItemStack template) {
    }

    private final PrisonyfyPlugin plugin;
    private final NamespacedKey key;
    private final NamespacedKey idKey;
    private final Map<String, Currency> currencies = new LinkedHashMap<>();
    private ConfigFile file;
    private Lang lang;
    private String defaultId = "sun";
    private CoinListener listener;
    private Sapphires sapphires;
    private final Map<UUID, Long> money = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Long> rates = new HashMap<>();

    public EconomyModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey("blockyfy", "coin");
        this.idKey = new NamespacedKey("blockyfy", "currency");
    }

    @Override
    public String name() {
        return "economy";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "economy.yml");
        lang = new Lang(plugin, file);
        build();
        listener = new CoinListener(this);
        Bukkit.getPluginManager().registerEvents(listener, plugin);
        plugin.bind("coins", this);
        loadMoney();
        MoneyCommand mc = new MoneyCommand(this);
        plugin.bind("money", mc);
        plugin.bind("pay", mc);
        sapphires = new Sapphires(plugin, file, lang);
        sapphires.load();
        Bukkit.getPluginManager().registerEvents(sapphires, plugin);
        plugin.bind("sapphires", sapphires);
        plugin.placeholders().register("sapphires", p -> String.valueOf(sapphires.balance(p.getUniqueId())));
        plugin.placeholders().register("dollars", p -> number(money(p.getUniqueId())));
        plugin.placeholders().register("money", p -> format(money(p.getUniqueId())));
        plugin.placeholders().register("coins", p -> number(money(p.getUniqueId())));
        for (String id : currencies.keySet()) {
            plugin.placeholders().register("coins_" + id, p -> number(money(p.getUniqueId())));
        }
    }

    private void loadMoney() {
        money.clear();
        try {
            plugin.db().schema("CREATE TABLE IF NOT EXISTS dollars (uuid TEXT PRIMARY KEY, amount INTEGER NOT NULL)");
            plugin.db().query("SELECT uuid, amount FROM dollars", rs -> {
                money.put(UUID.fromString(rs.getString(1)), rs.getLong(2));
                return null;
            });
        } catch (Exception ex) {
            plugin.getLogger().warning("Не удалось загрузить доллары: " + ex.getMessage());
        }
    }

    public long rate(String id) {
        if (id == null) {
            return rates.getOrDefault(defaultId, 1L);
        }
        String k = id.toLowerCase(Locale.ROOT);
        if (k.equals("dollar") || k.equals("dollars") || k.equals("usd")) {
            return 1L;
        }
        return Math.max(1L, rates.getOrDefault(k, 1L));
    }

    public long money(UUID id) {
        return money.getOrDefault(id, 0L);
    }

    public Map<UUID, Long> allMoney() {
        return java.util.Collections.unmodifiableMap(money);
    }

    public void setMoney(UUID id, long amount) {
        long v = Math.max(0, amount);
        money.put(id, v);
        plugin.db().updateAsync("INSERT OR REPLACE INTO dollars (uuid, amount) VALUES (?, ?)", id.toString(), v);
    }

    public void addMoney(UUID id, long amount) {
        if (amount != 0) {
            setMoney(id, money(id) + amount);
        }
    }

    public boolean takeMoney(UUID id, long amount) {
        if (amount <= 0) {
            return true;
        }
        long have = money(id);
        if (have < amount) {
            return false;
        }
        setMoney(id, have - amount);
        return true;
    }

    public static String number(long v) {
        String s = String.valueOf(Math.abs(v));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) {
                sb.append(' ');
            }
            sb.append(s.charAt(i));
        }
        return (v < 0 ? "-" : "") + sb;
    }

    public String format(long amount) {
        return file.yaml().getString("dollars.format", "<#9CC3E6><amount>$</#9CC3E6>").replace("<amount>", number(amount));
    }

    public String moneyName() {
        return file.yaml().getString("dollars.display", "<#9CC3E6>Доллары $</#9CC3E6>");
    }

    @Override
    public void reload() {
        file.load();
        build();
        for (String id : currencies.keySet()) {
            plugin.placeholders().register("coins_" + id, p -> String.valueOf(count(p, id)));
        }
    }

    @Override
    public void disable() {
        if (listener != null) {
            HandlerList.unregisterAll(listener);
        }
        if (sapphires != null) {
            HandlerList.unregisterAll(sapphires);
        }
    }

    @Override
    public void moved(UUID from, UUID to) {
        if (sapphires != null) {
            sapphires.moved(from, to);
        }
        Long v = money.remove(from);
        if (v != null) {
            money.merge(to, v, Long::sum);
        }
        plugin.db().updateAsync("DELETE FROM dollars WHERE uuid = ?", from.toString());
        if (v != null) {
            plugin.db().updateAsync("INSERT OR REPLACE INTO dollars (uuid, amount) VALUES (?, ?)", to.toString(), money(to));
        }
    }

    public Sapphires sapphires() {
        return sapphires;
    }

    public Lang lang() {
        return lang;
    }

    public PrisonyfyPlugin plugin() {
        return plugin;
    }

    private void build() {
        YamlConfiguration y = file.yaml();
        currencies.clear();
        ConfigurationSection sec = y.getConfigurationSection("currencies");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                ConfigurationSection c = sec.getConfigurationSection(id);
                if (c == null) {
                    continue;
                }
                Material m = Material.matchMaterial(c.getString("material", "SUNFLOWER"));
                if (m == null || !m.isItem() || m.isAir()) {
                    plugin.getLogger().warning("economy.yml: валюта " + id + ": неизвестный material");
                    continue;
                }
                String cid = id.toLowerCase(Locale.ROOT);
                currencies.put(cid, new Currency(cid, c.getString("display", id), template(cid, m, c)));
            }
        }
        if (currencies.isEmpty()) {
            currencies.put("sun", new Currency("sun", "Коин", template("sun", Material.SUNFLOWER, y.createSection("fallback"))));
        }
        rates.clear();
        ConfigurationSection rs = y.getConfigurationSection("dollars.rates");
        if (rs != null) {
            for (String k : rs.getKeys(false)) {
                rates.put(k.toLowerCase(Locale.ROOT), Math.max(1L, rs.getLong(k, 1L)));
            }
        }
        defaultId = y.getString("default", currencies.keySet().iterator().next()).toLowerCase(Locale.ROOT);
        if (!currencies.containsKey(defaultId)) {
            defaultId = currencies.keySet().iterator().next();
        }
        plugin.getLogger().info("Валют загружено: " + currencies.size() + " (" + String.join(", ", currencies.keySet()) + ")");
    }

    private ItemStack template(String id, Material material, ConfigurationSection c) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        String name = c.getString("name", "");
        if (!name.isEmpty()) {
            meta.displayName(Texts.parse(name).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        }
        List<Component> lore = new ArrayList<>();
        for (String line : c.getStringList("lore")) {
            lore.add(Texts.parse(line).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        }
        if (!lore.isEmpty()) {
            meta.lore(lore);
        }
        String model = c.getString("item-model", "");
        if (!model.isEmpty()) {
            NamespacedKey k = NamespacedKey.fromString(model.toLowerCase(Locale.ROOT));
            if (k != null) {
                meta.setItemModel(k);
            }
        }
        int cmd = c.getInt("custom-model-data", 0);
        if (cmd != 0) {
            CustomModelDataComponent comp = meta.getCustomModelDataComponent();
            comp.setFloats(List.of((float) cmd));
            meta.setCustomModelDataComponent(comp);
        }
        if (c.getBoolean("glint", true)) {
            meta.setEnchantmentGlintOverride(true);
        }
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        meta.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, id);
        item.setItemMeta(meta);
        return item;
    }

    public String defaultCurrency() {
        return defaultId;
    }

    public Map<String, Currency> currencies() {
        return currencies;
    }

    public Currency currency(String id) {
        return id == null ? currencies.get(defaultId) : currencies.get(id.toLowerCase(Locale.ROOT));
    }

    public String display(String id) {
        return file.yaml().getString("dollars.symbol", "<#9CC3E6>$</#9CC3E6>");
    }

    public String currencyOf(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return null;
        }
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        String id = pdc.get(idKey, PersistentDataType.STRING);
        if (id != null) {
            return currencies.containsKey(id) ? id : null;
        }
        Byte b = pdc.get(key, PersistentDataType.BYTE);
        if (b != null && b == 1 && item.getType() == Material.SUNFLOWER && currencies.containsKey("sun")) {
            return "sun";
        }
        return null;
    }

    public int convertLegacy(org.bukkit.inventory.Inventory inv, org.bukkit.entity.Player owner) {
        if (inv == null || owner == null) {
            return 0;
        }
        ConfigurationSection legacy = file.yaml().getConfigurationSection("legacy");
        long total = 0;
        int coins = 0;
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack item = inv.getItem(slot);
            if (item == null || !item.hasItemMeta()) {
                continue;
            }
            String id = currencyOf(item);
            long value = 0;
            if (id != null) {
                value = rate(id);
            } else {
                String raw = item.getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
                if (raw != null && legacy != null && legacy.isList(raw)) {
                    for (String r : legacy.getStringList(raw)) {
                        value += rate(r);
                    }
                } else {
                    continue;
                }
            }
            total += value * item.getAmount();
            coins += item.getAmount();
            inv.setItem(slot, null);
        }
        if (total > 0) {
            addMoney(owner.getUniqueId(), total);
            lang.send(owner, "converted", "coins", String.valueOf(coins), "amount", format(total), "balance", format(money(owner.getUniqueId())));
        }
        return coins;
    }

    public boolean isCoin(ItemStack item) {
        return currencyOf(item) != null;
    }

    public boolean isCoin(ItemStack item, String id) {
        String c = currencyOf(item);
        return c != null && c.equals(currency(id).id());
    }

    public ItemStack coins(int amount) {
        return coins(defaultId, amount);
    }

    public ItemStack coins(String id, int amount) {
        Currency c = currency(id);
        if (c == null) {
            throw new IllegalArgumentException("неизвестная валюта " + id);
        }
        ItemStack i = c.template().clone();
        i.setAmount(Math.max(1, Math.min(amount, i.getMaxStackSize())));
        return i;
    }

    public int count(Player p) {
        return count(p, defaultId);
    }

    public int count(Player p, String id) {
        return (int) Math.min(Integer.MAX_VALUE, money(p.getUniqueId()) / rate(id));
    }

    public boolean take(Player p, int amount) {
        return take(p, defaultId, amount);
    }

    public boolean take(Player p, String id, int amount) {
        return takeMoney(p.getUniqueId(), (long) amount * rate(id));
    }

    public void give(Player p, int amount) {
        give(p, defaultId, amount);
    }

    public void give(Player p, String id, int amount) {
        if (amount > 0) {
            addMoney(p.getUniqueId(), (long) amount * rate(id));
        }
    }

    public void normalize(Player p) {
        PlayerInventory inv = p.getInventory();
        ItemStack[] content = inv.getContents();
        for (int s = 0; s < content.length; s++) {
            ItemStack i = content[s];
            String id = currencyOf(i);
            if (id == null) {
                continue;
            }
            ItemStack t = currencies.get(id).template();
            if (!i.isSimilar(t)) {
                ItemStack n = t.clone();
                n.setAmount(i.getAmount());
                inv.setItem(s, n);
            }
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        return new MoneyCommand(this).onCommand(sender, command, "money", args);
    }

    static int parseAmount(String s) {
        try {
            long v = Long.parseLong(s);
            return v > 0 && v <= 100000 ? (int) v : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        return new MoneyCommand(this).onTabComplete(sender, command, "money", args);
    }
}
