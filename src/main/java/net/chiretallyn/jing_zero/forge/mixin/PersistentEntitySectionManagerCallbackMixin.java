package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator;
import net.minecraft.core.SectionPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityInLevelCallback;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Guards {@code PersistentEntitySectionManager$Callback#onMove()} and {@code #onRemove(RemovalReason)}
 * during 4-color parallel entity ticks.
 * <p>
 * Same-section moves exit immediately with zero allocation; cross-section transfers and removals
 * are deduplicated and deterministically deferred into {@link DeferredServerMutationQueue} for
 * Phase 3 commit on the Server Thread.
 */
@Mixin(targets = "net.minecraft.world.level.entity.PersistentEntitySectionManager$Callback", remap = false)
public abstract class PersistentEntitySectionManagerCallbackMixin {

    @Shadow(aliases = {"f_157609_"})
    @Final
    private EntityAccess entity;

    @Shadow(aliases = {"f_157610_"})
    private long currentSectionKey;

    @Unique
    private final AtomicBoolean jingZero$moveDeferred = new AtomicBoolean(false);

    @Unique
    private volatile boolean jingZero$removedDeferred = false;

    @Inject(method = {"onMove", "m_142044_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$deferCrossSectionMove(CallbackInfo ci) {
        if (!DeferredServerMutationQueue.isOnParallelTickWorker()) {
            return;
        }
        if (this.jingZero$removedDeferred) {
            ci.cancel();
            return;
        }
        if (this.entity != null) {
            if (this.entity instanceof Entity mcEntity && mcEntity.isRemoved()) {
                ci.cancel();
                return;
            }
            long newSectionKey = SectionPos.asLong(this.entity.blockPosition());
            if (newSectionKey == this.currentSectionKey) {
                // Entity remained inside its current 16x16x16 section: vanilla onMove() is a no-op
                ci.cancel();
                return;
            }
        }
        if (this.jingZero$moveDeferred.compareAndSet(false, true)) {
            EntityInLevelCallback self = (EntityInLevelCallback) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> {
                this.jingZero$moveDeferred.set(false);
                if (this.jingZero$removedDeferred) {
                    return;
                }
                if (this.entity instanceof Entity mcEntity && mcEntity.isRemoved()) {
                    return;
                }
                self.onMove();
            });
        }
        ci.cancel();
    }

    @Inject(method = {"onRemove", "m_142472_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$deferSectionRemove(Entity.RemovalReason reason, CallbackInfo ci) {
        if (!DeferredServerMutationQueue.isOnParallelTickWorker()) {
            return;
        }
        if (!this.jingZero$removedDeferred) {
            this.jingZero$removedDeferred = true;
            EntityInLevelCallback self = (EntityInLevelCallback) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.onRemove(reason));
        }
        ci.cancel();
    }
}
