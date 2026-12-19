package dev.tearsmilk.taczyfy.gun;

import org.bukkit.configuration.ConfigurationSection;

public record GunSound(String key, float volume, float pitch) {

    public static GunSound read(ConfigurationSection section, String path, GunSound fallback) {
        if (section == null) {
            return fallback;
        }
        if (section.isString(path)) {
            return new GunSound(section.getString(path), fallback == null ? 1f : fallback.volume(), fallback == null ? 1f : fallback.pitch());
        }
        ConfigurationSection s = section.getConfigurationSection(path);
        if (s == null) {
            return fallback;
        }
        String key = s.getString("sound", fallback == null ? null : fallback.key());
        if (key == null || key.isBlank()) {
            return null;
        }
        float volume = (float) s.getDouble("volume", fallback == null ? 1f : fallback.volume());
        float pitch = (float) s.getDouble("pitch", fallback == null ? 1f : fallback.pitch());
        return new GunSound(key, volume, pitch);
    }
}
