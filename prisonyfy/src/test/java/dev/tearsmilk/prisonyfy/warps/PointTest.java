package dev.tearsmilk.prisonyfy.warps;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class PointTest {

    @Test
    void parsesConsoleCoordinates() {
        Point p = Point.parse("dirt", "world", new String[]{"10.5", "64", "-3.2", "90", "15"});
        assertNotNull(p);
        assertEquals(10.5, p.x());
        assertEquals(-3.2, p.z());
        assertEquals(90f, p.yaw());
        assertEquals(15f, p.pitch());
        assertEquals("10 64 -4", p.coords());
        Point q = Point.parse("a", "world", new String[]{"1", "2", "3"});
        assertNotNull(q);
        assertEquals(0f, q.yaw());
    }

    @Test
    void rejectsBadInput() {
        assertNull(Point.parse("a", "w", new String[]{"1", "2"}));
        assertNull(Point.parse("a", "w", new String[]{"1", "x", "3"}));
        assertNull(Point.parse("a", "w", new String[]{"1", "NaN", "3"}));
    }
}
