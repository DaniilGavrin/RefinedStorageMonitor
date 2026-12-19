package ru.bytewizard.refinedstoragemonitor.mixin;

import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.network.impl.node.exporter.ExporterTransferStrategyImpl;
import com.refinedmods.refinedstorage.api.network.node.exporter.ExporterTransferStrategy.Result;
import com.refinedmods.refinedstorage.api.resource.ResourceKey;
import com.refinedmods.refinedstorage.api.storage.Actor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.bytewizard.refinedstoragemonitor.Monitor;

@Mixin(value = ExporterTransferStrategyImpl.class, remap = false)
abstract class ExporterMixin {
    @Inject(method = "transfer", at = @At("RETURN"))
    private void rsm$cycle(ResourceKey key, Actor actor, Network network, CallbackInfoReturnable<Result> ci) {
        Result r = ci.getReturnValue();
        Monitor.cycle(actor, r == Result.EXPORTED, r == Result.DESTINATION_DOES_NOT_ACCEPT, r == Result.RESOURCE_MISSING);
    }
}
