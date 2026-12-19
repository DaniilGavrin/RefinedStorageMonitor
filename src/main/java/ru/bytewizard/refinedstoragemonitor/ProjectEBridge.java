package ru.bytewizard.refinedstoragemonitor;

import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import moze_intel.projecte.api.capabilities.PECapabilities;
import moze_intel.projecte.api.event.EMCRemapEvent;
import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.NeoForge;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.Map;

/** All optional class references stay here. Keys include the stack's data components. */
final class ProjectEBridge {
    private static final Map<ItemResource,Long> prices = new HashMap<>();
    static void register() {
        NeoForge.EVENT_BUS.addListener((EMCRemapEvent event) -> clear());
    }
    static void clear() { prices.clear(); }
    static long value(ItemResource item) {
        Long cached = prices.get(item);
        if (cached != null) return cached;
        long value = IEMCProxy.INSTANCE.getValue(item.toItemStack(1));
        if (prices.size() >= 4096) clear();
        prices.put(item,value);
        return value;
    }
    static BigInteger balance(ServerPlayer player) {
        var knowledge = player.getCapability(PECapabilities.KNOWLEDGE_CAPABILITY);
        return knowledge == null ? null : knowledge.getEmc();
    }
}
