package dev.tearsmilk.prisonyfy.traders;

import org.bukkit.inventory.MerchantRecipe;

import java.util.List;

record Profile(String id, String name, String title, String profession, String type, int level, boolean lookAt,
               List<TradeSpec> trades, List<MerchantRecipe> recipes) {
}
