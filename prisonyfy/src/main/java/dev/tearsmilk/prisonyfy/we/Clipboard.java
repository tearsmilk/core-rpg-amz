package dev.tearsmilk.prisonyfy.we;

import org.bukkit.Bukkit;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.structure.Mirror;
import org.bukkit.block.structure.StructureRotation;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

final class Clipboard {

    final int w;
    final int h;
    final int l;
    final int ox;
    final int oy;
    final int oz;
    final BlockData[] data;
    int unknown;

    Clipboard(int w, int h, int l, int ox, int oy, int oz, BlockData[] data) {
        this.w = w;
        this.h = h;
        this.l = l;
        this.ox = ox;
        this.oy = oy;
        this.oz = oz;
        this.data = data;
    }

    int index(int x, int y, int z) {
        return (y * l + z) * w + x;
    }

    long volume() {
        return (long) w * h * l;
    }

    Clipboard rotate(int degrees) {
        int turns = Math.floorMod(degrees / 90, 4);
        if (turns == 0) {
            return this;
        }
        StructureRotation rot = turns == 1 ? StructureRotation.CLOCKWISE_90 : turns == 2 ? StructureRotation.CLOCKWISE_180 : StructureRotation.COUNTERCLOCKWISE_90;
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int[][] corners = {{ox, oz}, {ox + w - 1, oz}, {ox, oz + l - 1}, {ox + w - 1, oz + l - 1}};
        for (int[] c : corners) {
            int[] r = rot(c[0], c[1], turns);
            minX = Math.min(minX, r[0]);
            minZ = Math.min(minZ, r[1]);
        }
        int nw = turns % 2 == 1 ? l : w;
        int nl = turns % 2 == 1 ? w : l;
        BlockData[] out = new BlockData[data.length];
        Map<BlockData, BlockData> memo = new HashMap<>();
        for (int y = 0; y < h; y++) {
            for (int z = 0; z < l; z++) {
                for (int x = 0; x < w; x++) {
                    BlockData b = data[index(x, y, z)];
                    if (b == null) {
                        continue;
                    }
                    int[] r = rot(ox + x, oz + z, turns);
                    int nx = r[0] - minX;
                    int nz = r[1] - minZ;
                    BlockData nb = memo.computeIfAbsent(b, k -> {
                        BlockData c = k.clone();
                        c.rotate(rot);
                        return c;
                    });
                    out[(y * nl + nz) * nw + nx] = nb;
                }
            }
        }
        return new Clipboard(nw, h, nl, minX, oy, minZ, out);
    }

    private static int[] rot(int x, int z, int turns) {
        for (int i = 0; i < turns; i++) {
            int t = x;
            x = -z;
            z = t;
        }
        return new int[]{x, z};
    }

    Clipboard flip(char axis) {
        BlockData[] out = new BlockData[data.length];
        Mirror mirror = axis == 'x' ? Mirror.FRONT_BACK : Mirror.LEFT_RIGHT;
        Map<BlockData, BlockData> memo = new HashMap<>();
        for (int y = 0; y < h; y++) {
            for (int z = 0; z < l; z++) {
                for (int x = 0; x < w; x++) {
                    BlockData b = data[index(x, y, z)];
                    if (b == null) {
                        continue;
                    }
                    int nx = x;
                    int ny = y;
                    int nz = z;
                    BlockData nb = b;
                    if (axis == 'x') {
                        nx = w - 1 - x;
                        nb = memo.computeIfAbsent(b, k -> {
                            BlockData c = k.clone();
                            c.mirror(mirror);
                            return c;
                        });
                    } else if (axis == 'z') {
                        nz = l - 1 - z;
                        nb = memo.computeIfAbsent(b, k -> {
                            BlockData c = k.clone();
                            c.mirror(mirror);
                            return c;
                        });
                    } else {
                        ny = h - 1 - y;
                    }
                    out[index(nx, ny, nz)] = nb;
                }
            }
        }
        int nox = axis == 'x' ? -(ox + w - 1) : ox;
        int noz = axis == 'z' ? -(oz + l - 1) : oz;
        return new Clipboard(w, h, l, nox, oy, noz, out);
    }

