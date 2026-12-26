package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator;
import net.chiretallyn.jing_zero.world.parallel.TbbWorldEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;

/**
 * Executes BlockLight and SkyLight propagation layers concurrently via Intel oneTBB
 * {@code TbbParallel.parallelInvoke} whenever both independent light layers have pending updates,
 * and defers any light-engine graph mutations triggered from parallel TBB tick workers onto
 * the deterministic Phase 3 server-thread barrier to prevent FastUtil queue corruption.
 */
@Mixin(value = LevelLightEngine.class, remap = false)
public abstract class LevelLightEngineMixin {

    @Shadow(aliases = {"f_75802_", "blockEngine"})
    @Final
    @Nullable
    private LightEngine<?, ?> blockEngine;

    @Shadow(aliases = {"f_75803_", "skyEngine"})
    @Final
    @Nullable
    private LightEngine<?, ?> skyEngine;

    @Inject(method = {"runLightUpdates", "m_9323_"}, at = @At("HEAD"), cancellable = true)
    private void onRunLightUpdates(CallbackInfoReturnable<Integer> cir) {
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            LevelLightEngine self = (LevelLightEngine) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(self::runLightUpdates);
            cir.setReturnValue(0);
            return;
        }
        cir.setReturnValue(TbbWorldEngine.runDualLayerLightUpdates(this.blockEngine, this.skyEngine));
    }

    @Inject(method = {"checkBlock", "m_7174_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onCheckBlock(BlockPos pos, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            LevelLightEngine self = (LevelLightEngine) (Object) this;
            BlockPos imm = pos.immutable();
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.checkBlock(imm));
            ci.cancel();
        }
    }

    @Inject(method = {"updateSectionStatus", "m_6191_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onUpdateSectionStatus(SectionPos pos, boolean isEmpty, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            LevelLightEngine self = (LevelLightEngine) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.updateSectionStatus(pos, isEmpty));
            ci.cancel();
        }
    }

    @Inject(method = {"setLightEnabled", "m_9335_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onSetLightEnabled(ChunkPos pos, boolean enabled, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            LevelLightEngine self = (LevelLightEngine) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.setLightEnabled(pos, enabled));
            ci.cancel();
        }
    }

    @Inject(method = {"propagateLightSources", "m_142519_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onPropagateLightSources(ChunkPos pos, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            LevelLightEngine self = (LevelLightEngine) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.propagateLightSources(pos));
            ci.cancel();
        }
    }

    @Inject(method = {"queueSectionData", "m_284126_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onQueueSectionData(LightLayer layer, SectionPos pos, @Nullable DataLayer data, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            LevelLightEngine self = (LevelLightEngine) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.queueSectionData(layer, pos, data));
            ci.cancel();
        }
    }

    @Inject(method = {"retainData", "m_6462_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onRetainData(ChunkPos pos, boolean retain, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            LevelLightEngine self = (LevelLightEngine) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.retainData(pos, retain));
            ci.cancel();
        }
    }
}
