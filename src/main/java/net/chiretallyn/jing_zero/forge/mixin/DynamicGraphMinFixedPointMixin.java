package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator;
import net.minecraft.world.level.lighting.DynamicGraphMinFixedPoint;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.LongPredicate;

/**
 * Protects {@link DynamicGraphMinFixedPoint} subclasses (such as
 * {@code PoiManager$DistanceTracker} and {@code ChunkTracker}) from concurrent
 * {@code FastUtil LongLinkedOpenHashSet} corruption ({@code Index -1 out of bounds})
 * when TBB parallel tick workers indirectly trigger graph mutations.
 */
@Mixin(value = DynamicGraphMinFixedPoint.class, remap = false)
public abstract class DynamicGraphMinFixedPointMixin {

    @Shadow(aliases = {"m_6185_"})
    protected abstract void checkNode(long node);

    @Shadow(aliases = {"m_75576_"})
    protected abstract void checkEdge(long from, long to, int maxLevel, boolean decreasing);

    @Shadow(aliases = {"m_75593_"})
    protected abstract void checkNeighbor(long from, long to, int maxLevel, boolean decreasing);

    @Shadow(aliases = {"m_75600_"})
    protected abstract void removeFromQueue(long node);

    @Shadow(aliases = {"m_75581_"})
    public abstract void removeIf(LongPredicate predicate);

    @Shadow(aliases = {"m_75588_"})
    protected abstract int runUpdates(int maxUpdates);

    @Inject(method = {"checkNode", "m_6185_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onCheckNode(long node, CallbackInfo ci) {
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> this.checkNode(node));
            ci.cancel();
        }
    }

    @Inject(method = {"checkEdge(JJIZ)V", "m_75576_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onCheckEdge(long from, long to, int maxLevel, boolean decreasing, CallbackInfo ci) {
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(
                    () -> this.checkEdge(from, to, maxLevel, decreasing));
            ci.cancel();
        }
    }

    @Inject(method = {"checkNeighbor", "m_75593_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onCheckNeighbor(long from, long to, int maxLevel, boolean decreasing, CallbackInfo ci) {
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(
                    () -> this.checkNeighbor(from, to, maxLevel, decreasing));
            ci.cancel();
        }
    }

    @Inject(method = {"removeFromQueue", "m_75600_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onRemoveFromQueue(long node, CallbackInfo ci) {
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> this.removeFromQueue(node));
            ci.cancel();
        }
    }

    @Inject(method = {"removeIf", "m_75581_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onRemoveIf(LongPredicate predicate, CallbackInfo ci) {
        if (predicate != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> this.removeIf(predicate));
            ci.cancel();
        }
    }

    @Inject(method = {"runUpdates", "m_75588_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onRunUpdates(int maxUpdates, CallbackInfoReturnable<Integer> cir) {
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> this.runUpdates(maxUpdates));
            cir.setReturnValue(0);
        }
    }
}
