package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Direct bytecode patch for Blaze3D {@link PoseStack}.
 * Routes all matrix transformation operations (translate, scale, mulPose, rotateAround, mulPoseMatrix)
 * directly to Intel oneMKL AVX-512 BLAS without JOML CPU overhead and with {@link NaNForbidEngine} protection.
 */
@Mixin(value = PoseStack.class, remap = false)
public abstract class PoseStackMixin {

    @Shadow
    public abstract PoseStack.Pose last();

    @Inject(method = "translate(FFF)V", at = @At("HEAD"), cancellable = true)
    private void onTranslate(float x, float y, float z, CallbackInfo ci) {
        PoseStack.Pose pose = this.last();
        if (pose != null) {
            float sx = Float.isFinite(x) ? x : NaNForbidEngine.sanitizeFloat(x, 0.0f, NaNForbidEngine.Domain.MATH_MATRIX);
            float sy = Float.isFinite(y) ? y : NaNForbidEngine.sanitizeFloat(y, 0.0f, NaNForbidEngine.Domain.MATH_MATRIX);
            float sz = Float.isFinite(z) ? z : NaNForbidEngine.sanitizeFloat(z, 0.0f, NaNForbidEngine.Domain.MATH_MATRIX);
            MklMath.poseTranslate(pose.pose(), sx, sy, sz);
            ci.cancel();
        }
    }

    @Inject(method = "translate(DDD)V", at = @At("HEAD"), cancellable = true)
    private void onTranslateDouble(double x, double y, double z, CallbackInfo ci) {
        PoseStack.Pose pose = this.last();
        if (pose != null) {
            float sx = Float.isFinite((float) x) ? (float) x : NaNForbidEngine.sanitizeFloat((float) x, 0.0f, NaNForbidEngine.Domain.MATH_MATRIX);
            float sy = Float.isFinite((float) y) ? (float) y : NaNForbidEngine.sanitizeFloat((float) y, 0.0f, NaNForbidEngine.Domain.MATH_MATRIX);
            float sz = Float.isFinite((float) z) ? (float) z : NaNForbidEngine.sanitizeFloat((float) z, 0.0f, NaNForbidEngine.Domain.MATH_MATRIX);
            MklMath.poseTranslate(pose.pose(), sx, sy, sz);
            ci.cancel();
        }
    }

    @Inject(method = "scale(FFF)V", at = @At("HEAD"), cancellable = true)
    private void onScale(float x, float y, float z, CallbackInfo ci) {
        PoseStack.Pose pose = this.last();
        if (pose != null) {
            float sx = Float.isFinite(x) ? x : NaNForbidEngine.sanitizeFloat(x, 1.0f, NaNForbidEngine.Domain.MATH_MATRIX);
            float sy = Float.isFinite(y) ? y : NaNForbidEngine.sanitizeFloat(y, 1.0f, NaNForbidEngine.Domain.MATH_MATRIX);
            float sz = Float.isFinite(z) ? z : NaNForbidEngine.sanitizeFloat(z, 1.0f, NaNForbidEngine.Domain.MATH_MATRIX);
            MklMath.poseScale(pose.pose(), pose.normal(), sx, sy, sz);
            ci.cancel();
        }
    }

    @Inject(method = "mulPose(Lorg/joml/Quaternionf;)V", at = @At("HEAD"), cancellable = true)
    private void onMulPose(@Coerce Object quat, CallbackInfo ci) {
        PoseStack.Pose pose = this.last();
        if (pose != null) {
            MklMath.poseMulPose(pose.pose(), pose.normal(), quat);
            ci.cancel();
        }
    }

    @Inject(method = "rotateAround(Lorg/joml/Quaternionf;FFF)V", at = @At("HEAD"), cancellable = true)
    private void onRotateAround(@Coerce Object quat, float ox, float oy, float oz, CallbackInfo ci) {
        PoseStack.Pose pose = this.last();
        if (pose != null) {
            MklMath.poseRotateAround(pose.pose(), pose.normal(), quat, ox, oy, oz);
            ci.cancel();
        }
    }

    @Inject(method = "mulPoseMatrix(Lorg/joml/Matrix4f;)V", at = @At("HEAD"), cancellable = true)
    private void onMulPoseMatrix(@Coerce Object matrix, CallbackInfo ci) {
        PoseStack.Pose pose = this.last();
        if (pose != null) {
            MklMath.poseMulMatrix(pose.pose(), matrix);
            ci.cancel();
        }
    }
}
