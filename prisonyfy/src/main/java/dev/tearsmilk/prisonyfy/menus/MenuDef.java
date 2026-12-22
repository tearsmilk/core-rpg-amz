package dev.tearsmilk.prisonyfy.menus;

import java.util.List;

public record MenuDef(String id, String title, int rows, String permission, int update, String openSound,
                      ItemDef fill, List<ItemDef> items, List<String> errors) {

    public record ItemDef(String key, String material, List<Integer> slots, int amount, String name, List<String> lore,
                          boolean glow, int customModelData, String itemModel, String head, String headTexture,
                          String viewPermission, int priority, List<MenuAction> actions, List<MenuAction> leftActions,
                          List<MenuAction> rightActions) {

        public List<MenuAction> actionsFor(boolean right) {
            List<MenuAction> specific = right ? rightActions : leftActions;
            return specific.isEmpty() ? actions : specific;
        }
    }

    public int size() {
        return rows * 9;
    }
}
