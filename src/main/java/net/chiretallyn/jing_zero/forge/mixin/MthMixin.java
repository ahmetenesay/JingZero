package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Direct bytecode patch for {@link net.minecraft.util.Mth}.
 * Replaces scalar Java CPU trigonometric and math operations with
 * Intel oneMKL AVX-512 VML (Vector Math Library) hardware pipelines and enforces {@link NaNForbidEngine}.
 */
@Mixin(value = Mth.class, remap = false)
public abstract class MthMixin {

    @Inject(method = "sin(F)F", at = @At("HEAD"), cancellable = true)
    private static void onSin(float f, CallbackInfoReturnable<Float> cir) {
        if (!Float.isFinite(f)) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.MATH_MTH, "Mth.sin(" + f + ")");
            cir.setReturnValue(0.0f);
            return;
        }
        cir.setReturnValue(MklMath.sin(f));
    }

    @Inject(method = "cos(F)F", at = @At("HEAD"), cancellable = true)
    private static void onCos(float f, CallbackInfoReturnable<Float> cir) {
        if (!Float.isFinite(f)) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.MATH_MTH, "Mth.cos(" + f + ")");
            cir.setReturnValue(1.0f);
            return;
        }
        cir.setReturnValue(MklMath.cos(f));
    }

    @Inject(method = "sqrt(F)F", at = @At("HEAD"), cancellable = true)
    private static void onSqrt(float f, CallbackInfoReturnable<Float> cir) {
        if (!Float.isFinite(f) || f < 0.0f) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.MATH_MTH, "Mth.sqrt(" + f + ")");
            cir.setReturnValue(0.0f);
            return;
        }
        cir.setReturnValue(MklMath.sqrt(f));
    }

    @Inject(method = "invSqrt(F)F", at = @At("HEAD"), cancellable = true)
    private static void onInvSqrtFloat(float f, CallbackInfoReturnable<Float> cir) {
        if (!Float.isFinite(f) || f <= 1.0e-12f) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.MATH_MTH, "Mth.invSqrt(" + f + "f)");
            cir.setReturnValue(0.0f);
            return;
        }
        cir.setReturnValue(MklMath.invSqrt(f));
    }

    @Inject(method = "invSqrt(D)D", at = @At("HEAD"), cancellable = true)
    private static void onInvSqrtDouble(double d, CallbackInfoReturnable<Double> cir) {
        if (!Double.isFinite(d) || d <= 1.0e-15) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.MATH_MTH, "Mth.invSqrt(" + d + "d)");
            cir.setReturnValue(0.0);
            return;
        }
        cir.setReturnValue(MklMath.invSqrt(d));
    }

    @Inject(method = "fastInvSqrt(D)D", at = @At("HEAD"), cancellable = true)
    private static void onFastInvSqrt(double d, CallbackInfoReturnable<Double> cir) {
        if (!Double.isFinite(d) || d <= 1.0e-15) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.MATH_MTH, "Mth.fastInvSqrt(" + d + ")");
            cir.setReturnValue(0.0);
            return;
        }
        cir.setReturnValue(MklMath.invSqrt(d));
    }

    @Inject(method = "fastInvCubeRoot(F)F", at = @At("HEAD"), cancellable = true)
    private static void onFastInvCubeRoot(float f, CallbackInfoReturnable<Float> cir) {
        if (!Float.isFinite(f) || Math.abs(f) <= 1.0e-12f) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.MATH_MTH, "Mth.fastInvCubeRoot(" + f + ")");
            cir.setReturnValue(0.0f);
            return;
        }
        cir.setReturnValue(MklMath.invCubeRoot(f));
    }

    private static final int SAFE_MIN_INT = Integer.MIN_VALUE + 4096;
    private static final int SAFE_MAX_INT = Integer.MAX_VALUE - 4096;

    @Inject(method = {"floor(D)I", "m_14107_"}, at = @At("HEAD"), cancellable = true)
    private static void onFloorDouble(double value, CallbackInfoReturnable<Integer> cir) {
        if (!Double.isFinite(value)) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.MATH_MTH, "Mth.floor(" + value + "d)");
            cir.setReturnValue(0);
            return;
        }
        if (value >= (double) SAFE_MAX_INT) {
            cir.setReturnValue(SAFE_MAX_INT);
        } else if (value <= (double) SAFE_MIN_INT) {
            cir.setReturnValue(SAFE_MIN_INT);
        }
    }

    @Inject(method = {"floor(F)I", "m_14143_"}, at = @At("HEAD"), cancellable = true)
    private static void onFloorFloat(float value, CallbackInfoReturnable<Integer> cir) {
        if (!Float.isFinite(value)) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.MATH_MTH, "Mth.floor(" + value + "f)");
            cir.setReturnValue(0);
            return;
        }
        if (value >= (float) SAFE_MAX_INT) {
            cir.setReturnValue(SAFE_MAX_INT);
        } else if (value <= (float) SAFE_MIN_INT) {
            cir.setReturnValue(SAFE_MIN_INT);
        }
    }

    @Inject(method = {"ceil(D)I", "m_14165_"}, at = @At("HEAD"), cancellable = true)
    private static void onCeilDouble(double value, CallbackInfoReturnable<Integer> cir) {
        if (!Double.isFinite(value)) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.MATH_MTH, "Mth.ceil(" + value + "d)");
            cir.setReturnValue(0);
            return;
        }
        if (value >= (double) SAFE_MAX_INT) {
            cir.setReturnValue(SAFE_MAX_INT);
        } else if (value <= (double) SAFE_MIN_INT) {
            cir.setReturnValue(SAFE_MIN_INT);
        }
    }

    @Inject(method = {"ceil(F)I", "m_14174_"}, at = @At("HEAD"), cancellable = true)
    private static void onCeilFloat(float value, CallbackInfoReturnable<Integer> cir) {
        if (!Float.isFinite(value)) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.MATH_MTH, "Mth.ceil(" + value + "f)");
            cir.setReturnValue(0);
            return;
        }
        if (value >= (float) SAFE_MAX_INT) {
            cir.setReturnValue(SAFE_MAX_INT);
        } else if (value <= (float) SAFE_MIN_INT) {
            cir.setReturnValue(SAFE_MIN_INT);
        }
    }

    @Inject(method = "atan2(DD)D", at = @At("HEAD"), cancellable = true)
    private static void onAtan2(double y, double x, CallbackInfoReturnable<Double> cir) {
        if (!Double.isFinite(y) || !Double.isFinite(x)) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.MATH_MTH, "Mth.atan2(" + y + "," + x + ")");
            cir.setReturnValue(0.0);
            return;
        }
        cir.setReturnValue(MklMath.atan2(y, x));
    }
}
