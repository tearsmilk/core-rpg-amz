package dev.tearsmilk.prisonyfy.menus;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record MenuAction(Type type, String arg) {

    public enum Type {
        PLAYER, CONSOLE, MESSAGE, CLOSE, OPEN, SOUND, URL, BROADCAST, REFRESH
    }

    private static final Pattern P = Pattern.compile("^\\s*\\[([A-Za-z_]+)]\\s*(.*)$", Pattern.DOTALL);

    public static MenuAction parse(String line) {
        if (line == null) {
            return null;
        }
        Matcher m = P.matcher(line);
        if (!m.matches()) {
            return null;
        }
        Type t;
        try {
            t = Type.valueOf(m.group(1).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
        String arg = m.group(2).trim();
        if ((t == Type.PLAYER || t == Type.CONSOLE) && arg.startsWith("/")) {
            arg = arg.substring(1);
        }
        return new MenuAction(t, arg);
    }
}
