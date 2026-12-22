package dev.tearsmilk.prisonyfy.cases;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.EconomyModule;
import dev.tearsmilk.prisonyfy.economy.Lang;
import dev.tearsmilk.prisonyfy.groups.GroupDef;
import dev.tearsmilk.prisonyfy.groups.GroupsModule;
import dev.tearsmilk.prisonyfy.hud.Fx;
import dev.tearsmilk.prisonyfy.kits.KitsModule;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

public final class CasesModule implements Module, Listener, TabExecutor {

    private record Reward(String id, String display, Material icon, int amount, boolean glow, int weight, boolean rare,
                          String type, String value, String time, String permission, Reward fallback) {
    }

    private record Case(String id, String display, Material icon, int slot, long price, List<String> description,
                        List<Reward> rewards) {
        int total() {
            int t = 0;
            for (Reward r : rewards) {
                t += r.weight();
            }
            return t;
        }
    }

    private enum View { PREVIEW }

    private static final class Holder implements InventoryHolder {
        final View view;
        final String caseId;
        Inventory inv;

        Holder(View view, String caseId) {
            this.view = view;
            this.caseId = caseId;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inv;
        }
    }

    private static final class Roll {
        final Player player;
        final Case kase;
        final List<Reward> strip;
        final Reward win;
        final String block;
        final Location base;
        ItemDisplay item;
        TextDisplay label;
        int pos;
        int ticks;
        BukkitTask task;
        BukkitTask fx;
        boolean done;
        boolean cleaned;

        Roll(Player player, Case kase, List<Reward> strip, Reward win, String block, Location base) {
            this.player = player;
            this.kase = kase;
            this.strip = strip;
            this.win = win;
            this.block = block;
            this.base = base;
        }
    }

    private static final int STEPS = 30;

    private final PrisonyfyPlugin plugin;
    private final Map<String, Case> cases = new LinkedHashMap<>();
    private final Map<UUID, Roll> rolls = new HashMap<>();
    private final Map<String, String> blocks = new LinkedHashMap<>();
    private final Map<String, List<Entity>> holos = new HashMap<>();
    private final Map<String, Float> yaws = new HashMap<>();
    private NamespacedKey holoKey;
    private BukkitTask tickTask;
    private int spin;
    private boolean stopping;
    private ConfigFile file;
    private Lang lang;

