package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.world.math.MklWorldGenAccelerator;
import net.minecraft.core.Registry;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.SurfaceRules;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Pre-evaluates all 256 (16x16) chunk surface depth &amp; secondary noise columns in TWO
 * Intel oneMKL VML/BLAS batches at the entry of {@link SurfaceSystem#buildSurface}, turning
 * 512+ scalar per-column NormalNoise evaluations into O(1) L1-cached table lookups.
 */
@Mixin(value = SurfaceSystem.class, remap = false)
public abstract class SurfaceSystemMixin {

    @Shadow(aliases = {"f_189918_", "surfaceNoise"})
    @Final
    private NormalNoise surfaceNoise;

    @Shadow(aliases = {"f_189892_", "surfaceSecondaryNoise"})
    @Final
    private NormalNoise surfaceSecondaryNoise;

    @Shadow(aliases = {"f_224635_", "noiseRandom"})
    @Final
    private PositionalRandomFactory noiseRandom;

    @Inject(method = {"buildSurface", "m_224648_"}, at = @At("HEAD"))
    private void jingZero$onBuildSurfaceHead(
            RandomState randomState,
            BiomeManager biomeManager,
            Registry<Biome> biomes,
            boolean useLegacyRandomSource,
            WorldGenerationContext context,
            ChunkAccess chunk,
            NoiseChunk noiseChunk,
            SurfaceRules.RuleSource ruleSource,
            CallbackInfo ci) {
        if (chunk != null) {
            ChunkPos pos = chunk.getPos();
            MklWorldGenAccelerator.beginSurfaceChunk(
                    this, this.surfaceNoise, this.surfaceSecondaryNoise,
                    this.noiseRandom, pos.getMinBlockX(), pos.getMinBlockZ());
        }
    }

    @Inject(method = {"buildSurface", "m_224648_"}, at = @At("RETURN"))
    private void jingZero$onBuildSurfaceReturn(
            RandomState randomState,
            BiomeManager biomeManager,
            Registry<Biome> biomes,
            boolean useLegacyRandomSource,
            WorldGenerationContext context,
            ChunkAccess chunk,
            NoiseChunk noiseChunk,
            SurfaceRules.RuleSource ruleSource,
            CallbackInfo ci) {
        MklWorldGenAccelerator.endSurfaceChunk();
    }

    @Inject(method = {"getSurfaceDepth", "m_189927_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$onGetSurfaceDepth(int x, int z, CallbackInfoReturnable<Integer> cir) {
        Integer cached = MklWorldGenAccelerator.lookupPrecomputedSurfaceDepth(this, x, z);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }

    @Inject(method = {"getSurfaceSecondary", "m_202189_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$onGetSurfaceSecondary(int x, int z, CallbackInfoReturnable<Double> cir) {
        Double cached = MklWorldGenAccelerator.lookupPrecomputedSurfaceSecondary(this, x, z);
        if (cached != null) {
            cir.setReturnValue(cached);
        }
    }
}
