package ru.bytewizard.refinedstoragemonitor.mixin;

import com.refinedmods.refinedstorage.api.network.Network;
import com.refinedmods.refinedstorage.api.network.impl.NetworkImpl;
import com.refinedmods.refinedstorage.api.network.node.container.NetworkNodeContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.bytewizard.refinedstoragemonitor.Monitor;

@Mixin(value = NetworkImpl.class, remap = false)
abstract class NetworkMixin {
    @Inject(method = "addContainer", at = @At("RETURN"))
    private void rsm$add(NetworkNodeContainer container, CallbackInfo ci) {
        Monitor.attach((Network)(Object)this, container);
    }

    @Inject(method = "removeContainer", at = @At("RETURN"))
    private void rsm$remove(NetworkNodeContainer container, CallbackInfo ci) {
        Monitor.detach((Network)(Object)this, container);
    }

    @Inject(method = "remove", at = @At("RETURN"))
    private void rsm$clear(CallbackInfo ci) {
        Monitor.forget((Network)(Object)this);
    }
}
