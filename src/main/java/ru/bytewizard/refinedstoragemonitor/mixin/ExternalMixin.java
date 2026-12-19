package ru.bytewizard.refinedstoragemonitor.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.refinedmods.refinedstorage.api.core.Action;
import com.refinedmods.refinedstorage.api.resource.ResourceKey;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.refinedmods.refinedstorage.api.storage.composite.CompositeAwareChild.Amount;
import com.refinedmods.refinedstorage.api.network.impl.node.externalstorage.ExposedExternalStorage;
import org.spongepowered.asm.mixin.Mixin;
import ru.bytewizard.refinedstoragemonitor.Monitor;

@Mixin(value = ExposedExternalStorage.class, remap = false)
abstract class ExternalMixin {
    @WrapMethod(method = "compositeInsert")
    private Amount rsm$in(ResourceKey key, long amount, Action action, Actor actor, Operation<Amount> original) {
        long start = Monitor.start(action);
        Amount result = original.call(key, amount, action, actor);
        if (start != 0) Monitor.external(this, key, amount, result.amount(), true, start);
        return result;
    }

    @WrapMethod(method = "compositeExtract")
    private Amount rsm$out(ResourceKey key, long amount, Action action, Actor actor, Operation<Amount> original) {
        long start = Monitor.start(action);
        Amount result = original.call(key, amount, action, actor);
        if (start != 0) Monitor.external(this, key, amount, result.amount(), false, start);
        return result;
    }
}
