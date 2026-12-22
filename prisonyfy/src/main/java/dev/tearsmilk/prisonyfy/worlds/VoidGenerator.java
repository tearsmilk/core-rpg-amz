package dev.tearsmilk.prisonyfy.worlds;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;

import java.util.List;
import java.util.Random;

public final class VoidGenerator extends ChunkGenerator {

    public static final int PLATFORM_Y = 64;

    private final Material center;
    private final Material platform;
    private final int radius;

    public VoidGenerator(Material center, Material platform, int radius) {
        this.center = center == null ? Material.BEDROCK : center;
        this.platform = platform;
        this.radius = Math.max(0, Math.min(radius, 15));
    }

    public static boolean inChunk(int blockX, int blockZ, int chunkX, int chunkZ) {
        return Math.floorDiv(blockX, 16) == chunkX && Math.floorDiv(blockZ, 16) == chunkZ;
    }

    @Override
    public void generateSurface(WorldInfo info, Random random, int chunkX, int chunkZ, ChunkData data) {
        if (Math.abs(chunkX) > 1 || Math.abs(chunkZ) > 1) {
            return;
        }
        if (data.getMinHeight() > PLATFORM_Y || data.getMaxHeight() <= PLATFORM_Y) {
            return;
        }
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                if (!inChunk(x, z, chunkX, chunkZ)) {
                    continue;
                }
                Material m = x == 0 && z == 0 ? center : platform;
                if (m != null && m.isBlock()) {
                    data.setBlock(Math.floorMod(x, 16), PLATFORM_Y, Math.floorMod(z, 16), m);
                }
            }
        }
    }

    @Override
    public BiomeProvider getDefaultBiomeProvider(WorldInfo worldInfo) {
        return new BiomeProvider() {
            @Override
            public Biome getBiome(WorldInfo info, int x, int y, int z) {
                return Biome.PLAINS;
            }

            @Override
            public List<Biome> getBiomes(WorldInfo info) {
                return List.of(Biome.PLAINS);
            }
        };
    }

    @Override
    public Location getFixedSpawnLocation(World world, Random random) {
        return new Location(world, 0.5, PLATFORM_Y + 1, 0.5);
    }

    @Override
    public boolean canSpawn(World world, int x, int z) {
        return true;
    }
}
