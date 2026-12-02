package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.world.math.MklWorldGenAccelerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vectorizes {@code DensityFunctions$Ap2#fillArray} for {@code ADD} and guaranteed non-zero {@code MUL}
 * expressions via Intel oneMKL VML ({@code vdAdd} / {@code vdMul}).
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$Ap2", remap = false)
public abstract class DensityFunctionsAp2Mixin {

    @Shadow(aliases = {"f_208398_", "argument1"})
    @Final
    private DensityFunction argument1;

    @Shadow(aliases = {"f_208399_", "argument2"})
    @Final
    private DensityFunction argument2;

    @Inject(method = {"fillArray", "m_207362_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$fillArrayMkl(double[] array, DensityFunction.ContextProvider ctx, CallbackInfo ci) {
        if (MklWorldGenAccelerator.tryFillAp2Array(this, array, this.argument1, this.argument2, ctx)) {
            ci.cancel();
        }
    }
}
