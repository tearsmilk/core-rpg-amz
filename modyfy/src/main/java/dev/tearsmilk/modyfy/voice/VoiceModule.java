package dev.tearsmilk.modyfy.voice;

import dev.tearsmilk.modyfy.ModyfyPlugin;
import dev.tearsmilk.modyfy.core.Module;
import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.logging.Level;

public final class VoiceModule implements Module {

    private final ModyfyPlugin plugin;
    private Object bridge;

    public VoiceModule(ModyfyPlugin plugin) {
        this.plugin = plugin;
        if (voicechatPresent()) {
            try {
                bridge = register();
            } catch (Throwable t) {
                bridge = null;
                plugin.getLogger().log(Level.WARNING, "Не удалось подключиться к API Simple Voice Chat: " + t.getMessage(), t);
            }
        }
    }

    private static boolean voicechatPresent() {
        return Bukkit.getPluginManager().getPlugin("voicechat") != null;
    }

    private Object register() {
        RegisteredServiceProvider<de.maxhenkel.voicechat.api.BukkitVoicechatService> rsp =
                Bukkit.getServicesManager().getRegistration(de.maxhenkel.voicechat.api.BukkitVoicechatService.class);
        if (rsp == null) {
            plugin.getLogger().warning("Сервис Simple Voice Chat не найден, голосовой модуль недоступен");
            return null;
        }
        FactionVoice fv = new FactionVoice(plugin);
        rsp.getProvider().registerPlugin(fv);
        return fv;
    }

    @Override
    public String name() {
        return "voice";
    }

    @Override
    public boolean available() {
        return bridge != null && Bukkit.getPluginManager().getPlugin("Prisonyfy") != null;
    }

    @Override
    public void enable() {
        ((FactionVoice) bridge).start();
        plugin.getLogger().info("Голосовой модуль запущен: фракционные каналы Simple Voice Chat");
    }

    @Override
    public void disable() {
        if (bridge != null) {
            ((FactionVoice) bridge).stop();
        }
    }
}
