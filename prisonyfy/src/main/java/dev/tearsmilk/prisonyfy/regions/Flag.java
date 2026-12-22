package dev.tearsmilk.prisonyfy.regions;

import java.util.Locale;

public enum Flag {
    BUILD("build", null, true),
    BREAK("break", BUILD, true),
    PLACE("place", BUILD, true),
    INTERACT("interact", null, true),
    CONTAINER("container", INTERACT, true),
    PVP("pvp", null, false),
    MOB_DAMAGE("mob-damage", null, false),
    DAMAGE("damage", null, false),
    FALL_DAMAGE("fall-damage", DAMAGE, false),
    HUNGER("hunger", null, false),
    ITEM_DROP("item-drop", null, false),
    ITEM_PICKUP("item-pickup", null, false),
    MOB_SPAWNING("mob-spawning", null, false),
    EXPLOSIONS("explosions", null, false),
    FIRE_SPREAD("fire-spread", null, false),
    LEAF_DECAY("leaf-decay", null, false),
    ENTRY("entry", null, true);

    private final String id;
    private final Flag parent;
    private final boolean bypassable;

    Flag(String id, Flag parent, boolean bypassable) {
        this.id = id;
        this.parent = parent;
        this.bypassable = bypassable;
    }

    public String id() {
        return id;
    }

    public Flag parent() {
        return parent;
    }

    public boolean bypassable() {
        return bypassable;
    }

    public static Flag byId(String id) {
        if (id == null) {
            return null;
        }
        String s = id.toLowerCase(Locale.ROOT).replace('_', '-');
        for (Flag f : values()) {
            if (f.id.equals(s)) {
                return f;
            }
        }
        return null;
    }

    public static Boolean parseState(String s) {
        if (s == null) {
            return null;
        }
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "allow", "true", "on", "yes" -> Boolean.TRUE;
            case "deny", "false", "off", "no" -> Boolean.FALSE;
            default -> null;
        };
    }

    public static String state(boolean v) {
        return v ? "allow" : "deny";
    }
}
