package dev.tearsmilk.prisonyfy.warps;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

import java.util.Locale;

public record Point(String name, String world, double x, double y, double z, float yaw, float pitch) {

    public static Point of(String name, Location l) {
        return new Point(name, l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch());
    }

    public Location location() {
        World w = Bukkit.getWorld(world);
        return w == null ? null : new Location(w, x, y, z, yaw, pitch);
    }

    public String coords() {
        return String.format(Locale.ROOT, "%d %d %d", (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }

    public static Point parse(String name, String world, String[] nums) {
        if (nums.length < 3) {
            return null;
        }
        try {
            double x = Double.parseDouble(nums[0]);
            double y = Double.parseDouble(nums[1]);
            double z = Double.parseDouble(nums[2]);
            float yaw = nums.length > 3 ? Float.parseFloat(nums[3]) : 0f;
            float pitch = nums.length > 4 ? Float.parseFloat(nums[4]) : 0f;
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                return null;
            }
            return new Point(name, world, x, y, z, yaw, pitch);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
