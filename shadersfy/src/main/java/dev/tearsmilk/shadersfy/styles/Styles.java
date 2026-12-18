package dev.tearsmilk.shadersfy.styles;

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
import org.bukkit.OfflinePlayer;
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
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class Styles implements Listener, TabExecutor {

    public record Style(String id, String name, String template, FxSpec fx, String tier, Material icon, int slot, List<String> lore) {
    }

    private final class Holder implements InventoryHolder {
        Inventory inv;

        Styles owner() {
            return Styles.this;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private final JavaPlugin plugin;
    private final String kind;
    private final String command;
    private final File file;
    private final NamespacedKey key;
    private final NamespacedKey ownedKey;
    private final Map<String, Style> styles = new LinkedHashMap<>();
    private final Map<UUID, PermissionAttachment> attachments = new HashMap<>();
    private FileConfiguration config;

    public Styles(JavaPlugin plugin, String kind, String command) {
        this.plugin = plugin;
        this.kind = kind;
        this.command = command;
        this.file = new File(plugin.getDataFolder(), fileName());
        this.key = new NamespacedKey(plugin, kind + "_style");
        this.ownedKey = new NamespacedKey(plugin, kind + "_owned");
    }

    private String fileName() {
        return kind + "-styles.yml";
    }

    public void enable() {
        load();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        var cmd = plugin.getCommand(command);
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            attach(p);
        }
        plugin.getLogger().info("Стилей " + kind + ": " + styles.size());
    }

    public void disable() {
        for (PermissionAttachment a : attachments.values()) {
            try {
                a.remove();
            } catch (IllegalArgumentException ignored) {
            }
        }
        attachments.clear();
    }

    public void load() {
        if (!file.isFile()) {
            plugin.saveResource(fileName(), false);
        }
        config = YamlConfiguration.loadConfiguration(file);
        var in = plugin.getResource(fileName());
        if (in != null) {
            config.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
        }
        styles.clear();
        ConfigurationSection root = config.getConfigurationSection("styles");
        if (root == null) {
            return;
        }
        for (String raw : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(raw);
            if (s == null) {
                continue;
            }
            String id = raw.toLowerCase(Locale.ROOT);
            FxSpec fx = null;
            String template = s.getString("style", "");
            if (s.isString("fx")) {
                fx = FxSpec.parse(s.getString("fx"));
                if (fx == null) {
                    plugin.getLogger().warning("Стиль " + kind + " " + id + ": неизвестный эффект " + s.getString("fx"));
                    continue;
                }
            } else if (!template.contains("<text>")) {
                plugin.getLogger().warning("Стиль " + kind + " " + id + ": нет <text> в style");
                continue;
            }
            Material icon = Material.matchMaterial(s.getString("icon", "NAME_TAG"));
            styles.put(id, new Style(id, s.getString("name", id), template, fx, s.getString("tier", "block").toLowerCase(Locale.ROOT),
                    icon == null || !icon.isItem() ? Material.NAME_TAG : icon, s.getInt("slot", -1), s.getStringList("lore")));
        }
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

    private String permission(Style s) {
        return "shadersfy." + kind + "." + s.id();
    }

    public boolean allowed(Player p, Style s) {
        return p.hasPermission(permission(s)) || (!s.tier().equals("case") && !s.tier().equals("gift") && p.hasPermission("shadersfy." + kind + ".tier." + s.tier()));
    }

    public String render(Style s, String text) {
        if (s.fx() != null) {
            return FxText.miniMessage(text, s.fx());
        }
        return s.template().replace("<text>", MiniMessage.miniMessage().escapeTags(text));
    }

    public String opening(Style s) {
        if (s.fx() != null) {
            return "";
        }
        return s.template().substring(0, s.template().indexOf("<text>"));
    }

    public Style current(Player p) {
        String id = p.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        Style s = id == null ? null : styles.get(id);
        return s != null && allowed(p, s) ? s : null;
    }

    private Set<String> owned(Player p) {
        String s = p.getPersistentDataContainer().get(ownedKey, PersistentDataType.STRING);
        Set<String> out = new LinkedHashSet<>();
        if (s != null && !s.isBlank()) {
            out.addAll(Arrays.asList(s.split(",")));
        }
        return out;
    }

    private void saveOwned(Player p, Set<String> set) {
        if (set.isEmpty()) {
            p.getPersistentDataContainer().remove(ownedKey);
        } else {
            p.getPersistentDataContainer().set(ownedKey, PersistentDataType.STRING, String.join(",", set));
        }
        attach(p);
    }

    private void attach(Player p) {
        PermissionAttachment old = attachments.remove(p.getUniqueId());
        if (old != null) {
            try {
                p.removeAttachment(old);
            } catch (IllegalArgumentException ignored) {
            }
        }
        Set<String> set = owned(p);
        if (set.isEmpty()) {
            return;
        }
        PermissionAttachment a = p.addAttachment(plugin);
        for (String id : set) {
            a.setPermission("shadersfy." + kind + "." + id, true);
        }
        attachments.put(p.getUniqueId(), a);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        attach(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        attachments.remove(e.getPlayer().getUniqueId());
    }

    private String tierName(String tier) {
        String s = raw("tiers." + tier);
        return s.isEmpty() ? tier : s;
    }

    private Material material(String path, Material def) {
        Material m = Material.matchMaterial(raw(path));
        return m == null || !m.isItem() ? def : m;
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

    private String sample(Player p) {
        String s = raw("sample");
        return s.isEmpty() ? p.getName() : s.replace("<player>", p.getName());
    }

    public void open(Player p) {
        Holder h = new Holder();
        int size = Math.max(3, Math.min(6, config.getInt("menu.rows", 6))) * 9;
        h.inv = Bukkit.createInventory(h, size, mm(raw("menu.title")));
        ItemStack fill = new ItemStack(material("menu.fill", Material.GRAY_STAINED_GLASS_PANE));
        ItemMeta fm = fill.getItemMeta();
        fm.setHideTooltip(true);
        fill.setItemMeta(fm);
        for (int i = 0; i < size; i++) {
            h.inv.setItem(i, fill);
        }
        Style cur = current(p);
        String sample = sample(p);
        List<String> info = new ArrayList<>();
        for (String s : config.getStringList("menu.info.lore")) {
            info.add(s.replace("<current>", cur == null ? raw("messages.none") : render(cur, sample)));
        }
        h.inv.setItem(config.getInt("menu.info-slot", 4), button(material("menu.info.material", Material.BOOK), raw("menu.info.name"), info, false));
        for (Style s : styles.values()) {
            if (s.slot() < 0 || s.slot() >= size) {
                continue;
            }
            boolean ok = allowed(p, s);
            boolean on = cur != null && cur.id().equals(s.id());
            List<String> lore = new ArrayList<>();
            lore.add(raw("menu.lore-name").replace("<name>", s.name()));
            lore.addAll(s.lore());
            lore.add("");
            lore.add(raw("menu.lore-tier").replace("<tier>", tierName(s.tier())));
            lore.add(raw(on ? "menu.lore-on" : ok ? "menu.lore-click" : s.tier().equals("gift") ? "menu.lore-gift" : s.tier().equals("case") ? "menu.lore-case" : "menu.lore-locked")
                    .replace("<tier>", tierName(s.tier())));
            h.inv.setItem(s.slot(), button(ok ? s.icon() : material("menu.locked-material", Material.GRAY_DYE), render(s, sample), lore, on));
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

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder h) || h.owner() != this || !(e.getWhoClicked() instanceof Player p)) {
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
        for (Style s : styles.values()) {
            if (s.slot() != slot) {
                continue;
            }
            if (!allowed(p, s)) {
                send(p, s.tier().equals("gift") ? "locked-gift" : s.tier().equals("case") ? "locked-case" : "locked", "tier", tierName(s.tier()));
                sound(p, "fail");
                return;
            }
            p.getPersistentDataContainer().set(key, PersistentDataType.STRING, s.id());
            send(p, "set", "style", render(s, sample(p)), "name", s.name());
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
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command cmd, @NotNull String label, String @NotNull [] args) {
        if (args.length > 0 && sender.hasPermission("shadersfy.admin")) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("reload")) {
                load();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    attach(p);
                }
                send(sender, "reloaded");
                return true;
            }
            if ((sub.equals("give") || sub.equals("take")) && args.length >= 3) {
                Player t = Bukkit.getPlayerExact(args[1]);
                Style s = styles.get(args[2].toLowerCase(Locale.ROOT));
                if (t == null) {
                    send(sender, "no-player", "player", args[1]);
                    return true;
                }
                if (s == null) {
                    send(sender, "unknown", "style", args[2]);
                    return true;
                }
                Set<String> set = owned(t);
                if (sub.equals("give")) {
                    set.add(s.id());
                    saveOwned(t, set);
                    if (args.length < 4 || !args[3].equalsIgnoreCase("-noset")) {
                        t.getPersistentDataContainer().set(key, PersistentDataType.STRING, s.id());
                    }
                    send(sender, "given", "player", t.getName(), "name", s.name());
                    send(t, "received", "style", render(s, sample(t)), "name", s.name(), "command", "/" + command);
                } else {
                    set.remove(s.id());
                    saveOwned(t, set);
                    send(sender, "taken", "player", t.getName(), "name", s.name());
                }
                return true;
            }
        }
        if (!(sender instanceof Player p)) {
            send(sender, "players-only");
            return true;
        }
        open(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command cmd, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("shadersfy.admin")) {
            return List.of();
        }
        List<String> opts = new ArrayList<>();
        if (args.length == 1) {
            opts.addAll(List.of("give", "take", "reload"));
        } else if (args.length == 2 && !args[0].equalsIgnoreCase("reload")) {
            for (OfflinePlayer p : Bukkit.getOnlinePlayers()) {
                opts.add(p.getName());
            }
        } else if (args.length == 3) {
            opts.addAll(styles.keySet());
        }
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        opts.removeIf(o -> o == null || !o.toLowerCase(Locale.ROOT).startsWith(last));
        return opts;
    }
}
