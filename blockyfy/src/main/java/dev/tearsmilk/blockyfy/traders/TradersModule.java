package dev.tearsmilk.blockyfy.traders;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.Module;

public final class TradersModule implements Module {

    private final BlockyfyPlugin plugin;

    public TradersModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "traders";
    }

    @Override
    public void enable() {
        plugin.getLogger().fine(name());
    }
}
