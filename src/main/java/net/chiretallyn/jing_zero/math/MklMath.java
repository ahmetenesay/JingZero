package net.chiretallyn.jing_zero.math;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.mkl.MKLNative;
import net.chiretallyn.mkl.MklLoader;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * High-performance Linear Algebra and Matrix Transformation Engine powered by Intel oneMKL.
 * <p>
 * Replaces scalar CPU / JOML matrix mathematics with hardware-accelerated BLAS (GEMM, GEMV)
 * utilizing Intel oneAPI MKL AVX-512 and AMX vector units:
 * <ul>
 *   <li>Single-precision 4x4 matrix multiplication via {@code cblas_sgemm}.</li>
 *   <li>Matrix-Vector transformations via {@code cblas_sgemv}.</li>
 *   <li>High-throughput batch transformations for chunk meshes, font quads, and bounding boxes.</li>
 *   <li>Clean fallback for platforms where MKL is unsupported.</li>
 * </ul>
 */
public final class MklMath {

    private static final int CBLAS_ROW_MAJOR = 101;
    private static final int CBLAS_NO_TRANS = 111;

    private static volatile java.lang.invoke.MethodHandle[] MATRIX_GETTERS;

    private MklMath() {}

    /**
     * Extracts a 16-element row-major float array from any 4x4 matrix object
     * using cached MethodHandles with zero compile-time dependency on external math libraries.
     */
    public static float[] extractMatrix4x4(Object matrixObj) {
        float[] mat = new float[16];
        if (matrixObj == null) {
            mat[0] = 1.0f; mat[5] = 1.0f; mat[10] = 1.0f; mat[15] = 1.0f;
            return mat;
        }
        try {
            java.lang.invoke.MethodHandle[] getters = MATRIX_GETTERS;
            if (getters == null) {
                synchronized (MklMath.class) {
                    getters = MATRIX_GETTERS;
                    if (getters == null) {
                        Class<?> cls = matrixObj.getClass();
                        java.lang.invoke.MethodHandles.Lookup lookup = java.lang.invoke.MethodHandles.publicLookup();
                        java.lang.invoke.MethodType mt = java.lang.invoke.MethodType.methodType(float.class);
                        String[] names = {
                            "m00", "m10", "m20", "m30",
                            "m01", "m11", "m21", "m31",
                            "m02", "m12", "m22", "m32",
                            "m03", "m13", "m23", "m33"
                        };
                        getters = new java.lang.invoke.MethodHandle[16];
                        for (int i = 0; i < 16; i++) {
                            getters[i] = lookup.findVirtual(cls, names[i], mt)
                                    .asType(java.lang.invoke.MethodType.methodType(float.class, Object.class));
                        }
                        MATRIX_GETTERS = getters;
                    }
                }
            }
            for (int i = 0; i < 16; i++) {
                mat[i] = (float) getters[i].invokeExact(matrixObj);
            }
        } catch (Throwable t) {
            mat[0] = 1.0f; mat[5] = 1.0f; mat[10] = 1.0f; mat[15] = 1.0f;
        }
        return mat;
    }

    /**
     * Multiplies two 4x4 float matrices (C = A * B) using Intel oneMKL {@code cblas_sgemm}.
     *
     * @param a 16-element float array (row-major).
     * @param b 16-element float array (row-major).
     * @param c Output 16-element float array (row-major).
     */
    public static void multiply4x4(float[] a, float[] b, float[] c) {
        if (a == null || b == null || c == null || a.length < 16 || b.length < 16 || c.length < 16) {
            return;
        }

        if (MklLoader.isLoaded()) {
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment segA = arena.allocateFrom(ValueLayout.JAVA_FLOAT, a);
                MemorySegment segB = arena.allocateFrom(ValueLayout.JAVA_FLOAT, b);
                MemorySegment segC = arena.allocate(ValueLayout.JAVA_FLOAT, 16);

                // cblas_sgemm(Layout, TransA, TransB, M, N, K, alpha, A, lda, B, ldb, beta, C, ldc)
                MKLNative.cblas_sgemm(
                    CBLAS_ROW_MAJOR, CBLAS_NO_TRANS, CBLAS_NO_TRANS,
                    4, 4, 4,
                    1.0f,
                    segA, 4,
                    segB, 4,
                    0.0f,
                    segC, 4
                );

                MemorySegment.copy(segC, ValueLayout.JAVA_FLOAT, 0, c, 0, 16);
                return;
            } catch (Throwable ignored) {
                // Fall back to SIMD/CPU implementation on downcall fault
            }
        }

