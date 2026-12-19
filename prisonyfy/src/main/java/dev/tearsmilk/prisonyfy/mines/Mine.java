package dev.tearsmilk.prisonyfy.mines;

import dev.tearsmilk.prisonyfy.regions.Cuboid;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.HashSet;
import java.util.Set;

public final class Mine {

    final String name;
    Cuboid box;
    Composition composition;
    Material[] materials = new Material[0];
    long intervalSec;
    int percent;
    String display;
    int level;
    String tpWorld;
    double tpX;
    double tpY;
    double tpZ;
    float tpYaw;
    float tpPitch;
    boolean hasTp;

    long nextReset;
    long total;
    long remaining;
    boolean resetting;
    long pendingReset;
    final Set<Long> warned = new HashSet<>();

    Mine(String name, Cuboid box) {
        this.name = name;
        this.box = box;
        this.total = box.volume();
        this.remaining = total;
    }

    public String name() {
        return name;
    }

    public Cuboid box() {
        return box;
    }

    public String display() {
        return display == null || display.isEmpty() ? name : display;
    }

    public long secondsToReset() {
        if (intervalSec <= 0) {
            return -1;
        }
        return Math.max(0, (nextReset - System.currentTimeMillis() + 999) / 1000);
    }

    public int percentLeft() {
        if (total <= 0) {
            return 0;
        }
        return (int) Math.max(0, Math.min(100, Math.round(remaining * 100.0 / total)));
    }

    public static boolean percentReached(long total, long remaining, int percent) {
        if (percent <= 0 || total <= 0) {
            return false;
        }
        return (total - remaining) * 100 >= (long) percent * total;
    }

    Location tp() {
        World w = Bukkit.getWorld(hasTp ? tpWorld : box.world());
        if (w == null) {
            return null;
        }
        if (hasTp) {
            return new Location(w, tpX, tpY, tpZ, tpYaw, tpPitch);
        }
        return new Location(w, box.centerX(), box.maxY() + 1, box.centerZ());
    }

    void materials(Material[] m) {
        materials = m;
    }
}
