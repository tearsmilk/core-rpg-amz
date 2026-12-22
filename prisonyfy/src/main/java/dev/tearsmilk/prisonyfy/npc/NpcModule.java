package dev.tearsmilk.prisonyfy.npc;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.economy.Lang;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.joml.Matrix4f;

import java.io.File;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@SuppressWarnings("UnstableApiUsage")
public final class NpcModule implements Module, TabExecutor, Listener {

    private static final class Npc {
        final String id;
        Location loc;
        String model;
        float scale;
        String idle;
        String clickAnim;
        List<String> commands;
        String anim;
        boolean animLoop;
        long animStart;
        Interaction hit;
        ItemDisplay[] displays;
        Matrix4f[] last;

        Npc(String id) {
            this.id = id;
        }

        boolean spawned() {
            return displays != null;
        }
    }

    private static final List<String> SUBS = List.of("create", "remove", "list", "models", "anim", "idle", "clickanim",
            "movehere", "rotate", "scale", "cmd", "tp", "reload");

    private final PrisonyfyPlugin plugin;
    private final Map<String, Rig> rigs = new LinkedHashMap<>();
    private final Map<String, Npc> npcs = new LinkedHashMap<>();
    private ConfigFile file;
    private Lang lang;
    private NamespacedKey key;
    private File dataFile;
    private BukkitTask task;
    private long tick;

