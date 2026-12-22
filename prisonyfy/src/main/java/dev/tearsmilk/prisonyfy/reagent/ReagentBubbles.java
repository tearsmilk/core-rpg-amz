package dev.tearsmilk.prisonyfy.reagent;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

final class ReagentBubbles {

    private static final class State {
        ItemDisplay marker;
        float level;
        float target;
    }

    private final Plugin plugin;
    private final Map<UUID, State> states = new HashMap<>();
    private int clock;

    ReagentBubbles(Plugin plugin) {
        this.plugin = plugin;
    }

    void tick(Iterable<? extends Player> players, ConfigurationSection cfg, Predicate<Biome> reagent) {
        clock++;
        if (cfg == null || !cfg.getBoolean("enabled", true)) {
            clear();
            return;
        }
        int scanEvery = Math.max(1, cfg.getInt("scan-ticks", 10));
        int radius = Math.max(1, Math.min(8, cfg.getInt("radius-blocks", 3)));
        float fade = (float) Math.max(0.01, cfg.getDouble("fade-per-tick", 0.05));
        java.util.Set<UUID> seen = new java.util.HashSet<>();
        for (Player p : players) {
            seen.add(p.getUniqueId());
            State s = states.computeIfAbsent(p.getUniqueId(), k -> new State());
            if (clock % scanEvery == 0) {
                s.target = scan(p, radius, reagent);
            }
            if (s.level < s.target) {
                s.level = Math.min(s.target, s.level + fade);
            } else if (s.level > s.target) {
                s.level = Math.max(s.target, s.level - fade);
            }
            if (s.level <= 0.001f) {
                remove(s);
                continue;
            }
            if (s.marker == null || !s.marker.isValid() || !s.marker.getWorld().equals(p.getWorld())) {
                remove(s);
                s.marker = spawn(p, cfg);
                if (s.marker == null) {
                    continue;
                }
            }
            Location eye = p.getEyeLocation();
            eye.setYaw(0);
            eye.setPitch(0);
            s.marker.teleport(eye);
            int g = Math.max(1, Math.min(255, Math.round(s.level * 255f)));
            s.marker.setGlowColorOverride(Color.fromRGB(1, g, clock & 255));
        }
        states.entrySet().removeIf(en -> {
            if (!seen.contains(en.getKey())) {
                remove(en.getValue());
                return true;
            }
            return false;
        });
    }

    private float scan(Player p, int radius, Predicate<Biome> reagent) {
        World w = p.getWorld();
        Location l = p.getLocation();
        int bx = l.getBlockX();
        int by = l.getBlockY();
        int bz = l.getBlockZ();
        double best = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    int x = bx + dx;
                    int y = by + dy;
                    int z = bz + dz;
                    if (y < w.getMinHeight() || y >= w.getMaxHeight() || !w.isChunkLoaded(x >> 4, z >> 4)) {
                        continue;
                    }
                    double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d >= best || w.getBlockAt(x, y, z).getType() != Material.WATER || !reagent.test(w.getBiome(x, y, z))) {
                        continue;
                    }
                    best = d;
                }
            }
        }
        if (best == Double.MAX_VALUE) {
            return 0f;
        }
        float k = (float) (1.0 - Math.max(0.0, best - 1.0) / Math.max(1.0, radius));
        return Math.max(0.25f, Math.min(1f, k));
    }

    private ItemDisplay spawn(Player p, ConfigurationSection cfg) {
        NamespacedKey model = NamespacedKey.fromString(cfg.getString("marker-model", "shadersfy:reagent_marker"));
        float size = (float) cfg.getDouble("marker-size", 48.0);
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (model != null) {
            meta.setItemModel(model);
        }
        item.setItemMeta(meta);
        Location eye = p.getEyeLocation();
        eye.setYaw(0);
        eye.setPitch(0);
        ItemDisplay d = p.getWorld().spawn(eye, ItemDisplay.class, e -> {
            e.setPersistent(false);
            e.setVisibleByDefault(false);
            e.setItemStack(item);
            e.setGlowing(true);
            e.setGlowColorOverride(Color.fromRGB(1, 1, 0));
            e.setTeleportDuration(1);
            e.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
            e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(-size, size, size), new AxisAngle4f()));
        });
        p.showEntity(plugin, d);
        return d;
    }

    private void remove(State s) {
        if (s.marker != null) {
            Entity m = s.marker;
            s.marker = null;
            if (m.isValid()) {
                m.remove();
            }
        }
    }

    void forget(UUID id) {
        State s = states.remove(id);
        if (s != null) {
            remove(s);
        }
    }

    void clear() {
        for (State s : states.values()) {
            remove(s);
        }
        states.clear();
    }
}
