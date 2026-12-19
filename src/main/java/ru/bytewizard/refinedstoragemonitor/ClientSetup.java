package ru.bytewizard.refinedstoragemonitor;

import java.nio.charset.StandardCharsets;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

@EventBusSubscriber(modid=RefinedStorageMonitor.MODID,value=Dist.CLIENT)
public final class ClientSetup {
    @SubscribeEvent
    public static void setup(FMLClientSetupEvent e) {
        Wire.receiver = f -> {
            Minecraft mc = Minecraft.getInstance();
            if (!f.open() && !(mc.screen instanceof Dashboard)) return;
            Snapshot s = RefinedStorageMonitor.JSON.fromJson(new String(f.data(),StandardCharsets.UTF_8),Snapshot.class);
            var personal = f.personal().length == 0 ? null : RefinedStorageMonitor.JSON.fromJson(
                    new String(f.personal(),StandardCharsets.UTF_8),Emc.Report.class);
            if (mc.screen instanceof Dashboard d) d.update(s,personal);
            else if (f.open() && mc.player!=null) mc.setScreen(new Dashboard(s,personal));
        };
    }
}
