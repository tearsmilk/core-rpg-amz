package dev.tearsmilk.prisonyfy.motd;

import com.destroystokyo.paper.event.server.PaperServerListPingEvent;
import dev.tearsmilk.prisonyfy.PrisonyfyPlugin;
import dev.tearsmilk.prisonyfy.core.ConfigFile;
import dev.tearsmilk.prisonyfy.core.Module;
import dev.tearsmilk.prisonyfy.hud.Fx;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.util.CachedServerIcon;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class MotdModule implements Module, Listener {

    private static final net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer LEGACY =
            net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.builder().character('§').build();

    private record Entry(String first, String second) {
    }

    private final PrisonyfyPlugin plugin;
    private final List<Entry> entries = new ArrayList<>();
    private ConfigFile file;
    private CachedServerIcon icon;

    public MotdModule(PrisonyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "motd";
    }

    @Override
    public void enable() {
        file = new ConfigFile(plugin, "motd.yml");
        load();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @Override
    public void reload() {
        file.load();
        load();
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
    }

    private void load() {
        entries.clear();
        for (Map<?, ?> m : file.yaml().getMapList("motds")) {
            Object a = m.get("line1");
            Object b = m.get("line2");
            entries.add(new Entry(a == null ? "" : String.valueOf(a), b == null ? "" : String.valueOf(b)));
        }
        icon = null;
        String name = file.yaml().getString("icon", "server-icon.png");
        if (name == null || name.isBlank()) {
            return;
        }
        File f = new File(plugin.getDataFolder(), name);
        if (!f.exists() && plugin.getResource(name) != null) {
            plugin.saveResource(name, false);
        }
        if (!f.exists()) {
            plugin.getLogger().warning("motd.yml: нет файла иконки " + name);
            return;
        }
        try {
            icon = Bukkit.loadServerIcon(f);
        } catch (Exception e) {
            plugin.getLogger().warning("motd.yml: иконка " + name + " не загружена (нужен PNG 64x64): " + e.getMessage());
        }
    }

    private String fill(String s, PaperServerListPingEvent e) {
        return Fx.fill(s, "online", String.valueOf(e.getNumPlayers()), "max", String.valueOf(e.getMaxPlayers()));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPing(PaperServerListPingEvent e) {
        if (!file.yaml().getBoolean("enabled", true)) {
            return;
        }
        int max = file.yaml().getInt("max-players", 0);
        if (max > 0) {
            e.setMaxPlayers(max);
        }
        if (!entries.isEmpty()) {
            Entry en = entries.get(ThreadLocalRandom.current().nextInt(entries.size()));
            e.motd(Fx.parse(fill(en.first(), e)).append(Component.newline()).append(Fx.parse(fill(en.second(), e))));
        }
        if (icon != null) {
            e.setServerIcon(icon);
        }
        List<String> hover = file.yaml().getStringList("hover");
        if (!hover.isEmpty()) {
            e.getListedPlayers().clear();
            for (String line : hover) {
                String legacy = LEGACY.serialize(Fx.parse(fill(line, e)));
                e.getListedPlayers().add(new PaperServerListPingEvent.ListedPlayerInfo(legacy, UUID.randomUUID()));
            }
        }
        ConfigurationSection v = file.yaml().getConfigurationSection("version");
        if (v != null && v.getBoolean("enabled", false)) {
            e.setVersion(LEGACY.serialize(Fx.parse(fill(v.getString("text", ""), e))));
        }
    }
}
