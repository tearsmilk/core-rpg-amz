package dev.tearsmilk.prisonyfy.factions;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.hud.Fx;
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
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class FactionsModule implements Module, TabExecutor, Listener {

    public record Faction(String id, String display, String prefix, int order, Material icon, int slot, List<String> description) {
    }

    private static final class Holder implements InventoryHolder {
        final Map<Integer, String> slots = new HashMap<>();
        String confirm;
        int yes = -1;
        int no = -1;
        Inventory inv;

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private final PrisonyfyPlugin plugin;
    private final Map<String, Faction> factions = new LinkedHashMap<>();
    private final Map<UUID, String> members = new ConcurrentHashMap<>();
    private final Set<UUID> switching = ConcurrentHashMap.newKeySet();
    private ConfigFile file;
    private Texts texts;

    public FactionsModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "factions";
    }

    @Override
    public void enable() throws SQLException {
        file = new ConfigFile(plugin, "factions.yml");
        texts = new Texts(file);
        plugin.db().schema("CREATE TABLE IF NOT EXISTS factions (uuid TEXT PRIMARY KEY, faction TEXT NOT NULL, chosen_at INTEGER NOT NULL)");
        plugin.db().query("SELECT uuid, faction FROM factions", rs -> {
            members.put(UUID.fromString(rs.getString(1)), rs.getString(2));
            return null;
        });
        load();
        plugin.placeholders().register("faction", p -> {
            Faction f = of(p.getUniqueId());
            return f == null ? file.yaml().getString("no-faction.prefix", "") : f.prefix();
        });
        plugin.placeholders().register("faction_name", p -> {
            Faction f = of(p.getUniqueId());
            return f == null ? file.yaml().getString("no-faction.display", "") : f.display();
        });
        for (String id : factions.keySet()) {
            plugin.placeholders().register("faction_count_" + id, p -> String.valueOf(count(id)));
            plugin.placeholders().register("faction_online_" + id, p -> String.valueOf(online(id)));
        }
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.bind("faction", this);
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

    @Override
    public void moved(UUID from, UUID to) {
        String f = members.remove(from);
        if (f != null) {
            members.put(to, f);
        }
        plugin.db().updateAsync("UPDATE OR REPLACE factions SET uuid = ? WHERE uuid = ?", to.toString(), from.toString());
    }

    private void load() {
        factions.clear();
        ConfigurationSection sec = file.yaml().getConfigurationSection("factions");
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection f = sec.getConfigurationSection(id);
            if (f == null) {
                continue;
            }
            Material icon = Material.matchMaterial(f.getString("icon", "WHITE_BANNER"));
            factions.put(id.toLowerCase(Locale.ROOT), new Faction(id.toLowerCase(Locale.ROOT), f.getString("display", id), f.getString("prefix", ""),
                    f.getInt("order", 9), icon == null ? Material.WHITE_BANNER : icon, f.getInt("slot", -1), f.getStringList("description")));
        }
        plugin.getLogger().info("Фракций загружено: " + factions.size());
    }

    public Faction of(UUID id) {
        String f = members.get(id);
        return f == null ? null : factions.get(f);
    }

    public int rank(Player p) {
        Faction f = of(p.getUniqueId());
        return f == null ? 9 : Math.max(0, Math.min(9, f.order()));
    }

    public Map<String, Faction> factions() {
        return factions;
    }

    private long count(String id) {
        return members.values().stream().filter(id::equals).count();
    }

    private long online(String id) {
        return Bukkit.getOnlinePlayers().stream().filter(p -> id.equals(members.get(p.getUniqueId()))).count();
    }

    private void send(CommandSender to, String key, String... vars) {
        Fx.send(plugin, texts, to, "messages." + key, vars);
    }

    private String raw(String key, String... vars) {
        return Fx.raw(plugin, texts, "messages." + key, vars);
    }

    private ItemStack item(Material mat, String name, List<String> lore, boolean glint) {
        ItemStack i = new ItemStack(mat);
        ItemMeta m = i.getItemMeta();
        m.displayName(Fx.item(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) {
            for (String part : s.split("\n")) {
                l.add(Fx.item(part));
            }
        }
        m.lore(l);
        if (glint) {
            m.setEnchantmentGlintOverride(true);
        }
        m.addItemFlags(ItemFlag.values());
        i.setItemMeta(m);
        return i;
    }

    private Inventory base(Holder h, String title) {
        Inventory inv = Bukkit.createInventory(h, 27, Fx.parse(title));
        h.inv = inv;
        Material fill = Material.matchMaterial(file.yaml().getString("menu.fill", "BLACK_STAINED_GLASS_PANE"));
        if (fill != null && fill.isItem() && !fill.isAir()) {
            ItemStack f = new ItemStack(fill);
            ItemMeta m = f.getItemMeta();
            m.displayName(Component.text(" "));
            m.setHideTooltip(true);
            f.setItemMeta(m);
            for (int i = 0; i < 27; i++) {
                inv.setItem(i, f);
            }
        }
        return inv;
    }

    private void openChoose(Player p) {
        Holder h = new Holder();
        Inventory inv = base(h, file.yaml().getString("menu.title", "Выбор фракции"));
        int auto = 11;
        for (Faction f : factions.values()) {
            int slot = f.slot() >= 0 && f.slot() < 27 ? f.slot() : auto;
            auto += 2;
            List<String> lore = new ArrayList<>(f.description());
            lore.add("");
            lore.add(raw("lore-members", "count", String.valueOf(count(f.id())), "online", String.valueOf(online(f.id()))));
            lore.add("");
            lore.add(raw("lore-choose"));
            inv.setItem(slot, item(f.icon(), f.display(), lore, false));
            h.slots.put(slot, f.id());
        }
        inv.setItem(22, item(Material.PAPER, raw("info-name"), List.of(raw("info-lore")), false));
        show(p, inv);
    }

    private void openConfirm(Player p, Faction f) {
        Holder h = new Holder();
        h.confirm = f.id();
        Inventory inv = base(h, Fx.fill(file.yaml().getString("menu.confirm-title", "<faction>"), "faction", f.display()));
        h.yes = 11;
        h.no = 15;
        inv.setItem(13, item(f.icon(), f.display(), f.description(), true));
        inv.setItem(h.yes, item(Material.LIME_CONCRETE, raw("confirm-yes", "faction", f.display()), List.of(raw("confirm-yes-lore")), false));
        inv.setItem(h.no, item(Material.RED_CONCRETE, raw("confirm-no"), List.of(raw("confirm-no-lore")), false));
        show(p, inv);
    }

    private void show(Player p, Inventory inv) {
        switching.add(p.getUniqueId());
        p.openInventory(inv);
        switching.remove(p.getUniqueId());
        Fx.sound(p, file.yaml().getString("sounds.open"));
    }

    private void choose(Player p, Faction f) {
        if (members.containsKey(p.getUniqueId())) {
            send(p, "already", "faction", of(p.getUniqueId()) == null ? "" : of(p.getUniqueId()).display());
            p.closeInventory();
            return;
        }
        members.put(p.getUniqueId(), f.id());
        plugin.db().updateAsync("INSERT OR REPLACE INTO factions (uuid, faction, chosen_at) VALUES (?, ?, ?)",
                p.getUniqueId().toString(), f.id(), System.currentTimeMillis());
        p.closeInventory();
        send(p, "chosen", "faction", f.display());
        String b = raw("broadcast", "player", p.getName(), "faction", f.display());
        if (!b.isEmpty()) {
            Bukkit.broadcast(Fx.parse(b));
        }
        Fx.title(p, Fx.fill(raw("title"), "faction", f.display()), raw("subtitle"), 5, 60, 15);
        Fx.sound(p, file.yaml().getString("sounds.chosen"));
    }

    private boolean required(Player p) {
        return file.yaml().getBoolean("required", true) && !factions.isEmpty() && !members.containsKey(p.getUniqueId())
                && !p.hasPermission("prisonyfy.faction.bypass");
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (members.containsKey(p.getUniqueId()) || factions.isEmpty()) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && !members.containsKey(p.getUniqueId())) {
                send(p, "need");
                openChoose(p);
            }
        }, Math.max(1, file.yaml().getLong("open-delay-ticks", 40)));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        switching.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder) || !(e.getPlayer() instanceof Player p)) {
            return;
        }
        if (switching.contains(p.getUniqueId()) || !required(p)) {
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && required(p) && !(p.getOpenInventory().getTopInventory().getHolder() instanceof Holder)) {
                openChoose(p);
            }
        }, 10L);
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
        if (h.confirm != null) {
            Faction f = factions.get(h.confirm);
            if (e.getSlot() == h.yes && f != null) {
                choose(p, f);
            } else if (e.getSlot() == h.no) {
                openChoose(p);
            }
            return;
        }
        String id = h.slots.get(e.getSlot());
        Faction f = id == null ? null : factions.get(id);
        if (f != null) {
            if (members.containsKey(p.getUniqueId())) {
                send(p, "already", "faction", of(p.getUniqueId()).display());
                return;
            }
            openConfirm(p, f);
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
        if (args.length >= 1 && args[0].equalsIgnoreCase("set")) {
            return set(sender, args);
        }
        if (!(sender instanceof Player p)) {
            plugin.texts().send(sender, "only-players");
            return true;
        }
        Faction f = of(p.getUniqueId());
        if (f == null) {
            openChoose(p);
            return true;
        }
        List<String> parts = new ArrayList<>();
        for (Faction x : factions.values()) {
            parts.add(raw("info-line", "faction", x.display(), "count", String.valueOf(count(x.id())), "online", String.valueOf(online(x.id()))));
        }
        send(p, "info", "faction", f.display(), "list", String.join("\n", parts));
        return true;
    }

    private boolean set(CommandSender sender, String[] args) {
        if (!sender.hasPermission("prisonyfy.faction.admin")) {
            plugin.texts().send(sender, "no-permission");
            return true;
        }
        if (args.length < 3) {
            send(sender, "admin-help");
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
        String id = args[2].toLowerCase(Locale.ROOT);
        String name = t.getName() == null ? args[1] : t.getName();
        if (id.equals("none")) {
            members.remove(t.getUniqueId());
            plugin.db().updateAsync("DELETE FROM factions WHERE uuid = ?", t.getUniqueId().toString());
            send(sender, "admin-cleared", "player", name);
            if (t instanceof Player online) {
                openChoose(online);
            }
            return true;
        }
        Faction f = factions.get(id);
        if (f == null) {
            send(sender, "unknown", "faction", args[2]);
            return true;
        }
        members.put(t.getUniqueId(), f.id());
        plugin.db().updateAsync("INSERT OR REPLACE INTO factions (uuid, faction, chosen_at) VALUES (?, ?, ?)",
                t.getUniqueId().toString(), f.id(), System.currentTimeMillis());
        send(sender, "admin-set", "player", name, "faction", f.display());
        if (t instanceof Player online && online.getOpenInventory().getTopInventory().getHolder() instanceof Holder) {
            online.closeInventory();
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.faction.admin")) {
            return List.of();
        }
        if (args.length == 1) {
            return Fx.filter(List.of("set"), args[0]);
        }
        if (args.length == 2) {
            return Fx.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        }
        if (args.length == 3) {
            List<String> opts = new ArrayList<>(factions.keySet());
            opts.add("none");
            return Fx.filter(opts, args[2]);
        }
        return List.of();
    }
}
