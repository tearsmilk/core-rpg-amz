package dev.tearsmilk.prisonyfy.charka;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.economy.EconomyModule;
import dev.tearsmilk.prisonyfy.hud.Fx;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class CharkaModule implements Module, TabExecutor, Listener {

    public record Ench(String id, Enchantment enchantment, String display, Material icon, List<Integer> prices) {
        int max() {
            return prices.size();
        }
    }

    public record Book(String id, Ench ench, int level, int price) {
    }

    private enum Page { ENCHANT, BOOKS }

    private static final class Holder implements InventoryHolder {
        final Map<Integer, Runnable> actions = new HashMap<>();
        Page page = Page.ENCHANT;
        Inventory inv;

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private static final String SAPPHIRE = "sapphire";

    private static final int[] GRID = {19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};

    private final PrisonyfyPlugin plugin;
    private final Map<String, Ench> enchants = new LinkedHashMap<>();
    private final List<Book> books = new ArrayList<>();
    private ConfigFile file;
    private Texts texts;
    private Drill drill;
    private AutoRepair repair;
    private Poison poison;

    public CharkaModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "charka";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "charka.yml");
        texts = new Texts(file);
        load();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        drill = new Drill(plugin, file::yaml);
        plugin.getServer().getPluginManager().registerEvents(drill, plugin);
        repair = new AutoRepair(plugin, file::yaml);
        plugin.getServer().getPluginManager().registerEvents(repair, plugin);
        poison = new Poison(plugin, file::yaml);
        plugin.getServer().getPluginManager().registerEvents(poison, plugin);
        plugin.bind("charka", this);
    }

    @Override
    public void reload() {
        file.load();
        load();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        if (drill != null) {
            HandlerList.unregisterAll(drill);
        }
        if (repair != null) {
            HandlerList.unregisterAll(repair);
        }
        if (poison != null) {
            HandlerList.unregisterAll(poison);
        }
    }

    private void load() {
        enchants.clear();
        books.clear();
        ConfigurationSection sec = file.yaml().getConfigurationSection("enchants");
        if (sec != null) {
            for (String id : sec.getKeys(false)) {
                ConfigurationSection e = sec.getConfigurationSection(id);
                if (e == null) {
                    continue;
                }
                Enchantment en = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(NamespacedKey.minecraft(id.toLowerCase(Locale.ROOT)));
                if (en == null) {
                    plugin.getLogger().warning("charka.yml: неизвестные чары " + id);
                    continue;
                }
                List<Integer> prices = e.getIntegerList("prices");
                if (prices.isEmpty()) {
                    plugin.getLogger().warning("charka.yml: у чар " + id + " нет цен");
                    continue;
                }
                Material icon = Material.matchMaterial(e.getString("icon", "ENCHANTED_BOOK"));
                enchants.put(id.toLowerCase(Locale.ROOT), new Ench(id.toLowerCase(Locale.ROOT), en, e.getString("display", id),
                        icon == null ? Material.ENCHANTED_BOOK : icon, List.copyOf(prices)));
            }
        }
        for (Map<?, ?> m : file.yaml().getMapList("books")) {
            String id = String.valueOf(m.get("enchant")).toLowerCase(Locale.ROOT);
            Ench e = enchants.get(id);
            if (e == null) {
                plugin.getLogger().warning("charka.yml: книга с неизвестными чарами " + id);
                continue;
            }
            int level = m.get("level") instanceof Number n ? n.intValue() : 1;
            int price = m.get("price") instanceof Number n ? n.intValue() : 0;
            if (price <= 0 || price > 2304) {
                plugin.getLogger().warning("charka.yml: книга " + id + ": неверная цена");
                continue;
            }
            books.add(new Book(id + level, e, Math.max(1, level), price));
        }
        plugin.getLogger().info("Чарка: чар " + enchants.size() + ", книг " + books.size());
    }

    private EconomyModule eco() {
        return plugin.module(EconomyModule.class);
    }

    private void send(CommandSender to, String key, String... vars) {
        Fx.send(plugin, texts, to, "messages." + key, vars);
    }

    private String raw(String key, String... vars) {
        return Fx.raw(plugin, texts, "messages." + key, vars);
    }

    private static String roman(int n) {
        String[] r = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return n >= 0 && n < r.length ? r[n] : String.valueOf(n);
    }

    private static Material netheriteOf(Material m) {
        String n = m.name();
        if (!n.startsWith("DIAMOND_")) {
            return null;
        }
        Material t = Material.matchMaterial("NETHERITE_" + n.substring(8));
        return t != null && t.isItem() ? t : null;
    }

    private String currency() {
        return file.yaml().getString("currency", "sun");
    }

    private String netheriteCurrency() {
        return file.yaml().getString("netherite.currency", currency());
    }

    private String money(String currency) {
        EconomyModule e = eco();
        if (SAPPHIRE.equals(currency)) {
            return e == null || e.sapphires() == null ? "✦" : e.sapphires().display();
        }
        return e == null ? currency : e.display(currency);
    }

    private boolean pay(Player p, int price, String currency) {
        EconomyModule e = eco();
        if (SAPPHIRE.equals(currency)) {
            if (e == null || e.sapphires() == null) {
                send(p, "error");
                return false;
            }
            long have = e.sapphires().balance(p.getUniqueId());
            if (have < price || !e.sapphires().take(p.getUniqueId(), price)) {
                send(p, "not-enough", "price", String.valueOf(price), "have", String.valueOf(have), "currency", money(currency));
                Fx.sound(p, file.yaml().getString("sounds.fail"));
                return false;
            }
            return true;
        }
        if (e == null || e.currency(currency) == null) {
            send(p, "error");
            return false;
        }
        int have = e.count(p, currency);
        if (have < price) {
            send(p, "not-enough", "price", String.valueOf(price), "have", String.valueOf(have), "currency", e.display(currency));
            Fx.sound(p, file.yaml().getString("sounds.fail"));
            return false;
        }
        return e.take(p, currency, price);
    }

    public void open(Player p, Page page) {
        Holder h = new Holder();
        h.page = page;
        Inventory inv = Bukkit.createInventory(h, 54, Fx.parse(file.yaml().getString(page == Page.ENCHANT ? "menu.title" : "menu.books-title", "Чарка")));
        h.inv = inv;
        render(p, h);
        p.openInventory(inv);
        Fx.sound(p, file.yaml().getString("sounds.open"));
    }

    private ItemStack icon(Material m, String name, List<String> lore, boolean glow) {
        ItemStack i = new ItemStack(m);
        ItemMeta meta = i.getItemMeta();
        meta.displayName(Fx.item(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) {
            l.add(Fx.item(s));
        }
        meta.lore(l);
        if (glow) {
            meta.setEnchantmentGlintOverride(true);
        }
        meta.addItemFlags(ItemFlag.values());
        i.setItemMeta(meta);
        return i;
    }

    private void render(Player p, Holder h) {
        Inventory inv = h.inv;
        inv.clear();
        h.actions.clear();
        ItemStack pane = icon(Material.BLACK_STAINED_GLASS_PANE, " ", List.of(), false);
        ItemStack border = icon(Material.PURPLE_STAINED_GLASS_PANE, " ", List.of(), false);
        for (int i = 0; i < 54; i++) {
            inv.setItem(i, i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8 ? border : pane);
        }
        List<String> bal = new ArrayList<>();
        if (eco() != null) {
            for (String c : List.of(currency(), netheriteCurrency())) {
                String line = raw("balance-lore", "coins", String.valueOf(eco().count(p, c)), "currency", money(c));
                if (!bal.contains(line)) {
                    bal.add(line);
                }
            }
            if (eco().sapphires() != null) {
                bal.add(raw("balance-lore", "coins", String.valueOf(eco().sapphires().balance(p.getUniqueId())), "currency", money(SAPPHIRE)));
            }
        }
        inv.setItem(45, icon(Material.SUNFLOWER, raw("balance-name"), bal, false));
        if (h.page == Page.ENCHANT) {
            renderEnchant(p, h);
            if (books.isEmpty()) {
                inv.setItem(53, icon(Material.BARRIER, raw("close-name"), List.of(), false));
                h.actions.put(53, p::closeInventory);
                return;
            }
            inv.setItem(48, icon(Material.BOOKSHELF, raw("books-button"), List.of(raw("books-button-lore")), false));
            h.actions.put(48, () -> {
                h.page = Page.BOOKS;
                p.closeInventory();
                open(p, Page.BOOKS);
            });
        } else {
            renderBooks(p, h);
            inv.setItem(48, icon(Material.ENCHANTING_TABLE, raw("enchant-button"), List.of(raw("enchant-button-lore")), false));
            h.actions.put(48, () -> {
                p.closeInventory();
                open(p, Page.ENCHANT);
            });
        }
        inv.setItem(53, icon(Material.BARRIER, raw("close-name"), List.of(), false));
        h.actions.put(53, p::closeInventory);
    }

    private void renderEnchant(Player p, Holder h) {
        Inventory inv = h.inv;
        ItemStack hand = p.getInventory().getItemInMainHand();
        boolean empty = hand.getType().isAir();
        if (empty) {
            inv.setItem(4, icon(Material.ENCHANTING_TABLE, raw("no-item-name"), List.of(raw("no-item-lore")), false));
        } else {
            ItemStack shown = hand.clone();
            shown.setAmount(1);
            inv.setItem(4, shown);
        }
        int idx = 0;
        if (file.yaml().getBoolean("drill.enabled", true)) {
            boolean fits = drill.isTool(hand);
            boolean owned = fits && drill.has(hand);
            idx = custom(p, h, idx, "drill", "Бур", fits, owned, List.of(), () -> buyDrill(p, h));
        }
        if (file.yaml().getBoolean("autorepair.enabled", true)) {
            boolean fits = repair.fits(hand);
            int have = fits ? repair.charges(hand) : 0;
            int max = repair.maxCharges();
            List<String> extra = fits ? List.of(raw("autorepair-charges", "left", String.valueOf(have), "max", String.valueOf(max))) : List.of();
            idx = custom(p, h, idx, "autorepair", "Авто-починка", fits, fits && have >= max, extra, () -> buyRepair(p, h));
        }
        if (file.yaml().getBoolean("poison.enabled", true)) {
            boolean fits = poison.isTool(hand);
            idx = custom(p, h, idx, "poison", "Яд", fits, fits && poison.has(hand), List.of(), () -> buyPoison(p, h));
        }
        if (empty) {
            return;
        }
        for (Ench e : enchants.values()) {
            if (idx >= GRID.length) {
                break;
            }
            if (!e.enchantment().canEnchantItem(hand)) {
                continue;
            }
            int cur = hand.getEnchantmentLevel(e.enchantment());
            Enchantment conflict = null;
            for (Enchantment other : hand.getEnchantments().keySet()) {
                if (!other.equals(e.enchantment()) && other.conflictsWith(e.enchantment())) {
                    conflict = other;
                    break;
                }
            }
            int slot = GRID[idx++];
            List<String> lore = new ArrayList<>();
            lore.add(raw("ench-current", "level", cur == 0 ? raw("none") : roman(cur), "max", roman(e.max())));
            lore.add("");
            boolean ready = false;
            if (conflict != null) {
                lore.add(raw("ench-conflict"));
            } else if (cur >= e.max()) {
                lore.add(raw("ench-maxed"));
            } else {
                int price = e.prices().get(cur);
                lore.add(raw("ench-next", "level", roman(cur + 1), "price", String.valueOf(price), "currency", money(currency())));
                lore.add("");
                lore.add(raw("ench-click"));
                ready = true;
            }
            inv.setItem(slot, icon(e.icon(), e.display() + (cur > 0 ? " " + roman(cur) : ""), lore, ready));
            if (ready) {
                h.actions.put(slot, () -> enchant(p, h, e));
            }
        }
        if (idx == 0) {
            inv.setItem(31, icon(Material.GRAY_DYE, raw("nothing-name"), List.of(raw("nothing-lore")), false));
        }
        Material up = netheriteOf(hand.getType());
        int price = file.yaml().getInt("netherite.price", 64);
        if (file.yaml().getBoolean("netherite.enabled", true)) {
            if (up != null) {
                inv.setItem(50, icon(Material.NETHERITE_INGOT, raw("netherite-name"),
                        List.of(raw("netherite-lore"), "", raw("netherite-price", "price", String.valueOf(price), "currency", money(netheriteCurrency())), "", raw("ench-click")), true));
                h.actions.put(50, () -> upgrade(p, h));
            } else {
                inv.setItem(50, icon(Material.NETHERITE_SCRAP, raw("netherite-name"), List.of(raw("netherite-lore"), "", raw("netherite-need")), false));
            }
        }
    }

    private int custom(Player p, Holder h, int idx, String id, String def, boolean fits, boolean done, List<String> extra, Runnable buy) {
        if (idx >= GRID.length) {
            return idx;
        }
        int slot = GRID[idx];
        int price = file.yaml().getInt(id + ".price", 5);
        String cur = file.yaml().getString(id + ".currency", "sapphire");
        int max = repair.maxCharges();
        List<String> lore = new ArrayList<>();
        for (String line : file.yaml().getStringList(id + ".description")) {
            lore.add(Fx.fill(line, "max", String.valueOf(max)));
        }
        lore.add("");
        lore.addAll(extra);
        boolean ready = false;
        if (!fits) {
            lore.add(raw("drill-price", "price", String.valueOf(price), "currency", money(cur)));
            lore.add(Fx.fill(raw("custom-need"), "tools", file.yaml().getString(id + ".for", "")));
        } else if (done) {
            lore.add(raw(id.equals("autorepair") ? "autorepair-full" : "drill-owned"));
        } else {
            lore.add(raw("drill-price", "price", String.valueOf(price), "currency", money(cur)));
            lore.add("");
            lore.add(raw(id.equals("autorepair") && repair.charges(p.getInventory().getItemInMainHand()) > 0 ? "autorepair-refill" : "ench-click"));
            ready = true;
        }
        Material ic = Material.matchMaterial(file.yaml().getString(id + ".icon", "ENCHANTED_BOOK"));
        h.inv.setItem(slot, icon(ic == null ? Material.ENCHANTED_BOOK : ic, file.yaml().getString(id + ".display", def), lore, true));
        if (ready) {
            h.actions.put(slot, buy);
        }
        return idx + 1;
    }

    private void buyPoison(Player p, Holder h) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!poison.isTool(hand) || poison.has(hand)) {
            send(p, "item-changed");
            render(p, h);
            return;
        }
        int price = file.yaml().getInt("poison.price", 3);
        String cur = file.yaml().getString("poison.currency", "sapphire");
        if (!pay(p, price, cur)) {
            return;
        }
        ItemStack now = p.getInventory().getItemInMainHand();
        poison.apply(now);
        p.getInventory().setItemInMainHand(now);
        send(p, "enchanted", "enchant", file.yaml().getString("poison.display", "Яд"), "level", "", "price", String.valueOf(price),
                "currency", money(cur));
        Fx.sound(p, file.yaml().getString("sounds.enchant"));
        render(p, h);
    }

    private void renderBooks(Player p, Holder h) {
        Inventory inv = h.inv;
        inv.setItem(4, icon(Material.ENCHANTED_BOOK, raw("books-title"), List.of(raw("books-lore")), true));
        int idx = 0;
        for (Book b : books) {
            if (idx >= GRID.length) {
                break;
            }
            int slot = GRID[idx++];
            ItemStack book = book(b);
            ItemMeta m = book.getItemMeta();
            m.lore(List.of(Component.empty(), Fx.item(raw("book-price", "price", String.valueOf(b.price()), "currency", money(currency()))), Fx.item(raw("book-click"))));
            book.setItemMeta(m);
            inv.setItem(slot, book);
            h.actions.put(slot, () -> buyBook(p, h, b));
        }
    }

    private ItemStack book(Book b) {
        ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
        EnchantmentStorageMeta m = (EnchantmentStorageMeta) book.getItemMeta();
        m.addStoredEnchant(b.ench().enchantment(), b.level(), true);
        book.setItemMeta(m);
        return book;
    }

    private void enchant(Player p, Holder h, Ench e) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (hand.getType().isAir() || !e.enchantment().canEnchantItem(hand)) {
            send(p, "item-changed");
            render(p, h);
            return;
        }
        int cur = hand.getEnchantmentLevel(e.enchantment());
        if (cur >= e.max()) {
            render(p, h);
            return;
        }
        for (Enchantment other : hand.getEnchantments().keySet()) {
            if (!other.equals(e.enchantment()) && other.conflictsWith(e.enchantment())) {
                render(p, h);
                return;
            }
        }
        int price = e.prices().get(cur);
        if (!pay(p, price, currency())) {
            return;
        }
        ItemStack now = p.getInventory().getItemInMainHand();
        now.addUnsafeEnchantment(e.enchantment(), cur + 1);
        p.getInventory().setItemInMainHand(now);
        send(p, "enchanted", "enchant", e.display(), "level", roman(cur + 1), "price", String.valueOf(price), "currency", money(currency()));
        Fx.sound(p, file.yaml().getString("sounds.enchant"));
        render(p, h);
    }

    private void buyDrill(Player p, Holder h) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!drill.isTool(hand) || drill.has(hand)) {
            send(p, "item-changed");
            render(p, h);
            return;
        }
        int price = file.yaml().getInt("drill.price", 5);
        String cur = file.yaml().getString("drill.currency", SAPPHIRE);
        if (!pay(p, price, cur)) {
            return;
        }
        ItemStack now = p.getInventory().getItemInMainHand();
        drill.apply(now);
        p.getInventory().setItemInMainHand(now);
        send(p, "enchanted", "enchant", file.yaml().getString("drill.display", "Бур"), "level", "", "price", String.valueOf(price),
                "currency", money(cur));
        Fx.sound(p, file.yaml().getString("sounds.enchant"));
        render(p, h);
    }

    private void buyRepair(Player p, Holder h) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!repair.fits(hand) || repair.charges(hand) >= repair.maxCharges()) {
            send(p, "item-changed");
            render(p, h);
            return;
        }
        int price = file.yaml().getInt("autorepair.price", 3);
        String cur = file.yaml().getString("autorepair.currency", SAPPHIRE);
        if (!pay(p, price, cur)) {
            return;
        }
        ItemStack now = p.getInventory().getItemInMainHand();
        repair.setCharges(now, repair.maxCharges());
        p.getInventory().setItemInMainHand(now);
        send(p, "enchanted", "enchant", file.yaml().getString("autorepair.display", "Авто-починка"), "level", "",
                "price", String.valueOf(price), "currency", money(cur));
        Fx.sound(p, file.yaml().getString("sounds.enchant"));
        render(p, h);
    }

    private void upgrade(Player p, Holder h) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        Material up = netheriteOf(hand.getType());
        if (up == null) {
            send(p, "item-changed");
            render(p, h);
            return;
        }
        int price = file.yaml().getInt("netherite.price", 64);
        if (!pay(p, price, netheriteCurrency())) {
            return;
        }
        ItemStack result = hand.withType(up);
        p.getInventory().setItemInMainHand(result);
        send(p, "upgraded", "price", String.valueOf(price), "currency", money(netheriteCurrency()));
        Fx.sound(p, file.yaml().getString("sounds.upgrade"));
        render(p, h);
    }

    private void buyBook(Player p, Holder h, Book b) {
        if (!pay(p, b.price(), currency())) {
            return;
        }
        for (ItemStack rest : p.getInventory().addItem(book(b)).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), rest);
        }
        send(p, "bought", "enchant", b.ench().display(), "level", roman(b.level()), "price", String.valueOf(b.price()), "currency", money(currency()));
        Fx.sound(p, file.yaml().getString("sounds.buy"));
        render(p, h);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getInventory()) {
            return;
        }
        Runnable r = h.actions.get(e.getSlot());
        if (r != null) {
            r.run();
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) {
            e.setCancelled(true);
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!(sender instanceof Player p)) {
            plugin.texts().send(sender, "only-players");
            return true;
        }
        if (!p.hasPermission("prisonyfy.charka")) {
            plugin.texts().send(p, "no-permission");
            return true;
        }
        open(p, args.length > 0 && args[0].equalsIgnoreCase("books") ? Page.BOOKS : Page.ENCHANT);
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        return args.length == 1 ? Fx.filter(List.of("books"), args[0]) : List.of();
    }
}
