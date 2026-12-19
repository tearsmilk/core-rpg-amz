package dev.tearsmilk.prisonyfy.core;

import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class Legacy {

    private static final Pattern NAME = Pattern.compile("(?i)blockyfy(?!:)");

    private Legacy() {
    }

    public static void migrate(JavaPlugin plugin) {
        Path now = plugin.getDataFolder().toPath();
        Path old = now.resolveSibling("Blockyfy");
        if (Files.exists(now) || !Files.isDirectory(old)) {
            return;
        }
        try {
            Files.move(old, now);
            int files = 0;
            List<Path> ymls;
            try (Stream<Path> s = Files.walk(now)) {
                ymls = s.filter(p -> p.toString().endsWith(".yml")).toList();
            }
            for (Path p : ymls) {
                String text = Files.readString(p, StandardCharsets.UTF_8);
                Matcher m = NAME.matcher(text);
                StringBuilder sb = new StringBuilder();
                boolean changed = false;
                while (m.find()) {
                    String g = m.group();
                    String r = g.equals("BLOCKYFY") ? "PRISONYFY" : Character.isUpperCase(g.charAt(0)) ? "Prisonyfy" : "prisonyfy";
                    m.appendReplacement(sb, r);
                    changed = true;
                }
                m.appendTail(sb);
                if (changed) {
                    Files.writeString(p, sb.toString(), StandardCharsets.UTF_8);
                    files++;
                }
            }
            plugin.getLogger().info("Данные перенесены из plugins/Blockyfy, обновлено файлов: " + files);
        } catch (IOException e) {
            plugin.getLogger().severe("Не удалось перенести plugins/Blockyfy: " + e.getMessage());
        }
    }
}
