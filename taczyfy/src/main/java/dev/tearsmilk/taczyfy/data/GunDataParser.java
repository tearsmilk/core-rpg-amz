package dev.tearsmilk.taczyfy.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;

import java.io.IOException;
import java.io.Reader;

public final class GunDataParser {

    private static final Gson GSON = new GsonBuilder()
            .setStrictness(Strictness.LENIENT)
            .registerTypeAdapter(DistanceDamagePair.class, (JsonDeserializer<DistanceDamagePair>) (json, type, ctx) -> {
                JsonObject obj = json.getAsJsonObject();
                JsonElement d = obj.get("distance");
                float distance;
                if (d == null) {
                    distance = Float.MAX_VALUE;
                } else if (d.isJsonPrimitive() && d.getAsJsonPrimitive().isString()) {
                    String s = d.getAsString().trim();
                    distance = s.equalsIgnoreCase("infinite") ? Float.MAX_VALUE : Float.parseFloat(s);
                } else {
                    distance = d.getAsFloat();
                }
                float damage = obj.has("damage") ? obj.get("damage").getAsFloat() : 0f;
                return new DistanceDamagePair(distance, damage);
            })
            .registerTypeAdapter(Ignite.class, (JsonDeserializer<Ignite>) (json, type, ctx) -> {
                if (json.isJsonPrimitive()) {
                    boolean v = json.getAsBoolean();
                    return new Ignite(v, v);
                }
                JsonObject obj = json.getAsJsonObject();
                boolean entity = obj.has("entity") && obj.get("entity").getAsBoolean();
                boolean block = obj.has("block") && obj.get("block").getAsBoolean();
                return new Ignite(entity, block);
            })
            .create();

    private GunDataParser() {
    }

    public static GunData parse(Reader reader) throws IOException {
        JsonReader json = new JsonReader(reader);
        json.setStrictness(Strictness.LENIENT);
        try {
            GunData data = GSON.fromJson(json, GunData.class);
            if (data == null) {
                throw new IOException("пустой файл");
            }
            if (data.bullet == null) {
                data.bullet = new BulletData();
            }
            if (data.reload == null) {
                data.reload = new ReloadData();
            }
            if (data.fireModes == null || data.fireModes.isEmpty()) {
                data.fireModes = new java.util.ArrayList<>(java.util.List.of(FireMode.SEMI));
            }
            data.fireModes.removeIf(m -> m == null || m == FireMode.UNKNOWN);
            if (data.fireModes.isEmpty()) {
                data.fireModes.add(FireMode.SEMI);
            }
            if (data.recoil == null) {
                data.recoil = new Recoil();
            }
            if (data.burst == null) {
                data.burst = new BurstData();
            }
            if (data.movementSpeed == null) {
                data.movementSpeed = new MoveSpeed();
            }
            if (data.fireSound == null) {
                data.fireSound = new FireSound();
            }
            return data;
        } catch (JsonParseException | IllegalStateException | NumberFormatException e) {
            throw new IOException(e.getMessage(), e);
        }
    }
}
