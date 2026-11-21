package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.world.math.MklWorldMath;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Accelerates {@link BiomeManager#getBiome(BlockPos)} 8-corner Voronoi fiddled distance evaluation
 * via Intel oneMKL FP64 VML vector math while preserving 100% seed-identical biome borders.
 */
@Mixin(value = BiomeManager.class, remap = false)
public abstract class BiomeManagerMixin {

    @Shadow(aliases = {"f_47862_", "noiseBiomeSource"})
    @Final
    private BiomeManager.NoiseBiomeSource noiseBiomeSource;

    @Shadow(aliases = {"f_47863_", "biomeZoomSeed"})
    @Final
    private long biomeZoomSeed;

    @Inject(method = {"getBiome", "m_204214_"}, at = @At("HEAD"), cancellable = true)
    private void onGetBiome(BlockPos pos, CallbackInfoReturnable<Holder<Biome>> cir) {
        int bx = pos.getX();
        int by = pos.getY();
        int bz = pos.getZ();
        int corner = MklWorldMath.findClosestVoronoiCorner(this.biomeZoomSeed, bx, by, bz);
        int qx = (bx - 2) >> 2;
        int qy = (by - 2) >> 2;
        int qz = (bz - 2) >> 2;
        int winX = (corner & 4) == 0 ? qx : qx + 1;
        int winY = (corner & 2) == 0 ? qy : qy + 1;
        int winZ = (corner & 1) == 0 ? qz : qz + 1;
        cir.setReturnValue(this.noiseBiomeSource.getNoiseBiome(winX, winY, winZ));
    }
}
