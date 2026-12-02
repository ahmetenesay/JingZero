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
 * Vectorizes {@code DensityFunctions.ShiftedNoise#fillArray} using batched shift-array fills
 * and ONE Intel oneMKL VML/BLAS NormalNoise pass via {@link MklWorldGenAccelerator}.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$ShiftedNoise", remap = false)
public abstract class DensityFunctionsShiftedNoiseMixin {

    @Shadow(aliases = {"f_208924_", "shiftX"})
    @Final
    private DensityFunction shiftX;

    @Shadow(aliases = {"f_208925_", "shiftY"})
    @Final
    private DensityFunction shiftY;

    @Shadow(aliases = {"f_208926_", "shiftZ"})
    @Final
    private DensityFunction shiftZ;

    @Shadow(aliases = {"f_208927_", "xzScale"})
    @Final
    private double xzScale;

    @Shadow(aliases = {"f_208928_", "yScale"})
    @Final
    private double yScale;

    @Shadow(aliases = {"f_208930_", "noise"})
    @Final
    private DensityFunction.NoiseHolder noise;

    @Inject(method = {"fillArray", "m_207362_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$fillArrayMkl(double[] array, DensityFunction.ContextProvider ctx, CallbackInfo ci) {
        if (array == null || array.length < 16 || this.noise == null) {
            return;
        }
        NormalNoise nn = this.noise.noise();
        if (nn != null && MklWorldGenAccelerator.fillShiftedNoiseArray(
                nn, this.shiftX, this.shiftY, this.shiftZ, this.xzScale, this.yScale, array, ctx)) {
            ci.cancel();
        }
    }
}
