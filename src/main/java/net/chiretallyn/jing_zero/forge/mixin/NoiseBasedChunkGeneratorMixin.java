package net.chiretallyn.jing_zero.forge.mixin;

import com.google.common.collect.Sets;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.chiretallyn.jing_zero.world.WorldEngineCoordinator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.Mth;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * Offloads {@link NoiseBasedChunkGenerator#createBiomes} and {@link NoiseBasedChunkGenerator#fillFromNoise}
 * onto the dedicated Intel oneTBB P-core Compute Task Arena ({@link TbbThreadingBridge#getComputeExecutor()})
 * while preserving Minecraft's exact {@link LevelChunkSection} acquire/release affinity contract,
 * and exposes live 3-Library World Engine telemetry in F3 debug output.
 */
@Mixin(value = NoiseBasedChunkGenerator.class, remap = false)
public abstract class NoiseBasedChunkGeneratorMixin {

    @Shadow(aliases = {"f_64318_", "settings"})
    @Final
    private Holder<NoiseGeneratorSettings> settings;

    @Shadow(aliases = {"m_224291_", "doCreateBiomes"})
    private void doCreateBiomes(Blender blender, RandomState random, StructureManager structureManager, ChunkAccess chunk) {
        throw new AssertionError();
    }

    @Shadow(aliases = {"m_224284_", "doFill"})
    private ChunkAccess doFill(
            Blender blender,
            StructureManager structureManager,
            RandomState randomState,
            ChunkAccess chunk,
            int minCellY,
            int cellCountY) {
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

    @Inject(method = {"fillFromNoise", "m_213974_"}, at = @At("HEAD"), cancellable = true)
    private void onFillFromNoise(
            Executor executor,
            Blender blender,
            RandomState randomState,
            StructureManager structureManager,
            ChunkAccess chunk,
            CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
        NoiseSettings ns = this.settings.value().noiseSettings()
                .clampToHeightAccessor(chunk.getHeightAccessorForGeneration());
        int minY = ns.minY();
        int cellHeight = ns.getCellHeight();
        int minCellY = Mth.floorDiv(minY, cellHeight);
        int cellCountY = Mth.floorDiv(ns.height(), cellHeight);
        if (cellCountY <= 0) {
            cir.setReturnValue(CompletableFuture.completedFuture(chunk));
            return;
        }
        int maxSection = chunk.getSectionIndex(cellCountY * cellHeight - 1 + minY);
        int minSection = chunk.getSectionIndex(minY);
        Set<LevelChunkSection> acquired = Sets.newHashSet();
        for (int s = maxSection; s >= minSection; --s) {
            LevelChunkSection section = chunk.getSection(s);
            section.acquire();
            acquired.add(section);
        }
        WorldEngineCoordinator.recordTbbWorldDispatches(1);
        cir.setReturnValue(CompletableFuture.supplyAsync(
                () -> this.doFill(blender, structureManager, randomState, chunk, minCellY, cellCountY),
                TbbThreadingBridge.getComputeExecutor()
        ).whenCompleteAsync((result, ex) -> {
            for (LevelChunkSection section : acquired) {
                section.release();
            }
        }, executor));
    }

    @Inject(method = {"addDebugScreenInfo", "m_213600_"}, at = @At("TAIL"))
    private void onAddDebugScreenInfo(List<String> info, RandomState random, BlockPos pos, CallbackInfo ci) {
        if (info != null) {
            info.add(WorldEngineCoordinator.getTelemetryLine());
        }
    }
}
