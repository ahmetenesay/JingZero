package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.world.math.MklWorldGenAccelerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vectorizes {@code DensityFunctions.Noise#fillArray} across entire noise-cell slices
 * in ONE Intel oneMKL VML/BLAS batch via {@link MklWorldGenAccelerator}.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$Noise", remap = false)
public abstract class DensityFunctionsNoiseMixin {

    @Shadow(aliases = {"f_208787_", "noise"})
    @Final
    private DensityFunction.NoiseHolder noise;

    @Shadow(aliases = {"f_208788_", "xzScale"})
    @Final
    private double xzScale;

    @Shadow(aliases = {"f_208789_", "yScale"})
    @Final
    private double yScale;

    @Inject(method = {"fillArray", "m_207362_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$fillArrayMkl(double[] array, DensityFunction.ContextProvider ctx, CallbackInfo ci) {
        if (array == null || array.length < 16 || this.noise == null) {
            return;
        }
        NormalNoise nn = this.noise.noise();
        if (nn != null && MklWorldGenAccelerator.fillNormalNoiseArray(nn, this.xzScale, this.yScale, array, ctx)) {
            ci.cancel();
        }
    }
}
