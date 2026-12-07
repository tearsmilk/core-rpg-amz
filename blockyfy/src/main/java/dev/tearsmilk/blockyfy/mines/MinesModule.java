package dev.tearsmilk.blockyfy.mines;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.Module;

public final class MinesModule implements Module {

    private final BlockyfyPlugin plugin;

    public MinesModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "mines";
    }

    @Override
    public void enable() {
        plugin.getLogger().fine(name());
    }
}
