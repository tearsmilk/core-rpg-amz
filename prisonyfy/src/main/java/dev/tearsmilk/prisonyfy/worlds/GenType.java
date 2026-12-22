package dev.tearsmilk.prisonyfy.worlds;

import java.util.Locale;

public enum GenType {
    VOID, NORMAL, FLAT;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static GenType parse(String s) {
        if (s == null) {
            return null;
        }
        for (GenType t : values()) {
            if (t.id().equalsIgnoreCase(s)) {
                return t;
            }
        }
        return null;
    }
}
