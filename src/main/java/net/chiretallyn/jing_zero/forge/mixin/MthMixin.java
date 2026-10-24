package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.math.MklMath;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Direct bytecode patch for {@link net.minecraft.util.Mth}.
 * Replaces scalar Java CPU trigonometric and math operations with
 * Intel oneMKL AVX-512 VML (Vector Math Library) hardware pipelines.
 */
@Mixin(value = Mth.class, remap = false)
public abstract class MthMixin {

    @Inject(method = "sin(F)F", at = @At("HEAD"), cancellable = true)
    private static void onSin(float f, CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(MklMath.sin(f));
    }

    @Inject(method = "cos(F)F", at = @At("HEAD"), cancellable = true)
    private static void onCos(float f, CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(MklMath.cos(f));
    }

    @Inject(method = "sqrt(F)F", at = @At("HEAD"), cancellable = true)
    private static void onSqrt(float f, CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(MklMath.sqrt(f));
    }

    @Inject(method = "invSqrt(F)F", at = @At("HEAD"), cancellable = true)
    private static void onInvSqrtFloat(float f, CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(MklMath.invSqrt(f));
    }

    @Inject(method = "invSqrt(D)D", at = @At("HEAD"), cancellable = true)
    private static void onInvSqrtDouble(double d, CallbackInfoReturnable<Double> cir) {
        cir.setReturnValue(MklMath.invSqrt(d));
    }

    @Inject(method = "fastInvSqrt(D)D", at = @At("HEAD"), cancellable = true)
    private static void onFastInvSqrt(double d, CallbackInfoReturnable<Double> cir) {
        cir.setReturnValue(MklMath.invSqrt(d));
    }

    @Inject(method = "fastInvCubeRoot(F)F", at = @At("HEAD"), cancellable = true)
    private static void onFastInvCubeRoot(float f, CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(MklMath.invCubeRoot(f));
    }

    @Inject(method = "atan2(DD)D", at = @At("HEAD"), cancellable = true)
    private static void onAtan2(double y, double x, CallbackInfoReturnable<Double> cir) {
        cir.setReturnValue(MklMath.atan2(y, x));
    }
}
