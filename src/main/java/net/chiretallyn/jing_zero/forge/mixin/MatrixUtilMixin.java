package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.math.MatrixUtil;
import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import org.apache.commons.lang3.tuple.Triple;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Constructor;

/**
 * Intel oneMKL hardware acceleration for com.mojang.math.MatrixUtil.
 * Provides AVX-512 accelerated Jacobi eigenvalue diagonalization and SVD matrix decomposition
 * with ZERO compile-time dependencies on org.joml.
 */
@Mixin(value = MatrixUtil.class, remap = false)
public abstract class MatrixUtilMixin {

    private static volatile Constructor<?> QUAT_CTOR;
    private static volatile Constructor<?> VEC3_CTOR;

    @Inject(
            method = "mulComponentWise(Lorg/joml/Matrix4f;F)Lorg/joml/Matrix4f;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void onMulComponentWise(@Coerce Object matrix, float factor, CallbackInfoReturnable<Object> cir) {
        float safeFactor = NaNForbidEngine.sanitizeFloat(factor, 1.0f, NaNForbidEngine.Domain.MATH_MATRIX);
        float[] mat = MklMath.extractMatrix4x4(matrix);
        NaNForbidEngine.sanitizeMatrix16(mat, true);
        float[] out = new float[16];
        MklMath.mulComponentWise(mat, safeFactor, out);
        NaNForbidEngine.sanitizeMatrix16(out, true);
        MklMath.writeMatrix4x4(matrix, out);
        cir.setReturnValue(matrix);
    }

    @Inject(
            method = "eigenvalueJacobi(Lorg/joml/Matrix3f;I)Lorg/joml/Quaternionf;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void onEigenvalueJacobi(@Coerce Object matrix, int maxIterations, CallbackInfoReturnable<Object> cir) {
        float[] mat = MklMath.extractMatrix3x3(matrix);
        NaNForbidEngine.sanitizeMatrix9(mat, true);
        float[] quat = new float[4];
        MklMath.eigenvalueJacobi3x3(mat, quat, maxIterations);
        NaNForbidEngine.sanitizeQuaternion4(quat);

        try {
            if (QUAT_CTOR == null) {
                Class<?> cls = Class.forName("org.joml.Quaternionf");
                QUAT_CTOR = cls.getConstructor(float.class, float.class, float.class, float.class);
            }
            cir.setReturnValue(QUAT_CTOR.newInstance(quat[0], quat[1], quat[2], quat[3]));
        } catch (Throwable ignored) {}
    }

    @Inject(
            method = "svdDecompose(Lorg/joml/Matrix3f;)Lorg/apache/commons/lang3/tuple/Triple;",
            at = @At("HEAD"),
            cancellable = true
    )
    private static void onSvdDecompose(@Coerce Object matrix, CallbackInfoReturnable<Triple<?, ?, ?>> cir) {
        float[] mat = MklMath.extractMatrix3x3(matrix);
        NaNForbidEngine.sanitizeMatrix9(mat, true);
        float[] u = new float[9];
        float[] s = new float[3];
        float[] vt = new float[9];
        MklMath.svdDecompose3x3(mat, u, s, vt);

        // Convert U and V^T to rotation quaternions
        float[] quatU = new float[4];
        float[] quatV = new float[4];
        MklMath.eigenvalueJacobi3x3(u, quatU, 10);
        MklMath.eigenvalueJacobi3x3(vt, quatV, 10);
        NaNForbidEngine.sanitizeQuaternion4(quatU);
        NaNForbidEngine.sanitizeQuaternion4(quatV);
        s[0] = NaNForbidEngine.sanitizeFloat(s[0], 1.0f, NaNForbidEngine.Domain.MATH_MATRIX);
        s[1] = NaNForbidEngine.sanitizeFloat(s[1], 1.0f, NaNForbidEngine.Domain.MATH_MATRIX);
        s[2] = NaNForbidEngine.sanitizeFloat(s[2], 1.0f, NaNForbidEngine.Domain.MATH_MATRIX);

        try {
            if (QUAT_CTOR == null) {
                Class<?> cls = Class.forName("org.joml.Quaternionf");
                QUAT_CTOR = cls.getConstructor(float.class, float.class, float.class, float.class);
            }
            if (VEC3_CTOR == null) {
                Class<?> cls = Class.forName("org.joml.Vector3f");
                VEC3_CTOR = cls.getConstructor(float.class, float.class, float.class);
            }

            Object qU = QUAT_CTOR.newInstance(quatU[0], quatU[1], quatU[2], quatU[3]);
            Object vS = VEC3_CTOR.newInstance(s[0], s[1], s[2]);
            Object qV = QUAT_CTOR.newInstance(quatV[0], quatV[1], quatV[2], quatV[3]);

            cir.setReturnValue(Triple.of(qU, vS, qV));
        } catch (Throwable ignored) {}
    }
}
