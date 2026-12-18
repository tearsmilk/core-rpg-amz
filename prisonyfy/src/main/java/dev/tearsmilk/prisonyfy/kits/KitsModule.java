package dev.tearsmilk.prisonyfy.kits;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Durations;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.hud.Fx;
import dev.tearsmilk.prisonyfy.traders.ItemSpec;
import dev.tearsmilk.prisonyfy.traders.TradersModule;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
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
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

public final class KitsModule implements Module, TabExecutor, Listener {

    public record Kit(String id, String display, Material icon, int slot, String permission, long cooldownSec,
                      List<String> description, List<ItemSpec> items) {
    }

    private static final class Holder implements InventoryHolder {
        final Map<Integer, String> slots = new HashMap<>();
        Inventory inv;

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private static final class Preview implements InventoryHolder {
        final String kit;
        int back = -1;
        int claim = -1;
        Inventory inv;

        Preview(String kit) {
            this.kit = kit;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private final PrisonyfyPlugin plugin;
    private final Map<String, Kit> kits = new LinkedHashMap<>();
    private final Map<UUID, Map<String, Long>> claims = new ConcurrentHashMap<>();
    private ConfigFile file;
    private Texts texts;

    public KitsModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "kits";
    }

    @Override
    public void enable() throws SQLException {
        file = new ConfigFile(plugin, "kits.yml");
        texts = new Texts(file);
        plugin.db().schema("CREATE TABLE IF NOT EXISTS kit_claims (uuid TEXT NOT NULL, kit TEXT NOT NULL, claimed_at INTEGER NOT NULL, PRIMARY KEY (uuid, kit))");
        plugin.db().query("SELECT uuid, kit, claimed_at FROM kit_claims", rs -> {
            claims.computeIfAbsent(UUID.fromString(rs.getString(1)), k -> new ConcurrentHashMap<>()).put(rs.getString(2), rs.getLong(3));
            return null;
        });
        load();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.bind("kit", this);
    }

    @Override
    public void reload() {
        file.load();
        load();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
    }

    private void load() {
        kits.clear();
        ConfigurationSection sec = file.yaml().getConfigurationSection("kits");
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection k = sec.getConfigurationSection(id);
            if (k == null) {
                continue;
            }
            try {
                List<ItemSpec> items = new ArrayList<>();
                for (Object o : k.getList("items", List.of())) {
                    items.add(ItemSpec.parse(o));
                }
                Material icon = Material.matchMaterial(k.getString("icon", "CHEST"));
                long cd = Durations.parseSeconds(k.getString("cooldown", "1d"));
                kits.put(id.toLowerCase(Locale.ROOT), new Kit(id.toLowerCase(Locale.ROOT), k.getString("display", id),
                        icon == null ? Material.CHEST : icon, k.getInt("slot", -1),
                        k.getString("permission", "prisonyfy.kit." + id.toLowerCase(Locale.ROOT)),
                        Math.max(0, cd), k.getStringList("description"), items));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("kits.yml: кит " + id + ": " + e.getMessage());
            }
        }
        plugin.getLogger().info("Китов загружено: " + kits.size());
    }

    private void send(CommandSender to, String key, String... vars) {
        Fx.send(plugin, texts, to, "messages." + key, vars);
    }

    private String raw(String key, String... vars) {
        return Fx.raw(plugin, texts, "messages." + key, vars);
    }

    private long left(UUID id, Kit kit) {
        Long last = claims.getOrDefault(id, Map.of()).get(kit.id());
        if (last == null || kit.cooldownSec() <= 0) {
            return 0;
        }
        return Math.max(0, last + kit.cooldownSec() * 1000L - System.currentTimeMillis()) / 1000L;
    }

    private List<ItemStack> build(Kit kit) {
        TradersModule t = plugin.module(TradersModule.class);
        List<ItemStack> out = new ArrayList<>();
        for (ItemSpec s : kit.items()) {
            out.add(t.item(s));
        }
        return out;
    }

    public boolean giveFree(Player p, String id) {
        Kit kit = kits().get(id == null ? "" : id.toLowerCase(java.util.Locale.ROOT));
        return kit != null && give(p, kit);
    }

    private boolean give(Player p, Kit kit) {
        List<ItemStack> items;
        try {
            items = build(kit);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Кит " + kit.id() + " не выдан: " + e.getMessage());
            send(p, "error");
            return false;
        }
        boolean dropped = false;
        TradersModule tm = plugin.module(TradersModule.class);
        dev.tearsmilk.prisonyfy.economy.EconomyModule eco = plugin.module(dev.tearsmilk.prisonyfy.economy.EconomyModule.class);
        List<ItemStack> real = new ArrayList<>();
        for (int k = 0; k < kit.items().size() && k < items.size(); k++) {
            ItemSpec spec = kit.items().get(k);
            if (spec.coin() && eco != null && tm != null) {
                eco.addMoney(p.getUniqueId(), tm.dollars(spec));
            } else {
                real.add(items.get(k));
            }
        }
        items = real;
        for (ItemStack i : items) {
            for (ItemStack rest : p.getInventory().addItem(i).values()) {
                p.getWorld().dropItemNaturally(p.getLocation(), rest);
                dropped = true;
            }
        }
        if (dropped) {
            send(p, "dropped");
        }
        return true;
    }

