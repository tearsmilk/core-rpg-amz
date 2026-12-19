package dev.tearsmilk.prisonyfy.regions;

public record Cuboid(String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

    public static Cuboid of(String world, int x1, int y1, int z1, int x2, int y2, int z2) {
        return new Cuboid(world, Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2));
    }

    public boolean contains(String w, int x, int y, int z) {
        return world.equals(w) && contains(x, y, z);
    }

    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public boolean contains(String w, double x, double y, double z) {
        return world.equals(w) && x >= minX && x < maxX + 1 && y >= minY && y < maxY + 1 && z >= minZ && z < maxZ + 1;
    }

    public long volume() {
        return (long) sizeX() * sizeY() * sizeZ();
    }

    public int sizeX() {
        return maxX - minX + 1;
    }

    public int sizeY() {
        return maxY - minY + 1;
    }

    public int sizeZ() {
        return maxZ - minZ + 1;
    }

    public boolean intersects(Cuboid o) {
        return world.equals(o.world) && minX <= o.maxX && maxX >= o.minX && minY <= o.maxY && maxY >= o.minY
                && minZ <= o.maxZ && maxZ >= o.minZ;
    }

    public Cuboid expand(int dx, int dy, int dz) {
        int x1 = minX, y1 = minY, z1 = minZ, x2 = maxX, y2 = maxY, z2 = maxZ;
        if (dx < 0) {
            x1 += dx;
        } else {
            x2 += dx;
        }
        if (dy < 0) {
            y1 += dy;
        } else {
            y2 += dy;
        }
        if (dz < 0) {
            z1 += dz;
        } else {
            z2 += dz;
        }
        return new Cuboid(world, x1, y1, z1, x2, y2, z2);
    }

    public Cuboid withY(int y1, int y2) {
        return new Cuboid(world, minX, Math.min(y1, y2), minZ, maxX, Math.max(y1, y2), maxZ);
    }

    public double centerX() {
        return (minX + maxX + 1) / 2.0;
    }

    public double centerZ() {
        return (minZ + maxZ + 1) / 2.0;
    }

    public long index(int x, int y, int z) {
        return (long) (y - minY) * sizeX() * sizeZ() + (long) (z - minZ) * sizeX() + (x - minX);
    }

    public int[] at(long index) {
        long layer = (long) sizeX() * sizeZ();
        int y = (int) (index / layer);
        long r = index % layer;
        int z = (int) (r / sizeX());
        int x = (int) (r % sizeX());
        return new int[]{minX + x, minY + y, minZ + z};
    }

    public String describe() {
        return minX + " " + minY + " " + minZ + " -> " + maxX + " " + maxY + " " + maxZ;
    }
}