    public CasesModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "cases";
    }

    @Override
    public void enable() throws Exception {
        file = new ConfigFile(plugin, "cases.yml");
        lang = new Lang(plugin, file);
        plugin.db().schema("CREATE TABLE IF NOT EXISTS case_keys (uuid TEXT NOT NULL, case_id TEXT NOT NULL, amount INTEGER NOT NULL, PRIMARY KEY (uuid, case_id))");
        plugin.db().schema("CREATE TABLE IF NOT EXISTS case_blocks (world TEXT NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL, case_id TEXT NOT NULL, PRIMARY KEY (world, x, y, z))");
        holoKey = new NamespacedKey("blockyfy", "case_holo");
        load();
        blocks.clear();
        try {
            plugin.db().update("ALTER TABLE case_blocks ADD COLUMN yaw REAL NOT NULL DEFAULT 0");
        } catch (Exception ignored) {
        }
        yaws.clear();
        plugin.db().query("SELECT world, x, y, z, case_id, yaw FROM case_blocks", rs -> {
            String bk = rs.getString(1) + ";" + rs.getInt(2) + ";" + rs.getInt(3) + ";" + rs.getInt(4);
            blocks.put(bk, rs.getString(5));
            yaws.put(bk, rs.getFloat(6));
            return null;
        });
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) {
                if (e.getPersistentDataContainer().has(holoKey)) {
                    e.remove();
                }
            }
        }
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.bind("case", this);
        respawnAll();
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    @Override
    public void reload() {
        file.load();
        load();
        respawnAll();
    }

    @Override
    public void disable() {
        if (tickTask != null) {
            tickTask.cancel();
        }
        stopping = true;
        for (Roll r : List.copyOf(rolls.values())) {
            finish(r);
            cleanup(r);
        }
        for (String k : List.copyOf(holos.keySet())) {
            despawn(k);
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Holder) {
                p.closeInventory();
            }
        }
        HandlerList.unregisterAll(this);
    }

    @Override
    public void moved(UUID from, UUID to) {
        Roll r = rolls.remove(from);
        if (r != null) {
            rolls.put(to, r);
        }
    }

    private void load() {
        cases.clear();
        ConfigurationSection root = file.yaml().getConfigurationSection("cases");
        if (root == null) {
            return;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection c = root.getConfigurationSection(id);
            if (c == null) {
                continue;
            }
            List<Reward> rewards = new ArrayList<>();
            ConfigurationSection rs = c.getConfigurationSection("rewards");
            if (rs != null) {
                for (String rid : rs.getKeys(false)) {
                    ConfigurationSection r = rs.getConfigurationSection(rid);
                    Reward reward = r == null ? null : reward(id, rid, r);
                    if (reward != null && reward.weight() > 0) {
                        rewards.add(reward);
                    }
                }
            }
            if (rewards.isEmpty()) {
                plugin.getLogger().warning("Кейс " + id + " без наград, пропущен");
                continue;
            }
            String key = id.toLowerCase(Locale.ROOT);
            cases.put(key, new Case(key, c.getString("display", id), material(c.getString("icon"), Material.CHEST),
                    c.getInt("slot", -1), Math.max(0, c.getLong("price", 0)), c.getStringList("description"), rewards));
        }
    }

    private Reward reward(String caseId, String id, ConfigurationSection r) {
        String type = r.getString("type", "sapphires").toLowerCase(Locale.ROOT);
        if (!List.of("sapphires", "group", "kit", "command").contains(type)) {
            plugin.getLogger().warning("Кейс " + caseId + ": награда " + id + " с неизвестным типом " + type);
            return null;
        }
        Reward fallback = null;
        ConfigurationSection f = r.getConfigurationSection("fallback");
        if (f != null) {
            fallback = reward(caseId, id + ".fallback", f);
        }
        return new Reward(id, r.getString("display", id), material(r.getString("icon"), Material.PAPER),
                Math.max(1, Math.min(64, r.getInt("amount", 1))), r.getBoolean("glow", false), r.getInt("weight", 1),
                r.getBoolean("rare", false), type, r.getString("value", ""), r.getString("time", ""), r.getString("permission", ""), fallback);
    }

    private static Material material(String name, Material def) {
        Material m = name == null ? null : Material.matchMaterial(name);
        return m == null || !m.isItem() || m.isAir() ? def : m;
    }

    public int keys(UUID id, String caseId) {
        try {
            Integer n = plugin.db().first("SELECT amount FROM case_keys WHERE uuid = ? AND case_id = ?",
                    rs -> rs.getInt(1), id.toString(), caseId);
            return n == null ? 0 : n;
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Ключи кейсов: " + e.getMessage());
            return 0;
        }
    }

    public void addKeys(UUID id, String caseId, int delta) {
        int now = Math.max(0, keys(id, caseId) + delta);
        try {
            if (now == 0) {
                plugin.db().update("DELETE FROM case_keys WHERE uuid = ? AND case_id = ?", id.toString(), caseId);
            } else {
                plugin.db().update("INSERT OR REPLACE INTO case_keys (uuid, case_id, amount) VALUES (?, ?, ?)",
                        id.toString(), caseId, now);
            }
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Ключи кейсов: " + e.getMessage());
        }
    }

    private Holder holder(View view, String caseId, int size, Component title) {
        Holder h = new Holder(view, caseId);
        h.inv = Bukkit.createInventory(h, size, title);
        ItemStack pane = pane(file.yaml().getString("gui.fill", "BLACK_STAINED_GLASS_PANE"));
        if (pane != null) {
            for (int i = 0; i < size; i++) {
                h.inv.setItem(i, pane);
            }
        }
        return h;
    }

    private ItemStack pane(String material) {
        Material m = material == null ? null : Material.matchMaterial(material);
        if (m == null || m.isAir()) {
            return null;
        }
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Component.empty());
        meta.setHideTooltip(true);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack item(Material m, int amount, String name, List<String> lore, boolean glow, String... vars) {
        ItemStack it = new ItemStack(m, amount);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Fx.item(Fx.fill(name, vars)));
        List<Component> l = new ArrayList<>();
        for (String s : lore) {
            l.add(Fx.item(Fx.fill(s, vars)));
        }
        meta.lore(l);
        if (glow) {
            meta.setEnchantmentGlintOverride(true);
        }
        meta.addItemFlags(org.bukkit.inventory.ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    private void openPreview(Player p, Case c) {
        int size = Math.min(54, Math.max(27, ((c.rewards().size() + 8) / 9 + 2) * 9));
        Holder h = holder(View.PREVIEW, c.id(), size,
                Fx.item(Fx.fill(file.yaml().getString("preview.title", "<case>"), "case", c.display())));
        int total = c.total();
        int slot = 10;
        for (Reward r : c.rewards()) {
            if (slot % 9 == 8) {
                slot += 2;
            }
            if (slot >= size - 9) {
                break;
            }
            List<String> lore = new ArrayList<>(file.yaml().getStringList("preview.lore"));
            if (r.fallback() != null) {
                lore.addAll(file.yaml().getStringList("preview.lore-fallback"));
            }
            h.inv.setItem(slot++, item(r.icon(), r.amount(), r.display(), lore, r.glow(),
                    "chance", chance(r.weight(), total),
                    "fallback", r.fallback() == null ? "" : r.fallback().display()));
        }
        h.inv.setItem(size - 5, item(material(file.yaml().getString("preview.back.material"), Material.ARROW), 1,
                file.yaml().getString("preview.back.name", "Назад"), List.of(), false));
        p.openInventory(h.inv);
    }

    private static String chance(int w, int total) {
        double v = total <= 0 ? 0 : w * 100.0 / total;
        String s = v >= 10 || v == Math.floor(v) ? String.format(Locale.ROOT, "%.0f", v) : String.format(Locale.ROOT, "%.1f", v);
        return s + "%";
    }

    private Reward pick(Case c) {
        int t = ThreadLocalRandom.current().nextInt(c.total());
        for (Reward r : c.rewards()) {
            t -= r.weight();
            if (t < 0) {
                return r;
            }
        }
        return c.rewards().get(c.rewards().size() - 1);
    }

    private Roll busy(String block) {
        for (Roll r : rolls.values()) {
            if (r.block.equals(block)) {
                return r;
            }
        }
        return null;
    }

    private void tryOpen(Player p, Case c, String block) {
        if (rolls.containsKey(p.getUniqueId())) {
            lang.actionbar(p, "already-opening");
            return;
        }
        Roll other = busy(block);
        if (other != null) {
            lang.fail(p, "busy", "player", other.player.getName(), "case", c.display());
            return;
        }
        Location l = loc(block);
        if (l == null) {
            return;
        }
        if (keys(p.getUniqueId(), c.id()) > 0) {
            addKeys(p.getUniqueId(), c.id(), -1);
        } else if (c.price() > 0) {
            EconomyModule eco = plugin.module(EconomyModule.class);
            if (eco == null || eco.sapphires() == null || !eco.sapphires().take(p.getUniqueId(), c.price())) {
                lang.fail(p, "no-money", "price", String.valueOf(c.price()), "case", c.display());
                return;
            }
        } else {
            lang.fail(p, "no-keys", "case", c.display());
            return;
        }
        start(p, c, block, l);
    }

    private ConfigurationSection anim() {
        ConfigurationSection a = file.yaml().getConfigurationSection("animation");
        return a == null ? file.yaml().createSection("animation") : a;
    }

    private static Particle particle(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        try {
            Particle pt = Particle.valueOf(name.toUpperCase(Locale.ROOT));
            return pt.getDataType() == Void.class ? pt : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void sound(Location at, String key, float pitch) {
        String s = file.yaml().getString("sounds." + key);
        if (s != null && !s.isEmpty() && at.getWorld() != null) {
            at.getWorld().playSound(at, s, org.bukkit.SoundCategory.BLOCKS, 1f, pitch);
        }
    }

    private void lid(String block, boolean open) {
        Location l = loc(block);
        if (l == null || !l.isChunkLoaded()) {
            return;
        }
        if (l.getBlock().getState() instanceof org.bukkit.block.Lidded lid) {
            if (open) {
                lid.open();
            } else {
                lid.close();
            }
        }
    }

    private ItemStack icon(Reward r) {
        ItemStack it = new ItemStack(r.icon());
        ItemMeta meta = it.getItemMeta();
        meta.setEnchantmentGlintOverride(r.glow() || r.rare());
        it.setItemMeta(meta);
        return it;
    }

    private Transformation pose(float rise, float angle, float scale) {
        return new Transformation(new Vector3f(0, rise, 0), new AxisAngle4f((float) Math.toRadians(angle), 0, 1, 0),
                new Vector3f(scale, scale, scale), new AxisAngle4f());
    }

    private void start(Player p, Case c, String block, Location l) {
        Reward win = pick(c);
        List<Reward> strip = new ArrayList<>();
        for (int i = 0; i <= STEPS; i++) {
            strip.add(pick(c));
        }
        strip.set(STEPS, win);
        Location base = l.clone().add(0.5, 1.0, 0.5);
        Roll r = new Roll(p, c, strip, win, block, base);
        rolls.put(p.getUniqueId(), r);
        List<Entity> list = holos.get(block);
        if (list != null) {
            for (Entity e : list) {
                if (e instanceof ItemDisplay) {
                    e.remove();
                } else if (e instanceof TextDisplay td) {
                    td.text(lang.get("opening", "player", p.getName(), "case", c.display()));
                    Transformation tr = td.getTransformation();
                    td.setInterpolationDelay(0);
                    td.setInterpolationDuration(10);
                    td.setTransformation(new Transformation(new Vector3f(0, (float) anim().getDouble("text-lift", 1.45), 0),
                            tr.getLeftRotation(), tr.getScale(), tr.getRightRotation()));
                }
            }
        }
        lid(block, true);
        sound(base, "open", 1f);
        float scale = (float) anim().getDouble("item-scale", 0.8);
        r.item = l.getWorld().spawn(base.clone().add(0, 0.1, 0), ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setItemStack(icon(strip.get(0)));
            d.setBillboard(Display.Billboard.FIXED);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(pose(0, 0, 0.05f));
            d.getPersistentDataContainer().set(holoKey, PersistentDataType.STRING, block);
        });
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (r.item != null && r.item.isValid() && !r.done) {
                r.item.setInterpolationDelay(0);
                r.item.setInterpolationDuration(6);
                r.item.setTransformation(pose(0.15f, 0, scale));
            }
        }, 2L);
        Particle spiral = particle(anim().getString("spiral", "END_ROD"));
        Particle spiral2 = particle(anim().getString("spiral-2", "WITCH"));
        r.fx = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (r.done) {
                return;
            }
            r.ticks++;
            double radius = 0.75;
            double y = 0.1 + Math.min(1.2, r.ticks * 0.015);
            for (int i = 0; i < 2; i++) {
                double a = r.ticks * 0.45 + i * Math.PI;
                Location at = base.clone().add(Math.cos(a) * radius, y, Math.sin(a) * radius);
                if (spiral != null && r.ticks % 3 == 0) {
                    at.getWorld().spawnParticle(spiral, at, 1, 0, 0, 0, 0);
                }
                if (spiral2 != null && r.ticks % 2 == 1) {
                    at.getWorld().spawnParticle(spiral2, at, 1, 0, 0, 0, 0);
                }
            }
        }, 1L, 1L);
        step(r);
    }

    private void step(Roll r) {
        if (r.done) {
            return;
        }
        if (r.pos >= STEPS) {
            finish(r);
            return;
        }
        double t = r.pos / (double) STEPS;
        long delay = 1 + Math.round(Math.pow(t, 2.5) * 9);
        float scale = (float) anim().getDouble("item-scale", 0.8);
        r.task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (r.done) {
                return;
            }
            r.pos++;
            double nt = r.pos / (double) STEPS;
            if (r.item != null && r.item.isValid()) {
                r.item.setItemStack(icon(r.strip.get(r.pos)));
                r.item.setInterpolationDelay(0);
                r.item.setInterpolationDuration((int) delay);
                r.item.setTransformation(pose((float) (0.15 + nt * 0.75), r.pos * 45f, scale));
            }
            sound(r.base, "tick", (float) (0.7 + nt * 1.1));
            step(r);
        }, delay);
    }

    private void finish(Roll r) {
        if (r.done) {
            return;
        }
        r.done = true;
        if (r.task != null) {
            r.task.cancel();
        }
        if (r.fx != null) {
            r.fx.cancel();
        }
        Reward got = grant(r.player, r.win);
        boolean rare = r.win.rare() || got.rare();
        float scale = (float) anim().getDouble("win-scale", 1.15);
        if (r.item != null && r.item.isValid()) {
            r.item.setItemStack(icon(r.win));
            r.item.setInterpolationDelay(0);
            r.item.setInterpolationDuration(8);
            r.item.setTransformation(pose(0.95f, STEPS * 45f + 360f, scale));
        }
        Location top = r.base.clone().add(0, 1.0, 0);
        if (r.base.getWorld() != null && r.base.isChunkLoaded()) {
            List<Entity> hl = holos.get(r.block);
            if (hl != null) {
                for (Entity e : hl) {
                    if (e instanceof TextDisplay td && td.isValid()) {
                        td.text(lang.get("win-label", "player", r.player.getName(), "reward", got.display()));
                    }
                }
            }
            Particle burst = particle(anim().getString("burst", "TOTEM_OF_UNDYING"));
            Particle burst2 = particle(anim().getString(rare ? "burst-rare" : "burst-2", rare ? "FIREWORK" : "HAPPY_VILLAGER"));
            if (burst != null) {
                top.getWorld().spawnParticle(burst, top, rare ? 80 : 30, 0.3, 0.3, 0.3, rare ? 0.5 : 0.3);
            }
            if (burst2 != null) {
                top.getWorld().spawnParticle(burst2, top, rare ? 80 : 25, 0.4, 0.4, 0.4, rare ? 0.25 : 0.05);
            }
            sound(top, rare ? "rare" : "win", 1f);
            if (rare) {
                sound(top, "rare-2", 1f);
            }
        }
        if (r.player.isOnline()) {
            lang.ok(r.player, "won", "case", r.kase.display(), "reward", got.display());
            dev.tearsmilk.prisonyfy.pass.QuestsModule quests = plugin.module(dev.tearsmilk.prisonyfy.pass.QuestsModule.class);
            if (quests != null) {
                quests.progress(r.player, "case", r.kase.id(), 1);
            }
        }
        if (r.win.rare()) {
            Bukkit.broadcast(lang.get("broadcast", "player", r.player.getName(), "case", r.kase.display(), "reward", got.display()));
        }
        plugin.getLogger().info("Кейс " + r.kase.id() + ": " + r.player.getName() + " получил " + got.id());
        if (!stopping) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> cleanup(r), anim().getLong("show-ticks", 60));
        }
    }

    private void cleanup(Roll r) {
        if (r.cleaned) {
            return;
        }
        r.cleaned = true;
        if (r.item != null) {
            r.item.remove();
        }
        if (r.label != null) {
            r.label.remove();
        }
        rolls.remove(r.player.getUniqueId());
        lid(r.block, false);
        if (r.base.isChunkLoaded()) {
            sound(r.base, "close", 1f);
        }
        if (blocks.containsKey(r.block) && !stopping) {
            spawn(r.block);
        }
    }

    private Reward grant(Player p, Reward r) {
        if (!r.permission().isBlank() && r.fallback() != null && p.hasPermission(r.permission())) {
            if (p.isOnline()) {
                lang.send(p, "already-group", "reward", r.display(), "fallback", r.fallback().display());
            }
            return grant(p, r.fallback());
        }
        try {
            switch (r.type()) {
                case "sapphires" -> {
                    EconomyModule eco = plugin.module(EconomyModule.class);
                    if (eco != null && eco.sapphires() != null) {
                        eco.sapphires().add(p.getUniqueId(), parseLong(r.value(), r.amount()));
                    }
                }
                case "group" -> {
                    if (hasGroup(p, r.value()) && r.fallback() != null) {
                        if (p.isOnline()) {
                            lang.send(p, "already-group", "reward", r.display(), "fallback", r.fallback().display());
                        }
                        return grant(p, r.fallback());
                    }
                    String cmd = "group add " + p.getName() + " " + r.value() + (r.time().isBlank() ? "" : " " + r.time());
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                }
                case "kit" -> {
                    KitsModule kits = plugin.module(KitsModule.class);
                    if (kits == null || !kits.giveFree(p, r.value())) {
                        plugin.getLogger().warning("Кейс: кит " + r.value() + " не выдан " + p.getName());
                    }
                }
                case "command" -> {
                    for (String c : r.value().split(";")) {
                        String cmd = c.trim().replace("<player>", p.getName()).replace("<uuid>", p.getUniqueId().toString());
                        if (!cmd.isEmpty()) {
                            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.startsWith("/") ? cmd.substring(1) : cmd);
                        }
                    }
                }
                default -> {
                }
            }
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Кейс: награда " + r.id() + " для " + p.getName() + ": " + e.getMessage(), e);
        }
        return r;
    }

    private static long parseLong(String s, long def) {
        try {
            return Long.parseLong(s.trim());
        } catch (RuntimeException e) {
            return def;
        }
    }

    private boolean hasGroup(Player p, String group) {
        GroupsModule g = plugin.module(GroupsModule.class);
        GroupDef target = g == null ? null : g.group(group);
        if (target == null) {
            return false;
        }
        for (GroupsModule.Membership m : g.memberships(p)) {
            GroupDef d = g.group(m.group());
            if (m.expiresAt() == null && d != null && d.weight() >= target.weight()) {
                return true;
            }
        }
        return p.hasPermission("prisonyfy.admin") && g.weight(p) >= target.weight();
    }


    private static String key(Block b) {
        return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
    }

    private static Location loc(String k) {
        String[] p = k.split(";");
        World w = Bukkit.getWorld(p[0]);
        return w == null ? null : new Location(w, Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]));
    }

    private Case caseAt(Block b) {
        String id = b == null ? null : blocks.get(key(b));
        return id == null ? null : cases.get(id);
    }

    private void respawnAll() {
        for (String k : List.copyOf(holos.keySet())) {
            despawn(k);
        }
        for (String k : blocks.keySet()) {
            spawn(k);
        }
    }

    private void despawn(String k) {
        List<Entity> list = holos.remove(k);
        if (list != null) {
            for (Entity e : list) {
                e.remove();
            }
        }
    }

    private void spawn(String k) {
        if (busy(k) != null) {
            return;
        }
        despawn(k);
        Location l = loc(k);
        Case c = cases.get(blocks.get(k));
        if (l == null || c == null || !l.isChunkLoaded()) {
            return;
        }
        ConfigurationSection h = file.yaml().getConfigurationSection("hologram");
        if (h == null || !h.getBoolean("enabled", true)) {
            return;
        }
        List<Entity> list = new ArrayList<>();
        Location base = l.clone().add(0.5, 1, 0.5);
        List<String> lines = new ArrayList<>();
        for (String line : h.getStringList("lines")) {
            if (line.contains("<description>")) {
                for (String d : c.description()) {
                    lines.add(line.replace("<description>", d));
                }
            } else {
                lines.add(Fx.fill(line, "case", c.display(), "price", String.valueOf(c.price())));
            }
        }
        if (c.price() > 0) {
            for (String line : h.getStringList("lines-price")) {
                lines.add(Fx.fill(line, "case", c.display(), "price", String.valueOf(c.price())));
            }
        }
        int bg = (int) Long.parseLong(h.getString("background", "70000000"), 16);
        float scale = (float) h.getDouble("scale", 1.0);
        Display.Billboard bb = billboard(h.getString("billboard", "fixed"));
        float yaw = yaws.getOrDefault(k, 0f);
        Component text = Fx.parse(String.join("\n", lines));
        boolean both = bb == Display.Billboard.FIXED && h.getBoolean("double-sided", true);
        for (int side = 0; side < (both ? 2 : 1); side++) {
            Location at = base.clone().add(0, h.getDouble("height", 0.35), 0);
            at.setYaw(yaw + side * 180f);
            at.setPitch(0f);
            if (both) {
                at.add(at.getDirection().multiply(-0.02));
            }
            list.add(l.getWorld().spawn(at, TextDisplay.class, td -> {
                td.setPersistent(false);
                td.text(text);
                td.setBillboard(bb);
                td.setAlignment(TextDisplay.TextAlignment.CENTER);
                td.setLineWidth(h.getInt("line-width", 300));
                td.setShadowed(h.getBoolean("shadow", true));
                td.setBackgroundColor(Color.fromARGB(bg));
                td.setViewRange(h.getInt("view-range", 32) / 64f);
                td.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(scale, scale, scale), new AxisAngle4f()));
                td.getPersistentDataContainer().set(holoKey, PersistentDataType.STRING, k);
            }));
        }
        if (h.getBoolean("icon.enabled", true)) {
            float is = (float) h.getDouble("icon.scale", 0.7);
            ItemStack icon = new ItemStack(c.icon());
            ItemMeta meta = icon.getItemMeta();
            meta.setEnchantmentGlintOverride(h.getBoolean("icon.glow", true));
            icon.setItemMeta(meta);
            list.add(l.getWorld().spawn(base.clone().add(0, h.getDouble("icon.height", 1.75), 0), ItemDisplay.class, d -> {
                d.setPersistent(false);
                d.setItemStack(icon);
                d.setBillboard(h.getBoolean("icon.spin", true) ? Display.Billboard.FIXED : Display.Billboard.VERTICAL);
                d.setViewRange(h.getInt("view-range", 32) / 64f);
                d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(is, is, is), new AxisAngle4f()));
                d.getPersistentDataContainer().set(holoKey, PersistentDataType.STRING, k);
            }));
        }
        holos.put(k, list);
    }

    private static Display.Billboard billboard(String name) {
        try {
            return Display.Billboard.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return Display.Billboard.FIXED;
        }
    }

    private void tick() {
        spin++;
        ConfigurationSection h = file.yaml().getConfigurationSection("hologram");
        boolean rotate = h != null && h.getBoolean("icon.spin", true);
        float is = h == null ? 0.7f : (float) h.getDouble("icon.scale", 0.7);
        for (Map.Entry<String, String> en : blocks.entrySet()) {
            String k = en.getKey();
            if (busy(k) != null) {
                continue;
            }
            List<Entity> list = holos.get(k);
            boolean ok = list != null && !list.isEmpty();
            if (ok) {
                for (Entity e : list) {
                    if (!e.isValid()) {
                        ok = false;
                        break;
                    }
                }
            }
            if (!ok) {
                Location l = loc(k);
                if (l != null && l.isChunkLoaded()) {
                    spawn(k);
                    list = holos.get(k);
                }
            }
            if (rotate && list != null) {
                for (Entity e : list) {
                    if (e instanceof ItemDisplay d) {
                        d.setInterpolationDelay(0);
                        d.setInterpolationDuration(20);
                        d.setTransformation(new Transformation(new Vector3f(),
                                new AxisAngle4f((float) Math.toRadians((spin % 4) * 90.0), 0, 1, 0),
                                new Vector3f(is, is, is), new AxisAngle4f()));
                    }
                }
            }
        }
        double near = file.yaml().getDouble("near-radius", 4);
        if (near <= 0 || blocks.isEmpty()) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (rolls.containsKey(p.getUniqueId())) {
                continue;
            }
            Location pl = p.getLocation();
            Case best = null;
            double bd = near * near;
            for (Map.Entry<String, String> en : blocks.entrySet()) {
                Location l = loc(en.getKey());
                if (l == null || l.getWorld() != pl.getWorld()) {
                    continue;
                }
                double d = l.add(0.5, 0.5, 0.5).distanceSquared(pl);
                if (d <= bd && cases.containsKey(en.getValue())) {
                    bd = d;
                    best = cases.get(en.getValue());
                }
            }
            if (best != null) {
                lang.actionbar(p, "near", "case", best.display(), "keys", String.valueOf(keys(p.getUniqueId(), best.id())));
            }
        }
    }

    @EventHandler(ignoreCancelled = false)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getClickedBlock() == null || (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.LEFT_CLICK_BLOCK)) {
            return;
        }
        Case c = caseAt(e.getClickedBlock());
        if (c == null) {
            return;
        }
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player p = e.getPlayer();
        if (!p.hasPermission("prisonyfy.case")) {
            lang.noPermission(p);
            return;
        }
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            tryOpen(p, c, key(e.getClickedBlock()));
        } else {
            openPreview(p, c);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (blocks.containsKey(key(e.getBlock()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> blocks.containsKey(key(b)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> blocks.containsKey(key(b)));
    }

    @EventHandler
    public void onChunk(ChunkLoadEvent e) {
        String w = e.getWorld().getName();
        int cx = e.getChunk().getX();
        int cz = e.getChunk().getZ();
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (String k : blocks.keySet()) {
                String[] p = k.split(";");
                if (p[0].equals(w) && (Integer.parseInt(p[1]) >> 4) == cx && (Integer.parseInt(p[3]) >> 4) == cz) {
                    spawn(k);
                }
            }
        });
    }

    private Block standing(Player p) {
        Block b = p.getLocation().subtract(0, 0.1, 0).getBlock();
        if (b.getType().isAir()) {
            b = p.getLocation().subtract(0, 0.6, 0).getBlock();
        }
        return b.getType().isAir() ? null : b;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder h) || !(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        e.setCancelled(true);
        if (e.getClickedInventory() != e.getView().getTopInventory()) {
            return;
        }
        int slot = e.getSlot();
        switch (h.view) {
            case PREVIEW -> {
                if (slot == h.inv.getSize() - 5) {
                    p.closeInventory();
                }
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Holder) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Roll r = rolls.get(e.getPlayer().getUniqueId());
        if (r != null) {
            finish(r);
        }
    }

    private OfflinePlayer target(String name) {
        Player p = Bukkit.getPlayerExact(name);
        if (p != null) {
            return p;
        }
        return Bukkit.getOfflinePlayerIfCached(name);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        String sub = args.length == 0 ? "keys" : args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("keys")) {
            OfflinePlayer t = args.length > 1 && sender.hasPermission("prisonyfy.case.admin") ? target(args[1])
                    : sender instanceof Player p ? p : null;
            if (t == null) {
                if (args.length > 1) {
                    lang.playerNotFound(sender, args[1]);
                } else {
                    lang.onlyPlayers(sender);
                }
                return true;
            }
            lang.send(sender, "keys-header", "player", t.getName() == null ? "?" : t.getName());
            for (Case c : cases.values()) {
                lang.send(sender, "keys-line", "case", c.display(), "amount", String.valueOf(keys(t.getUniqueId(), c.id())));
            }
            return true;
        }
        if (!sender.hasPermission("prisonyfy.case.admin")) {
            lang.noPermission(sender);
            return true;
        }
        if (sub.equals("reload")) {
            reload();
            lang.ok(sender, "reloaded");
            return true;
        }
        if (sub.equals("list")) {
            if (blocks.isEmpty()) {
                lang.send(sender, "list-empty");
                return true;
            }
            lang.send(sender, "list-header");
            for (Map.Entry<String, String> en : blocks.entrySet()) {
                Case c = cases.get(en.getValue());
                lang.send(sender, "list-line", "case", c == null ? en.getValue() : c.display(), "where", en.getKey().replace(";", " "));
            }
            return true;
        }
        if (sub.equals("set") || sub.equals("remove")) {
            if (!(sender instanceof Player p)) {
                lang.onlyPlayers(sender);
                return true;
            }
            Block b = standing(p);
            if (b == null) {
                Block t = p.getTargetBlockExact(5);
                b = t == null || t.getType().isAir() ? null : t;
            }
            if (b == null) {
                lang.fail(p, "no-block");
                return true;
            }
            String k = key(b);
            if (sub.equals("remove")) {
                if (!blocks.containsKey(k)) {
                    Block t = p.getTargetBlockExact(5);
                    if (t != null && blocks.containsKey(key(t))) {
                        k = key(t);
                        b = t;
                    } else {
                        lang.fail(p, "not-case-block");
                        return true;
                    }
                }
                String id = blocks.remove(k);
                despawn(k);
                plugin.db().updateAsync("DELETE FROM case_blocks WHERE world = ? AND x = ? AND y = ? AND z = ?",
                        b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
                Case c = cases.get(id);
                lang.ok(p, "block-removed", "case", c == null ? id : c.display());
                return true;
            }
            if (args.length < 2) {
                lang.send(p, "usage");
                return true;
            }
            Case c = cases.get(args[1].toLowerCase(Locale.ROOT));
            if (c == null) {
                lang.fail(p, "unknown-case", "case", args[1]);
                return true;
            }
            float yaw = (float) ((Math.round(p.getLocation().getYaw() / 90.0) * 90.0 % 360.0 + 360.0) % 360.0);
            blocks.put(k, c.id());
            yaws.put(k, yaw);
            plugin.db().updateAsync("INSERT OR REPLACE INTO case_blocks (world, x, y, z, case_id, yaw) VALUES (?, ?, ?, ?, ?, ?)",
                    b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), c.id(), (double) yaw);
            spawn(k);
            lang.ok(p, "block-set", "case", c.display(), "block", b.getType().getKey().getKey());
            return true;
        }
        if ((sub.equals("give") || sub.equals("take")) && args.length >= 3) {
            OfflinePlayer t = target(args[1]);
            if (t == null) {
                lang.playerNotFound(sender, args[1]);
                return true;
            }
            Case c = cases.get(args[2].toLowerCase(Locale.ROOT));
            if (c == null) {
                lang.fail(sender, "unknown-case", "case", args[2]);
                return true;
            }
            int n = 1;
            if (args.length > 3) {
                n = (int) parseLong(args[3], -1);
                if (n <= 0) {
                    lang.fail(sender, "invalid-amount", "amount", args[3]);
                    return true;
                }
            }
            String name = t.getName() == null ? args[1] : t.getName();
            addKeys(t.getUniqueId(), c.id(), sub.equals("give") ? n : -n);
            String total = String.valueOf(keys(t.getUniqueId(), c.id()));
            lang.ok(sender, sub.equals("give") ? "given" : "taken", "player", name, "case", c.display(),
                    "amount", String.valueOf(n), "total", total);
            if (sub.equals("give") && t.getPlayer() != null && t.getPlayer() != sender) {
                lang.ok(t.getPlayer(), "received", "case", c.display(), "amount", String.valueOf(n), "total", total);
            }
            return true;
        }
        lang.send(sender, "usage");
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        boolean admin = sender.hasPermission("prisonyfy.case.admin");
        if (args.length == 1) {
            return Fx.filter(admin ? List.of("keys", "give", "take", "set", "remove", "list", "reload") : List.of("keys"), args[0]);
        }
        if (!admin) {
            return List.of();
        }
        if (args.length == 2 && !args[0].equalsIgnoreCase("set")) {
            return Fx.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
        }
        if (args.length == 3 && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("take"))) {
            return Fx.filter(cases.keySet(), args[2]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("set")) {
            return Fx.filter(cases.keySet(), args[1]);
        }
        if (args.length == 4) {
            return Fx.filter(List.of("1", "5", "10"), args[3]);
        }
        return List.of();
    }
}
