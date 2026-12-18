package dev.tearsmilk.prisonyfy.groups;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PermissionResolverTest {

    private static GroupDef g(String name, int weight, List<String> perms, List<String> inherits) {
        return new GroupDef(name, name, "", "", "", weight, perms, inherits);
    }

    private static Map<String, GroupDef> groups(GroupDef... defs) {
        Map<String, GroupDef> m = new LinkedHashMap<>();
        for (GroupDef d : defs) {
            m.put(d.name(), d);
        }
        return m;
    }

    @Test
    void inheritanceAndNegation() {
        Map<String, GroupDef> gs = groups(
                g("default", 0, List.of("a.use", "b.use"), List.of()),
                g("vip", 10, List.of("-b.use", "vip.perk"), List.of("default")),
                g("legend", 30, List.of("b.use"), List.of("vip")));
        Map<String, Boolean> vip = PermissionResolver.resolve(gs, List.of("default", "vip"));
        assertEquals(Boolean.TRUE, vip.get("a.use"));
        assertEquals(Boolean.FALSE, vip.get("b.use"));
        assertEquals(Boolean.TRUE, vip.get("vip.perk"));
        Map<String, Boolean> legend = PermissionResolver.resolve(gs, List.of("default", "legend"));
        assertEquals(Boolean.TRUE, legend.get("b.use"));
        assertEquals(Boolean.TRUE, legend.get("vip.perk"));
    }

    @Test
    void higherWeightWinsRegardlessOfListOrder() {
        Map<String, GroupDef> gs = groups(
                g("low", 1, List.of("x"), List.of()),
                g("high", 5, List.of("-x"), List.of()));
        assertEquals(Boolean.FALSE, PermissionResolver.resolve(gs, List.of("high", "low")).get("x"));
        assertEquals(Boolean.FALSE, PermissionResolver.resolve(gs, List.of("low", "high")).get("x"));
    }

    @Test
    void cyclesDoNotLoop() {
        Map<String, GroupDef> gs = groups(
                g("a", 1, List.of("pa"), List.of("b")),
                g("b", 2, List.of("pb"), List.of("a")));
        Map<String, Boolean> r = PermissionResolver.resolve(gs, List.of("a"));
        assertTrue(r.get("pa"));
        assertTrue(r.get("pb"));
    }

    @Test
    void unknownGroupsIgnored() {
        Map<String, GroupDef> gs = groups(g("default", 0, List.of("p"), List.of("ghost")));
        Map<String, Boolean> r = PermissionResolver.resolve(gs, List.of("default", "nope"));
        assertEquals(Map.of("p", true), r);
    }

    @Test
    void wildcardExpansion() {
        Map<String, Boolean> raw = new LinkedHashMap<>();
        raw.put("prisonyfy.admin", false);
        raw.put("prisonyfy.*", true);
        raw.put("-ignored", true);
        Map<String, Boolean> eff = PermissionResolver.expand(raw, List.of("prisonyfy.world", "prisonyfy.admin", "other.perm", "prisonyfy"));
        assertTrue(eff.get("prisonyfy.world"));
        assertTrue(eff.get("prisonyfy"));
        assertFalse(eff.get("prisonyfy.admin"));
        assertNull(eff.get("other.perm"));
        Map<String, Boolean> all = PermissionResolver.expand(Map.of("*", true), List.of("a", "b.c"));
        assertTrue(all.get("a"));
        assertTrue(all.get("b.c"));
    }

    @Test
    void primaryIsHighestWeight() {
        Map<String, GroupDef> gs = groups(g("default", 0, List.of(), List.of()), g("vip", 10, List.of(), List.of()), g("legend", 30, List.of(), List.of()));
        assertEquals("legend", PermissionResolver.primary(gs, List.of("default", "legend", "vip"), "default").name());
        assertEquals("default", PermissionResolver.primary(gs, List.of(), "default").name());
    }

    @Test
    void shippedGroupsConfig() throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        try (InputStreamReader r = new InputStreamReader(Objects.requireNonNull(getClass().getResourceAsStream("/groups.yml")), StandardCharsets.UTF_8)) {
            y.load(r);
        }
        Map<String, GroupDef> gs = new LinkedHashMap<>();
        for (String k : y.getConfigurationSection("groups").getKeys(false)) {
            gs.put(k, GroupDef.of(k, y.getConfigurationSection("groups." + k)));
        }
        assertTrue(gs.containsKey(y.getString("default-group")));
        Map<String, Boolean> legend = PermissionResolver.resolve(gs, List.of("default", "block"));
        assertTrue(legend.get("prisonyfy.warp.delay.bypass"));
        assertTrue(legend.get("prisonyfy.chat.format"));
        assertTrue(legend.get("prisonyfy.join.announce"));
        assertTrue(legend.get("prisonyfy.ec"));
        assertTrue(legend.get("prisonyfy.bc"));
        Map<String, Boolean> admin = PermissionResolver.resolve(gs, List.of("default", "admin"));
        assertTrue(admin.get("*"));
        assertEquals("admin", PermissionResolver.primary(gs, List.of("default", "vip", "admin"), "default").name());
    }
}
