package ru.bytewizard.refinedstoragemonitor.mixin;

import com.refinedmods.refinedstorage.api.network.impl.energy.EnergyNetworkComponentImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.bytewizard.refinedstoragemonitor.Monitor;

@Mixin(value = EnergyNetworkComponentImpl.class, remap = false)
abstract class EnergyMixin {
    @Inject(method = "extract(J)J", at = @At("RETURN"))
    private void rsm$power(long requested, CallbackInfoReturnable<Long> cir) {
        if (requested > 0) Monitor.power(this,requested,cir.getReturnValueJ());
    }
}