        // Fast CPU fallback
        for (int i = 0; i < 4; i++) {
            int row = i * 4;
            for (int j = 0; j < 4; j++) {
                c[row + j] = a[row] * b[j] +
                             a[row + 1] * b[4 + j] +
                             a[row + 2] * b[8 + j] +
                             a[row + 3] * b[12 + j];
            }
        }
    }

    /**
     * Transforms a 4D vector by a 4x4 matrix (out = M * v) using Intel oneMKL {@code cblas_sgemv}.
     */
    public static void transformVector4(float[] m, float[] v, float[] out) {
        if (m == null || v == null || out == null || m.length < 16 || v.length < 4 || out.length < 4) {
            return;
        }

        if (MklLoader.isLoaded()) {
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment segM = arena.allocateFrom(ValueLayout.JAVA_FLOAT, m);
                MemorySegment segV = arena.allocateFrom(ValueLayout.JAVA_FLOAT, v);
                MemorySegment segOut = arena.allocate(ValueLayout.JAVA_FLOAT, 4);

                MKLNative.cblas_sgemv(
                    CBLAS_ROW_MAJOR, CBLAS_NO_TRANS,
                    4, 4,
                    1.0f,
                    segM, 4,
                    segV, 1,
                    0.0f,
                    segOut, 1
                );

                MemorySegment.copy(segOut, ValueLayout.JAVA_FLOAT, 0, out, 0, 4);
                return;
            } catch (Throwable ignored) {}
        }

        // Fast CPU fallback
        for (int i = 0; i < 4; i++) {
            int row = i * 4;
            out[i] = m[row] * v[0] + m[row + 1] * v[1] + m[row + 2] * v[2] + m[row + 3] * v[3];
        }
    }

    /**
     * Transforms a single 3D position (x, y, z) by matrix elements using Intel oneMKL cblas_sgemv.
     * Output array length >= 3.
     */
    public static void transformPositionMkl(
            float m00, float m01, float m02, float m03,
            float m10, float m11, float m12, float m13,
            float m20, float m21, float m22, float m23,
            float m30, float m31, float m32, float m33,
            float x, float y, float z, float[] out3) {
        float[] m = {
            m00, m10, m20, m30,
            m01, m11, m21, m31,
            m02, m12, m22, m32,
            m03, m13, m23, m33
        };
        float[] v = { x, y, z, 1.0f };
        float[] out4 = new float[4];
        transformVector4(m, v, out4);
        out3[0] = out4[0];
        out3[1] = out4[1];
        out3[2] = out4[2];
    }

    /**
     * Batch-transforms all 4 corners of a 2D/3D quad (e.g. font glyphs, UI elements)
     * using Intel oneMKL cblas_sgemm (GEMM 4x4 matrix multiplication).
     *
     * @param m    16-element matrix (row-major).
     * @param qX   4 X-coordinates.
     * @param qY   4 Y-coordinates.
     * @param qZ   4 Z-coordinates.
     * @param outX Output 4 X-coordinates.
     * @param outY Output 4 Y-coordinates.
     * @param outZ Output 4 Z-coordinates.
     */
    public static void transformQuadBatchMkl(
            float[] m,
            float[] qX, float[] qY, float[] qZ,
            float[] outX, float[] outY, float[] outZ) {
        float[] p = {
            qX[0], qX[1], qX[2], qX[3],
            qY[0], qY[1], qY[2], qY[3],
            qZ[0], qZ[1], qZ[2], qZ[3],
            1.0f,  1.0f,  1.0f,  1.0f
        };
        float[] res = new float[16];
        multiply4x4(m, p, res);
        outX[0] = res[0]; outX[1] = res[1]; outX[2] = res[2]; outX[3] = res[3];
        outY[0] = res[4]; outY[1] = res[5]; outY[2] = res[6]; outY[3] = res[7];
        outZ[0] = res[8]; outZ[1] = res[9]; outZ[2] = res[10]; outZ[3] = res[11];
    }
}
