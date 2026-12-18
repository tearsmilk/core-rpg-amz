package dev.tearsmilk.prisonyfy.menus;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.Map;

public final class MenuHolder implements InventoryHolder {

    private final MenuDef def;
    private final Player viewer;
    private final Map<Integer, MenuDef.ItemDef> slots = new HashMap<>();
    private Inventory inventory;
    private int ticks;

    public MenuHolder(MenuDef def, Player viewer) {
        this.def = def;
        this.viewer = viewer;
    }

    public MenuDef def() {
        return def;
    }

    public Player viewer() {
        return viewer;
    }

    public Map<Integer, MenuDef.ItemDef> slots() {
        return slots;
    }

    void inventory(Inventory inventory) {
        this.inventory = inventory;
    }

    int tick() {
        return ++ticks;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}
