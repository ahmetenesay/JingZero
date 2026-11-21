package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.world.parallel.TbbWorldEngine;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

/**
 * Parallelizes {@link Heightmap#primeHeightmaps} across all 256 chunk columns via Intel oneTBB,
 * committing deterministically into each heightmap's BitStorage with zero data races.
 */
@Mixin(value = Heightmap.class, remap = false)
public abstract class HeightmapWorldMixin {

    @Shadow(aliases = {"m_64245_", "setHeight"})
    protected abstract void setHeight(int x, int z, int y);

    @Inject(method = {"primeHeightmaps", "m_64256_"}, at = @At("HEAD"), cancellable = true)
    private static void onPrimeHeightmaps(ChunkAccess chunk, Set<Heightmap.Types> types, CallbackInfo ci) {
        TbbWorldEngine.parallelPrimeHeightmaps(chunk, types,
                (hm, x, z, y) -> ((HeightmapWorldMixin) (Object) hm).setHeight(x, z, y));
        ci.cancel();
    }
}
