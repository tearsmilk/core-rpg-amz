package dev.tearsmilk.prisonyfy.reagent;

import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.core.Texts;
import dev.tearsmilk.prisonyfy.hud.Fx;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class ReagentModule implements Module, TabExecutor, Listener {

    private static final String PERM = "prisonyfy.reagent.admin";

    private static final class Selection {
        Location pos1;
        Location pos2;
    }

    private static final class Job {
        final UUID sender;
        final World world;
        final Biome biome;
        final String biomeName;
        final int minX;
        final int minY;
        final int minZ;
        final int maxX;
        final int maxY;
        final int maxZ;
        final long total;
        int x;
        int y;
        int z;
        long done;

        Job(UUID sender, World world, Biome biome, String biomeName, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            this.sender = sender;
            this.world = world;
            this.biome = biome;
            this.biomeName = biomeName;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
            this.total = (long) ((maxX - minX) / 4 + 1) * ((maxY - minY) / 4 + 1) * ((maxZ - minZ) / 4 + 1);
            this.x = minX;
            this.y = minY;
            this.z = minZ;
        }

        boolean finished() {
            return x > maxX;
        }

        void step() {
            z += 4;
            if (z > maxZ) {
                z = minZ;
                y += 4;
                if (y > maxY) {
                    y = minY;
                    x += 4;
                }
            }
        }
    }

    private final PrisonyfyPlugin plugin;
    private final Map<UUID, Selection> selections = new HashMap<>();
    private final ArrayDeque<Job> jobs = new ArrayDeque<>();
    private final Map<UUID, Set<Long>> dirty = new HashMap<>();
    private ConfigFile file;
    private Texts texts;
    private NamespacedKey axeKey;
    private NamespacedKey bucketKey;
    private Biome reagent;
    private ReagentBubbles bubbles;
    private Biome resetBiome;
    private BukkitTask task;
    private int ticker;

    public ReagentModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "reagent";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "reagent.yml");
        texts = new Texts(file);
        axeKey = new NamespacedKey("blockyfy", "biome_axe");
        bucketKey = new NamespacedKey("blockyfy", "reagent_bucket");
        load();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.bind("biomize", this);
        bubbles = new ReagentBubbles(plugin);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    @Override
    public void reload() {
        file.load();
        load();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        if (task != null) {
            task.cancel();
            task = null;
        }
        jobs.clear();
        flush(Integer.MAX_VALUE);
        if (bubbles != null) {
            bubbles.clear();
        }
    }

    private void load() {
        String key = file.yaml().getString("biome", "prisonyfy:reagent");
        reagent = biome(key);
        if (reagent == null) {
            plugin.getLogger().warning("reagent.yml: биом " + key + " не найден в реестре, функции биома реактивов отключены до рестарта с датапаком");
        }
        String reset = file.yaml().getString("reset-biome", "minecraft:plains");
        resetBiome = biome(reset);
        if (resetBiome == null) {
            plugin.getLogger().warning("reagent.yml: биом сброса " + reset + " не найден, используется minecraft:plains");
            resetBiome = Biome.PLAINS;
        }
    }

    private Registry<Biome> registry() {
        return RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME);
    }

    private Biome biome(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        NamespacedKey nk = NamespacedKey.fromString(key.trim().toLowerCase(Locale.ROOT));
        if (nk == null) {
            return null;
        }
        try {
            return registry().get(nk);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String biomeKey(Biome b) {
        NamespacedKey k = registry().getKey(b);
        return k == null ? "?" : k.asString();
    }

    private boolean isReagent(Biome b) {
        return reagent != null && b != null && (b == reagent || b.equals(reagent));
    }

    private boolean worldAllowed(World w) {
        List<String> list = file.yaml().getStringList("worlds");
        if (list.isEmpty()) {
            return true;
        }
        for (String s : list) {
            if (s.equalsIgnoreCase(w.getName())) {
                return true;
            }
        }
        return false;
    }

    private void send(CommandSender to, String key, String... vars) {
        Fx.send(plugin, texts, to, "messages." + key, vars);
    }

    private void sound(Player p, String key) {
        Fx.sound(p, file.yaml().getString("sounds." + key));
    }

    private ItemStack tagged(Material mat, String path, String defModel, NamespacedKey tag) {
        ItemStack i = new ItemStack(mat);
        ItemMeta m = i.getItemMeta();
        String model = file.yaml().getString(path + ".item-model", defModel);
        NamespacedKey mk = model == null || model.isBlank() ? null : NamespacedKey.fromString(model.trim());
        if (mk != null) {
            m.setItemModel(mk);
        }
        m.displayName(Fx.item(file.yaml().getString(path + ".name", " ")));
        List<Component> lore = new ArrayList<>();
        for (String l : file.yaml().getStringList(path + ".lore")) {
            lore.add(Fx.item(l));
        }
        m.lore(lore);
        m.addItemFlags(ItemFlag.values());
        m.getPersistentDataContainer().set(tag, PersistentDataType.BYTE, (byte) 1);
        i.setItemMeta(m);
        return i;
    }

    public ItemStack axe() {
        return tagged(Material.IRON_AXE, "axe", "shadersfy:biome_axe", axeKey);
    }

    public ItemStack bucket() {
        return tagged(Material.WATER_BUCKET, "bucket", "shadersfy:reagent_bucket", bucketKey);
    }

    private boolean has(ItemStack i, NamespacedKey tag) {
        if (i == null || i.getType().isAir() || !i.hasItemMeta()) {
            return false;
        }
        return i.getItemMeta().getPersistentDataContainer().has(tag, PersistentDataType.BYTE);
    }

    private void markCell(World w, int x, int y, int z, Biome b) {
        if (!w.isChunkLoaded(x >> 4, z >> 4)) {
            return;
        }
        int cy = Math.max(w.getMinHeight(), Math.min(w.getMaxHeight() - 1, y));
        if (b.equals(w.getBiome(x, cy, z))) {
            return;
        }
        w.setBiome(x, cy, z, b);
        dirty.computeIfAbsent(w.getUID(), k -> new LinkedHashSet<>()).add(chunkKey(x >> 4, z >> 4));
    }

    private int pad() {
        return Math.max(0, Math.min(3, file.yaml().getInt("padding-cells", 1)));
    }

    private void markArea(World w, int x, int y, int z, Biome b) {
        int p = pad();
        for (int dx = -p; dx <= p; dx++) {
            for (int dy = -p; dy <= p; dy++) {
                for (int dz = -p; dz <= p; dz++) {
                    markCell(w, x + dx * 4, y + dy * 4, z + dz * 4, b);
                }
            }
        }
    }

    private static long chunkKey(int cx, int cz) {
        return ((long) cx & 0xFFFFFFFFL) | (((long) cz & 0xFFFFFFFFL) << 32);
    }

    private void tick() {
        runJobs();
        if (bubbles != null) {
            bubbles.tick(Bukkit.getOnlinePlayers(), file.yaml().getConfigurationSection("bubbles"), b -> reagent != null && isReagent(b));
        }
        int interval = Math.max(1, file.yaml().getInt("refresh.interval-ticks", 1));
        if (++ticker >= interval) {
            ticker = 0;
            flush(Math.max(1, file.yaml().getInt("refresh.max-chunks-per-tick", 64)));
        }
    }

    private void flush(int limit) {
        int left = limit;
        Iterator<Map.Entry<UUID, Set<Long>>> it = dirty.entrySet().iterator();
        while (it.hasNext() && left > 0) {
            Map.Entry<UUID, Set<Long>> en = it.next();
            World w = Bukkit.getWorld(en.getKey());
            if (w == null) {
                it.remove();
                continue;
            }
            Iterator<Long> ci = en.getValue().iterator();
            while (ci.hasNext() && left > 0) {
                long k = ci.next();
                ci.remove();
                int cx = (int) k;
                int cz = (int) (k >> 32);
                if (w.isChunkLoaded(cx, cz)) {
                    w.refreshChunk(cx, cz);
                    left--;
                }
            }
            if (en.getValue().isEmpty()) {
                it.remove();
            }
        }
    }

    private void runJobs() {
        int budget = Math.max(1, file.yaml().getInt("selection.cells-per-tick", 4096));
        while (budget > 0 && !jobs.isEmpty()) {
            Job j = jobs.peek();
            while (budget > 0 && !j.finished()) {
                setCellForced(j.world, j.x, j.y, j.z, j.biome);
                j.done++;
                j.step();
                budget--;
            }
            if (j.finished()) {
                jobs.poll();
                CommandSender s = j.sender == null ? Bukkit.getConsoleSender() : Bukkit.getPlayer(j.sender);
                if (s != null) {
                    send(s, "finished", "biome", j.biomeName, "cells", String.valueOf(j.done));
                    if (s instanceof Player p) {
                        sound(p, "done");
                    }
                }
            }
        }
    }

    private void setCellForced(World w, int x, int y, int z, Biome b) {
        if (!w.isChunkLoaded(x >> 4, z >> 4)) {
            w.getChunkAt(x >> 4, z >> 4);
        }
        markCell(w, x, y, z, b);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEmpty(PlayerBucketEmptyEvent e) {
        Player p = e.getPlayer();
        EquipmentSlot hand = e.getHand();
        ItemStack used = p.getInventory().getItem(hand);
        if (!has(used, bucketKey)) {
            return;
        }
        Block b = e.getBlock();
        if (!worldAllowed(b.getWorld())) {
            e.setCancelled(true);
            send(p, "world-denied");
            return;
        }
        if (reagent == null) {
            send(p, "no-reagent");
        } else {
            markArea(b.getWorld(), b.getX(), b.getY(), b.getZ(), reagent);
        }
        sound(p, "pour");
        if (p.getGameMode() == GameMode.CREATIVE) {
            if (!file.yaml().getBoolean("bucket.infinite-in-creative", true)) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (has(p.getInventory().getItem(hand), bucketKey)) {
                        p.getInventory().setItem(hand, new ItemStack(Material.BUCKET));
                    }
                });
            }
        } else {
            e.setItemStack(new ItemStack(Material.BUCKET));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (reagent == null || !file.yaml().getBoolean("spread.enabled", true)) {
            return;
        }
        Block from = e.getBlock();
        if (from.getType() != Material.WATER) {
            return;
        }
        World w = from.getWorld();
        if (!worldAllowed(w)) {
            return;
        }
        if (!isReagent(w.getBiome(from.getX(), from.getY(), from.getZ()))) {
            return;
        }
        Block to = e.getToBlock();
        markArea(w, to.getX(), to.getY(), to.getZ(), reagent);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLevel(org.bukkit.event.block.FluidLevelChangeEvent e) {
        if (reagent == null || !file.yaml().getBoolean("spread.enabled", true) || e.getNewData().getMaterial() != Material.WATER) {
            return;
        }
        Block b = e.getBlock();
        World w = b.getWorld();
        if (!worldAllowed(w) || isReagent(w.getBiome(b.getX(), b.getY(), b.getZ()))) {
            return;
        }
        for (org.bukkit.block.BlockFace f : new org.bukkit.block.BlockFace[]{org.bukkit.block.BlockFace.NORTH, org.bukkit.block.BlockFace.SOUTH,
                org.bukkit.block.BlockFace.EAST, org.bukkit.block.BlockFace.WEST, org.bukkit.block.BlockFace.UP, org.bukkit.block.BlockFace.DOWN}) {
            Block n = b.getRelative(f);
            if (n.getType() == Material.WATER && isReagent(w.getBiome(n.getX(), n.getY(), n.getZ()))) {
                markArea(w, b.getX(), b.getY(), b.getZ(), reagent);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onAxe(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) {
            return;
        }
        if (e.getAction() != Action.LEFT_CLICK_BLOCK && e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player p = e.getPlayer();
        if (!has(p.getInventory().getItemInMainHand(), axeKey) || !p.hasPermission(PERM)) {
            return;
        }
        e.setCancelled(true);
        Location loc = e.getClickedBlock().getLocation();
        Selection s = selections.computeIfAbsent(p.getUniqueId(), k -> new Selection());
        boolean first = e.getAction() == Action.LEFT_CLICK_BLOCK;
        if (first) {
            s.pos1 = loc;
        } else {
            s.pos2 = loc;
        }
        String msg = Fx.raw(plugin, texts, "messages." + (first ? "pos1" : "pos2"),
                "x", String.valueOf(loc.getBlockX()), "y", String.valueOf(loc.getBlockY()), "z", String.valueOf(loc.getBlockZ()));
        p.sendActionBar(Fx.parse(msg));
        sound(p, "select");
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (has(p.getInventory().getItemInMainHand(), axeKey) && p.hasPermission(PERM)) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        selections.remove(e.getPlayer().getUniqueId());
        if (bubbles != null) {
            bubbles.forget(e.getPlayer().getUniqueId());
        }
    }

    private void fill(Player p, Biome biome) {
        Selection s = selections.get(p.getUniqueId());
        if (s == null || s.pos1 == null || s.pos2 == null) {
            send(p, "no-selection");
            return;
        }
        World w = s.pos1.getWorld();
        if (w == null || !w.equals(s.pos2.getWorld())) {
            send(p, "other-world");
            return;
        }
        int minX = Math.min(s.pos1.getBlockX(), s.pos2.getBlockX());
        int maxX = Math.max(s.pos1.getBlockX(), s.pos2.getBlockX());
        int minY = Math.max(w.getMinHeight(), Math.min(s.pos1.getBlockY(), s.pos2.getBlockY()));
        int maxY = Math.min(w.getMaxHeight() - 1, Math.max(s.pos1.getBlockY(), s.pos2.getBlockY()));
        int minZ = Math.min(s.pos1.getBlockZ(), s.pos2.getBlockZ());
        int maxZ = Math.max(s.pos1.getBlockZ(), s.pos2.getBlockZ());
        long volume = (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        long max = file.yaml().getLong("selection.max-volume", 2_000_000L);
        if (volume > max) {
            send(p, "too-big", "volume", String.valueOf(volume), "max", String.valueOf(max));
            return;
        }
        int pd = pad() * 4;
        int cx0 = Math.floorDiv(minX, 4) * 4 - pd;
        int cy0 = Math.max(Math.floorDiv(w.getMinHeight(), 4) * 4, Math.floorDiv(minY, 4) * 4 - pd);
        int cz0 = Math.floorDiv(minZ, 4) * 4 - pd;
        int cx1 = Math.floorDiv(maxX, 4) * 4 + pd;
        int cy1 = Math.min(Math.floorDiv(w.getMaxHeight() - 1, 4) * 4, Math.floorDiv(maxY, 4) * 4 + pd);
        int cz1 = Math.floorDiv(maxZ, 4) * 4 + pd;
        String name = biomeKey(biome);
        Job j = new Job(p.getUniqueId(), w, biome, name, cx0, cy0, cz0, cx1, cy1, cz1);
        jobs.add(j);
        send(p, "started", "biome", name, "cells", String.valueOf(j.total));
    }

    private void giveBuckets(CommandSender sender, Player target, int amount) {
        for (int i = 0; i < amount; i++) {
            for (ItemStack rest : target.getInventory().addItem(bucket()).values()) {
                target.getWorld().dropItemNaturally(target.getLocation(), rest);
            }
        }
        send(sender, "bucket-given", "amount", String.valueOf(amount), "player", target.getName());
        if (sender != target) {
            send(target, "bucket-received", "amount", String.valueOf(amount));
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, String @NotNull [] args) {
        if (!sender.hasPermission(PERM)) {
            plugin.texts().send(sender, "no-permission");
            return true;
        }
        if (args.length == 0) {
            send(sender, "help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("bucket")) {
            Player target;
            if (args.length >= 2) {
                target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    plugin.texts().send(sender, "player-not-found", "player", args[1]);
                    return true;
                }
            } else if (sender instanceof Player p) {
                target = p;
            } else {
                plugin.texts().send(sender, "only-players");
                return true;
            }
            int amount = 1;
            if (args.length >= 3) {
                try {
                    amount = Integer.parseInt(args[2]);
                } catch (NumberFormatException e) {
                    amount = -1;
                }
                if (amount < 1 || amount > 2304) {
                    send(sender, "bad-amount", "amount", args[2]);
                    return true;
                }
            }
            giveBuckets(sender, target, amount);
            return true;
        }
        if (!(sender instanceof Player p)) {
            plugin.texts().send(sender, "only-players");
            return true;
        }
        switch (sub) {
            case "axe" -> {
                for (ItemStack rest : p.getInventory().addItem(axe()).values()) {
                    p.getWorld().dropItemNaturally(p.getLocation(), rest);
                }
                send(p, "axe-given");
            }
            case "set" -> {
                Biome b;
                if (args.length >= 2) {
                    b = biome(args[1]);
                    if (b == null) {
                        send(p, "unknown-biome", "biome", args[1]);
                        return true;
                    }
                } else {
                    b = reagent;
                    if (b == null) {
                        send(p, "no-reagent");
                        return true;
                    }
                }
                fill(p, b);
            }
            case "reset" -> fill(p, resetBiome);
            default -> send(p, "help");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String @NotNull [] args) {
        if (!sender.hasPermission(PERM)) {
            return List.of();
        }
        if (args.length == 1) {
            return Fx.filter(List.of("axe", "set", "reset", "bucket"), args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && sub.equals("set")) {
            Set<String> keys = new HashSet<>();
            for (Biome b : registry()) {
                keys.add(biomeKey(b));
            }
            List<String> sorted = new ArrayList<>(keys);
            sorted.sort(null);
            return Fx.filter(sorted, args[1]);
        }
        if (sub.equals("bucket")) {
            if (args.length == 2) {
                return Fx.filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
            }
            if (args.length == 3) {
                return Fx.filter(List.of("1", "4", "16", "64"), args[2]);
            }
        }
        return List.of();
    }
}
