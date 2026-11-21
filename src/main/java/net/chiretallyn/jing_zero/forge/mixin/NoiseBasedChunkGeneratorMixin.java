package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.chiretallyn.jing_zero.world.WorldEngineCoordinator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Offloads {@link NoiseBasedChunkGenerator#createBiomes} onto the dedicated Intel oneTBB
 * P-core Compute Task Arena ({@link TbbThreadingBridge#getComputeExecutor()}) and exposes
 * live 3-Library World Engine telemetry in F3 debug output.
 */
@Mixin(value = NoiseBasedChunkGenerator.class, remap = false)
public abstract class NoiseBasedChunkGeneratorMixin {

    @Shadow(aliases = {"m_224291_", "doCreateBiomes"})
    private void doCreateBiomes(Blender blender, RandomState random, StructureManager structureManager, ChunkAccess chunk) {
        throw new AssertionError();
    }

    @Inject(method = {"createBiomes", "m_213908_"}, at = @At("HEAD"), cancellable = true)
    private void onCreateBiomes(
            Executor executor,
            RandomState randomState,
            Blender blender,
            StructureManager structureManager,
            ChunkAccess chunk,
            CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        WorldEngineCoordinator.recordTbbWorldDispatches(1);
        cir.setReturnValue(CompletableFuture.supplyAsync(() -> {
            this.doCreateBiomes(blender, randomState, structureManager, chunk);
            return chunk;
        }, TbbThreadingBridge.getComputeExecutor()));
    }

    @Inject(method = {"addDebugScreenInfo", "m_213600_"}, at = @At("TAIL"))
    private void onAddDebugScreenInfo(List<String> info, RandomState random, BlockPos pos, CallbackInfo ci) {
        if (info != null) {
            info.add(WorldEngineCoordinator.getTelemetryLine());
        }
    }
}
