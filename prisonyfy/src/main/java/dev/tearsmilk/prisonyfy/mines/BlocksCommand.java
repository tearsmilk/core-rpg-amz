package dev.tearsmilk.prisonyfy.mines;

import dev.tearsmilk.prisonyfy.economy.Lang;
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

final class BlocksCommand implements TabExecutor {

    private final MinesModule mines;

    BlocksCommand(MinesModule mines) {
        this.mines = mines;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        Lang lang = mines.lang();
        boolean admin = sender.hasPermission("prisonyfy.mine");
        if (args.length == 0) {
            if (sender instanceof Player p) {
                long b = mines.blocks(p.getUniqueId());
                lang.send(p, "blocks-self", "blocks", String.valueOf(b), "level", String.valueOf(mines.level(b)));
            } else {
                lang.send(sender, "blocks-usage");
            }
            return true;
        }
        if (!admin) {
            lang.noPermission(sender);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 1) {
            OfflinePlayer t = find(sender, args[0]);
            if (t != null) {
                long b = mines.blocks(t.getUniqueId());
                lang.send(sender, "mined-info", "player", String.valueOf(t.getName()), "blocks", String.valueOf(b),
                        "level", String.valueOf(mines.level(b)));
            }
            return true;
        }
        if (!List.of("give", "take", "set").contains(sub) || args.length < 3) {
            lang.send(sender, "blocks-usage");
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
        if (n < 0) {
            lang.fail(sender, "blocks-bad", "value", args[2]);
            return true;
        }
        long cur = mines.blocks(t.getUniqueId());
        long next = switch (sub) {
            case "give" -> cur + n;
            case "take" -> Math.max(0, cur - n);
            default -> n;
        };
        mines.changeBlocks(t.getUniqueId(), next);
        lang.ok(sender, "mined-" + sub, "player", String.valueOf(t.getName()), "amount", String.valueOf(n),
                "blocks", String.valueOf(next), "level", String.valueOf(mines.level(next)));
        return true;
    }

    private OfflinePlayer find(CommandSender sender, String name) {
        Player online = Bukkit.getPlayerExact(name);
        OfflinePlayer t = online != null ? online : Bukkit.getOfflinePlayerIfCached(name);
        if (t == null) {
            mines.lang().playerNotFound(sender, name);
        }
        return t;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.mine")) {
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
            return Lang.filter(List.of("100", "1000", "5000"), args[2]);
        }
        return List.of();
    }
}
