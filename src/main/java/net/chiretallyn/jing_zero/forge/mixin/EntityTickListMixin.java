package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTickList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Protects {@link EntityTickList} during parallel TBB entity ticks by deferring
 * any worker-thread {@code add}/{@code remove} calls to {@link DeferredServerMutationQueue}.
 */
@Mixin(value = EntityTickList.class, remap = false)
public abstract class EntityTickListMixin {

    @Inject(method = {"add", "m_156908_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onAdd(Entity entity, CallbackInfo ci) {
        if (entity != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            EntityTickList self = (EntityTickList) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.add(entity));
            ci.cancel();
        }
    }

    @Inject(method = {"remove", "m_156912_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onRemove(Entity entity, CallbackInfo ci) {
        if (entity != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            EntityTickList self = (EntityTickList) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.remove(entity));
            ci.cancel();
        }
    }
}
