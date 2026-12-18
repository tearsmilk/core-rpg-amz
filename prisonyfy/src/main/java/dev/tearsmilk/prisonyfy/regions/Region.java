package dev.tearsmilk.prisonyfy.regions;

import java.util.EnumMap;
import java.util.Map;
import java.util.StringJoiner;

public final class Region {

    private final String name;
    private Cuboid box;
    private int priority;
    private final EnumMap<Flag, Boolean> flags = new EnumMap<>(Flag.class);
    private String greeting;
    private String farewell;
    private String display;

    public Region(String name, Cuboid box) {
        this.name = name;
        this.box = box;
    }

    public String name() {
        return name;
    }

    public Cuboid box() {
        return box;
    }

    public void box(Cuboid box) {
        this.box = box;
    }

    public int priority() {
        return priority;
    }

    public void priority(int priority) {
        this.priority = priority;
    }

    public Boolean flag(Flag f) {
        return flags.get(f);
    }

    public void flag(Flag f, Boolean v) {
        if (v == null) {
            flags.remove(f);
        } else {
            flags.put(f, v);
        }
    }

    public Map<Flag, Boolean> flags() {
        return flags;
    }

    public String greeting() {
        return greeting;
    }

    public void greeting(String greeting) {
        this.greeting = greeting == null || greeting.isEmpty() ? null : greeting;
    }

    public String farewell() {
        return farewell;
    }

    public void farewell(String farewell) {
        this.farewell = farewell == null || farewell.isEmpty() ? null : farewell;
    }

    public String display() {
        return display == null ? name : display;
    }

    public String rawDisplay() {
        return display;
    }

    public void display(String display) {
        this.display = display == null || display.isEmpty() ? null : display;
    }

    public String serializeFlags() {
        StringJoiner j = new StringJoiner(";");
        for (Map.Entry<Flag, Boolean> e : flags.entrySet()) {
            j.add(e.getKey().id() + "=" + Flag.state(e.getValue()));
        }
        return j.toString();
    }

    public void parseFlags(String s) {
        flags.clear();
        if (s == null || s.isBlank()) {
            return;
        }
        for (String part : s.split(";")) {
            int i = part.indexOf('=');
            if (i <= 0) {
                continue;
            }
            Flag f = Flag.byId(part.substring(0, i).trim());
            Boolean v = Flag.parseState(part.substring(i + 1).trim());
            if (f != null && v != null) {
                flags.put(f, v);
            }
        }
    }
}