    private void claim(Player p, Kit kit) {
        if (!p.hasPermission(kit.permission())) {
            send(p, "no-access", "kit", kit.display());
            Fx.sound(p, file.yaml().getString("sounds.fail"));
            return;
        }
        long left = left(p.getUniqueId(), kit);
        if (left > 0) {
            send(p, "cooldown", "kit", kit.display(), "time", Durations.format(left));
            Fx.sound(p, file.yaml().getString("sounds.fail"));
            return;
        }
        if (!give(p, kit)) {
            return;
        }
        long now = System.currentTimeMillis();
        claims.computeIfAbsent(p.getUniqueId(), k -> new ConcurrentHashMap<>()).put(kit.id(), now);
        plugin.db().updateAsync("INSERT OR REPLACE INTO kit_claims (uuid, kit, claimed_at) VALUES (?, ?, ?)", p.getUniqueId().toString(), kit.id(), now);
        send(p, "claimed", "kit", kit.display(), "time", Durations.format(kit.cooldownSec()));
        Fx.sound(p, file.yaml().getString("sounds.claim"));
    }

    private void open(Player p) {
        Holder h = new Holder();
        int rows = Math.max(1, Math.min(6, file.yaml().getInt("menu.rows", 3)));
        Inventory inv = Bukkit.createInventory(h, rows * 9, Fx.parse(file.yaml().getString("menu.title", "Киты")));
        h.inv = inv;
        Material fill = Material.matchMaterial(file.yaml().getString("menu.fill", "BLACK_STAINED_GLASS_PANE"));
        if (fill != null && fill.isItem() && !fill.isAir()) {
            ItemStack f = new ItemStack(fill);
            ItemMeta m = f.getItemMeta();
            m.displayName(Component.text(" "));
            f.setItemMeta(m);
            for (int i = 0; i < inv.getSize(); i++) {
                inv.setItem(i, f);
            }
        }
        int auto = 10;
        for (Kit k : kits.values()) {
            int slot = k.slot() >= 0 && k.slot() < inv.getSize() ? k.slot() : auto++;
            if (slot >= inv.getSize()) {
                continue;
            }
            inv.setItem(slot, icon(p, k));
            h.slots.put(slot, k.id());
        }
        p.openInventory(inv);
        Fx.sound(p, file.yaml().getString("sounds.open"));
    }

    private ItemStack button(String path, String def) {
        Material mat = Material.matchMaterial(file.yaml().getString(path + ".material", def));
        ItemStack i = new ItemStack(mat == null || !mat.isItem() ? Material.ARROW : mat);
        ItemMeta m = i.getItemMeta();
        m.displayName(Fx.item(file.yaml().getString(path + ".name", " ")));
        List<Component> lore = new ArrayList<>();
        for (String l : file.yaml().getStringList(path + ".lore")) {
            lore.add(Fx.item(l));
        }
        m.lore(lore);
        m.addItemFlags(ItemFlag.values());
        i.setItemMeta(m);
        return i;
    }

    private void preview(Player p, Kit k) {
        List<ItemStack> items;
        try {
            items = build(k);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Кит " + k.id() + ": " + e.getMessage());
            send(p, "error");
            return;
        }
        Preview h = new Preview(k.id());
        int rows = Math.min(6, (items.size() + 8) / 9 + 1);
        Inventory inv = Bukkit.createInventory(h, rows * 9,
                Fx.parse(file.yaml().getString("preview.title", "<kit>").replace("<kit>", k.display())));
        h.inv = inv;
        int max = (rows - 1) * 9;
        for (int i = 0; i < items.size() && i < max; i++) {
            inv.setItem(i, items.get(i));
        }
        Material fill = Material.matchMaterial(file.yaml().getString("menu.fill", "BLACK_STAINED_GLASS_PANE"));
        if (fill != null && fill.isItem() && !fill.isAir()) {
            ItemStack f = new ItemStack(fill);
            ItemMeta m = f.getItemMeta();
            m.displayName(Component.text(" "));
            f.setItemMeta(m);
            for (int i = max; i < inv.getSize(); i++) {
                inv.setItem(i, f);
            }
        }
        h.back = max + 3;
        h.claim = max + 5;
        inv.setItem(h.back, button("preview.back", "ARROW"));
        ItemStack c = icon(p, k);
        ItemMeta cm = c.getItemMeta();
        cm.displayName(Fx.item(file.yaml().getString("preview.claim", "<kit>").replace("<kit>", k.display())));
        List<Component> lore = cm.lore();
        if (lore != null && !lore.isEmpty()) {
            cm.lore(List.of(lore.get(lore.size() - 1)));
        }
        c.setItemMeta(cm);
        inv.setItem(h.claim, c);
        p.openInventory(inv);
        Fx.sound(p, file.yaml().getString("sounds.open"));
    }

