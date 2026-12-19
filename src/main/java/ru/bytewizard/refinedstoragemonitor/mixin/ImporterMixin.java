package ru.bytewizard.refinedstoragemonitor.mixin;

import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.network.impl.node.importer.CompositeImporterTransferStrategy;
import com.refinedmods.refinedstorage.api.resource.filter.Filter;
import com.refinedmods.refinedstorage.api.storage.Actor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.bytewizard.refinedstoragemonitor.Monitor;

@Mixin(value = CompositeImporterTransferStrategy.class, remap = false)
abstract class ImporterMixin {
    @Inject(method = "transfer", at = @At("RETURN"))
    private void rsm$cycle(Filter filter, Actor actor, Network network, CallbackInfoReturnable<Boolean> ci) {
        Monitor.cycle(actor, ci.getReturnValueZ(), false, false);
    }
}
