package ru.bytewizard.refinedstoragemonitor.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.refinedmods.refinedstorage.api.core.Action;
import com.refinedmods.refinedstorage.api.resource.ResourceKey;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.refinedmods.refinedstorage.api.storage.root.RootStorageImpl;
import org.spongepowered.asm.mixin.Mixin;
import ru.bytewizard.refinedstoragemonitor.Monitor;

@Mixin(value = RootStorageImpl.class, remap = false)
abstract class RootMixin {
    @WrapMethod(method = "insert")
    private long rsm$in(ResourceKey key, long amount, Action action, Actor actor, Operation<Long> original) {
        long start = Monitor.start(action);
        long value = original.call(key, amount, action, actor);
        if (start != 0) Monitor.transfer(this, key, amount, value, actor, true, start);
        else if (action == Action.SIMULATE && value == 0) Monitor.rejected(actor);
        return value;
    }

    @WrapMethod(method = "extract")
    private long rsm$out(ResourceKey key, long amount, Action action, Actor actor, Operation<Long> original) {
        long start = Monitor.start(action);
        long value = original.call(key, amount, action, actor);
        if (start != 0) Monitor.transfer(this, key, amount, value, actor, false, start);
        return value;
    }
}
