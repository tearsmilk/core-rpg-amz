package dev.tearsmilk.modyfy.voice;

import dev.tearsmilk.modyfy.ModyfyPlugin;
import dev.tearsmilk.modyfy.core.Module;
import org.bukkit.Bukkit;

public final class VoiceModule implements Module {

    private final ModyfyPlugin plugin;

    public VoiceModule(ModyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "voice";
    }

    @Override
    public boolean available() {
        return Bukkit.getPluginManager().getPlugin("voicechat") != null;
    }

    @Override
    public void enable() {
        plugin.getLogger().info("Голосовой модуль: режим " + plugin.getConfig().getString("modules.voice.mode", "faction-groups") + ", пока не реализован");
    }
}
