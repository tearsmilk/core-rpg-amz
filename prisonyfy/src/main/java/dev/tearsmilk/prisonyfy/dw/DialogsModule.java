package dev.tearsmilk.prisonyfy.dw;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.Lang;
import dev.tearsmilk.prisonyfy.hud.Fx;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@SuppressWarnings("UnstableApiUsage")
public final class DialogsModule implements Module, TabExecutor {

    private final PrisonyfyPlugin plugin;
    private ConfigFile file;
    private Lang lang;
    private TextWidth widths;

    public DialogsModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "dialogs";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "dialogs.yml");
        lang = new Lang(plugin, file);
        widths = new TextWidth(plugin.getResource("font-widths.json"));
        setupWidths();
        plugin.bind("dw", this);
        ConfigurationSection d = file.yaml().getConfigurationSection("dialogs");
        plugin.getLogger().info("Диалоговых окон: " + (d == null ? 0 : d.getKeys(false).size()));
    }

    @Override
    public void reload() {
        file.load();
        setupWidths();
    }

    private net.kyori.adventure.key.Key fontKey() {
        return net.kyori.adventure.key.Key.key(file.yaml().getString("settings.font", "shadersfy:dw"));
    }

    private void setupWidths() {
        Map<Integer, Integer> adv = new java.util.HashMap<>();
        ConfigurationSection g = file.yaml().getConfigurationSection("glyphs");
        if (g != null) {
            for (String k : g.getKeys(false)) {
                String ch = g.getString(k, "");
                if (ch.isEmpty()) {
                    continue;
                }
                int cp = ch.codePointAt(0);
                if (k.startsWith("sp+") || k.startsWith("sp-")) {
                    adv.put(cp, Integer.parseInt(k.substring(2)));
                } else if (k.equals("gap")) {
                    adv.put(cp, 1);
                } else if (k.startsWith("skin_")) {
                    String[] parts = k.split("_");
                    adv.put(cp, Integer.parseInt(parts[parts.length - 1]) - 1);
                } else if (k.startsWith("tile_")) {
                    adv.put(cp, 91);
                } else {
                    adv.put(cp, 10);
                }
            }
        }
        widths.custom(fontKey(), adv);
    }

    private String spaces(int n) {
        StringBuilder sb = new StringBuilder();
        String sign = n < 0 ? "-" : "+";
        int v = Math.abs(n);
        for (int bit = 512; bit >= 1; bit >>= 1) {
            while (v >= bit) {
                String ch = file.yaml().getString("glyphs.sp" + sign + bit, "");
                sb.append(ch);
                v -= bit;
            }
        }
        return sb.toString();
    }

    private Component skinned(Component label, String skin, int width) {
        String ch = file.yaml().getString("glyphs.skin_" + skin + "_" + width);
        if (ch == null || ch.isEmpty()) {
            return label;
        }
        int t = widths.width(label);
        int drawn = width - 2;
        int adv = width - 1;
        int a = Math.round(t / 2f - drawn / 2f);
        int b = -a - adv;
        net.kyori.adventure.key.Key font = fontKey();
        Component glyph = Component.text(ch).font(font).color(net.kyori.adventure.text.format.NamedTextColor.WHITE)
                .shadowColor(net.kyori.adventure.text.format.ShadowColor.none());
        return Component.text().append(Component.text(spaces(a)).font(font)).append(glyph)
                .append(Component.text(spaces(b)).font(font)).append(label).build();
    }

    private String glyphs(String text) {
        if (text == null || text.indexOf('{') < 0) {
            return text;
        }
        ConfigurationSection g = file.yaml().getConfigurationSection("glyphs");
        if (g == null) {
            return text;
        }
        String font = file.yaml().getString("settings.font", "shadersfy:dw");
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            int open = text.indexOf('{', i);
            if (open < 0) {
                out.append(text, i, text.length());
                break;
            }
            int close = text.indexOf('}', open);
            if (close < 0) {
                out.append(text, i, text.length());
                break;
            }
            String key = text.substring(open + 1, close);
            String ch = g.getString(key);
            out.append(text, i, open);
            if (ch == null) {
                out.append(text, open, close + 1);
            } else {
                out.append("<font:").append(font).append(">").append(ch).append("</font>");
            }
            i = close + 1;
        }
        return out.toString();
    }

    private Component text(Player p, String raw) {
        String s = plugin.placeholders().apply(p, raw == null ? "" : raw);
        return Fx.parse(glyphs(s));
    }

    private Component lines(Player p, List<String> list) {
        return text(p, String.join("\n", list));
    }

    public boolean open(Player p, String id) {
        ConfigurationSection d = file.yaml().getConfigurationSection("dialogs." + id);
        if (d == null) {
            return false;
        }
        if (d.isConfigurationSection("canvas")) {
            openCanvas(p, d);
            return true;
        }
        int width = d.getInt("button-width", file.yaml().getInt("settings.button-width", 90));
        int columns = d.getInt("columns", file.yaml().getInt("settings.columns", 4));
        List<DialogBody> body = new ArrayList<>();
        for (Map<?, ?> m : d.getMapList("body")) {
            DialogBody b = bodyPart(p, m, width, columns);
            if (b != null) {
                body.add(b);
            }
        }
        List<ActionButton> buttons = new ArrayList<>();
        for (Map<?, ?> m : d.getMapList("buttons")) {
            ActionButton b = button(p, m, width);
            if (b != null) {
                buttons.add(b);
            }
        }
        ConfigurationSection ex = d.getConfigurationSection("exit");
        ActionButton exit = ex == null ? null : button(p, ex.getValues(true), width);
        DialogBase base = DialogBase.builder(text(p, d.getString("title", "")))
                .canCloseWithEscape(d.getBoolean("escape", true))
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.CLOSE)
                .body(body)
                .build();
        DialogType type = DialogType.multiAction(buttons, exit, Math.max(1, columns));
        Dialog dialog = Dialog.create(f -> f.empty().base(base).type(type));
        p.showDialog(dialog);
        Fx.sound(p, d.getString("sound", file.yaml().getString("sounds.open")));
        return true;
    }

    private Component placed(Player p, String raw, int offset, String align, int dy) {
        Component text = text(p, raw);
        int a = Math.max(0, Math.min(8, 7 - dy));
        net.kyori.adventure.key.Key font = net.kyori.adventure.key.Key.key(file.yaml().getString("settings.text-font", "shadersfy:dwt_") + a);
        Component styled = Component.text().font(font).append(text).build();
        int w = widths.width(styled);
        int start = switch (align == null ? "left" : align) {
            case "center" -> offset - w / 2;
            case "right" -> offset - w;
            default -> offset;
        };
        net.kyori.adventure.key.Key sp = fontKey();
        return Component.text().append(Component.text(spaces(start)).font(sp)).append(styled)
                .append(Component.text(spaces(-start - w)).font(sp)).build();
    }

    private void openCanvas(Player p, ConfigurationSection d) {
        ConfigurationSection cs = d.getConfigurationSection("canvas");
        int cols = cs.getInt("cols", 18);
        int rows = cs.getInt("rows", 11);
        int cell = 22;
        int first = Integer.parseInt(cs.getString("first", "F000"), 16);
        net.kyori.adventure.key.Key tiles = net.kyori.adventure.key.Key.key(cs.getString("font", "shadersfy:dwc"));
        net.kyori.adventure.key.Key sp = fontKey();
        List<Map<?, ?>> regions = cs.getMapList("regions");
        Map<Integer, List<Component>> rowTexts = new java.util.HashMap<>();
        int penX = (cols - 1) * cell + 11;
        for (Map<?, ?> t : cs.getMapList("texts")) {
            int row = num(t, "row", 0);
            int x = num(t, "x", 0);
            rowTexts.computeIfAbsent(row, k -> new ArrayList<>()).add(placed(p, str(t, "text"), x - penX, str(t, "align"), num(t, "dy", 0)));
        }
        List<ActionButton> buttons = new ArrayList<>();
        Map<Map<?, ?>, DialogAction> actionCache = new java.util.IdentityHashMap<>();
        Map<Map<?, ?>, Component> tipCache = new java.util.IdentityHashMap<>();
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int cp = first + r * cols + c;
                net.kyori.adventure.text.TextComponent.Builder label = Component.text()
                        .append(Component.text(spaces(-11)).font(sp))
                        .append(Component.text(new String(Character.toChars(cp))).font(tiles)
                                .color(net.kyori.adventure.text.format.NamedTextColor.WHITE)
                                .shadowColor(net.kyori.adventure.text.format.ShadowColor.none()))
                        .append(Component.text(spaces(-12)).font(sp));
                if (c == cols - 1 && rowTexts.containsKey(r)) {
                    for (Component t : rowTexts.get(r)) {
                        label.append(t);
                    }
                }
                ActionButton.Builder b = ActionButton.builder(label.build()).width(20);
                Map<?, ?> region = null;
                for (Map<?, ?> reg : regions) {
                    List<String> box = list(reg, "cells");
                    if (box.size() < 4) {
                        continue;
                    }
                    int rc = Integer.parseInt(box.get(0).trim());
                    int rr = Integer.parseInt(box.get(1).trim());
                    int rw = Integer.parseInt(box.get(2).trim());
                    int rh = Integer.parseInt(box.get(3).trim());
                    if (c >= rc && c < rc + rw && r >= rr && r < rr + rh) {
                        region = reg;
                        break;
                    }
                }
                if (region != null) {
                    Map<?, ?> reg = region;
                    Component tip = tipCache.computeIfAbsent(reg, k -> {
                        List<String> tl = list(k, "tooltip");
                        return tl.isEmpty() ? null : lines(p, tl);
                    });
                    if (tip != null) {
                        b.tooltip(tip);
                    }
                    DialogAction act = actionCache.computeIfAbsent(reg, k -> {
                        List<String> actions = List.copyOf(list(k, "actions"));
                        if (actions.isEmpty()) {
                            return null;
                        }
                        return DialogAction.customClick((view, audience) -> {
                            if (audience instanceof Player who) {
                                Bukkit.getScheduler().runTask(plugin, () -> run(who, actions));
                            }
                        }, ClickCallback.Options.builder().uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(30)).build());
                    });
                    if (act != null) {
                        b.action(act);
                    }
                }
                buttons.add(b.build());
            }
        }
        DialogBase base = DialogBase.builder(text(p, d.getString("title", " ")))
                .canCloseWithEscape(true)
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.NONE)
                .build();
        Dialog dialog = Dialog.create(f -> f.empty().base(base).type(DialogType.multiAction(buttons, null, cols)));
        p.showDialog(dialog);
        Fx.sound(p, d.getString("sound", file.yaml().getString("sounds.open")));
    }

    private static String str(Map<?, ?> m, String key) {
        Object o = m.get(key);
        return o == null ? null : String.valueOf(o);
    }

    private static int num(Map<?, ?> m, String key, int def) {
        Object o = m.get(key);
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return o == null ? def : Integer.parseInt(String.valueOf(o));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<String> list(Map<?, ?> m, String key) {
        Object o = m.get(key);
        if (o instanceof List<?> l) {
            List<String> out = new ArrayList<>();
            for (Object x : l) {
                out.add(String.valueOf(x));
            }
            return out;
        }
        if (o != null) {
            return new ArrayList<>(List.of(String.valueOf(o).split("\n", -1)));
        }
        return new ArrayList<>();
    }

    private DialogBody bodyPart(Player p, Map<?, ?> m, int buttonWidth, int columns) {
        int maxWidth = num(m, "width", Math.min(1024, columns * (buttonWidth + 2) + 8));
        if (m.containsKey("tiles")) {
            List<String> tiles = list(m, "tiles");
            String gap = file.yaml().getString("glyphs.gap", "");
            String font = file.yaml().getString("settings.font", "shadersfy:dw");
            StringBuilder sb = new StringBuilder("<white><shadow:#00000000><font:").append(font).append(">");
            for (int i = 0; i < tiles.size(); i++) {
                String ch = file.yaml().getString("glyphs." + tiles.get(i), "");
                sb.append(ch);
                if (i + 1 < tiles.size()) {
                    sb.append(gap);
                }
            }
            sb.append("</font></shadow></white>");
            int rows = num(m, "rows", 6);
            sb.append("\n".repeat(Math.max(0, rows)));
            return DialogBody.plainMessage(Fx.parse(sb.toString()), maxWidth);
        }
        if (m.containsKey("item")) {
            Material mat = Material.matchMaterial(String.valueOf(m.get("item")));
            ItemStack it = ItemStack.of(mat == null || !mat.isItem() ? Material.PAPER : mat);
            String model = str(m, "model");
            if (model != null) {
                it.setData(io.papermc.paper.datacomponent.DataComponentTypes.ITEM_MODEL, net.kyori.adventure.key.Key.key(model));
            }
            var b = DialogBody.item(it).showDecorations(false).showTooltip(true);
            if (m.containsKey("text")) {
                b.description(DialogBody.plainMessage(lines(p, list(m, "text")), num(m, "text-width", 200)));
            }
            return b.build();
        }
        if (m.containsKey("text")) {
            return DialogBody.plainMessage(lines(p, list(m, "text")), maxWidth);
        }
        return null;
    }

    private ActionButton button(Player p, Map<?, ?> m, int width) {
        String perm = str(m, "permission");
        if (perm != null && !perm.isEmpty() && !p.hasPermission(perm)) {
            return null;
        }
        List<String> actions = list(m, "actions");
        int w = Math.max(1, Math.min(1024, num(m, "width", width)));
        Component label = text(p, str(m, "label"));
        String skin = str(m, "skin");
        if (skin != null && !skin.isEmpty()) {
            label = skinned(label, skin, w);
        }
        ActionButton.Builder b = ActionButton.builder(label).width(w);
        List<String> tip = list(m, "tooltip");
        if (!tip.isEmpty()) {
            b.tooltip(lines(p, tip));
        }
        if (actions.size() == 1 && actions.getFirst().startsWith("[url] ")) {
            b.action(DialogAction.staticAction(ClickEvent.openUrl(actions.getFirst().substring(6).trim())));
        } else if (!actions.isEmpty()) {
            List<String> copy = List.copyOf(actions);
            b.action(DialogAction.customClick((view, audience) -> {
                if (audience instanceof Player who) {
                    Bukkit.getScheduler().runTask(plugin, () -> run(who, copy));
                }
            }, ClickCallback.Options.builder().uses(ClickCallback.UNLIMITED_USES).lifetime(Duration.ofMinutes(30)).build()));
        }
        return b.build();
    }

    private void run(Player p, List<String> actions) {
        if (!p.isOnline()) {
            return;
        }
        for (String a : actions) {
            String act = plugin.placeholders().apply(p, a.replace("{player}", p.getName()));
            int sp = act.indexOf(' ');
            String tag = sp < 0 ? act : act.substring(0, sp);
            String arg = sp < 0 ? "" : act.substring(sp + 1).trim();
            switch (tag.toLowerCase(Locale.ROOT)) {
                case "[dialog]" -> open(p, arg);
                case "[player]" -> p.performCommand(arg);
                case "[console]" -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), arg);
                case "[message]" -> p.sendMessage(Fx.parse(arg.replace("<prefix>", plugin.texts().prefix())));
                case "[sound]" -> Fx.sound(p, arg);
                case "[url]" -> p.sendMessage(lang.get("url", "url", arg));
                case "[close]" -> p.closeDialog();
                default -> {
                }
            }
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (args.length == 0) {
            lang.send(sender, "usage");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "reload" -> {
                if (!sender.hasPermission("prisonyfy.dw.admin")) {
                    plugin.texts().send(sender, "no-permission");
                    return true;
                }
                reload();
                lang.ok(sender, "reloaded");
            }
            case "list" -> {
                ConfigurationSection d = file.yaml().getConfigurationSection("dialogs");
                lang.send(sender, "list", "dialogs", d == null ? "-" : String.join(", ", d.getKeys(false)));
            }
            case "open" -> {
                if (args.length < 2) {
                    lang.send(sender, "usage");
                    return true;
                }
                Player target;
                if (args.length >= 3) {
                    if (!sender.hasPermission("prisonyfy.dw.admin")) {
                        plugin.texts().send(sender, "no-permission");
                        return true;
                    }
                    target = Bukkit.getPlayerExact(args[2]);
                } else {
                    target = sender instanceof Player p ? p : null;
                }
                if (target == null) {
                    lang.send(sender, "no-player");
                    return true;
                }
                String id = args[1].toLowerCase(Locale.ROOT);
                if (!sender.hasPermission("prisonyfy.dw.admin") && !file.yaml().getStringList("settings.public").contains(id)) {
                    plugin.texts().send(sender, "no-permission");
                    return true;
                }
                if (!open(target, id)) {
                    lang.send(sender, "unknown", "dialog", id);
                }
            }
            default -> lang.send(sender, "usage");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(List.of("open", "list", "reload"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("open")) {
            ConfigurationSection d = file.yaml().getConfigurationSection("dialogs");
            if (d != null) {
                for (String k : d.getKeys(false)) {
                    if (sender.hasPermission("prisonyfy.dw.admin") || file.yaml().getStringList("settings.public").contains(k)) {
                        out.add(k);
                    }
                }
            }
        } else if (args.length == 3 && args[0].equalsIgnoreCase("open") && sender.hasPermission("prisonyfy.dw.admin")) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                out.add(p.getName());
            }
        }
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(last));
        return out;
    }
}
