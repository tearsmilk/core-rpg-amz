package dev.tearsmilk.prisonyfy.traders;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

final class TraderNpc {

    final String id;
    String profile;
    String world;
    double x;
    double y;
    double z;
    float yaw;
    float pitch;
    String name;

    TraderNpc(String id, String profile, Location l) {
        this.id = id;
        this.profile = profile;
        move(l);
    }

    TraderNpc(String id, String profile, String world, double x, double y, double z, float yaw, float pitch, String name) {
        this.id = id;
        this.profile = profile;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
        this.name = name;
    }

    void move(Location l) {
        this.world = l.getWorld().getName();
        this.x = l.getX();
        this.y = l.getY();
        this.z = l.getZ();
        this.yaw = l.getYaw();
        this.pitch = 0f;
    }

    Location location() {
        World w = Bukkit.getWorld(world);
        return w == null ? null : new Location(w, x, y, z, yaw, pitch);
    }

    int chunkX() {
        return (int) Math.floor(x) >> 4;
    }

    int chunkZ() {
        return (int) Math.floor(z) >> 4;
    }
}
