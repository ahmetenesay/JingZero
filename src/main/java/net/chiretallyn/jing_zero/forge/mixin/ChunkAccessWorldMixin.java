package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.world.parallel.TbbWorldEngine;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Parallelizes {@link ChunkAccess#fillBiomesFromNoise} across all vertical chunk sections
 * via Intel oneTBB ({@link TbbWorldEngine#parallelFillBiomes}).
 */
@Mixin(value = ChunkAccess.class, remap = false)
public abstract class ChunkAccessWorldMixin {

    @Inject(method = {"fillBiomesFromNoise", "m_183442_"}, at = @At("HEAD"), cancellable = true)
    private void onFillBiomesFromNoise(BiomeResolver resolver, Climate.Sampler sampler, CallbackInfo ci) {
        TbbWorldEngine.parallelFillBiomes((ChunkAccess) (Object) this, resolver, sampler);
        ci.cancel();
    }
}
