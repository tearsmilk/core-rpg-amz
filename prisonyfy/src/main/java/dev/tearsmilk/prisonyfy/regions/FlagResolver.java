package dev.tearsmilk.prisonyfy.regions;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class FlagResolver {

    public static final Comparator<Region> ORDER = Comparator.comparingInt((Region r) -> -r.priority())
            .thenComparingLong(r -> r.box().volume())
            .thenComparing(Region::name);

    private FlagResolver() {
    }

    public static boolean resolve(List<Region> sorted, Map<Flag, Boolean> world, Map<Flag, Boolean> global, Flag flag) {
        Boolean v = inRegions(sorted, flag);
        if (v == null && flag.parent() != null) {
            v = inRegions(sorted, flag.parent());
        }
        if (v == null) {
            v = world.get(flag);
        }
        if (v == null && flag.parent() != null) {
            v = world.get(flag.parent());
        }
        if (v == null) {
            v = global.get(flag);
        }
        if (v == null && flag.parent() != null) {
            v = global.get(flag.parent());
        }
        return v == null || v;
    }

    private static Boolean inRegions(List<Region> sorted, Flag flag) {
        for (Region r : sorted) {
            Boolean v = r.flag(flag);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    public static List<Region> at(List<Region> sortedWorld, int x, int y, int z) {
        List<Region> out = new ArrayList<>(2);
        for (Region r : sortedWorld) {
            if (r.box().contains(x, y, z)) {
                out.add(r);
            }
        }
        return out;
    }
}