    void save(File f, int dataVersion) throws IOException {
        Map<String, Integer> palette = new LinkedHashMap<>();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (BlockData b : data) {
            String s = b == null ? "minecraft:air" : b.getAsString();
            Integer id = palette.get(s);
            if (id == null) {
                id = palette.size();
                palette.put(s, id);
            }
            int v = id;
            while ((v & ~0x7F) != 0) {
                bytes.write((v & 0x7F) | 0x80);
                v >>>= 7;
            }
            bytes.write(v);
        }
        Map<String, Object> pal = new LinkedHashMap<>(palette);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("WEOffsetX", ox);
        meta.put("WEOffsetY", oy);
        meta.put("WEOffsetZ", oz);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("Version", 2);
        root.put("DataVersion", dataVersion);
        root.put("Width", (short) w);
        root.put("Height", (short) h);
        root.put("Length", (short) l);
        root.put("Offset", new Nbt.IntArr(new int[]{0, 0, 0}));
        root.put("Metadata", meta);
        root.put("PaletteMax", palette.size());
        root.put("Palette", pal);
        root.put("BlockData", bytes.toByteArray());
        root.put("BlockEntities", List.of());
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(new FileOutputStream(f))))) {
            Nbt.write(out, "Schematic", root);
        }
    }

    @SuppressWarnings("unchecked")
    static Clipboard load(File f) throws IOException {
        Nbt.Named named;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(new FileInputStream(f))))) {
            named = Nbt.read(in);
        }
        Map<String, Object> root = (Map<String, Object>) named.value;
        if (root.get("Schematic") instanceof Map<?, ?> inner) {
            root = (Map<String, Object>) inner;
        }
        if (root.containsKey("Blocks") && root.get("Blocks") instanceof byte[]) {
            throw new IOException("legacy");
        }
        int w = Nbt.num(root.get("Width"), 0) & 0xFFFF;
        int h = Nbt.num(root.get("Height"), 0) & 0xFFFF;
        int l = Nbt.num(root.get("Length"), 0) & 0xFFFF;
        Map<String, Object> paletteTag;
        byte[] raw;
        if (root.get("Blocks") instanceof Map<?, ?> blocks) {
            paletteTag = (Map<String, Object>) blocks.get("Palette");
            raw = (byte[]) blocks.get("Data");
        } else {
            paletteTag = (Map<String, Object>) root.get("Palette");
            raw = (byte[]) root.get("BlockData");
        }
        if (w <= 0 || h <= 0 || l <= 0 || paletteTag == null || raw == null) {
            throw new IOException("bad schematic");
        }
        int ox = 0;
        int oy = 0;
        int oz = 0;
        if (root.get("Metadata") instanceof Map<?, ?> meta && meta.containsKey("WEOffsetX")) {
            ox = Nbt.num(meta.get("WEOffsetX"), 0);
            oy = Nbt.num(meta.get("WEOffsetY"), 0);
            oz = Nbt.num(meta.get("WEOffsetZ"), 0);
        }
        Map<Integer, BlockData> palette = new HashMap<>();
        int unknown = 0;
        for (Map.Entry<String, Object> e : paletteTag.entrySet()) {
            BlockData b;
            try {
                b = Bukkit.createBlockData(e.getKey());
            } catch (IllegalArgumentException ex) {
                String base = e.getKey().contains("[") ? e.getKey().substring(0, e.getKey().indexOf('[')) : e.getKey();
                try {
                    b = Bukkit.createBlockData(base);
                } catch (IllegalArgumentException ex2) {
                    b = null;
                    unknown++;
                }
            }
            palette.put(Nbt.num(e.getValue(), 0), b);
        }
        BlockData[] data = new BlockData[w * h * l];
        int i = 0;
        int p = 0;
        while (i < raw.length && p < data.length) {
            int v = 0;
            int shift = 0;
            byte b;
            do {
                b = raw[i++];
                v |= (b & 0x7F) << shift;
                shift += 7;
            } while ((b & 0x80) != 0 && i < raw.length);
            data[p++] = palette.get(v);
        }
        Clipboard c = new Clipboard(w, h, l, ox, oy, oz, data);
        c.unknown = unknown;
        return c;
    }
}
