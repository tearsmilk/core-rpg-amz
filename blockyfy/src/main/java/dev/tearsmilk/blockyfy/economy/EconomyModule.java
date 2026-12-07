package dev.tearsmilk.blockyfy.economy;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.Module;

public final class EconomyModule implements Module {

    private final BlockyfyPlugin plugin;

    public EconomyModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "economy";
    }

    @Override
    public void enable() {
        plugin.getLogger().fine(name());
    }
}
