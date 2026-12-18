package dev.tearsmilk.prisonyfy.regions;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegionLogicTest {

    @Test
    void cuboidNormalizesAndContains() {
        Cuboid c = Cuboid.of("world", 10, 70, -5, 0, 60, 5);
        assertEquals(0, c.minX());
        assertEquals(60, c.minY());
        assertEquals(-5, c.minZ());
        assertEquals(10, c.maxX());
        assertEquals(11 * 11 * 11, c.volume());
        assertTrue(c.contains("world", 0, 60, -5));
        assertTrue(c.contains("world", 10, 70, 5));
        assertFalse(c.contains("world", 11, 70, 5));
        assertFalse(c.contains("other", 5, 65, 0));
        assertTrue(c.contains("world", 10.99, 70.5, 5.99));
        assertFalse(c.contains("world", 11.0, 70.5, 5.0));
    }

    @Test
    void cuboidIndexRoundTrip() {
        Cuboid c = Cuboid.of("w", -3, 5, 7, 4, 9, 12);
        long n = c.volume();
        for (long i = 0; i < n; i++) {
            int[] p = c.at(i);
            assertTrue(c.contains(p[0], p[1], p[2]));
            assertEquals(i, c.index(p[0], p[1], p[2]));
        }
        assertArrayEquals(new int[]{-3, 5, 7}, c.at(0));
        assertArrayEquals(new int[]{4, 9, 12}, c.at(n - 1));
    }

    @Test
    void cuboidExpandAndIntersect() {
        Cuboid c = Cuboid.of("w", 0, 0, 0, 9, 9, 9);
        Cuboid up = c.expand(0, 5, 0);
        assertEquals(14, up.maxY());
        Cuboid west = c.expand(-3, 0, 0);
        assertEquals(-3, west.minX());
        assertTrue(c.intersects(Cuboid.of("w", 9, 9, 9, 20, 20, 20)));
        assertFalse(c.intersects(Cuboid.of("w", 10, 0, 0, 20, 9, 9)));
        assertFalse(c.intersects(Cuboid.of("x", 0, 0, 0, 1, 1, 1)));
        assertEquals(-64, c.withY(-64, 319).minY());
    }

    @Test
    void flagIdsAndStates() {
        assertEquals(Flag.MOB_DAMAGE, Flag.byId("mob-damage"));
        assertEquals(Flag.MOB_DAMAGE, Flag.byId("MOB_DAMAGE"));
        assertNull(Flag.byId("nope"));
        assertEquals(Boolean.TRUE, Flag.parseState("allow"));
        assertEquals(Boolean.FALSE, Flag.parseState("Deny"));
        assertNull(Flag.parseState("maybe"));
    }

    @Test
    void regionFlagSerialization() {
        Region r = new Region("spawn", Cuboid.of("w", 0, 0, 0, 1, 1, 1));
        r.flag(Flag.BUILD, false);
        r.flag(Flag.PVP, true);
        String s = r.serializeFlags();
        Region copy = new Region("spawn", r.box());
        copy.parseFlags(s + ";junk=1;bad");
        assertEquals(r.flags(), copy.flags());
    }

    @Test
    void resolverPriorityParentsAndGlobals() {
        Region spawn = new Region("spawn", Cuboid.of("w", 0, 0, 0, 100, 100, 100));
        spawn.flag(Flag.BUILD, false);
        spawn.flag(Flag.PVP, false);
        Region arena = new Region("arena", Cuboid.of("w", 10, 0, 10, 20, 100, 20));
        arena.priority(10);
        arena.flag(Flag.PVP, true);
        List<Region> all = new ArrayList<>(List.of(spawn, arena));
        all.sort(FlagResolver.ORDER);
        assertEquals("arena", all.get(0).name());

        Map<Flag, Boolean> world = new EnumMap<>(Flag.class);
        Map<Flag, Boolean> global = new EnumMap<>(Flag.class);
        global.put(Flag.PVP, false);

        List<Region> inArena = FlagResolver.at(all, 15, 50, 15);
        assertEquals(2, inArena.size());
        assertTrue(FlagResolver.resolve(inArena, world, global, Flag.PVP));
        assertFalse(FlagResolver.resolve(inArena, world, global, Flag.BREAK));
        assertFalse(FlagResolver.resolve(inArena, world, global, Flag.PLACE));

        List<Region> outside = FlagResolver.at(all, 500, 50, 500);
        assertTrue(outside.isEmpty());
        assertFalse(FlagResolver.resolve(outside, world, global, Flag.PVP));
        assertTrue(FlagResolver.resolve(outside, world, global, Flag.BUILD));
        world.put(Flag.BUILD, false);
        assertFalse(FlagResolver.resolve(outside, world, global, Flag.BREAK));
        world.put(Flag.BREAK, true);
        assertTrue(FlagResolver.resolve(outside, world, global, Flag.BREAK));

        Region equal = new Region("small", Cuboid.of("w", 0, 0, 0, 5, 5, 5));
        equal.flag(Flag.BUILD, true);
        List<Region> two = new ArrayList<>(List.of(spawn, equal));
        two.sort(FlagResolver.ORDER);
        assertEquals("small", two.get(0).name());
        assertTrue(FlagResolver.resolve(FlagResolver.at(two, 1, 1, 1), world, global, Flag.BUILD));
    }

    @Test
    void fallDamageFallsBackToDamage() {
        Region r = new Region("safe", Cuboid.of("w", 0, 0, 0, 1, 1, 1));
        r.flag(Flag.DAMAGE, false);
        assertFalse(FlagResolver.resolve(List.of(r), Map.of(), Map.of(), Flag.FALL_DAMAGE));
        r.flag(Flag.FALL_DAMAGE, true);
        assertTrue(FlagResolver.resolve(List.of(r), Map.of(), Map.of(), Flag.FALL_DAMAGE));
    }
}
