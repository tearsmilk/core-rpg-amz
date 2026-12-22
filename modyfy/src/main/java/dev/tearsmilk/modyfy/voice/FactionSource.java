package dev.tearsmilk.modyfy.voice;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

final class FactionSource {

    record Info(String id, String display) {
    }

    private static final String MODULE_CLASS = "dev.tearsmilk.prisonyfy.factions.FactionsModule";

    private Plugin owner;
    private Class<?> moduleClass;
    private Method moduleMethod;
    private Method ofMethod;
    private Method factionsMethod;
    private Method idMethod;
    private Method displayMethod;

    boolean ready() {
        Plugin p = Bukkit.getPluginManager().getPlugin("Prisonyfy");
        if (p == null || !p.isEnabled()) {
            return false;
        }
        if (p == owner && moduleClass != null) {
            return true;
        }
        try {
            Class<?> mc = Class.forName(MODULE_CLASS, true, p.getClass().getClassLoader());
            Class<?> fc = Class.forName(MODULE_CLASS + "$Faction", true, p.getClass().getClassLoader());
            moduleMethod = p.getClass().getMethod("module", Class.class);
            ofMethod = mc.getMethod("of", UUID.class);
            factionsMethod = mc.getMethod("factions");
            idMethod = fc.getMethod("id");
            displayMethod = fc.getMethod("display");
            moduleClass = mc;
            owner = p;
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            moduleClass = null;
            owner = null;
            return false;
        }
    }

    private Object module() {
        if (!ready()) {
            return null;
        }
        try {
            return moduleMethod.invoke(owner, moduleClass);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    Info of(UUID player) {
        Object m = module();
        if (m == null) {
            return null;
        }
        try {
            return info(ofMethod.invoke(m, player));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    Map<String, Info> all() {
        Map<String, Info> out = new LinkedHashMap<>();
        Object m = module();
        if (m == null) {
            return out;
        }
        try {
            Object raw = factionsMethod.invoke(m);
            if (raw instanceof Map<?, ?> map) {
                for (Object f : map.values()) {
                    Info i = info(f);
                    if (i != null) {
                        out.put(i.id(), i);
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            return out;
        }
        return out;
    }

    private Info info(Object f) throws ReflectiveOperationException {
        if (f == null) {
            return null;
        }
        return new Info(String.valueOf(idMethod.invoke(f)), String.valueOf(displayMethod.invoke(f)));
    }
}
