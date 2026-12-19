package dev.tearsmilk.taczyfy.gun;

import dev.tearsmilk.taczyfy.data.GunData;

import java.util.List;
import java.util.Map;

public record GunDefinition(
        String id,
        String name,
        String model,
        List<String> lore,
        GunData data,
        Map<String, GunSound> sounds,
        String pack
) {

    public GunSound sound(String key) {
        return sounds.get(key);
    }
}
