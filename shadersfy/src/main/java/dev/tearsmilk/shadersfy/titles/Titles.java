package dev.tearsmilk.shadersfy.titles;

import dev.tearsmilk.shadersfy.text.FxSpec;
import dev.tearsmilk.shadersfy.text.FxText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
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
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class Titles implements Listener, TabExecutor {

    public record Title(String id, String text, FxSpec fx, String tier, Material icon, int slot, List<String> lore) {
    }

    private static final class Holder implements InventoryHolder {
        Inventory inv;

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private final JavaPlugin plugin;
    private final File file;
    private final NamespacedKey key;
    private final Map<String, Title> titles = new LinkedHashMap<>();
    private FileConfiguration config;

    public Titles(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "titles.yml");
        this.key = new NamespacedKey(plugin, "title");
    }

    public void enable() {
        load();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        var cmd = plugin.getCommand("tituls");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        plugin.getLogger().info("Титулов: " + titles.size());
    }

    public void load() {
        if (!file.isFile()) {
            plugin.saveResource("titles.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(file);
        var in = plugin.getResource("titles.yml");
        if (in != null) {
            config.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
        }
        titles.clear();
        ConfigurationSection root = config.getConfigurationSection("titles");
        if (root == null) {
            return;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection t = root.getConfigurationSection(id);
            if (t == null) {
                continue;
            }
            FxSpec fx = FxSpec.parse(t.getString("fx", ""));
            if (fx == null) {
                plugin.getLogger().warning("Титул " + id + ": неизвестный эффект " + t.getString("fx"));
                continue;
            }
            Material icon = Material.matchMaterial(t.getString("icon", "NAME_TAG"));
            titles.put(id.toLowerCase(Locale.ROOT), new Title(id.toLowerCase(Locale.ROOT), t.getString("text", id), fx,
                    t.getString("tier", "block").toLowerCase(Locale.ROOT), icon == null || !icon.isItem() ? Material.NAME_TAG : icon,
                    t.getInt("slot", -1), t.getStringList("lore")));
        }
    }

    public Map<String, Title> titles() {
        return titles;
    }

    private String raw(String path) {
        return config.getString(path, "");
    }

    private Component mm(String text, String... vars) {
        List<TagResolver> r = new ArrayList<>();
        for (int i = 0; i + 1 < vars.length; i += 2) {
            r.add(Placeholder.parsed(vars[i], vars[i + 1]));
        }
        return MiniMessage.miniMessage().deserialize(text, TagResolver.resolver(r)).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    private void send(CommandSender to, String key, String... vars) {
        String s = raw("messages." + key);
        if (!s.isEmpty()) {
            to.sendMessage(mm(s, vars));
        }
    }

    private void sound(Player p, String key) {
        String s = raw("sounds." + key);
        if (!s.isEmpty()) {
            p.playSound(p.getLocation(), s, 0.8f, 1.2f);
        }
    }

    public boolean allowed(Player p, Title t) {
        return p.hasPermission("shadersfy.title." + t.tier());
    }

    public String render(Title t) {
        return FxText.miniMessage(t.text(), t.fx());
    }

    public String prefixOf(Title t) {
        return raw("format").replace("<title>", render(t));
    }

    public Title current(Player p) {
        String id = p.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        Title t = id == null ? null : titles.get(id);
        return t != null && allowed(p, t) ? t : null;
    }

    public String prefix(Player p) {
        Title t = current(p);
        return t == null ? null : prefixOf(t);
    }

    private String tierName(String tier) {
        String s = raw("tiers." + tier);
        return s.isEmpty() ? tier : s;
    }

    private ItemStack pane() {
        Material m = Material.matchMaterial(raw("menu.fill"));
        ItemStack it = new ItemStack(m == null ? Material.GRAY_STAINED_GLASS_PANE : m);
        ItemMeta meta = it.getItemMeta();
        meta.setHideTooltip(true);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack button(Material m, String name, List<String> lore, boolean glow) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(mm(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) {
            l.add(mm(s));
        }
        meta.lore(l);
        if (glow) {
            meta.setEnchantmentGlintOverride(true);
        }
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    public void open(Player p) {
        Holder h = new Holder();
        int size = Math.max(3, Math.min(6, config.getInt("menu.rows", 5))) * 9;
        h.inv = Bukkit.createInventory(h, size, mm(raw("menu.title")));
        ItemStack fill = pane();
        for (int i = 0; i < size; i++) {
            h.inv.setItem(i, fill);
        }
        Title cur = current(p);
        h.inv.setItem(config.getInt("menu.info-slot", 4), button(Material.matchMaterial(raw("menu.info.material")) == null ? Material.BOOK
                : Material.matchMaterial(raw("menu.info.material")), raw("menu.info.name"), lines("menu.info.lore",
                "current", cur == null ? raw("messages.none") : render(cur)), false));
        for (Title t : titles.values()) {
            if (t.slot() < 0 || t.slot() >= size) {
                continue;
            }
            boolean ok = allowed(p, t);
            boolean on = cur != null && cur.id().equals(t.id());
            List<String> lore = new ArrayList<>();
            for (String s : t.lore()) {
                lore.add(s);
            }
            lore.add("");
            lore.add(raw("menu.lore-tier").replace("<tier>", tierName(t.tier())));
            lore.add(raw(on ? "menu.lore-on" : ok ? "menu.lore-click" : "menu.lore-locked").replace("<tier>", tierName(t.tier())));
            ItemStack it = button(ok ? t.icon() : Material.matchMaterial(raw("menu.locked-material")) == null ? Material.GRAY_DYE
                    : Material.matchMaterial(raw("menu.locked-material")), render(t), lore, on);
            h.inv.setItem(t.slot(), it);
        }
        int reset = config.getInt("menu.reset-slot", -1);
        if (reset >= 0 && reset < size) {
            h.inv.setItem(reset, button(Material.BARRIER, raw("menu.reset.name"), config.getStringList("menu.reset.lore"), false));
        }
        int close = config.getInt("menu.close-slot", -1);
        if (close >= 0 && close < size) {
            h.inv.setItem(close, button(Material.OAK_DOOR, raw("menu.close"), List.of(), false));
        }
        p.openInventory(h.inv);
        sound(p, "open");
    }

    private List<String> lines(String path, String... vars) {
        List<String> out = new ArrayList<>();
        for (String s : config.getStringList(path)) {
            for (int i = 0; i + 1 < vars.length; i += 2) {
                s = s.replace("<" + vars[i] + ">", vars[i + 1]);
            }
            out.add(s);
        }
        return out;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder) || !(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        e.setCancelled(true);
        if (e.getClickedInventory() != e.getView().getTopInventory()) {
            return;
        }
        int slot = e.getSlot();
        if (slot == config.getInt("menu.close-slot", -1)) {
            p.closeInventory();
            return;
        }
        if (slot == config.getInt("menu.reset-slot", -1)) {
            p.getPersistentDataContainer().remove(key);
            send(p, "removed");
            sound(p, "off");
            Bukkit.getScheduler().runTask(plugin, () -> open(p));
            return;
        }
        for (Title t : titles.values()) {
            if (t.slot() != slot) {
                continue;
            }
            if (!allowed(p, t)) {
                send(p, "locked", "tier", tierName(t.tier()));
                sound(p, "fail");
                return;
            }
            p.getPersistentDataContainer().set(key, PersistentDataType.STRING, t.id());
            send(p, "set", "title", render(t));
            sound(p, "set");
            Bukkit.getScheduler().runTask(plugin, () -> open(p));
            return;
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Holder) {
            e.setCancelled(true);
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload") && sender.hasPermission("shadersfy.admin")) {
            load();
            send(sender, "reloaded");
            return true;
        }
        if (!(sender instanceof Player p)) {
            send(sender, "players-only");
            return true;
        }
        open(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (args.length == 1 && sender.hasPermission("shadersfy.admin") && "reload".startsWith(args[0].toLowerCase(Locale.ROOT))) {
            return List.of("reload");
        }
        return List.of();
    }
}
