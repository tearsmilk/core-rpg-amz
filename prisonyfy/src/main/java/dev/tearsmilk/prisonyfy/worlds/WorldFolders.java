package dev.tearsmilk.prisonyfy.worlds;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public final class WorldFolders {

    private WorldFolders() {
    }

    public static boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9_\\-]{1,48}");
    }

    public static boolean isWorldFolder(File dir) {
        return dir != null && dir.isDirectory() && new File(dir, "level.dat").isFile();
    }

    public static boolean isDimension(File root, String name) {
        File[] dirs = root == null || name == null ? null : root.listFiles(File::isDirectory);
        if (dirs == null) {
            return false;
        }
        for (File d : dirs) {
            if (new File(d, "dimensions/minecraft/" + name.toLowerCase(Locale.ROOT) + "/region").isDirectory()) {
                return true;
            }
        }
        return false;
    }

    public static List<String> scan(File root, Collection<String> exclude) {
        Set<String> ex = exclude.stream().map(s -> s.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
        List<String> out = new ArrayList<>();
        File[] files = root.listFiles();
        if (files == null) {
            return out;
        }
        for (File f : files) {
            if (validName(f.getName()) && isWorldFolder(f) && !ex.contains(f.getName().toLowerCase(Locale.ROOT))) {
                out.add(f.getName());
            }
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }
}
