package dev.tearsmilk.blockyfy.warps;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.Module;

public final class WarpsModule implements Module {

    private final BlockyfyPlugin plugin;

    public WarpsModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "warps";
    }

    @Override
    public void enable() {
        plugin.getLogger().fine(name());
    }
}
