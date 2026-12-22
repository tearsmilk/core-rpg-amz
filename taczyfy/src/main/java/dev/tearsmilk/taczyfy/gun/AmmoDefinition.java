package dev.tearsmilk.taczyfy.gun;

import java.util.List;

public record AmmoDefinition(
        String id,
        String name,
        String model,
        List<String> lore,
        int stackSize,
        String pack
) {
}
