package dev.tearsmilk.blockyfy.worlds;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.Module;

public final class WorldsModule implements Module {

    private final BlockyfyPlugin plugin;

    public WorldsModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "worlds";
    }

    @Override
    public void enable() {
        plugin.getLogger().fine(name());
    }
}
