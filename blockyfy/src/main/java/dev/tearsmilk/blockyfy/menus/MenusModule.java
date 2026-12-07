package dev.tearsmilk.blockyfy.menus;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.Module;

public final class MenusModule implements Module {

    private final BlockyfyPlugin plugin;

    public MenusModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "menus";
    }

    @Override
    public void enable() {
        plugin.getLogger().fine(name());
    }
}
