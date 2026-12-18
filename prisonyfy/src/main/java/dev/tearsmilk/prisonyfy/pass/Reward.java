package dev.tearsmilk.prisonyfy.pass;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.economy.EconomyModule;
import dev.tearsmilk.prisonyfy.hud.Fx;
import dev.tearsmilk.prisonyfy.kits.KitsModule;
import dev.tearsmilk.prisonyfy.mines.MinesModule;
import dev.tearsmilk.prisonyfy.traders.ItemSpec;
import dev.tearsmilk.prisonyfy.traders.TradersModule;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;

public record Reward(String type, String value, long amount, String time, String display, ItemSpec item, Material icon) {

    public static List<Reward> list(Object raw) {
        List<Reward> out = new ArrayList<>();
        if (raw instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map<?, ?> m) {
                    out.add(parse(m));
                } else if (o instanceof ConfigurationSection s) {
                    out.add(parse(s.getValues(false)));
                }
            }
        }
        return out;
    }

    public static Reward parse(Map<?, ?> m) {
        String type = str(m.get("type"), "item").toLowerCase(Locale.ROOT);
        long amount = 1;
        Object a = m.get("amount");
        if (a != null) {
            amount = Long.parseLong(String.valueOf(a).trim());
        }
        String value = switch (type) {
            case "coins" -> str(m.get("currency"), "auto");
            case "case" -> str(m.get("case"), "donate");
            case "kit" -> str(m.get("kit"), "");
            case "group" -> str(m.get("group"), "");
            case "command" -> str(m.get("command"), "");
            default -> "";
        };
        ItemSpec spec = type.equals("item") ? ItemSpec.parse(m.containsKey("item") && !(m.get("item") instanceof String) ? m.get("item") : m) : null;
        Material icon = m.get("icon") == null ? null : Material.matchMaterial(String.valueOf(m.get("icon")));
        return new Reward(type, value, amount, str(m.get("time"), ""), str(m.get("display"), ""), spec, icon);
    }

    private static String str(Object o, String def) {
        return o == null ? def : String.valueOf(o);
    }

    public static String autoCurrency(PrisonyfyPlugin plugin, ConfigurationSection map, Player p) {
        MinesModule mines = plugin.module(MinesModule.class);
        int lvl = mines == null ? 0 : mines.level(mines.blocks(p.getUniqueId()));
        TreeMap<Integer, String> t = new TreeMap<>();
        if (map != null) {
            for (String k : map.getKeys(false)) {
                try {
                    t.put(Integer.parseInt(k), map.getString(k));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        Map.Entry<Integer, String> e = t.floorEntry(lvl);
        if (e != null) {
            return e.getValue();
        }
        EconomyModule eco = plugin.module(EconomyModule.class);
        return eco == null ? "sun" : eco.defaultCurrency();
    }

    public String currency(PrisonyfyPlugin plugin, ConfigurationSection auto, Player p) {
        return value.equals("auto") ? autoCurrency(plugin, auto, p) : value;
    }

    public String text(PrisonyfyPlugin plugin, ConfigurationSection auto, Player p) {
        if (!display.isEmpty()) {
            return display;
        }
        EconomyModule eco = plugin.module(EconomyModule.class);
        return switch (type) {
            case "sapphires" -> "<#4FA8FF>" + amount + " сапфиров ✦</#4FA8FF>";
            case "coins" -> eco == null ? amount + "$" : eco.format(amount * eco.rate(currency(plugin, auto, p)));
            case "dollars" -> eco == null ? amount + "$" : eco.format(amount);
            case "case" -> "<#FFD447>" + amount + "x ключ</#FFD447> <gray>от кейса</gray> <white>" + value + "</white>";
            case "kit" -> "<gray>Кит</gray> <white>" + value + "</white>";
            case "group" -> "<gray>Группа</gray> <white>" + value + "</white>" + (time.isEmpty() ? "" : " <gray>на " + time + "</gray>");
            case "xp" -> "<#7CFC00>+" + amount + " опыта пропуска</#7CFC00>";
            case "item" -> "<white>" + (item == null ? "предмет" : (item.name() != null ? item.name() : item.material()) + " x" + item.amount()) + "</white>";
            default -> "<gray>Награда</gray>";
        };
    }

    public ItemStack iconItem(PrisonyfyPlugin plugin, ConfigurationSection auto, Player p) {
        if (icon != null && icon.isItem()) {
            return new ItemStack(icon);
        }
        try {
            switch (type) {
                case "coins", "dollars" -> {
                    return new ItemStack(Material.PAPER);
                }
                case "item" -> {
                    TradersModule t = plugin.module(TradersModule.class);
                    if (t != null && item != null) {
                        ItemStack i = t.item(item);
                        i.setAmount(1);
                        return i;
                    }
                }
                case "sapphires" -> {
                    return new ItemStack(Material.LAPIS_LAZULI);
                }
                case "case" -> {
                    return new ItemStack(Material.TRIPWIRE_HOOK);
                }
                case "kit" -> {
                    return new ItemStack(Material.CHEST);
                }
                case "group" -> {
                    return new ItemStack(Material.NAME_TAG);
                }
                case "xp" -> {
                    return new ItemStack(Material.EXPERIENCE_BOTTLE);
                }
                default -> {
                }
            }
        } catch (RuntimeException ignored) {
        }
        return new ItemStack(Material.PAPER);
    }

    public void give(PrisonyfyPlugin plugin, ConfigurationSection auto, Player p) {
        try {
            switch (type) {
                case "sapphires" -> {
                    EconomyModule eco = plugin.module(EconomyModule.class);
                    if (eco != null && eco.sapphires() != null) {
                        eco.sapphires().add(p.getUniqueId(), amount);
                    }
                }
                case "coins" -> {
                    EconomyModule eco = plugin.module(EconomyModule.class);
                    if (eco != null) {
                        eco.addMoney(p.getUniqueId(), amount * eco.rate(currency(plugin, auto, p)));
                    }
                }
                case "dollars" -> {
                    EconomyModule eco = plugin.module(EconomyModule.class);
                    if (eco != null) {
                        eco.addMoney(p.getUniqueId(), amount);
                    }
                }
                case "case" -> console("case give " + p.getName() + " " + value + " " + amount);
                case "kit" -> {
                    KitsModule kits = plugin.module(KitsModule.class);
                    if (kits != null) {
                        kits.giveFree(p, value);
                    }
                }
                case "group" -> console("group add " + p.getName() + " " + value + (time.isEmpty() ? "" : " " + time));
                case "command" -> {
                    for (String c : value.split(";")) {
                        String cmd = c.trim().replace("<player>", p.getName()).replace("<uuid>", p.getUniqueId().toString());
                        if (!cmd.isEmpty()) {
                            console(cmd.startsWith("/") ? cmd.substring(1) : cmd);
                        }
                    }
                }
                case "xp" -> {
                    BattlePassModule bp = plugin.module(BattlePassModule.class);
                    if (bp != null) {
                        bp.addXp(p, amount);
                    }
                }
                case "item" -> {
                    TradersModule t = plugin.module(TradersModule.class);
                    if (t != null && item != null) {
                        for (ItemStack rest : p.getInventory().addItem(t.item(item)).values()) {
                            p.getWorld().dropItemNaturally(p.getLocation(), rest);
                        }
                    }
                }
                default -> {
                }
            }
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Награда " + type + " для " + p.getName() + ": " + e.getMessage(), e);
        }
    }

    private static void console(String cmd) {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
    }

    public static String lines(PrisonyfyPlugin plugin, ConfigurationSection auto, Player p, List<Reward> rewards, String format) {
        StringBuilder sb = new StringBuilder();
        for (Reward r : rewards) {
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            sb.append(Fx.fill(format, "reward", r.text(plugin, auto, p)));
        }
        return sb.toString();
    }
}
