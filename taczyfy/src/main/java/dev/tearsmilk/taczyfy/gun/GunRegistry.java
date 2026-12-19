package dev.tearsmilk.taczyfy.gun;

import dev.tearsmilk.taczyfy.TaCZyfyPlugin;
import dev.tearsmilk.taczyfy.data.GunData;
import dev.tearsmilk.taczyfy.data.GunDataParser;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

public final class GunRegistry {

    private static final List<String> SOUND_KEYS = List.of("shoot", "dry", "reload_start", "reload_feed", "reload_end", "bolt", "draw", "mode", "hit_block", "hit_entity", "headshot");

    private static final java.util.Set<String> ACTIONS = java.util.Set.of("draw", "draw_empty", "shoot", "reload_tactical", "reload_empty", "inspect", "inspect_empty", "put_away", "aim:shoot", "aim_in", "run_in");

    private final TaCZyfyPlugin plugin;
    private final Map<String, GunDefinition> guns = new LinkedHashMap<>();
    private final Map<String, AmmoDefinition> ammo = new LinkedHashMap<>();

    public GunRegistry(TaCZyfyPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        guns.clear();
        ammo.clear();
        File root = new File(plugin.getDataFolder(), "gunpacks");
        File[] packs = root.listFiles(File::isDirectory);
        if (packs == null) {
            return;
        }
        java.util.Arrays.sort(packs);
        for (File pack : packs) {
            try {
                loadPack(pack);
            } catch (Exception e) {
                plugin.getLogger().warning("Ганпак " + pack.getName() + " не загружен: " + e.getMessage());
            }
        }
        for (GunDefinition gun : guns.values()) {
            String ammoId = gun.data().ammo;
            if (ammoId != null && !ammo.containsKey(ammoId)) {
                ammo.put(ammoId, defaultAmmo(ammoId, gun.pack()));
            }
        }
        plugin.getLogger().info("Загружено оружия: " + guns.size() + ", патронов: " + ammo.size());
    }

    private void loadPack(File pack) throws IOException {
        File meta = new File(pack, "pack.yml");
        YamlConfiguration yml = meta.isFile() ? YamlConfiguration.loadConfiguration(meta) : new YamlConfiguration();
        String namespace = yml.getString("namespace", pack.getName().toLowerCase(Locale.ROOT));
        Map<String, File> discovered = discoverTaczData(pack.toPath());
        Map<String, Map<String, GunAnimation>> animations = readAnimations(new File(pack, "animations.json"));
        ConfigurationSection gunSection = yml.getConfigurationSection("guns");
        if (gunSection != null) {
            for (String key : gunSection.getKeys(false)) {
                ConfigurationSection s = gunSection.getConfigurationSection(key);
                if (s == null) {
                    continue;
                }
                String id = key.contains(":") ? key : namespace + ":" + key;
                String dataPath = s.getString("data");
                File dataFile = dataPath != null ? new File(pack, dataPath) : discovered.get(id);
                if (dataFile == null || !dataFile.isFile()) {
                    plugin.getLogger().warning("Оружие " + id + ": не найден файл данных " + dataPath);
                    continue;
                }
                discovered.remove(id);
                GunData data = readData(dataFile, id);
                if (data == null) {
                    continue;
                }
                guns.put(id, new GunDefinition(id,
                        s.getString("name", "<white>" + id),
                        s.getString("model", plugin.getConfig().getString("defaults.gun-model", "minecraft:iron_horse_armor")),
                        s.getStringList("lore"),
                        data,
                        sounds(s.getConfigurationSection("sounds")),
                        pack.getName(),
                        animations.get(s.getString("animation", ""))));
            }
        }
        for (Map.Entry<String, File> e : discovered.entrySet()) {
            GunData data = readData(e.getValue(), e.getKey());
            if (data == null) {
                continue;
            }
            guns.put(e.getKey(), new GunDefinition(e.getKey(), "<white>" + e.getKey(),
                    plugin.getConfig().getString("defaults.gun-model", "minecraft:iron_horse_armor"),
                    List.of(), data, sounds(null), pack.getName(), null));
        }
        ConfigurationSection ammoSection = yml.getConfigurationSection("ammo");
        if (ammoSection != null) {
            for (String key : ammoSection.getKeys(false)) {
                ConfigurationSection s = ammoSection.getConfigurationSection(key);
                if (s == null) {
                    continue;
                }
                String id = key.contains(":") ? key : namespace + ":" + key;
                ammo.put(id, new AmmoDefinition(id,
                        s.getString("name", "<white>" + id),
                        s.getString("model", plugin.getConfig().getString("defaults.ammo-model", "minecraft:iron_nugget")),
                        s.getStringList("lore"),
                        Math.max(1, Math.min(99, s.getInt("stack", 64))),
                        pack.getName()));
            }
        }
    }

