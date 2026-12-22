package dev.tearsmilk.prisonyfy.economy;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.hud.Fx;
import io.papermc.paper.event.player.PlayerPurchaseEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class Sapphires implements Listener, TabExecutor {

    private final PrisonyfyPlugin plugin;
    private final ConfigFile file;
    private final Lang lang;
    private final NamespacedKey key;
    private final Map<UUID, Long> balances = new HashMap<>();

    Sapphires(PrisonyfyPlugin plugin, ConfigFile file, Lang lang) {
        this.plugin = plugin;
        this.file = file;
        this.lang = lang;
        this.key = new NamespacedKey("blockyfy", "sapphire");
    }

    void load() {
        balances.clear();
        try {
            plugin.db().schema("CREATE TABLE IF NOT EXISTS sapphires (uuid TEXT PRIMARY KEY, amount INTEGER NOT NULL)");
            plugin.db().query("SELECT uuid, amount FROM sapphires", rs -> {
                balances.put(UUID.fromString(rs.getString("uuid")), rs.getLong("amount"));
                return null;
            });
        } catch (Exception ex) {
            plugin.getLogger().warning("Не удалось загрузить сапфиры: " + ex.getMessage());
        }
    }

    public String display() {
        return file.yaml().getString("sapphires.display", "Сапфиры ✦");
    }

    public String format(long amount) {
        return Fx.fill(file.yaml().getString("sapphires.format", "<amount> ✦"), "amount", String.valueOf(amount));
    }

    public Map<UUID, Long> all() {
        return java.util.Collections.unmodifiableMap(balances);
    }

    void moved(UUID from, UUID to) {
        Long v = balances.remove(from);
        if (v != null) {
            balances.merge(to, v, Long::sum);
        }
    }

    public long balance(UUID id) {
        return balances.getOrDefault(id, 0L);
    }

    public void set(UUID id, long amount) {
        long v = Math.max(0, amount);
        balances.put(id, v);
        plugin.db().updateAsync("INSERT OR REPLACE INTO sapphires (uuid, amount) VALUES (?, ?)", id.toString(), v);
    }

    public void add(UUID id, long amount) {
        set(id, balance(id) + amount);
    }

    public boolean take(UUID id, long amount) {
        long have = balance(id);
        if (have < amount) {
            return false;
        }
        set(id, have - amount);
        return true;
    }

    public ItemStack token(int amount) {
        Material m = Material.matchMaterial(file.yaml().getString("sapphires.token.material", "LAPIS_LAZULI"));
        ItemStack i = new ItemStack(m == null || !m.isItem() ? Material.LAPIS_LAZULI : m, Math.max(1, Math.min(64, amount)));
        ItemMeta meta = i.getItemMeta();
        meta.displayName(Fx.item(file.yaml().getString("sapphires.token.name", "Сапфир ✦")));
        List<Component> lore = new ArrayList<>();
        for (String s : file.yaml().getStringList("sapphires.token.lore")) {
            lore.add(Fx.item(s));
        }
        meta.lore(lore);
        meta.setEnchantmentGlintOverride(true);
        meta.setMaxStackSize(64);
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        i.setItemMeta(meta);
        return i;
    }

    public boolean isToken(ItemStack i) {
        if (i == null || i.getType().isAir() || !i.hasItemMeta()) {
            return false;
        }
        Byte b = i.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.BYTE);
        return b != null && b == 1;
    }

    private void sweep(Player p) {
        if (!p.isOnline()) {
            return;
        }
        long got = 0;
        PlayerInventory inv = p.getInventory();
        ItemStack[] c = inv.getContents();
        for (int i = 0; i < c.length; i++) {
            if (isToken(c[i])) {
                got += c[i].getAmount();
                inv.setItem(i, null);
            }
        }
        ItemStack cursor = p.getItemOnCursor();
        if (isToken(cursor) && p.getOpenInventory().getTopInventory().getType() != org.bukkit.event.inventory.InventoryType.MERCHANT) {
            got += cursor.getAmount();
            p.setItemOnCursor(null);
        }
        if (got > 0) {
            add(p.getUniqueId(), got);
            lang.actionbar(p, "sapphires-credited", "amount", format(got), "balance", format(balance(p.getUniqueId())));
        }
    }

    private void later(Player p) {
        Bukkit.getScheduler().runTask(plugin, () -> sweep(p));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void onPurchase(PlayerPurchaseEvent e) {
        if (isToken(e.getTrade().getResult())) {
            later(e.getPlayer());
        }
    }

    @EventHandler
    void onClose(InventoryCloseEvent e) {
        if (e.getPlayer() instanceof Player p) {
            later(p);
        }
    }

    @EventHandler
    void onJoin(PlayerJoinEvent e) {
        later(e.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && isToken(e.getItem().getItemStack())) {
            later(p);
        }
    }

    @EventHandler(ignoreCancelled = true)
    void onDrop(PlayerDropItemEvent e) {
        if (isToken(e.getItemDrop().getItemStack())) {
            e.setCancelled(true);
            later(e.getPlayer());
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        boolean admin = sender.hasPermission("prisonyfy.sapphires.admin");
        if (args.length == 0) {
            if (!(sender instanceof Player p)) {
                lang.send(sender, "sapphires-usage");
                return true;
            }
            lang.send(p, "sapphires-balance", "amount", format(balance(p.getUniqueId())));
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (!admin) {
            lang.noPermission(sender);
            return true;
        }
        if (args.length == 1) {
            OfflinePlayer t = find(sender, args[0]);
            if (t != null) {
                lang.send(sender, "sapphires-balance-other", "player", String.valueOf(t.getName()), "amount", format(balance(t.getUniqueId())));
            }
            return true;
        }
        if (!sub.equals("give") && !sub.equals("take") && !sub.equals("set")) {
            lang.send(sender, "sapphires-usage");
            return true;
        }
        if (args.length < 3) {
            lang.send(sender, "sapphires-usage");
            return true;
        }
        OfflinePlayer t = find(sender, args[1]);
        if (t == null) {
            return true;
        }
        long n;
        try {
            n = Long.parseLong(args[2]);
        } catch (NumberFormatException ex) {
            n = -1;
        }
        if (n < 0 || (n == 0 && !sub.equals("set"))) {
            lang.fail(sender, "bad-amount", "value", args[2]);
            return true;
        }
        UUID id = t.getUniqueId();
        String name = String.valueOf(t.getName());
        switch (sub) {
            case "give" -> {
                add(id, n);
                lang.ok(sender, "sapphires-given", "player", name, "amount", format(n), "balance", format(balance(id)));
                if (t.getPlayer() != null && t.getPlayer() != sender) {
                    lang.ok(t.getPlayer(), "sapphires-received", "amount", format(n), "balance", format(balance(id)));
                }
            }
            case "take" -> {
                if (!take(id, n)) {
                    lang.fail(sender, "sapphires-not-enough", "player", name, "balance", format(balance(id)));
                    return true;
                }
                lang.ok(sender, "sapphires-taken", "player", name, "amount", format(n), "balance", format(balance(id)));
            }
            default -> {
                set(id, n);
                lang.ok(sender, "sapphires-set", "player", name, "balance", format(balance(id)));
            }
        }
        return true;
    }

    private OfflinePlayer find(CommandSender sender, String name) {
        Player online = Bukkit.getPlayerExact(name);
        OfflinePlayer t = online != null ? online : Bukkit.getOfflinePlayerIfCached(name);
        if (t == null) {
            lang.playerNotFound(sender, name);
        }
        return t;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.sapphires.admin")) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        Bukkit.getOnlinePlayers().forEach(pl -> names.add(pl.getName()));
        if (args.length == 1) {
            List<String> o = new ArrayList<>(List.of("give", "take", "set"));
            o.addAll(names);
            return Lang.filter(o, args[0]);
        }
        if (args.length == 2) {
            return Lang.filter(names, args[1]);
        }
        if (args.length == 3) {
            return Lang.filter(List.of("1", "10", "100"), args[2]);
        }
        return List.of();
    }
}
