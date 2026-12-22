package dev.tearsmilk.prisonyfy.worlds;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldsLogicTest {

    @Test
    void scansOnlyWorldFolders(@TempDir Path root) throws IOException {
        Files.createDirectories(root.resolve("map_dirt"));
        Files.writeString(root.resolve("map_dirt/level.dat"), "x");
        Files.createDirectories(root.resolve("world"));
        Files.writeString(root.resolve("world/level.dat"), "x");
        Files.createDirectories(root.resolve("plugins"));
        Files.createDirectories(root.resolve("bad name"));
        Files.writeString(root.resolve("bad name/level.dat"), "x");
        Files.writeString(root.resolve("server.jar"), "x");
        assertEquals(List.of("map_dirt"), WorldFolders.scan(root.toFile(), List.of("WORLD")));
        assertTrue(WorldFolders.isWorldFolder(root.resolve("map_dirt").toFile()));
        assertFalse(WorldFolders.isWorldFolder(root.resolve("plugins").toFile()));
        assertFalse(WorldFolders.isWorldFolder(new File(root.toFile(), "missing")));
    }

    @Test
    void names() {
        assertTrue(WorldFolders.validName("arena_1"));
        assertTrue(WorldFolders.validName("Map-2"));
        assertFalse(WorldFolders.validName("../world"));
        assertFalse(WorldFolders.validName("a b"));
        assertFalse(WorldFolders.validName(""));
        assertFalse(WorldFolders.validName(null));
    }

    @Test
    void genTypes() {
        assertEquals(GenType.VOID, GenType.parse("VOID"));
        assertEquals(GenType.FLAT, GenType.parse("flat"));
        assertNull(GenType.parse("amplified"));
        assertEquals("normal", GenType.NORMAL.id());
    }

    @Test
    void platformChunks() {
        assertTrue(VoidGenerator.inChunk(0, 0, 0, 0));
        assertTrue(VoidGenerator.inChunk(-1, -2, -1, -1));
        assertTrue(VoidGenerator.inChunk(2, -1, 0, -1));
        assertFalse(VoidGenerator.inChunk(-1, 0, 0, 0));
        assertTrue(VoidGenerator.inChunk(15, 15, 0, 0));
        assertFalse(VoidGenerator.inChunk(16, 0, 0, 0));
    }
}
