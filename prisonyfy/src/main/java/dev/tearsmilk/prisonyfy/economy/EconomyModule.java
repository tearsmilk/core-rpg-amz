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
        sapphires = new Sapphires(plugin, file, lang);
        sapphires.load();
        Bukkit.getPluginManager().registerEvents(sapphires, plugin);
        plugin.bind("sapphires", sapphires);
        plugin.placeholders().register("sapphires", p -> String.valueOf(sapphires.balance(p.getUniqueId())));
        plugin.placeholders().register("coins", p -> String.valueOf(count(p)));
        for (String id : currencies.keySet()) {
            plugin.placeholders().register("coins_" + id, p -> String.valueOf(count(p, id)));
        }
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
        Currency c = currency(id);
        return c == null ? String.valueOf(id) : c.display();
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
        ConfigurationSection legacy = file.yaml().getConfigurationSection("legacy");
        if (inv == null) {
            return 0;
        }
        if (legacy == null) {
            legacy = new org.bukkit.configuration.MemoryConfiguration();
        }
        int converted = 0;
        List<ItemStack> extra = new ArrayList<>();
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack item = inv.getItem(slot);
            if (item == null || !item.hasItemMeta()) {
                continue;
            }
            String id = item.getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
            if (id != null && currencies.containsKey(id)) {
                ItemStack fresh = coins(id, item.getAmount());
                if (!fresh.isSimilar(item)) {
                    inv.setItem(slot, fresh);
                }
                continue;
            }
            if (id == null || !legacy.isList(id)) {
                continue;
            }
            List<String> parts = new ArrayList<>();
            for (String r : legacy.getStringList(id)) {
                if (currencies.containsKey(r.toLowerCase(Locale.ROOT))) {
                    parts.add(r.toLowerCase(Locale.ROOT));
                }
            }
            if (parts.isEmpty()) {
                continue;
            }
            int n = item.getAmount();
            converted += n;
            inv.setItem(slot, coins(parts.get(0), n));
            for (int k = 1; k < parts.size(); k++) {
                extra.add(coins(parts.get(k), n));
            }
        }
        for (ItemStack e : extra) {
            for (ItemStack rest : inv.addItem(e).values()) {
                if (owner != null && inv != owner.getInventory()) {
                    for (ItemStack r2 : owner.getInventory().addItem(rest).values()) {
                        owner.getWorld().dropItemNaturally(owner.getLocation(), r2);
                    }
                } else if (owner != null) {
                    owner.getWorld().dropItemNaturally(owner.getLocation(), rest);
                }
            }
        }
        if (converted > 0 && owner != null) {
            lang.send(owner, "legacy-converted", "old", String.valueOf(converted));
        }
        return converted;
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
        Currency c = currency(id);
        if (c == null) {
            return 0;
        }
        int n = 0;
        for (ItemStack i : p.getInventory().getContents()) {
            if (c.id().equals(currencyOf(i))) {
                n += i.getAmount();
            }
        }
        return n;
    }

    public boolean take(Player p, int amount) {
        return take(p, defaultId, amount);
    }

    public boolean take(Player p, String id, int amount) {
        if (amount <= 0) {
            return true;
        }
        Currency c = currency(id);
        if (c == null || count(p, c.id()) < amount) {
            return false;
        }
        PlayerInventory inv = p.getInventory();
        ItemStack[] content = inv.getContents();
        int left = amount;
        for (int s = 0; s < content.length && left > 0; s++) {
            ItemStack i = content[s];
            if (!c.id().equals(currencyOf(i))) {
                continue;
            }
            int t = Math.min(left, i.getAmount());
            left -= t;
            if (t >= i.getAmount()) {
                inv.setItem(s, null);
            } else {
                i.setAmount(i.getAmount() - t);
                inv.setItem(s, i);
            }
        }
        return true;
    }

    public void give(Player p, int amount) {
        give(p, defaultId, amount);
    }

    public void give(Player p, String id, int amount) {
        Currency c = currency(id);
        if (c == null) {
            return;
        }
        int left = amount;
        int max = c.template().getMaxStackSize();
        while (left > 0) {
            int n = Math.min(max, left);
            left -= n;
            HashMap<Integer, ItemStack> rest = p.getInventory().addItem(coins(c.id(), n));
            for (ItemStack r : rest.values()) {
                p.getWorld().dropItem(p.getLocation(), r, it -> it.setOwner(p.getUniqueId()));
            }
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

    private String balances(Player p) {
        StringBuilder sb = new StringBuilder();
        String line = lang.raw("balance-line");
        for (Currency c : currencies.values()) {
            if (sb.length() > 0) {
                sb.append("<newline>");
            }
            sb.append(line.replace("<currency>", c.display()).replace("<amount>", String.valueOf(count(p, c.id()))));
        }
        return sb.toString();
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player p)) {
                lang.onlyPlayers(sender);
                return true;
            }
            lang.send(p, "balance", "balances", balances(p));
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (!sender.hasPermission("prisonyfy.coins")) {
            lang.noPermission(sender);
            return true;
        }
        switch (sub) {
            case "give", "take" -> {
                if (args.length < 3) {
                    lang.fail(sender, "usage");
                    return true;
                }
                Player t = Bukkit.getPlayerExact(args[1]);
                if (t == null) {
                    lang.playerNotFound(sender, args[1]);
                    return true;
                }
                int amount = parseAmount(args[2]);
                if (amount <= 0) {
                    lang.fail(sender, "bad-amount", "value", args[2]);
                    return true;
                }
                Currency c = currency(args.length >= 4 ? args[3] : null);
                if (c == null) {
                    lang.fail(sender, "bad-currency", "value", args[3], "list", String.join(", ", currencies.keySet()));
                    return true;
                }
                String a = String.valueOf(amount);
                if (sub.equals("give")) {
                    give(t, c.id(), amount);
                    lang.ok(sender, "given", "player", t.getName(), "amount", a, "currency", c.display());
                    lang.ok(t, "received", "amount", a, "currency", c.display());
                } else if (take(t, c.id(), amount)) {
                    lang.ok(sender, "taken", "player", t.getName(), "amount", a, "currency", c.display());
                    lang.send(t, "lost", "amount", a, "currency", c.display());
                } else {
                    lang.fail(sender, "not-enough", "player", t.getName(), "amount", String.valueOf(count(t, c.id())), "currency", c.display());
                }
            }
            case "balance", "bal" -> {
                if (args.length < 2) {
                    lang.fail(sender, "usage");
                    return true;
                }
                Player t = Bukkit.getPlayerExact(args[1]);
                if (t == null) {
                    lang.playerNotFound(sender, args[1]);
                    return true;
                }
                lang.send(sender, "balance-other", "player", t.getName(), "balances", balances(t));
            }
            default -> lang.send(sender, "usage");
        }
        return true;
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
        if (!sender.hasPermission("prisonyfy.coins")) {
            return List.of();
        }
        if (args.length == 1) {
            return Lang.filter(List.of("give", "take", "balance"), args[0]);
        }
        if (args.length == 2) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                names.add(p.getName());
            }
            return Lang.filter(names, args[1]);
        }
        if (args.length == 3 && !args[0].equalsIgnoreCase("balance")) {
            return Lang.filter(List.of("1", "10", "32", "64"), args[2]);
        }
        if (args.length == 4 && !args[0].equalsIgnoreCase("balance")) {
            return Lang.filter(currencies.keySet(), args[3]);
        }
        return List.of();
    }
}
