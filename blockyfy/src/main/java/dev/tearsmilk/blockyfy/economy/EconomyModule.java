package dev.tearsmilk.blockyfy.economy;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.ConfigFile;
import dev.tearsmilk.blockyfy.core.Module;
import dev.tearsmilk.blockyfy.core.Texts;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

public final class EconomyModule implements Module, TabExecutor {

    private final BlockyfyPlugin plugin;
    private final NamespacedKey key;
    private ConfigFile file;
    private Lang lang;
    private ItemStack template;
    private CoinListener listener;

    public EconomyModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "coin");
    }

    @Override
    public String name() {
        return "economy";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "economy.yml");
        lang = new Lang(plugin, file);
        buildTemplate();
        listener = new CoinListener(this);
        Bukkit.getPluginManager().registerEvents(listener, plugin);
        plugin.bind("coins", this);
        plugin.placeholders().register("coins", p -> String.valueOf(count(p)));
    }

    @Override
    public void reload() {
        file.load();
        buildTemplate();
    }

    @Override
    public void disable() {
        if (listener != null) {
            HandlerList.unregisterAll(listener);
        }
    }

    public Lang lang() {
        return lang;
    }

    public BlockyfyPlugin plugin() {
        return plugin;
    }

    private void buildTemplate() {
        YamlConfiguration y = file.yaml();
        ItemStack item = new ItemStack(Material.SUNFLOWER);
        ItemMeta meta = item.getItemMeta();
        String name = y.getString("item.name", "");
        if (!name.isEmpty()) {
            meta.displayName(Texts.parse(name).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        }
        List<Component> lore = new ArrayList<>();
        for (String line : y.getStringList("item.lore")) {
            lore.add(Texts.parse(line).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        }
        if (!lore.isEmpty()) {
            meta.lore(lore);
        }
        String model = y.getString("item.item-model", "");
        if (!model.isEmpty()) {
            NamespacedKey k = NamespacedKey.fromString(model.toLowerCase(Locale.ROOT));
            if (k != null) {
                meta.setItemModel(k);
            }
        }
        int cmd = y.getInt("item.custom-model-data", 0);
        if (cmd != 0) {
            CustomModelDataComponent c = meta.getCustomModelDataComponent();
            c.setFloats(List.of((float) cmd));
            meta.setCustomModelDataComponent(c);
        }
        if (y.getBoolean("item.glint", true)) {
            meta.setEnchantmentGlintOverride(true);
        }
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        template = item;
    }

    public boolean isCoin(ItemStack item) {
        if (item == null || item.getType() != Material.SUNFLOWER || !item.hasItemMeta()) {
            return false;
        }
        Byte b = item.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.BYTE);
        return b != null && b == 1;
    }

    public ItemStack coins(int amount) {
        ItemStack i = template.clone();
        i.setAmount(Math.max(1, Math.min(amount, i.getMaxStackSize())));
        return i;
    }

    public int count(Player p) {
        int n = 0;
        for (ItemStack i : p.getInventory().getContents()) {
            if (isCoin(i)) {
                n += i.getAmount();
            }
        }
        return n;
    }

    public boolean take(Player p, int amount) {
        if (amount <= 0) {
            return true;
        }
        if (count(p) < amount) {
            return false;
        }
        PlayerInventory inv = p.getInventory();
        ItemStack[] c = inv.getContents();
        int left = amount;
        for (int s = 0; s < c.length && left > 0; s++) {
            ItemStack i = c[s];
            if (!isCoin(i)) {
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
        int left = amount;
        int max = template.getMaxStackSize();
        while (left > 0) {
            int n = Math.min(max, left);
            left -= n;
            HashMap<Integer, ItemStack> rest = p.getInventory().addItem(coins(n));
            for (ItemStack r : rest.values()) {
                p.getWorld().dropItem(p.getLocation(), r, it -> it.setOwner(p.getUniqueId()));
            }
        }
    }

    public void normalize(Player p) {
        PlayerInventory inv = p.getInventory();
        ItemStack[] c = inv.getContents();
        for (int s = 0; s < c.length; s++) {
            ItemStack i = c[s];
            if (isCoin(i) && !i.isSimilar(template)) {
                ItemStack n = template.clone();
                n.setAmount(i.getAmount());
                inv.setItem(s, n);
            }
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (args.length == 0) {
            if (!(sender instanceof Player p)) {
                lang.onlyPlayers(sender);
                return true;
            }
            lang.send(p, "balance", "amount", String.valueOf(count(p)));
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (!sender.hasPermission("blockyfy.coins")) {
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
                if (sub.equals("give")) {
                    give(t, amount);
                    lang.ok(sender, "given", "player", t.getName(), "amount", String.valueOf(amount));
                    lang.ok(t, "received", "amount", String.valueOf(amount));
                } else if (take(t, amount)) {
                    lang.ok(sender, "taken", "player", t.getName(), "amount", String.valueOf(amount));
                    lang.send(t, "lost", "amount", String.valueOf(amount));
                } else {
                    lang.fail(sender, "not-enough", "player", t.getName(), "amount", String.valueOf(count(t)));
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
                lang.send(sender, "balance-other", "player", t.getName(), "amount", String.valueOf(count(t)));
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
        if (!sender.hasPermission("blockyfy.coins")) {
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
        return List.of();
    }
}
