package dev.tearsmilk.blockyfy.ec;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.Module;

public final class EnderChestModule implements Module {

    private final BlockyfyPlugin plugin;

    public EnderChestModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "ec";
    }

    @Override
    public void enable() {
        plugin.getLogger().fine(name());
    }
}
