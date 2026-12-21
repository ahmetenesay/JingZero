package net.chiretallyn.jing_zero.math;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;
import net.chiretallyn.jing_zero.platform.FallbackLadder;
import net.chiretallyn.jing_zero.platform.annotations.FallbackProvider;

/**
 * <h1>MklVectorFallback</h1>
 * High-speed cross-platform SIMD fallback for Intel oneMKL powered by the JDK 25 Vector API.
 * <p>
 * Automatically compiles to hardware ARM64 NEON/SVE vectors on Apple Silicon / Snapdragon / Linux ARM64
 * and AVX2/AVX-512 on x64 hosts where oneMKL binaries are excluded or disabled.
 */
@FallbackProvider(
        capability = "mkl",
        tier = FallbackLadder.TIER_VECTOR_OR_SHADER,
        backendName = "JDK25-VectorAPI",
        reason = "oneMKL is x64-only; uses JDK 25 Vector API SIMD (NEON/SVE/AVX)"
)
public final class MklVectorFallback {

    private static final VectorSpecies<Float> F_SPECIES = FloatVector.SPECIES_PREFERRED;
    private static final int F_LANES = F_SPECIES.length();

    private MklVectorFallback() {
    }

    public static String getActiveSimdDescription() {
        return "JDK25-VectorAPI (" + F_SPECIES.vectorBitSize() + "-bit, " + F_LANES + "x f32 lanes)";
    }

    /**
     * Vectorized row-major matrix multiply {@code C(m x n) = A(m x k) * B(k x n)} using FMA.
     */
    public static void sgemm(float[] a, float[] b, float[] c, int m, int n, int k) {
        if (a == null || b == null || c == null || m <= 0 || n <= 0 || k <= 0) return;
        int upperN = F_SPECIES.loopBound(n);
        for (int i = 0; i < m; i++) {
            int rowA = i * k;
            int rowC = i * n;
            // Zero output row first
            for (int j = 0; j < n; j++) {
                c[rowC + j] = 0.0f;
            }
            for (int p = 0; p < k; p++) {
                float aVal = a[rowA + p];
                if (aVal == 0.0f) continue;
                FloatVector vA = FloatVector.broadcast(F_SPECIES, aVal);
                int rowB = p * n;
                int j = 0;
                for (; j < upperN; j += F_LANES) {
                    FloatVector vB = FloatVector.fromArray(F_SPECIES, b, rowB + j);
                    FloatVector vC = FloatVector.fromArray(F_SPECIES, c, rowC + j);
                    vA.fma(vB, vC).intoArray(c, rowC + j);
                }
                for (; j < n; j++) {
                    c[rowC + j] += aVal * b[rowB + j];
                }
            }
        }
    }

    /**
     * Vectorized 4x4 row-major matrix multiplication {@code out = a * b}.
     */
    public static void multiply4x4(float[] a, float[] b, float[] out) {
        sgemm(a, b, out, 4, 4, 4);
    }

    /**
     * Vectorized single-precision dot product.
     */
    public static float sdot(float[] a, float[] b, int n) {
        if (a == null || b == null || n <= 0) return 0.0f;
        int len = Math.min(n, Math.min(a.length, b.length));
        int upper = F_SPECIES.loopBound(len);
        FloatVector acc = FloatVector.zero(F_SPECIES);
        int i = 0;
        for (; i < upper; i += F_LANES) {
            FloatVector va = FloatVector.fromArray(F_SPECIES, a, i);
            FloatVector vb = FloatVector.fromArray(F_SPECIES, b, i);
            acc = va.fma(vb, acc);
        }
        float sum = acc.reduceLanes(VectorOperators.ADD);
        for (; i < len; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }

    /**
     * Vectorized matrix-vector product {@code y(m) = A(m x n) * x(n)}.
     */
    public static void sgemv(float[] a, float[] x, float[] y, int m, int n) {
        if (a == null || x == null || y == null || m <= 0 || n <= 0) return;
        int upper = F_SPECIES.loopBound(n);
        for (int i = 0; i < m; i++) {
            int rowA = i * n;
            FloatVector acc = FloatVector.zero(F_SPECIES);
            int j = 0;
            for (; j < upper; j += F_LANES) {
                FloatVector va = FloatVector.fromArray(F_SPECIES, a, rowA + j);
                FloatVector vx = FloatVector.fromArray(F_SPECIES, x, j);
                acc = va.fma(vx, acc);
            }
            float sum = acc.reduceLanes(VectorOperators.ADD);
            for (; j < n; j++) {
                sum += a[rowA + j] * x[j];
            }
            y[i] = sum;
        }
    }

    public static void vsSqrt(float[] in, float[] out, int n) {
        int len = Math.min(n, Math.min(in.length, out.length));
        int upper = F_SPECIES.loopBound(len);
        int i = 0;
        for (; i < upper; i += F_LANES) {
            FloatVector.fromArray(F_SPECIES, in, i).sqrt().intoArray(out, i);
        }
        for (; i < len; i++) {
            out[i] = (float) Math.sqrt(in[i]);
        }
    }

    public static void vsInvSqrt(float[] in, float[] out, int n) {
        int len = Math.min(n, Math.min(in.length, out.length));
        int upper = F_SPECIES.loopBound(len);
        FloatVector one = FloatVector.broadcast(F_SPECIES, 1.0f);
        int i = 0;
        for (; i < upper; i += F_LANES) {
            one.div(FloatVector.fromArray(F_SPECIES, in, i).sqrt()).intoArray(out, i);
        }
        for (; i < len; i++) {
            out[i] = 1.0f / (float) Math.sqrt(in[i]);
        }
    }
}
