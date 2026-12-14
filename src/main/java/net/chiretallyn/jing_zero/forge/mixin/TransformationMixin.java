package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.math.Transformation;
import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Intel oneMKL hardware acceleration for com.mojang.math.Transformation.
 * Routes matrix composition, inversion, and normal-matrix generation directly to Intel oneMKL BLAS/LAPACK.
 */
@Mixin(value = Transformation.class, remap = false)
public abstract class TransformationMixin {

    private static final MethodHandle GET_MATRIX_MH;
    static {
        MethodHandle mh = null;
        try {
            Method m = Transformation.class.getMethod("getMatrix");
            mh = MethodHandles.publicLookup().unreflect(m);
        } catch (Throwable t) {
            try {
                Field f = Transformation.class.getDeclaredField("matrix");
                f.setAccessible(true);
                mh = MethodHandles.lookup().unreflectGetter(f);
            } catch (Throwable ignored) {}
        }
        GET_MATRIX_MH = mh;
    }

    private static Object fetchMatrix(Transformation t) {
        if (GET_MATRIX_MH != null && t != null) {
            try {
                return GET_MATRIX_MH.invoke(t);
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static volatile Constructor<?> TRANSFORMATION_CTOR;
    private static volatile Constructor<?> MATRIX4_CTOR;

    @Inject(
            method = "compose(Lcom/mojang/math/Transformation;)Lcom/mojang/math/Transformation;",
            at = @At("HEAD"),
            cancellable = true
    )
    private void onCompose(Transformation other, CallbackInfoReturnable<Transformation> cir) {
        if (other == null) return;

        float[] a = MklMath.extractMatrix4x4(fetchMatrix((Transformation) (Object) this));
        float[] b = MklMath.extractMatrix4x4(fetchMatrix(other));
        NaNForbidEngine.sanitizeMatrix16(a, true);
        NaNForbidEngine.sanitizeMatrix16(b, true);
        float[] c = new float[16];

        MklMath.multiply4x4(a, b, c);
        NaNForbidEngine.sanitizeMatrix16(c, true);

        try {
            if (MATRIX4_CTOR == null) {
                Class<?> cls = Class.forName("org.joml.Matrix4f");
                MATRIX4_CTOR = cls.getConstructor();
            }
            if (TRANSFORMATION_CTOR == null) {
                Class<?> m4Cls = Class.forName("org.joml.Matrix4f");
                TRANSFORMATION_CTOR = Transformation.class.getConstructor(m4Cls);
            }

            Object newMat = MATRIX4_CTOR.newInstance();
            MklMath.writeMatrix4x4(newMat, c);
            Transformation result = (Transformation) TRANSFORMATION_CTOR.newInstance(newMat);
            cir.setReturnValue(result);
        } catch (Throwable ignored) {}
    }

    @Inject(
            method = "inverse()Lcom/mojang/math/Transformation;",
            at = @At("HEAD"),
            cancellable = true
    )
    private void onInverse(CallbackInfoReturnable<Transformation> cir) {
        float[] m = MklMath.extractMatrix4x4(fetchMatrix((Transformation) (Object) this));
        NaNForbidEngine.sanitizeMatrix16(m, true);
        float[] inv = new float[16];

        if (MklMath.invert4x4(m, inv)) {
            NaNForbidEngine.sanitizeMatrix16(inv, true);
            try {
                if (MATRIX4_CTOR == null) {
                    Class<?> cls = Class.forName("org.joml.Matrix4f");
                    MATRIX4_CTOR = cls.getConstructor();
                }
                if (TRANSFORMATION_CTOR == null) {
                    Class<?> m4Cls = Class.forName("org.joml.Matrix4f");
                    TRANSFORMATION_CTOR = Transformation.class.getConstructor(m4Cls);
                }

                Object newMat = MATRIX4_CTOR.newInstance();
                MklMath.writeMatrix4x4(newMat, inv);
                Transformation result = (Transformation) TRANSFORMATION_CTOR.newInstance(newMat);
                cir.setReturnValue(result);
            } catch (Throwable ignored) {}
        }
    }
}
