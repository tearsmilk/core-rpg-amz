package dev.tearsmilk.prisonyfy.npc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

final class BbModel {

    private static final float LIMIT = 23f;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private record Group(String name, String uuid, String parent, Vector3f origin, Vector3f rotation, boolean visible, List<JsonObject> own) {
    }

    private record Item(JsonObject element, Matrix4f rel) {
    }

    private BbModel() {
    }

    static String safe(String name) {
        String s = name == null ? "" : name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]+", "_");
        s = s.replaceAll("^_+", "").replaceAll("_+$", "");
        return s.isEmpty() ? "bone" : s;
    }

    private static Vector3f vec(JsonObject o, String key, float def) {
        if (!o.has(key) || !o.get(key).isJsonArray()) {
            return new Vector3f(def);
        }
        JsonArray a = o.getAsJsonArray(key);
        return new Vector3f(num(a.get(0)), num(a.get(1)), num(a.get(2)));
    }

    private static float num(JsonElement e) {
        if (e == null || e.isJsonNull()) {
            return 0f;
        }
        try {
            return e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsFloat() : Float.parseFloat(e.getAsString().trim());
        } catch (NumberFormatException | UnsupportedOperationException ex) {
            return 0f;
        }
    }

    private static boolean visible(JsonObject o) {
        return !o.has("visibility") || !o.get("visibility").isJsonPrimitive() || o.get("visibility").getAsBoolean();
    }

    static Matrix4f affine(Vector3f origin, Vector3f deg) {
        return new Matrix4f()
                .translate(origin)
                .rotateZYX((float) Math.toRadians(deg.z), (float) Math.toRadians(deg.y), (float) Math.toRadians(deg.x))
                .translate(-origin.x, -origin.y, -origin.z);
    }

    private static float[] eulerZyx(Matrix3f r) {
        float sy = Math.max(-1f, Math.min(1f, -r.m02));
        double y = Math.asin(sy);
        double x;
        double z;
        if (Math.abs(sy) < 0.999999f) {
            x = Math.atan2(r.m12, r.m22);
            z = Math.atan2(r.m01, r.m00);
        } else {
            x = Math.atan2(-r.m21, r.m11);
            z = 0;
        }
        return new float[]{(float) Math.toDegrees(x), (float) Math.toDegrees(y), (float) Math.toDegrees(z)};
    }

    private static float r4(float v) {
        return Math.round(v * 10000f) / 10000f;
    }

    static Rig load(Path file, String modelId, Path assets) throws IOException {
        JsonObject root;
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(r).getAsJsonObject();
        }
        JsonObject res = root.has("resolution") ? root.getAsJsonObject("resolution") : new JsonObject();
        float resW = res.has("width") ? res.get("width").getAsFloat() : 16f;
        float resH = res.has("height") ? res.get("height").getAsFloat() : 16f;
        Path modelDir = assets.resolve("models/item").resolve(modelId);
        Path itemDir = assets.resolve("items").resolve(modelId);
        Path texDir = assets.resolve("textures/item").resolve(modelId);
        wipe(modelDir);
        wipe(itemDir);
        wipe(texDir);
        Files.createDirectories(modelDir);
        Files.createDirectories(itemDir);
        Files.createDirectories(texDir);
        Map<Integer, String> texRefs = new HashMap<>();
        Map<Integer, float[]> texSizes = new HashMap<>();
        Map<String, Integer> texByUuid = new HashMap<>();
        JsonArray textures = root.has("textures") ? root.getAsJsonArray("textures") : new JsonArray();
        for (int i = 0; i < textures.size(); i++) {
            JsonObject t = textures.get(i).getAsJsonObject();
            String src = t.has("source") ? t.get("source").getAsString() : "";
            int comma = src.indexOf(',');
            if (comma < 0) {
                continue;
            }
            Files.write(texDir.resolve("t" + i + ".png"), Base64.getDecoder().decode(src.substring(comma + 1)));
            texRefs.put(i, "npc:item/" + modelId + "/t" + i);
            float tw = t.has("uv_width") && !t.get("uv_width").isJsonNull() ? t.get("uv_width").getAsFloat() : resW;
            float th = t.has("uv_height") && !t.get("uv_height").isJsonNull() ? t.get("uv_height").getAsFloat() : resH;
            texSizes.put(i, new float[]{tw, th});
            if (t.has("uuid")) {
                texByUuid.put(t.get("uuid").getAsString(), i);
            }
        }
        Map<String, JsonObject> elements = new LinkedHashMap<>();
        for (JsonElement e : root.has("elements") ? root.getAsJsonArray("elements") : new JsonArray()) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("uuid")) {
                elements.put(o.get("uuid").getAsString(), o);
            }
        }
        Set<String> animated = new HashSet<>();
        JsonArray anims = root.has("animations") ? root.getAsJsonArray("animations") : new JsonArray();
        for (JsonElement ae : anims) {
            JsonObject a = ae.getAsJsonObject();
            if (!a.has("animators")) {
                continue;
            }
            for (Map.Entry<String, JsonElement> an : a.getAsJsonObject("animators").entrySet()) {
                JsonObject o = an.getValue().getAsJsonObject();
                if (!o.has("keyframes")) {
                    continue;
                }
                for (JsonElement k : o.getAsJsonArray("keyframes")) {
                    String ch = k.getAsJsonObject().has("channel") ? k.getAsJsonObject().get("channel").getAsString() : "";
                    if (ch.equals("rotation") || ch.equals("position") || ch.equals("scale")) {
                        animated.add(an.getKey());
                        break;
                    }
                }
            }
        }
        List<Group> groups = new ArrayList<>();
        Map<String, Group> byName = new HashMap<>();
        Set<String> used = new HashSet<>();
        Set<String> inTree = new HashSet<>();
        JsonArray outliner = root.has("outliner") ? root.getAsJsonArray("outliner") : new JsonArray();
        for (JsonElement n : outliner) {
            walk(n, null, elements, groups, byName, used, inTree);
        }
        Map<String, List<Item>> collected = new LinkedHashMap<>();
        for (Group g : groups) {
            collected.put(g.name(), new ArrayList<>());
        }
        for (Group g : groups) {
            if (!g.visible()) {
                continue;
            }
            List<Group> chain = new ArrayList<>();
            Group cur = g;
            while (cur.parent() != null && !animated.contains(cur.uuid())) {
                chain.add(cur);
                cur = byName.get(cur.parent());
            }
            Matrix4f rel = new Matrix4f();
            for (int i = chain.size() - 1; i >= 0; i--) {
                rel.mul(affine(chain.get(i).origin(), chain.get(i).rotation()));
            }
            for (JsonObject e : g.own()) {
                collected.get(cur.name()).add(new Item(e, new Matrix4f(rel)));
            }
        }
        String firstRoot = groups.stream().filter(g -> g.parent() == null).map(Group::name).findFirst().orElse(null);
        if (firstRoot != null) {
            for (Map.Entry<String, JsonObject> e : elements.entrySet()) {
                if (!inTree.contains(e.getKey()) && isCube(e.getValue())) {
                    collected.get(firstRoot).add(new Item(e.getValue(), new Matrix4f()));
                }
            }
        }
        Map<String, Integer> index = new HashMap<>();
        List<Rig.Bone> bones = new ArrayList<>();
        for (Group g : groups) {
            String model = null;
            float scale = 1f;
            List<Item> items = collected.get(g.name());
            if (g.visible() && !items.isEmpty()) {
                float s = writeBone(items, g, modelId, modelDir, itemDir, texRefs, texSizes, texByUuid);
                if (!Float.isNaN(s)) {
                    model = "npc:" + modelId + "/" + g.name();
                    scale = s;
                }
            }
            int parent = g.parent() == null ? -1 : index.getOrDefault(g.parent(), -1);
            index.put(g.name(), bones.size());
            bones.add(new Rig.Bone(g.name(), parent, new Vector3f(g.origin()), new Vector3f(g.rotation()), model, scale, g.visible()));
        }
        Map<String, Rig.Animation> animations = new LinkedHashMap<>();
        Map<String, String> uuidToBone = new HashMap<>();
        for (Group g : groups) {
            if (g.uuid() != null) {
                uuidToBone.put(g.uuid(), g.name());
            }
        }
        for (JsonElement ae : anims) {
            JsonObject a = ae.getAsJsonObject();
            String name = a.has("name") ? a.get("name").getAsString() : "anim";
            float length = a.has("length") ? num(a.get("length")) : 0f;
            String loop = a.has("loop") ? a.get("loop").getAsString() : "once";
            Map<String, Map<String, Rig.Channel>> chans = new HashMap<>();
            if (a.has("animators")) {
                for (Map.Entry<String, JsonElement> an : a.getAsJsonObject("animators").entrySet()) {
                    String bone = uuidToBone.get(an.getKey());
                    JsonObject o = an.getValue().getAsJsonObject();
                    if (bone == null || !o.has("keyframes")) {
                        continue;
                    }
                    Map<String, List<Rig.Key>> keys = new HashMap<>();
                    for (JsonElement ke : o.getAsJsonArray("keyframes")) {
                        JsonObject k = ke.getAsJsonObject();
                        String ch = k.has("channel") ? k.get("channel").getAsString() : "";
                        if (!ch.equals("rotation") && !ch.equals("position") && !ch.equals("scale")) {
                            continue;
                        }
                        JsonArray pts = k.has("data_points") ? k.getAsJsonArray("data_points") : new JsonArray();
                        if (pts.isEmpty()) {
                            continue;
                        }
                        float[][] p = new float[pts.size()][];
                        for (int i = 0; i < pts.size(); i++) {
                            JsonObject dp = pts.get(i).getAsJsonObject();
                            p[i] = new float[]{num(dp.get("x")), num(dp.get("y")), num(dp.get("z"))};
                        }
                        String interp = k.has("interpolation") ? k.get("interpolation").getAsString() : "linear";
                        keys.computeIfAbsent(ch, c -> new ArrayList<>()).add(new Rig.Key(num(k.get("time")), interp, p));
                    }
                    Map<String, Rig.Channel> map = new HashMap<>();
                    for (Map.Entry<String, List<Rig.Key>> e : keys.entrySet()) {
                        e.getValue().sort(Comparator.comparingDouble(Rig.Key::time));
                        map.put(e.getKey(), new Rig.Channel(e.getValue()));
                    }
                    if (!map.isEmpty()) {
                        chans.put(bone, map);
                    }
                }
            }
            animations.put(name, new Rig.Animation(name, length, "loop".equals(loop), "hold".equals(loop), chans));
        }
        float[] bounds = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (JsonObject e : elements.values()) {
            if (!isCube(e) || !e.has("from")) {
                continue;
            }
            Vector3f f = vec(e, "from", 0);
            Vector3f t = vec(e, "to", 0);
            bounds[0] = Math.min(bounds[0], Math.min(f.x, t.x));
            bounds[1] = Math.min(bounds[1], Math.min(f.y, t.y));
            bounds[2] = Math.min(bounds[2], Math.min(f.z, t.z));
            bounds[3] = Math.max(bounds[3], Math.max(f.x, t.x));
            bounds[4] = Math.max(bounds[4], Math.max(f.y, t.y));
            bounds[5] = Math.max(bounds[5], Math.max(f.z, t.z));
        }
        if (bounds[0] > bounds[3]) {
            bounds = new float[]{-8, 0, -8, 8, 32, 8};
        }
        return new Rig(modelId, bounds, bones, animations);
    }

    private static boolean isCube(JsonObject e) {
        return (!e.has("type") || e.get("type").getAsString().equals("cube")) && visible(e);
    }

    private static void walk(JsonElement node, String parent, Map<String, JsonObject> elements, List<Group> groups,
                             Map<String, Group> byName, Set<String> used, Set<String> inTree) {
        if (node.isJsonPrimitive()) {
            inTree.add(node.getAsString());
            return;
        }
        JsonObject n = node.getAsJsonObject();
        String base = safe(n.has("name") ? n.get("name").getAsString() : "bone");
        String name = base;
        int k = 2;
        while (used.contains(name)) {
            name = base + "_" + k++;
        }
        used.add(name);
        List<JsonObject> own = new ArrayList<>();
        JsonArray children = n.has("children") ? n.getAsJsonArray("children") : new JsonArray();
        for (JsonElement c : children) {
            if (c.isJsonPrimitive()) {
                JsonObject e = elements.get(c.getAsString());
                if (e != null && isCube(e)) {
                    own.add(e);
                }
            }
        }
        Group g = new Group(name, n.has("uuid") ? n.get("uuid").getAsString() : null, parent,
                vec(n, "origin", 0), vec(n, "rotation", 0), visible(n), own);
        groups.add(g);
        byName.put(name, g);
        for (JsonElement c : children) {
            walk(c, name, elements, groups, byName, used, inTree);
        }
    }

    private static float writeBone(List<Item> items, Group bone, String modelId, Path modelDir, Path itemDir,
                                   Map<Integer, String> texRefs, Map<Integer, float[]> texSizes, Map<String, Integer> texByUuid) throws IOException {
        Vector3f pivot = bone.origin();
        record Box(Vector3f lo, Vector3f hi, Vector3f c2, Matrix3f r, JsonObject e) {
        }
        List<Box> boxes = new ArrayList<>();
        float ext = 0f;
        for (Item it : items) {
            JsonObject e = it.element();
            float inf = e.has("inflate") ? num(e.get("inflate")) : 0f;
            Vector3f f = vec(e, "from", 0);
            Vector3f t = vec(e, "to", 0);
            Vector3f lo = new Vector3f(Math.min(f.x, t.x) - inf, Math.min(f.y, t.y) - inf, Math.min(f.z, t.z) - inf);
            Vector3f hi = new Vector3f(Math.max(f.x, t.x) + inf, Math.max(f.y, t.y) + inf, Math.max(f.z, t.z) + inf);
            Matrix4f m = new Matrix4f(it.rel()).mul(affine(vec(e, "origin", 0), vec(e, "rotation", 0)));
            Vector3f c = new Vector3f(lo).add(hi).mul(0.5f);
            Vector3f c2 = m.transformPosition(new Vector3f(c));
            Matrix3f r = new Matrix3f();
            m.get3x3(r);
            Vector3f l = new Vector3f(lo).sub(c);
            Vector3f h = new Vector3f(hi).sub(c);
            boxes.add(new Box(l, h, c2, r, e));
            for (int i = 0; i < 8; i++) {
                Vector3f p = new Vector3f((i & 1) == 0 ? l.x : h.x, (i & 2) == 0 ? l.y : h.y, (i & 4) == 0 ? l.z : h.z);
                r.transform(p).add(c2).sub(pivot);
                ext = Math.max(ext, Math.max(Math.abs(p.x), Math.max(Math.abs(p.y), Math.abs(p.z))));
            }
        }
        float s = ext <= LIMIT ? 1f : LIMIT / ext;
        JsonArray out = new JsonArray();
        Set<Integer> usedTex = new HashSet<>();
        for (Box b : boxes) {
            Vector3f jc = new Vector3f(b.c2()).sub(pivot).mul(s).add(8, 8, 8);
            JsonObject el = new JsonObject();
            el.add("from", arr(jc.x + b.lo().x * s, jc.y + b.lo().y * s, jc.z + b.lo().z * s));
            el.add("to", arr(jc.x + b.hi().x * s, jc.y + b.hi().y * s, jc.z + b.hi().z * s));
            float[] ang = eulerZyx(b.r());
            if (Math.abs(ang[0]) > 1e-4 || Math.abs(ang[1]) > 1e-4 || Math.abs(ang[2]) > 1e-4) {
                JsonObject rot = new JsonObject();
                rot.add("origin", arr(jc.x, jc.y, jc.z));
                rot.addProperty("x", r4(ang[0]));
                rot.addProperty("y", r4(ang[1]));
                rot.addProperty("z", r4(ang[2]));
                el.add("rotation", rot);
            }
            JsonObject faces = new JsonObject();
            if (b.e().has("faces")) {
                for (Map.Entry<String, JsonElement> fe : b.e().getAsJsonObject("faces").entrySet()) {
                    JsonObject f = fe.getValue().getAsJsonObject();
                    if (!f.has("texture") || f.get("texture").isJsonNull() || !f.has("uv")) {
                        continue;
                    }
                    JsonElement te = f.get("texture");
                    Integer ti;
                    if (te.isJsonPrimitive() && te.getAsJsonPrimitive().isNumber()) {
                        ti = te.getAsInt();
                    } else if (te.isJsonPrimitive() && te.getAsJsonPrimitive().isBoolean()) {
                        ti = null;
                    } else {
                        ti = texByUuid.get(te.getAsString());
                    }
                    if (ti == null || !texSizes.containsKey(ti)) {
                        continue;
                    }
                    float[] ts = texSizes.get(ti);
                    JsonArray uv = f.getAsJsonArray("uv");
                    JsonObject face = new JsonObject();
                    face.add("uv", arr(num(uv.get(0)) * 16f / ts[0], num(uv.get(1)) * 16f / ts[1], num(uv.get(2)) * 16f / ts[0], num(uv.get(3)) * 16f / ts[1]));
                    face.addProperty("texture", "#" + ti);
                    if (f.has("rotation") && num(f.get("rotation")) != 0f) {
                        face.addProperty("rotation", (int) num(f.get("rotation")));
                    }
                    usedTex.add(ti);
                    faces.add(fe.getKey(), face);
                }
            }
            if (faces.isEmpty()) {
                continue;
            }
            el.add("faces", faces);
            out.add(el);
        }
        if (out.isEmpty()) {
            return Float.NaN;
        }
        JsonObject tex = new JsonObject();
        String particle = null;
        for (int ti : usedTex.stream().sorted().toList()) {
            tex.addProperty(String.valueOf(ti), texRefs.get(ti));
            if (particle == null) {
                particle = texRefs.get(ti);
            }
        }
        if (particle != null) {
            tex.addProperty("particle", particle);
        }
        JsonObject model = new JsonObject();
        model.add("textures", tex);
        model.add("elements", out);
        Files.writeString(modelDir.resolve(bone.name() + ".json"), GSON.toJson(model), StandardCharsets.UTF_8);
        JsonObject inner = new JsonObject();
        inner.addProperty("type", "minecraft:model");
        inner.addProperty("model", "npc:item/" + modelId + "/" + bone.name());
        JsonObject item = new JsonObject();
        item.add("model", inner);
        Files.writeString(itemDir.resolve(bone.name() + ".json"), GSON.toJson(item), StandardCharsets.UTF_8);
        return s;
    }

    private static JsonArray arr(float... v) {
        JsonArray a = new JsonArray();
        for (float f : v) {
            a.add(r4(f));
        }
        return a;
    }

    private static void wipe(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}
