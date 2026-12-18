package dev.tearsmilk.prisonyfy.groups;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class PermissionResolver {

    private PermissionResolver() {
    }

    public static List<GroupDef> order(Map<String, GroupDef> groups, Collection<String> playerGroups) {
        List<GroupDef> direct = new ArrayList<>();
        for (String g : playerGroups) {
            GroupDef d = groups.get(g.toLowerCase(Locale.ROOT));
            if (d != null && !direct.contains(d)) {
                direct.add(d);
            }
        }
        direct.sort(Comparator.comparingInt(GroupDef::weight));
        Set<String> visited = new LinkedHashSet<>();
        List<GroupDef> out = new ArrayList<>();
        for (GroupDef d : direct) {
            visit(groups, d, visited, out, new LinkedHashSet<>());
        }
        return out;
    }

    private static void visit(Map<String, GroupDef> groups, GroupDef d, Set<String> visited, List<GroupDef> out, Set<String> path) {
        if (visited.contains(d.name()) || !path.add(d.name())) {
            return;
        }
        for (String parent : d.inherits()) {
            GroupDef p = groups.get(parent);
            if (p != null) {
                visit(groups, p, visited, out, path);
            }
        }
        if (visited.add(d.name())) {
            out.add(d);
        }
    }

    public static Map<String, Boolean> resolve(Map<String, GroupDef> groups, Collection<String> playerGroups) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (GroupDef d : order(groups, playerGroups)) {
            for (String node : d.permissions()) {
                String n = node.trim();
                if (n.isEmpty()) {
                    continue;
                }
                boolean value = true;
                if (n.startsWith("-") || n.startsWith("!")) {
                    value = false;
                    n = n.substring(1).trim();
                }
                n = n.toLowerCase(Locale.ROOT);
                out.remove(n);
                out.put(n, value);
            }
        }
        return out;
    }

    public static boolean isWildcard(String node) {
        return node.equals("*") || node.endsWith(".*");
    }

    public static boolean matches(String wildcard, String perm) {
        if (wildcard.equals("*")) {
            return true;
        }
        String base = wildcard.substring(0, wildcard.length() - 1);
        return perm.startsWith(base) || perm.equals(base.substring(0, base.length() - 1));
    }

    public static Map<String, Boolean> expand(Map<String, Boolean> raw, Collection<String> known) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (Map.Entry<String, Boolean> e : raw.entrySet()) {
            if (!isWildcard(e.getKey())) {
                continue;
            }
            for (String k : known) {
                String lk = k.toLowerCase(Locale.ROOT);
                if (matches(e.getKey(), lk)) {
                    out.put(lk, e.getValue());
                }
            }
            out.put(e.getKey(), e.getValue());
        }
        for (Map.Entry<String, Boolean> e : raw.entrySet()) {
            if (!isWildcard(e.getKey())) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    public static GroupDef primary(Map<String, GroupDef> groups, Collection<String> playerGroups, String defaultGroup) {
        GroupDef best = groups.get(defaultGroup.toLowerCase(Locale.ROOT));
        for (String g : playerGroups) {
            GroupDef d = groups.get(g.toLowerCase(Locale.ROOT));
            if (d != null && (best == null || d.weight() > best.weight())) {
                best = d;
            }
        }
        return best;
    }
}