    private Map<String, Map<String, GunAnimation>> readAnimations(File file) {
        Map<String, Map<String, GunAnimation>> out = new HashMap<>();
        if (!file.isFile()) {
            return out;
        }
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            com.google.gson.JsonObject root = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
            for (Map.Entry<String, com.google.gson.JsonElement> model : root.entrySet()) {
                Map<String, GunAnimation> anims = new HashMap<>();
                for (Map.Entry<String, com.google.gson.JsonElement> a : model.getValue().getAsJsonObject().entrySet()) {
                    com.google.gson.JsonObject o = a.getValue().getAsJsonObject();
                    int frames = o.get("frames").getAsInt();
                    double fps = o.get("fps").getAsDouble();
                    if (frames <= 0 || fps <= 0) {
                        continue;
                    }
                    anims.put(a.getKey(), new GunAnimation(a.getKey(), frames, fps,
                            o.has("length") ? o.get("length").getAsDouble() : frames / fps,
                            o.has("loop") && "loop".equals(o.get("loop").getAsString()) && !ACTIONS.contains(a.getKey()),
                            o.has("client") && o.get("client").getAsBoolean()));
                }
                out.put(model.getKey(), anims);
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Не удалось прочитать " + file.getPath() + ": " + e.getMessage());
        }
        return out;
    }

    private Map<String, File> discoverTaczData(Path pack) throws IOException {
        Map<String, File> out = new HashMap<>();
        Path data = pack.resolve("data");
        if (!Files.isDirectory(data)) {
            return out;
        }
        try (Stream<Path> namespaces = Files.list(data)) {
            for (Path ns : namespaces.filter(Files::isDirectory).toList()) {
                Path dir = ns.resolve("data").resolve("guns");
                if (!Files.isDirectory(dir)) {
                    continue;
                }
                try (Stream<Path> files = Files.list(dir)) {
                    for (Path f : files.filter(p -> p.toString().endsWith(".json")).toList()) {
                        String name = f.getFileName().toString();
                        name = name.substring(0, name.length() - 5);
                        if (name.endsWith("_data")) {
                            name = name.substring(0, name.length() - 5);
                        }
                        out.put(ns.getFileName().toString() + ":" + name, f.toFile());
                    }
                }
            }
        }
        return out;
    }

    private GunData readData(File file, String id) {
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            return GunDataParser.parse(reader);
        } catch (IOException e) {
            plugin.getLogger().warning("Оружие " + id + ": ошибка в " + file.getName() + ": " + e.getMessage());
            return null;
        }
    }

    private Map<String, GunSound> sounds(ConfigurationSection section) {
        ConfigurationSection defaults = plugin.getConfig().getConfigurationSection("defaults.sounds");
        Map<String, GunSound> out = new HashMap<>();
        for (String key : SOUND_KEYS) {
            GunSound fallback = GunSound.read(defaults, key, null);
            GunSound sound = GunSound.read(section, key, fallback);
            if (sound != null && sound.key() != null && !sound.key().isBlank()) {
                out.put(key, sound);
            }
        }
        return out;
    }

    private AmmoDefinition defaultAmmo(String id, String pack) {
        return new AmmoDefinition(id, "<white>Патроны " + id,
                plugin.getConfig().getString("defaults.ammo-model", "minecraft:iron_nugget"),
                List.of(), 64, pack);
    }

    public GunDefinition gun(String id) {
        return id == null ? null : guns.get(id);
    }

    public AmmoDefinition ammo(String id) {
        return id == null ? null : ammo.get(id);
    }

    public Collection<GunDefinition> guns() {
        return guns.values();
    }

    public Collection<AmmoDefinition> ammo() {
        return ammo.values();
    }

    public List<String> ids() {
        List<String> out = new ArrayList<>(guns.keySet());
        out.addAll(ammo.keySet());
        return out;
    }
}
