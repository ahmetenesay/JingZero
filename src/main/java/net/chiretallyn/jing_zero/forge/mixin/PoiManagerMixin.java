package net.chiretallyn.jing_zero.forge.mixin;

import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;

/**
 * Protects {@link PoiManager} and its internal {@code DistanceTracker} / {@code loadedChunks}
 * from concurrent mutation during parallel TBB chunk/entity ticks by synchronizing
 * {@code loadedChunks} and deferring state-mutating calls onto the deterministic Phase 3 barrier.
 */
@Mixin(value = PoiManager.class, remap = false)
public abstract class PoiManagerMixin {

    @Mutable
    @Shadow(aliases = {"f_27030_"})
    @Final
    private LongSet loadedChunks;

    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void jingZero$synchronizeLoadedChunks(CallbackInfo ci) {
        if (this.loadedChunks != null) {
            this.loadedChunks = LongSets.synchronize(this.loadedChunks);
        }
    }

    @Inject(method = {"add", "m_217919_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onAdd(BlockPos pos, Holder<PoiType> type, CallbackInfo ci) {
        if (pos != null && type != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            PoiManager self = (PoiManager) (Object) this;
            BlockPos immutablePos = pos.immutable();
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.add(immutablePos, type));
            ci.cancel();
        }
    }

    @Inject(method = {"remove", "m_27079_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onRemove(BlockPos pos, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            PoiManager self = (PoiManager) (Object) this;
            BlockPos immutablePos = pos.immutable();
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.remove(immutablePos));
            ci.cancel();
        }
    }

    @Inject(method = {"tick", "m_6202_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onTick(BooleanSupplier aheadOfTime, CallbackInfo ci) {
        if (aheadOfTime != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            PoiManager self = (PoiManager) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.tick(aheadOfTime));
            ci.cancel();
        }
    }

    @Inject(method = {"checkConsistencyWithBlocks", "m_280570_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onCheckConsistency(SectionPos sectionPos, LevelChunkSection section, CallbackInfo ci) {
        if (sectionPos != null && section != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            PoiManager self = (PoiManager) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(
                    () -> self.checkConsistencyWithBlocks(sectionPos, section));
            ci.cancel();
        }
    }
}
