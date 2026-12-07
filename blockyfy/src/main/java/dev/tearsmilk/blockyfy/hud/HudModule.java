package dev.tearsmilk.blockyfy.hud;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.Module;

public final class HudModule implements Module {

    private final BlockyfyPlugin plugin;

    public HudModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "hud";
    }

    @Override
    public void enable() {
        plugin.getLogger().fine(name());
    }
}