    public NpcModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "npc";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "npc.yml");
        lang = new Lang(plugin, file);
        key = new NamespacedKey(plugin, "npc");
        dataFile = new File(plugin.getDataFolder(), "npc-data.yml");
        cleanup();
        loadRigs();
        loadData();
        Bukkit.getPluginManager().registerEvents(this, plugin);
        plugin.bind("npc", this);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 1L);
        plugin.getLogger().info("NPC: моделей " + rigs.size() + ", NPC " + npcs.size());
    }

    @Override
    public void reload() {
        file.load();
        for (Npc n : npcs.values()) {
            despawn(n);
        }
        loadRigs();
        loadData();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        if (task != null) {
            task.cancel();
        }
        for (Npc n : npcs.values()) {
            despawn(n);
        }
    }

    private void cleanup() {
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) {
                if (e.getPersistentDataContainer().has(key)) {
                    e.remove();
                }
            }
        }
    }

    private File modelsDir() {
        File dir = new File(plugin.getDataFolder(), file.yaml().getString("settings.models-folder", "npc-models"));
        if (!dir.isDirectory()) {
            dir.mkdirs();
        }
        return dir;
    }

    private java.nio.file.Path packAssets() {
        return plugin.getDataFolder().toPath().resolve(file.yaml().getString("settings.pack-assets", "../Shadersfy/pack/assets/npc")).normalize();
    }

    private void loadRigs() {
        rigs.clear();
        File[] files = modelsDir().listFiles((d, n) -> n.endsWith(".json") || n.endsWith(".bbmodel"));
        if (files == null) {
            return;
        }
        Arrays.sort(files, (a, b) -> Boolean.compare(a.getName().endsWith(".bbmodel"), b.getName().endsWith(".bbmodel")));
        int built = 0;
        for (File f : files) {
            String name = f.getName();
            try {
                Rig rig;
                if (name.endsWith(".bbmodel")) {
                    String id = BbModel.safe(name.substring(0, name.length() - ".bbmodel".length()));
                    rig = BbModel.load(f.toPath(), id, packAssets());
                    built++;
                } else {
                    try (Reader r = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) {
                        rig = new Rig(r);
                    }
                }
                rigs.put(rig.id.toLowerCase(Locale.ROOT), rig);
            } catch (Exception e) {
                plugin.getLogger().warning("NPC: модель " + name + " не загружена: " + e.getMessage());
            }
        }
        String cmd = file.yaml().getString("settings.pack-update-command", "shadersfy update");
        if (built > 0 && cmd != null && !cmd.isBlank()) {
            Bukkit.getScheduler().runTask(plugin, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd));
        }
    }

    private void loadData() {
        npcs.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection sec = y.getConfigurationSection("npcs");
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection s = sec.getConfigurationSection(id);
            World w = s == null ? null : Bukkit.getWorld(s.getString("world", ""));
            if (w == null) {
                continue;
            }
            Npc n = new Npc(id);
            n.loc = new Location(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"), (float) s.getDouble("yaw"), 0f);
            n.model = s.getString("model", "");
            n.scale = (float) s.getDouble("scale", 1.0);
            n.idle = s.getString("idle", "");
            n.clickAnim = s.getString("click-animation", "");
            n.commands = new ArrayList<>(s.getStringList("commands"));
            npcs.put(id, n);
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Npc n : npcs.values()) {
            String p = "npcs." + n.id + ".";
            y.set(p + "world", n.loc.getWorld().getName());
            y.set(p + "x", n.loc.getX());
            y.set(p + "y", n.loc.getY());
            y.set(p + "z", n.loc.getZ());
            y.set(p + "yaw", (double) n.loc.getYaw());
            y.set(p + "model", n.model);
            y.set(p + "scale", (double) n.scale);
            y.set(p + "idle", n.idle);
            y.set(p + "click-animation", n.clickAnim);
            y.set(p + "commands", n.commands);
        }
        try {
            y.save(dataFile);
        } catch (Exception e) {
            plugin.getLogger().warning("NPC: не удалось сохранить: " + e.getMessage());
        }
    }

    private void tick() {
        tick++;
        if (tick % 20 == 0) {
            double view = file.yaml().getDouble("settings.view-distance", 64);
            for (Npc n : npcs.values()) {
                boolean near = n.loc.isChunkLoaded() && nearby(n.loc, view);
                if (near && !n.spawned()) {
                    spawn(n);
                } else if (!near && n.spawned()) {
                    despawn(n);
                } else if (n.spawned() && (n.hit == null || !n.hit.isValid())) {
                    despawn(n);
                }
            }
        }
        int every = Math.max(1, file.yaml().getInt("settings.update-ticks", 2));
        if (tick % every != 0) {
            return;
        }
        for (Npc n : npcs.values()) {
            if (n.spawned()) {
                animate(n, every);
            }
        }
    }

    private boolean nearby(Location loc, double dist) {
        double d2 = dist * dist;
        for (Player p : loc.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(loc) <= d2) {
                return true;
            }
        }
        return false;
    }

    private Matrix4f placement(Npc n) {
        float offset = (float) file.yaml().getDouble("settings.yaw-offset", 180.0);
        return new Matrix4f().rotateY((float) Math.toRadians(offset - n.loc.getYaw())).scale(n.scale);
    }

    private ItemStack boneItem(String model) {
        ItemStack it = ItemStack.of(Material.PAPER);
        it.setData(DataComponentTypes.ITEM_MODEL, Key.key(model));
        return it;
    }

    private void spawn(Npc n) {
        Rig rig = rigs.get(n.model.toLowerCase(Locale.ROOT));
        if (rig == null) {
            return;
        }
        Location base = n.loc.clone();
        base.setYaw(0);
        base.setPitch(0);
        World w = base.getWorld();
        n.displays = new ItemDisplay[rig.bones.size()];
        n.last = new Matrix4f[rig.bones.size()];
        float view = (float) file.yaml().getDouble("settings.view-range", 1.0);
        for (int i = 0; i < rig.bones.size(); i++) {
            Rig.Bone bone = rig.bones.get(i);
            if (bone.model == null || !bone.visible) {
                continue;
            }
            n.displays[i] = w.spawn(base, ItemDisplay.class, d -> {
                d.setPersistent(false);
                d.setItemStack(boneItem(bone.model));
                d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                d.setViewRange(view);
                d.getPersistentDataContainer().set(key, PersistentDataType.STRING, n.id);
            });
        }
        float[] b = rig.bounds;
        float width = Math.max(Math.max(Math.abs(b[0]), Math.abs(b[3])), Math.max(Math.abs(b[2]), Math.abs(b[5]))) * 2f / 16f * n.scale;
        float height = Math.max(0.2f, b[4] / 16f * n.scale);
        n.hit = w.spawn(base, Interaction.class, it -> {
            it.setPersistent(false);
            it.setInteractionWidth((float) Math.max(0.3, Math.min(width, file.yaml().getDouble("settings.max-hitbox", 4.0))));
            it.setInteractionHeight((float) Math.min(height, file.yaml().getDouble("settings.max-hitbox", 4.0)));
            it.setResponsive(true);
            it.getPersistentDataContainer().set(key, PersistentDataType.STRING, n.id);
        });
        if (n.anim == null) {
            n.animStart = System.currentTimeMillis();
        }
        animate(n, 0);
    }

    private void despawn(Npc n) {
        if (n.displays != null) {
            for (ItemDisplay d : n.displays) {
                if (d != null) {
                    d.remove();
                }
            }
        }
        if (n.hit != null) {
            n.hit.remove();
        }
        n.displays = null;
        n.last = null;
        n.hit = null;
    }

    private Rig.Animation current(Npc n, Rig rig, long now) {
        Rig.Animation a = n.anim == null ? null : rig.animations.get(n.anim);
        if (a != null && !n.animLoop && !a.hold() && (now - n.animStart) / 1000f > a.length()) {
            n.anim = null;
            n.animStart = now;
            a = null;
        }
        if (a == null) {
            a = n.idle == null || n.idle.isEmpty() ? null : rig.animations.get(n.idle);
        }
        return a;
    }

    private void animate(Npc n, int interp) {
        Rig rig = rigs.get(n.model.toLowerCase(Locale.ROOT));
        if (rig == null || n.displays == null) {
            return;
        }
        long now = System.currentTimeMillis();
        Rig.Animation a = current(n, rig, now);
        float t = (now - n.animStart) / 1000f;
        if (a != null) {
            boolean loop = n.anim == null || n.animLoop || a.loop();
            if (a.length() > 0) {
                if (loop) {
                    t = t % a.length();
                } else {
                    t = Math.min(t, a.length());
                }
            } else {
                t = 0;
            }
        }
        Matrix4f[] pose = rig.pose(a, t);
        Matrix4f place = placement(n);
        for (int i = 0; i < n.displays.length; i++) {
            ItemDisplay d = n.displays[i];
            if (d == null || !d.isValid()) {
                continue;
            }
            Matrix4f m = rig.display(pose[i], rig.bones.get(i), place);
            if (n.last[i] != null && n.last[i].equals(m, 1.0e-4f)) {
                continue;
            }
            n.last[i] = m;
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(interp);
            d.setTransformationMatrix(m);
        }
    }

    public boolean play(String id, String animation, boolean loop) {
        Npc n = npcs.get(id);
        if (n == null) {
            return false;
        }
        Rig rig = rigs.get(n.model.toLowerCase(Locale.ROOT));
        if (rig == null || !rig.animations.containsKey(animation)) {
            return false;
        }
        n.anim = animation;
        n.animLoop = loop;
        n.animStart = System.currentTimeMillis();
        return true;
    }

    @EventHandler
    public void onClick(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !(e.getRightClicked() instanceof Interaction it)) {
            return;
        }
        String id = it.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        Npc n = id == null ? null : npcs.get(id);
        if (n == null) {
            return;
        }
        e.setCancelled(true);
        if (n.clickAnim != null && !n.clickAnim.isEmpty()) {
            play(n.id, n.clickAnim, false);
        }
        Player p = e.getPlayer();
        for (String cmd : n.commands) {
            String c = cmd.replace("{player}", p.getName());
            if (c.startsWith("[player] ")) {
                p.performCommand(c.substring(9));
            } else {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.startsWith("[console] ") ? c.substring(10) : c);
            }
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.npc.admin")) {
            plugin.texts().send(sender, "no-permission");
            return true;
        }
        if (args.length == 0) {
            lang.send(sender, "help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                reload();
                lang.ok(sender, "reloaded", "models", String.valueOf(rigs.size()), "count", String.valueOf(npcs.size()));
            }
            case "models" -> {
                lang.send(sender, "models-header");
                for (Rig r : rigs.values()) {
                    lang.send(sender, "models-line", "model", r.id, "anims", String.join(", ", r.animations.keySet()));
                }
            }
            case "list" -> {
                lang.send(sender, "list-header");
                for (Npc n : npcs.values()) {
                    lang.send(sender, "list-line", "id", n.id, "model", n.model, "world", n.loc.getWorld().getName(),
                            "x", String.valueOf(n.loc.getBlockX()), "y", String.valueOf(n.loc.getBlockY()), "z", String.valueOf(n.loc.getBlockZ()));
                }
            }
            case "create" -> {
                if (!(sender instanceof Player p) || args.length < 3) {
                    lang.fail(sender, "help");
                    return true;
                }
                String id = args[1].toLowerCase(Locale.ROOT);
                String model = args[2].toLowerCase(Locale.ROOT);
                if (npcs.containsKey(id)) {
                    lang.fail(sender, "exists", "id", id);
                    return true;
                }
                Rig rig = rigs.get(model);
                if (rig == null) {
                    lang.fail(sender, "no-model", "model", model);
                    return true;
                }
                Npc n = new Npc(id);
                Location l = p.getLocation().clone();
                l.setPitch(0);
                n.loc = l;
                n.model = model;
                n.scale = 1f;
                n.idle = rig.animations.containsKey("idle") ? "idle" : "";
                n.clickAnim = "";
                n.commands = new ArrayList<>();
                npcs.put(id, n);
                save();
                spawn(n);
                lang.ok(sender, "created", "id", id, "model", model);
            }
            default -> {
                if (args.length < 2) {
                    lang.fail(sender, "help");
                    return true;
                }
                Npc n = npcs.get(args[1].toLowerCase(Locale.ROOT));
                if (n == null) {
                    lang.fail(sender, "unknown", "id", args[1]);
                    return true;
                }
                handle(sender, sub, n, args);
            }
        }
        return true;
    }

    private void handle(CommandSender sender, String sub, Npc n, String[] args) {
        Rig rig = rigs.get(n.model.toLowerCase(Locale.ROOT));
        switch (sub) {
            case "remove" -> {
                despawn(n);
                npcs.remove(n.id);
                save();
                lang.ok(sender, "removed", "id", n.id);
            }
            case "anim" -> {
                if (args.length < 3) {
                    lang.fail(sender, "help");
                    return;
                }
                if (args[2].equalsIgnoreCase("stop")) {
                    n.anim = null;
                    n.animStart = System.currentTimeMillis();
                    lang.ok(sender, "anim-stopped", "id", n.id);
                    return;
                }
                boolean loop = args.length > 3 && args[3].equalsIgnoreCase("loop");
                if (!play(n.id, args[2], loop)) {
                    lang.fail(sender, "no-anim", "anim", args[2]);
                    return;
                }
                lang.ok(sender, "anim-played", "id", n.id, "anim", args[2]);
            }
            case "idle", "clickanim" -> {
                if (args.length < 3) {
                    lang.fail(sender, "help");
                    return;
                }
                String a = args[2].equalsIgnoreCase("none") ? "" : args[2];
                if (!a.isEmpty() && (rig == null || !rig.animations.containsKey(a))) {
                    lang.fail(sender, "no-anim", "anim", a);
                    return;
                }
                if (sub.equals("idle")) {
                    n.idle = a;
                    n.animStart = System.currentTimeMillis();
                } else {
                    n.clickAnim = a;
                }
                save();
                lang.ok(sender, "set", "id", n.id);
            }
            case "movehere" -> {
                if (!(sender instanceof Player p)) {
                    return;
                }
                despawn(n);
                Location l = p.getLocation().clone();
                l.setPitch(0);
                n.loc = l;
                save();
                spawn(n);
                lang.ok(sender, "set", "id", n.id);
            }
            case "rotate" -> {
                if (args.length < 3) {
                    lang.fail(sender, "help");
                    return;
                }
                try {
                    n.loc.setYaw(Float.parseFloat(args[2]));
                } catch (NumberFormatException e) {
                    lang.fail(sender, "help");
                    return;
                }
                save();
                if (n.last != null) {
                    Arrays.fill(n.last, null);
                }
                lang.ok(sender, "set", "id", n.id);
            }
            case "scale" -> {
                if (args.length < 3) {
                    lang.fail(sender, "help");
                    return;
                }
                try {
                    n.scale = Math.max(0.05f, Math.min(10f, Float.parseFloat(args[2])));
                } catch (NumberFormatException e) {
                    lang.fail(sender, "help");
                    return;
                }
                save();
                despawn(n);
                spawn(n);
                lang.ok(sender, "set", "id", n.id);
            }
            case "cmd" -> {
                if (args.length < 3) {
                    lang.fail(sender, "help");
                    return;
                }
                if (args[2].equalsIgnoreCase("clear")) {
                    n.commands.clear();
                } else if (args[2].equalsIgnoreCase("add") && args.length > 3) {
                    n.commands.add(String.join(" ", Arrays.copyOfRange(args, 3, args.length)));
                } else {
                    lang.fail(sender, "help");
                    return;
                }
                save();
                lang.ok(sender, "set", "id", n.id);
            }
            case "tp" -> {
                if (sender instanceof Player p) {
                    p.teleport(n.loc);
                }
            }
            default -> lang.fail(sender, "help");
        }
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission("prisonyfy.npc.admin")) {
            return List.of();
        }
        List<String> opts = new ArrayList<>();
        if (args.length == 1) {
            opts.addAll(SUBS);
        } else if (args.length == 2 && !args[0].equalsIgnoreCase("create") && !args[0].equalsIgnoreCase("models")
                && !args[0].equalsIgnoreCase("list") && !args[0].equalsIgnoreCase("reload")) {
            opts.addAll(npcs.keySet());
        } else if (args.length == 3 && args[0].equalsIgnoreCase("create")) {
            opts.addAll(rigs.keySet());
        } else if (args.length == 3 && (args[0].equalsIgnoreCase("anim") || args[0].equalsIgnoreCase("idle") || args[0].equalsIgnoreCase("clickanim"))) {
            Npc n = npcs.get(args[1].toLowerCase(Locale.ROOT));
            Rig rig = n == null ? null : rigs.get(n.model.toLowerCase(Locale.ROOT));
            if (rig != null) {
                opts.addAll(rig.animations.keySet());
            }
            opts.add(args[0].equalsIgnoreCase("anim") ? "stop" : "none");
        } else if (args.length == 4 && args[0].equalsIgnoreCase("anim")) {
            opts.addAll(List.of("once", "loop"));
        } else if (args.length == 3 && args[0].equalsIgnoreCase("cmd")) {
            opts.addAll(List.of("add", "clear"));
        }
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        opts.removeIf(s -> !s.toLowerCase(Locale.ROOT).startsWith(last));
        return opts;
    }
}