    private ItemStack icon(Player p, Kit k) {
        ItemStack i = new ItemStack(k.icon());
        ItemMeta m = i.getItemMeta();
        m.displayName(Fx.item(k.display()));
        List<Component> lore = new ArrayList<>();
        for (String d : k.description()) {
            lore.add(Fx.item(d));
        }
        lore.add(Component.empty());
        lore.add(Fx.item(raw("lore-cooldown", "time", Durations.format(k.cooldownSec()))));
        String state;
        boolean ready = false;
        if (!p.hasPermission(k.permission())) {
            state = raw("lore-locked");
        } else {
            long left = left(p.getUniqueId(), k);
            ready = left <= 0;
            state = ready ? raw("lore-ready") : raw("lore-wait", "time", Durations.format(left));
        }
        lore.add(Fx.item(raw("lore-preview")));
        lore.add(Fx.item(state));
        m.lore(lore);
        if (ready) {
            m.setEnchantmentGlintOverride(true);
        }
        m.addItemFlags(ItemFlag.values());
        i.setItemMeta(m);
        return i;
    }

    @EventHandler
    public void onPreviewClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Preview h)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getInventory()) {
            return;
        }
        Kit k = kits.get(h.kit);
        if (e.getSlot() == h.back) {
            open(p);
        } else if (e.getSlot() == h.claim && k != null) {
            claim(p, k);
            open(p);
        }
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
        String id = h.slots.get(e.getSlot());
        Kit k = id == null ? null : kits.get(id);
        if (k == null) {
            return;
        }
        if (e.isRightClick()) {
            preview(p, k);
            return;
        }
        claim(p, k);
        e.getInventory().setItem(e.getSlot(), icon(p, k));
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder || e.getInventory().getHolder() instanceof Preview) {
            e.setCancelled(true);
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (args.length >= 1 && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("reset"))) {
            return admin(sender, args);
        }
        if (!(sender instanceof Player p)) {
            plugin.texts().send(sender, "only-players");
            return true;
        }
        if (args.length == 0) {
            open(p);
            return true;
        }
        Kit k = kits.get(args[0].toLowerCase(Locale.ROOT));
        if (k == null) {
            send(p, "unknown", "kit", args[0]);
            return true;
        }
        claim(p, k);
        return true;
    }

    private boolean admin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.kit.admin")) {
            plugin.texts().send(sender, "no-permission");
            return true;
        }
        if (args.length < 2) {
            send(sender, "admin-help");
            return true;
        }
        if (args[0].equalsIgnoreCase("give")) {
            if (args.length < 3) {
                send(sender, "admin-help");
                return true;
            }
            Player t = Bukkit.getPlayerExact(args[1]);
            if (t == null) {
                plugin.texts().send(sender, "player-not-found", "player", args[1]);
                return true;
            }
            Kit k = kits.get(args[2].toLowerCase(Locale.ROOT));
            if (k == null) {
                send(sender, "unknown", "kit", args[2]);
                return true;
            }
            if (give(t, k)) {
                send(sender, "given", "kit", k.display(), "player", t.getName());
                send(t, "received", "kit", k.display());
            }
            return true;
        }
        OfflinePlayer t = Bukkit.getPlayerExact(args[1]);
        if (t == null) {
            t = Bukkit.getOfflinePlayerIfCached(args[1]);
        }
        if (t == null) {
            plugin.texts().send(sender, "player-not-found", "player", args[1]);
            return true;
        }
        Map<String, Long> map = claims.get(t.getUniqueId());
        if (args.length >= 3) {
            String id = args[2].toLowerCase(Locale.ROOT);
            if (map != null) {
                map.remove(id);
            }
            plugin.db().updateAsync("DELETE FROM kit_claims WHERE uuid = ? AND kit = ?", t.getUniqueId().toString(), id);
        } else {
            claims.remove(t.getUniqueId());
            plugin.db().updateAsync("DELETE FROM kit_claims WHERE uuid = ?", t.getUniqueId().toString());
        }
        send(sender, "reset", "player", args[1]);
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        boolean admin = sender.hasPermission("prisonyfy.kit.admin");
        if (args.length == 1) {
            List<String> opts = new ArrayList<>(kits.keySet());
            if (admin) {
                opts.add("give");
                opts.add("reset");
            }
            return Fx.filter(opts, args[0]);
        }
        if (!admin) {
            return List.of();
        }
        if (args.length == 2) {
            return Fx.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        }
        if (args.length == 3) {
            return Fx.filter(kits.keySet(), args[2]);
        }
        return List.of();
    }

    public Map<String, Kit> kits() {
        return kits;
    }
}
