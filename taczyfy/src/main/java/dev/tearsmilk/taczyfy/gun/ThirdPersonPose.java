package dev.tearsmilk.taczyfy.gun;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.wrappers.EnumWrappers;
import com.comphenix.protocol.wrappers.Pair;
import dev.tearsmilk.taczyfy.TaCZyfyPlugin;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ChargedProjectiles;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

@SuppressWarnings("UnstableApiUsage")
public final class ThirdPersonPose {

    private final TaCZyfyPlugin plugin;
    private PacketAdapter adapter;

    public ThirdPersonPose(TaCZyfyPlugin plugin) {
        this.plugin = plugin;
    }

    public void enable() {
        adapter = new PacketAdapter(plugin, ListenerPriority.NORMAL, PacketType.Play.Server.ENTITY_EQUIPMENT) {
            @Override
            public void onPacketSending(PacketEvent event) {
                if (!ThirdPersonPose.this.plugin.getConfig().getBoolean("third-person.rifle-pose", true)) {
                    return;
                }
                PacketContainer packet = event.getPacket();
                if (packet.getIntegers().read(0) == event.getPlayer().getEntityId()) {
                    return;
                }
                List<Pair<EnumWrappers.ItemSlot, ItemStack>> slots = packet.getSlotStackPairLists().read(0);
                boolean changed = false;
                List<Pair<EnumWrappers.ItemSlot, ItemStack>> out = new ArrayList<>(slots.size());
                for (Pair<EnumWrappers.ItemSlot, ItemStack> pair : slots) {
                    ItemStack item = pair.getSecond();
                    if (pair.getFirst() == EnumWrappers.ItemSlot.MAINHAND && ThirdPersonPose.this.plugin.items().gunId(item) != null) {
                        out.add(new Pair<>(pair.getFirst(), disguise(item)));
                        changed = true;
                    } else {
                        out.add(pair);
                    }
                }
                if (changed) {
                    PacketContainer copy = packet.shallowClone();
                    copy.getSlotStackPairLists().write(0, out);
                    event.setPacket(copy);
                }
            }
        };
        ProtocolLibrary.getProtocolManager().addPacketListener(adapter);
        plugin.getLogger().info("Поза с оружием от третьего лица включена (ProtocolLib)");
    }

    public void disable() {
        if (adapter != null) {
            ProtocolLibrary.getProtocolManager().removePacketListener(adapter);
            adapter = null;
        }
    }

    private ItemStack disguise(ItemStack gun) {
        ItemStack out = gun.withType(Material.CROSSBOW);
        out.setData(DataComponentTypes.CHARGED_PROJECTILES, ChargedProjectiles.chargedProjectiles(List.of(ItemStack.of(Material.ARROW))));
        out.unsetData(DataComponentTypes.CUSTOM_MODEL_DATA);
        return out;
    }
}
