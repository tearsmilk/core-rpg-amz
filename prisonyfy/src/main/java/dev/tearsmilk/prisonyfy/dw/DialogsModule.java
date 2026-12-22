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
public final class DialogsModule implements Module, TabExecutor, org.bukkit.event.Listener {

    private final PrisonyfyPlugin plugin;
    private ConfigFile file;
    private Lang lang;
    private final org.bukkit.NamespacedKey offsetKey;
    private TextWidth widths;

    public DialogsModule(PrisonyfyPlugin plugin) {
        this.offsetKey = new org.bukkit.NamespacedKey(plugin, "dw_offset");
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
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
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

    private record Pending(java.util.UUID player, List<String> actions, long until) {
    }

    private final Map<String, Pending> pending = new java.util.concurrent.ConcurrentHashMap<>();
    private static final net.kyori.adventure.key.Key CLICK_KEY = net.kyori.adventure.key.Key.key("prisonyfy", "dw");

    private net.kyori.adventure.text.event.ClickEvent click(Player p, List<String> actions) {
        long now = System.currentTimeMillis();
        pending.values().removeIf(x -> x.until() < now);
        String token = java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        pending.put(token, new Pending(p.getUniqueId(), List.copyOf(actions), now + 30 * 60 * 1000L));
        return net.kyori.adventure.text.event.ClickEvent.custom(CLICK_KEY,
                net.kyori.adventure.nbt.api.BinaryTagHolder.binaryTagHolder("\"" + token + "\""));
    }

    @org.bukkit.event.EventHandler
    public void onCustomClick(io.papermc.paper.event.player.PlayerCustomClickEvent e) {
        if (!CLICK_KEY.equals(e.getIdentifier()) || !(e.getCommonConnection() instanceof io.papermc.paper.connection.PlayerGameConnection gc)) {
            return;
        }
        Player p = gc.getPlayer();
        net.kyori.adventure.nbt.api.BinaryTagHolder tag = e.getTag();
        if (tag == null) {
            return;
        }
        String token = tag.string().replace("\"", "").trim();
        Pending pe = pending.get(token);
        if (pe == null || !pe.player().equals(p.getUniqueId())) {
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> run(p, pe.actions()));
    }

    private static int[] rect(Map<?, ?> reg) {
        List<String> r = list(reg, "rect");
        if (r.size() >= 4) {
            return new int[]{Integer.parseInt(r.get(0).trim()), Integer.parseInt(r.get(1).trim()), Integer.parseInt(r.get(2).trim()), Integer.parseInt(r.get(3).trim())};
        }
        List<String> c = list(reg, "cells");
        if (c.size() >= 4) {
            return new int[]{Integer.parseInt(c.get(0).trim()) * 22, Integer.parseInt(c.get(1).trim()) * 22,
                    Integer.parseInt(c.get(2).trim()) * 22, Integer.parseInt(c.get(3).trim()) * 22};
        }
        return null;
    }

    private void openCanvas(Player p, ConfigurationSection d) {
        ConfigurationSection cs = d.getConfigurationSection("canvas");
        int cols = cs.getInt("cols", 18);
        int lines = cs.getInt("lines", 27);
        int tw = 22;
        int th = 9;
        int first = Integer.parseInt(cs.getString("first", "F000"), 16);
        net.kyori.adventure.key.Key tiles = net.kyori.adventure.key.Key.key(cs.getString("font", "shadersfy:dwc"));
        net.kyori.adventure.key.Key sp = fontKey();
        List<Map<?, ?>> regions = cs.getMapList("regions");
        List<int[]> boxes = new ArrayList<>();
        List<net.kyori.adventure.text.format.Style> styles = new ArrayList<>();
        for (Map<?, ?> reg : regions) {
            int[] box = rect(reg);
            if (box == null) {
                continue;
            }
            net.kyori.adventure.text.format.Style.Builder st = net.kyori.adventure.text.format.Style.style();
            List<String> tip = list(reg, "tooltip");
            if (!tip.isEmpty()) {
                st.hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(lines(p, tip)));
            }
            List<String> actions = list(reg, "actions");
            if (!actions.isEmpty()) {
                st.clickEvent(click(p, actions));
            }
            boxes.add(box);
            styles.add(st.build());
        }
        java.util.function.BiFunction<Integer, Integer, Integer> regionAt = (x, y) -> {
            for (int i = 0; i < boxes.size(); i++) {
                int[] b = boxes.get(i);
                if (x >= b[0] && x < b[0] + b[2] && y >= b[1] && y < b[1] + b[3]) {
                    return i;
                }
            }
            return -1;
        };
        Map<Integer, List<Map<?, ?>>> lineTexts = new java.util.HashMap<>();
        for (Map<?, ?> t : cs.getMapList("texts")) {
            lineTexts.computeIfAbsent(num(t, "line", 0), k -> new ArrayList<>()).add(t);
        }
        String neg = "\uf8ff";
        net.kyori.adventure.text.TextComponent.Builder body = Component.text();
        int width = cols * tw;
        for (int i = offset(p); i > 0; i--) {
            body.append(Component.newline());
        }
        for (int line = 0; line < lines; line++) {
            if (line > 0) {
                body.append(Component.newline());
            }
            body.append(Component.text(spaces(1)).font(sp));
            int c = 0;
            while (c < cols) {
                int reg = regionAt.apply(c * tw + tw / 2, line * th + th / 2);
                StringBuilder run = new StringBuilder();
                int c2 = c;
                while (c2 < cols && regionAt.apply(c2 * tw + tw / 2, line * th + th / 2) == reg) {
                    run.append(neg).appendCodePoint(first + line * cols + c2);
                    c2++;
                }
                Component seg = Component.text(run.toString()).font(tiles)
                        .color(net.kyori.adventure.text.format.NamedTextColor.WHITE)
                        .shadowColor(net.kyori.adventure.text.format.ShadowColor.none());
                if (reg >= 0) {
                    seg = seg.style(styles.get(reg).merge(seg.style(), net.kyori.adventure.text.format.Style.Merge.Strategy.ALWAYS));
                }
                body.append(seg);
                c = c2;
            }
            for (Map<?, ?> t : lineTexts.getOrDefault(line, List.of())) {
                Component txt = text(p, str(t, "text"));
                int w = widths.width(txt);
                int x = num(t, "x", 0);
                String align = str(t, "align");
                int start = "center".equals(align) ? x - w / 2 : "right".equals(align) ? x - w : x;
                start = Math.max(0, Math.min(start, width - w));
                int reg = regionAt.apply(start + w / 2, line * th + th / 2);
                if (reg >= 0) {
                    txt = Component.text().style(styles.get(reg)).append(txt).build();
                }
                body.append(Component.text(spaces(start - width - 1)).font(sp));
                body.append(txt);
                body.append(Component.text(spaces(width + 1 - start - w)).font(sp));
            }
        }
        DialogBase base = DialogBase.builder(text(p, d.getString("title", " ")))
                .canCloseWithEscape(true)
                .pause(false)
                .afterAction(DialogBase.DialogAfterAction.NONE)
                .body(List.of(DialogBody.plainMessage(body.build(), Math.min(1024, width + 16))))
                .build();
        Dialog dialog = Dialog.create(f -> f.empty().base(base).type(DialogType.serverLinks(null, 1, 1)));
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
            case "offset" -> {
                if (!(sender instanceof Player p)) {
                    lang.send(sender, "no-player");
                    return true;
                }
                int max = file.yaml().getInt("settings.max-offset", 30);
                if (args.length < 2) {
                    lang.send(p, "offset-info", "offset", String.valueOf(offset(p)), "max", String.valueOf(max));
                    return true;
                }
                int value;
                try {
                    value = Integer.parseInt(args[1]);
                } catch (NumberFormatException e) {
                    lang.send(p, "offset-info", "offset", String.valueOf(offset(p)), "max", String.valueOf(max));
                    return true;
                }
                value = Math.max(0, Math.min(max, value));
                p.getPersistentDataContainer().set(offsetKey, org.bukkit.persistence.PersistentDataType.INTEGER, value);
                lang.ok(p, "offset-set", "offset", String.valueOf(value));
                open(p, file.yaml().getString("settings.offset-preview", "menu"));
            }
            default -> lang.send(sender, "usage");
        }
        return true;
    }

    private int offset(Player p) {
        Integer v = p.getPersistentDataContainer().get(offsetKey, org.bukkit.persistence.PersistentDataType.INTEGER);
        return v == null ? file.yaml().getInt("settings.default-offset", 0) : v;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            out.addAll(List.of("open", "list", "offset", "reload"));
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
