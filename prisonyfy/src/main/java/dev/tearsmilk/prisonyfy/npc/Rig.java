package dev.tearsmilk.prisonyfy.npc;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Rig {

    record Key(float time, String interp, float[][] points) {
    }

    static final class Channel {
        final List<Key> keys;

        Channel(List<Key> keys) {
            this.keys = keys;
        }

        private static float[] pre(Key k) {
            return k.points()[0];
        }

        private static float[] post(Key k) {
            return k.points()[k.points().length - 1];
        }

        float[] at(float t) {
            Key first = keys.getFirst();
            Key last = keys.getLast();
            if (t <= first.time()) {
                return t < first.time() ? pre(first) : post(first);
            }
            if (t >= last.time()) {
                return post(last);
            }
            int i = 0;
            while (keys.get(i + 1).time() <= t) {
                i++;
            }
            Key a = keys.get(i);
            Key b = keys.get(i + 1);
            float span = b.time() - a.time();
            float alpha = span <= 0 ? 0 : (t - a.time()) / span;
            float[] p1 = post(a);
            float[] p2 = pre(b);
            if ("step".equals(a.interp())) {
                return p1;
            }
            float[] out = new float[3];
            if ("catmullrom".equals(a.interp()) || "catmullrom".equals(b.interp())) {
                float[] p0 = i > 0 ? post(keys.get(i - 1)) : p1;
                float[] p3 = i + 2 < keys.size() ? pre(keys.get(i + 2)) : p2;
                float t2 = alpha * alpha;
                float t3 = t2 * alpha;
                for (int c = 0; c < 3; c++) {
                    float v0 = (p2[c] - p0[c]) * 0.5f;
                    float v1 = (p3[c] - p1[c]) * 0.5f;
                    out[c] = (2 * p1[c] - 2 * p2[c] + v0 + v1) * t3 + (-3 * p1[c] + 3 * p2[c] - 2 * v0 - v1) * t2 + v0 * alpha + p1[c];
                }
                return out;
            }
            for (int c = 0; c < 3; c++) {
                out[c] = p1[c] + (p2[c] - p1[c]) * alpha;
            }
            return out;
        }
    }

    record Animation(String name, float length, boolean loop, boolean hold, Map<String, Map<String, Channel>> bones) {
    }

    static final class Bone {
        final String name;
        final int parent;
        final Vector3f origin;
        final Vector3f rotation;
        final String model;
        final float scale;
        final boolean visible;

        Bone(String name, int parent, Vector3f origin, Vector3f rotation, String model, float scale, boolean visible) {
            this.name = name;
            this.parent = parent;
            this.origin = origin;
            this.rotation = rotation;
            this.model = model;
            this.scale = scale;
            this.visible = visible;
        }
    }

    final String id;
    final List<Bone> bones = new ArrayList<>();
    final Map<String, Animation> animations = new LinkedHashMap<>();
    final float[] bounds;

    private static Vector3f vec(JsonElement e) {
        JsonArray a = e.getAsJsonArray();
        return new Vector3f(a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat());
    }

    Rig(String id, float[] bounds, List<Bone> bones, Map<String, Animation> animations) {
        this.id = id;
        this.bounds = bounds;
        this.bones.addAll(bones);
        this.animations.putAll(animations);
    }

    private static float nonZero(float v) {
        if (Math.abs(v) < 1.0e-3f) {
            return v < 0 ? -1.0e-3f : 1.0e-3f;
        }
        return v;
    }

    Rig(Reader reader) {
        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
        id = root.get("id").getAsString();
        JsonArray b = root.getAsJsonArray("bounds");
        bounds = new float[6];
        for (int i = 0; i < 6; i++) {
            bounds[i] = b.get(i).getAsFloat();
        }
        Map<String, Integer> index = new HashMap<>();
        for (JsonElement el : root.getAsJsonArray("bones")) {
            JsonObject o = el.getAsJsonObject();
            String name = o.get("name").getAsString();
            int parent = o.has("parent") && !o.get("parent").isJsonNull() ? index.getOrDefault(o.get("parent").getAsString(), -1) : -1;
            String model = o.has("model") && !o.get("model").isJsonNull() ? o.get("model").getAsString() : null;
            index.put(name, bones.size());
            bones.add(new Bone(name, parent, vec(o.get("origin")), vec(o.get("rotation")), model,
                    o.get("scale").getAsFloat(), !o.has("visible") || o.get("visible").getAsBoolean()));
        }
        for (JsonElement el : root.getAsJsonArray("animations")) {
            JsonObject a = el.getAsJsonObject();
            Map<String, Map<String, Channel>> chans = new HashMap<>();
            for (Map.Entry<String, JsonElement> be : a.getAsJsonObject("bones").entrySet()) {
                Map<String, Channel> map = new HashMap<>();
                for (Map.Entry<String, JsonElement> ce : be.getValue().getAsJsonObject().entrySet()) {
                    List<Key> keys = new ArrayList<>();
                    for (JsonElement ke : ce.getValue().getAsJsonArray()) {
                        JsonObject k = ke.getAsJsonObject();
                        JsonArray pts = k.getAsJsonArray("p");
                        float[][] p = new float[pts.size()][];
                        for (int i = 0; i < pts.size(); i++) {
                            JsonArray v = pts.get(i).getAsJsonArray();
                            p[i] = new float[]{v.get(0).getAsFloat(), v.get(1).getAsFloat(), v.get(2).getAsFloat()};
                        }
                        keys.add(new Key(k.get("t").getAsFloat(), k.get("i").getAsString(), p));
                    }
                    if (!keys.isEmpty()) {
                        map.put(ce.getKey(), new Channel(keys));
                    }
                }
                chans.put(be.getKey(), map);
            }
            String loop = a.has("loop") ? a.get("loop").getAsString() : "once";
            String name = a.get("name").getAsString();
            animations.put(name, new Animation(name, a.get("length").getAsFloat(), "loop".equals(loop), "hold".equals(loop), chans));
        }
    }

    Matrix4f[] pose(Animation anim, float t) {
        Matrix4f[] world = new Matrix4f[bones.size()];
        for (int i = 0; i < bones.size(); i++) {
            Bone bone = bones.get(i);
            Map<String, Channel> ch = anim == null ? null : anim.bones().get(bone.name);
            float rx = bone.rotation.x;
            float ry = bone.rotation.y;
            float rz = bone.rotation.z;
            float ox = 0;
            float oy = 0;
            float oz = 0;
            float sx = 1;
            float sy = 1;
            float sz = 1;
            if (ch != null) {
                Channel r = ch.get("rotation");
                if (r != null) {
                    float[] v = r.at(t);
                    rx -= v[0];
                    ry -= v[1];
                    rz += v[2];
                }
                Channel p = ch.get("position");
                if (p != null) {
                    float[] v = p.at(t);
                    ox = -v[0];
                    oy = v[1];
                    oz = v[2];
                }
                Channel s = ch.get("scale");
                if (s != null) {
                    float[] v = s.at(t);
                    sx = nonZero(v[0]);
                    sy = nonZero(v[1]);
                    sz = nonZero(v[2]);
                }
            }
            Matrix4f local = new Matrix4f()
                    .translate(bone.origin.x + ox, bone.origin.y + oy, bone.origin.z + oz)
                    .rotateZYX((float) Math.toRadians(rz), (float) Math.toRadians(ry), (float) Math.toRadians(rx))
                    .scale(sx, sy, sz)
                    .translate(-bone.origin.x, -bone.origin.y, -bone.origin.z);
            world[i] = bone.parent >= 0 ? new Matrix4f(world[bone.parent]).mul(local) : local;
        }
        return world;
    }

    Matrix4f display(Matrix4f boneWorld, Bone bone, Matrix4f placement) {
        return new Matrix4f(placement)
                .scale(1f / 16f)
                .mul(boneWorld)
                .translate(bone.origin)
                .scale(16f / bone.scale);
    }
}
