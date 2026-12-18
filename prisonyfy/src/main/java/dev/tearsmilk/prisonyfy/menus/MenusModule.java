package dev.tearsmilk.prisonyfy.menus;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.hud.Fx;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class MenusModule implements Module, TabExecutor, Listener {

    private static final List<String> DEFAULTS = List.of("menu.yml", "donate.yml");

    private final PrisonyfyPlugin plugin;
    private final Map<String, MenuDef> menus = new LinkedHashMap<>();
    private final Map<UUID, Long> lastClick = new HashMap<>();
    private ConfigFile file;
    private Texts texts;
    private BukkitTask task;

    public MenusModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "menus";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "menus.yml");
        texts = new Texts(file);
        loadMenus();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.bind("menu", this);
        plugin.bind("donate", this);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::refreshTick, 20L, 20L);
    }

    @Override
    public void reload() {
        file.load();
        loadMenus();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof MenuHolder) {
                p.closeInventory();
            }
        }
    }

    @Override
    public void disable() {
        if (task != null) {
            task.cancel();
        }
        HandlerList.unregisterAll(this);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof MenuHolder) {
                p.closeInventory();
            }
        }
    }

    public Map<String, MenuDef> menus() {
        return menus;
    }

    private void loadMenus() {
        menus.clear();
        for (String d : DEFAULTS) {
            new ConfigFile(plugin, "menus/" + d);
        }
        File dir = new File(plugin.getDataFolder(), "menus");
        File[] files = dir.listFiles((f, n) -> n.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null) {
            return;
        }
        for (File f : files) {
            String id = f.getName().substring(0, f.getName().length() - 4).toLowerCase(Locale.ROOT);
            ConfigFile cf = new ConfigFile(plugin, "menus/" + f.getName());
            MenuDef def = MenuParser.parse(id, cf.yaml());
            for (String err : def.errors()) {
                plugin.getLogger().warning("menus/" + f.getName() + ": " + err);
            }
            menus.put(id, def);
        }
        plugin.getLogger().info("Меню загружено: " + menus.size());
    }

    private String ph(Player p, String s) {
        return s == null ? null : plugin.placeholders().apply(p, s);
    }

    public boolean open(Player p, String id) {
        MenuDef def = menus.get(id.toLowerCase(Locale.ROOT));
        if (def == null) {
            Fx.send(plugin, texts, p, "messages.unknown-menu", "menu", id);
            return false;
        }
        if (def.permission() != null && !def.permission().isEmpty() && !p.hasPermission(def.permission())) {
            plugin.texts().send(p, "no-permission");
            Fx.sound(p, file.yaml().getString("sounds.deny"));
            return false;
        }
        MenuHolder h = new MenuHolder(def, p);
        Inventory inv = Bukkit.createInventory(h, def.size(), Fx.parse(ph(p, def.title())));
        h.inventory(inv);
        render(h);
        p.openInventory(inv);
        Fx.sound(p, def.openSound() != null ? def.openSound() : file.yaml().getString("sounds.open"));
        return true;
    }

    private boolean visible(Player p, MenuDef.ItemDef d) {
        String perm = d.viewPermission();
        if (perm == null || perm.isBlank()) {
            return true;
        }
        if (perm.startsWith("!")) {
            return !p.hasPermission(perm.substring(1));
        }
        return p.hasPermission(perm);
    }

    private void render(MenuHolder h) {
        Player p = h.viewer();
        MenuDef def = h.def();
        Inventory inv = h.getInventory();
        Map<Integer, MenuDef.ItemDef> placed = new HashMap<>();
        ItemStack[] contents = new ItemStack[def.size()];
        for (MenuDef.ItemDef d : def.items()) {
            if (!visible(p, d)) {
                continue;
            }
            ItemStack item = null;
            for (int slot : d.slots()) {
                if (slot < 0 || slot >= contents.length || placed.containsKey(slot)) {
                    continue;
                }
                if (item == null) {
                    item = build(p, d);
                }
                contents[slot] = item;
                placed.put(slot, d);
            }
        }
        if (def.fill() != null) {
            ItemStack fill = build(p, def.fill());
            for (int i = 0; i < contents.length; i++) {
                if (contents[i] == null) {
                    contents[i] = fill;
                }
            }
        }
        h.slots().clear();
        h.slots().putAll(placed);
        for (int i = 0; i < contents.length; i++) {
            ItemStack cur = inv.getItem(i);
            ItemStack next = contents[i];
            if (next == null ? cur != null : !next.equals(cur)) {
                inv.setItem(i, next);
            }
        }
    }

    private ItemStack build(Player p, MenuDef.ItemDef d) {
        Material m = Material.matchMaterial(ph(p, d.material()));
        if (m == null || !m.isItem() || m.isAir()) {
            m = Material.BARRIER;
        }
        ItemStack item = new ItemStack(m, d.amount());
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        if (d.name() != null) {
            meta.displayName(Fx.item(ph(p, d.name())));
        }
        if (!d.lore().isEmpty()) {
            List<Component> lore = new ArrayList<>();
            for (String line : d.lore()) {
                for (String part : ph(p, line).split("\n", -1)) {
                    lore.add(Fx.item(part));
                }
            }
            meta.lore(lore);
        }
        if (d.glow()) {
            meta.setEnchantmentGlintOverride(true);
        }
        if (d.customModelData() != 0) {
            CustomModelDataComponent c = meta.getCustomModelDataComponent();
            c.setFloats(List.of((float) d.customModelData()));
            meta.setCustomModelDataComponent(c);
        }
        if (d.itemModel() != null && !d.itemModel().isBlank()) {
            NamespacedKey key = NamespacedKey.fromString(d.itemModel().toLowerCase(Locale.ROOT));
            if (key != null) {
                meta.setItemModel(key);
            }
        }
        if (meta instanceof SkullMeta skull) {
            if (d.headTexture() != null && !d.headTexture().isBlank()) {
                PlayerProfile profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(d.headTexture().getBytes()), null);
                profile.setProperty(new ProfileProperty("textures", d.headTexture()));
                skull.setPlayerProfile(profile);
            } else if (d.head() != null && !d.head().isBlank()) {
                String owner = d.head().equalsIgnoreCase("viewer") ? p.getName() : ph(p, d.head());
                Player online = Bukkit.getPlayerExact(owner);
                if (online != null) {
                    skull.setPlayerProfile(online.getPlayerProfile());
                }
            }
        }
        meta.addItemFlags(ItemFlag.values());
        item.setItemMeta(meta);
        return item;
    }

    private void refreshTick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof MenuHolder h && h.def().update() > 0) {
                if (h.tick() % h.def().update() == 0) {
                    render(h);
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof MenuHolder h)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getView().getTopInventory()) {
            return;
        }
        MenuDef.ItemDef d = h.slots().get(e.getSlot());
        if (d == null) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastClick.get(p.getUniqueId());
        if (last != null && now - last < file.yaml().getLong("click-cooldown-ms", 250)) {
            return;
        }
        lastClick.put(p.getUniqueId(), now);
        List<MenuAction> actions = d.actionsFor(e.isRightClick());
        if (actions.isEmpty()) {
            return;
        }
        Fx.sound(p, file.yaml().getString("sounds.click"));
        Bukkit.getScheduler().runTask(plugin, () -> run(p, h, actions));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder(false) instanceof MenuHolder) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastClick.remove(e.getPlayer().getUniqueId());
    }

    private void run(Player p, MenuHolder h, List<MenuAction> actions) {
        if (!p.isOnline()) {
            return;
        }
        for (MenuAction a : actions) {
            String arg = ph(p, a.arg()).replace("<prefix>", plugin.texts().prefix());
            switch (a.type()) {
                case PLAYER -> p.performCommand(arg);
                case CONSOLE -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), arg);
                case MESSAGE -> p.sendMessage(Fx.parse(arg));
                case BROADCAST -> Bukkit.broadcast(Fx.parse(arg));
                case CLOSE -> p.closeInventory();
                case OPEN -> open(p, arg);
                case SOUND -> Fx.sound(p, arg);
                case URL -> p.sendMessage(Fx.msg(plugin, texts, "messages.url", "url", arg));
                case REFRESH -> {
                    if (p.getOpenInventory().getTopInventory().getHolder(false) == h) {
                        render(h);
                    }
                }
            }
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        boolean donate = command.getName().equalsIgnoreCase("donate");
        String perm = donate ? "prisonyfy.donate" : "prisonyfy.menu";
        if (!sender.hasPermission(perm)) {
            plugin.texts().send(sender, "no-permission");
            return true;
        }
        if (!(sender instanceof Player p)) {
            if (!donate && args.length >= 2 && sender.hasPermission("prisonyfy.admin")) {
                Player t = Bukkit.getPlayerExact(args[1]);
                if (t == null) {
                    plugin.texts().send(sender, "player-not-found", "player", args[1]);
                } else {
                    open(t, args[0]);
                }
                return true;
            }
            if (!donate && args.length == 0) {
                Fx.send(plugin, texts, sender, "messages.list", "menus", String.join(", ", menus.keySet()));
                return true;
            }
            plugin.texts().send(sender, "only-players");
            return true;
        }
        String id = donate ? file.yaml().getString("commands.donate", "donate")
                : args.length > 0 ? args[0] : file.yaml().getString("commands.menu", "menu");
        if (!donate && args.length >= 2 && p.hasPermission("prisonyfy.admin")) {
            Player t = Bukkit.getPlayerExact(args[1]);
            if (t == null) {
                plugin.texts().send(p, "player-not-found", "player", args[1]);
                return true;
            }
            open(t, id);
            return true;
        }
        open(p, id);
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (command.getName().equalsIgnoreCase("donate")) {
            return List.of();
        }
        if (args.length == 1) {
            List<String> ids = new ArrayList<>();
            for (MenuDef d : menus.values()) {
                if (d.permission() == null || d.permission().isEmpty() || sender.hasPermission(d.permission())) {
                    ids.add(d.id());
                }
            }
            return Fx.filter(ids, args[0]);
        }
        if (args.length == 2 && sender.hasPermission("prisonyfy.admin")) {
            return Fx.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        }
        return List.of();
    }
}
