package dev.tearsmilk.blockyfy.groups;

import dev.tearsmilk.blockyfy.BlockyfyPlugin;
import dev.tearsmilk.blockyfy.core.Module;

public final class GroupsModule implements Module {

    private final BlockyfyPlugin plugin;

    public GroupsModule(BlockyfyPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String name() {
        return "groups";
    }

    @Override
    public void enable() {
        plugin.getLogger().fine(name());
    }
}
