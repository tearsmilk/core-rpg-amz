package dev.tearsmilk.prisonyfy.mines;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompositionTest {

    @Test
    void parseTokens() {
        Composition c = Composition.parse(List.of("dirt:80", "minecraft:coarse_dirt:20", "STONE", "dirt:10"));
        assertEquals(List.of("dirt", "coarse_dirt", "stone"), c.keys());
        assertEquals(90, c.weight(0));
        assertEquals(111, c.total());
        assertEquals(Map.of("dirt", 90, "coarse_dirt", 20, "stone", 1), c.asMap());
    }

    @Test
    void parseRejectsBadTokens() {
        assertThrows(IllegalArgumentException.class, () -> Composition.parse(List.of("dirt:abc")));
        assertThrows(IllegalArgumentException.class, () -> Composition.parse(List.of("dirt:0")));
        assertThrows(IllegalArgumentException.class, () -> Composition.parse(List.of(":5")));
    }

    @Test
    void pickBoundaries() {
        Map<String, Integer> m = new java.util.LinkedHashMap<>();
        m.put("a", 1);
        m.put("b", 3);
        Composition c = new Composition(m);
        assertEquals("a", c.pick(0.0));
        assertEquals("a", c.pick(0.2499));
        assertEquals("b", c.pick(0.25));
        assertEquals("b", c.pick(0.9999999));
        assertEquals("b", c.pick(1.0));
        assertNull(new Composition(Map.of()).pick(0.5));
        assertTrue(new Composition(Map.of("x", 0)).isEmpty());
    }

    @Test
    void distributionFollowsWeights() {
        Composition c = Composition.parse(List.of("dirt:80", "coarse_dirt:20"));
        Random r = new Random(42);
        Map<String, Integer> counts = new HashMap<>();
        int n = 200_000;
        for (int i = 0; i < n; i++) {
            counts.merge(c.pick(r.nextDouble()), 1, Integer::sum);
        }
        double dirt = counts.get("dirt") / (double) n;
        assertTrue(Math.abs(dirt - 0.8) < 0.01, "dirt share " + dirt);
    }

    @Test
    void percentReached() {
        assertFalse(Mine.percentReached(100, 100, 70));
        assertFalse(Mine.percentReached(100, 31, 70));
        assertTrue(Mine.percentReached(100, 30, 70));
        assertFalse(Mine.percentReached(100, 0, 0));
        assertTrue(Mine.percentReached(3, 0, 100));
    }

    @Test
    void coords() {
        assertArrayEquals(new int[]{1, -2, 3}, MinesModule.coords("1 -2 3"));
        assertArrayEquals(new int[]{1, 2, 3}, MinesModule.coords("1, 2, 3"));
        assertNull(MinesModule.coords("1 2"));
        assertNull(MinesModule.coords("a b c"));
    }

    @Test
    void describeShowsPercents() {
        Composition c = Composition.parse(List.of("dirt:3", "stone:1"));
        assertEquals("dirt 75.0%, stone 25.0%", c.describe());
    }
}
