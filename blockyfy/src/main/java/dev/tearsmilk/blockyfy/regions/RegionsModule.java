package dev.tearsmilk.blockyfy.regions;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.Module;

public final class RegionsModule implements Module {

    private final BlockyfyPlugin plugin;

    public RegionsModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "regions";
    }

    @Override
    public void enable() {
        plugin.getLogger().fine(name());
    }
}
