package dev.tearsmilk.prisonyfy.economy;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class MoneyCommand implements TabExecutor {

    private final EconomyModule eco;

    MoneyCommand(EconomyModule eco) {
        this.eco = eco;
    }

    private Lang lang() {
        return eco.lang();
    }

    private static long amount(String s) {
        try {
            long v = Long.parseLong(s.replace("_", "").replace("$", ""));
            return v > 0 && v <= 1_000_000_000L ? v : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private OfflinePlayer find(String name) {
        OfflinePlayer t = Bukkit.getPlayerExact(name);
        return t != null ? t : Bukkit.getOfflinePlayerIfCached(name);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (command.getName().equalsIgnoreCase("pay")) {
            return pay(sender, args);
        }
        if (args.length == 0) {
            if (!(sender instanceof Player p)) {
                lang().onlyPlayers(sender);
                return true;
            }
            lang().send(p, "money", "balance", eco.format(eco.money(p.getUniqueId())));
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (List.of("give", "take", "set").contains(sub)) {
            if (!sender.hasPermission("prisonyfy.coins")) {
                lang().noPermission(sender);
                return true;
            }
            if (args.length < 3) {
                lang().fail(sender, "money-usage");
                return true;
            }
            OfflinePlayer t = find(args[1]);
            if (t == null) {
                lang().playerNotFound(sender, args[1]);
                return true;
            }
            long a = amount(args[2]);
            if (a <= 0 && !(sub.equals("set") && args[2].equals("0"))) {
                lang().fail(sender, "bad-amount", "value", args[2]);
                return true;
            }
            a = Math.max(0, a);
            String name = t.getName() == null ? args[1] : t.getName();
            switch (sub) {
                case "give" -> {
                    eco.addMoney(t.getUniqueId(), a);
                    if (t instanceof Player online) {
                        lang().ok(online, "money-received", "amount", eco.format(a), "balance", eco.format(eco.money(t.getUniqueId())));
                    }
                }
                case "take" -> {
                    if (!eco.takeMoney(t.getUniqueId(), a)) {
                        lang().fail(sender, "money-not-enough", "player", name, "balance", eco.format(eco.money(t.getUniqueId())));
                        return true;
                    }
                }
                default -> eco.setMoney(t.getUniqueId(), a);
            }
            lang().ok(sender, "money-admin", "player", name, "balance", eco.format(eco.money(t.getUniqueId())));
            return true;
        }
        OfflinePlayer t = find(args[0]);
        if (t == null) {
            lang().playerNotFound(sender, args[0]);
            return true;
        }
        lang().send(sender, "money-other", "player", t.getName() == null ? args[0] : t.getName(), "balance", eco.format(eco.money(t.getUniqueId())));
        return true;
    }

    private boolean pay(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) {
            lang().onlyPlayers(sender);
            return true;
        }
        if (args.length < 2) {
            lang().fail(p, "pay-usage");
            return true;
        }
        Player t = Bukkit.getPlayerExact(args[0]);
        if (t == null) {
            lang().playerNotFound(p, args[0]);
            return true;
        }
        if (t.equals(p)) {
            lang().fail(p, "pay-self");
            return true;
        }
        long a = amount(args[1]);
        if (a <= 0) {
            lang().fail(p, "bad-amount", "value", args[1]);
            return true;
        }
        if (!eco.takeMoney(p.getUniqueId(), a)) {
            lang().fail(p, "pay-not-enough", "balance", eco.format(eco.money(p.getUniqueId())));
            lang().sound(p, "fail");
            return true;
        }
        eco.addMoney(t.getUniqueId(), a);
        lang().ok(p, "pay-sent", "player", t.getName(), "amount", eco.format(a), "balance", eco.format(eco.money(p.getUniqueId())));
        lang().ok(t, "pay-received", "player", p.getName(), "amount", eco.format(a), "balance", eco.format(eco.money(t.getUniqueId())));
        lang().sound(p, "success");
        lang().sound(t, "success");
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        List<String> names = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            names.add(p.getName());
        }
        if (command.getName().equalsIgnoreCase("pay")) {
            return args.length == 1 ? Lang.filter(names, args[0]) : List.of();
        }
        if (args.length == 1) {
            List<String> opts = new ArrayList<>(names);
            if (sender.hasPermission("prisonyfy.coins")) {
                opts.addAll(List.of("give", "take", "set"));
            }
            return Lang.filter(opts, args[0]);
        }
        if (args.length == 2 && sender.hasPermission("prisonyfy.coins")) {
            return Lang.filter(names, args[1]);
        }
        return List.of();
    }
}
