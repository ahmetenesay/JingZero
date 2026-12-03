/*
 * Copyright (c) Bepu Entertainment LLC (Original C# BEPUphysics v2 implementation)
 * Java 25 Port Copyright (c) JingZero Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * See LICENSE_BEPU.txt and NOTICE_BEPU.txt in the project root for full license information.
 *
 * NOTE: This file is a direct, 1:1 Java 25 port of BEPUphysics v2 (C#).
 * Original namespace/type/member names and XML documentation comments are preserved.
 * Modified from the upstream C# source for Java 25 Panama FFM off-heap memory,
 * Vector API SIMD, Intel oneTBB, Intel oneMKL, and Intel Embree 4 integration.
 */
package net.chiretallyn.bepu.utilities;

import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.mkl.MKLNative;
import net.chiretallyn.mkl.MklLoader;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Default Intel oneMKL acceleration bridge for BEPUphysics v2 combining JingZero's {@link MklMath}
 * abstraction AND direct Panama FFM {@link MKLNative} routines:
 * <ul>
 *   <li>Single-pass VML {@code vsSinCos}, {@code vsInvSqrt}, {@code vsSqrt}, {@code vsSin}, {@code vsCos}</li>
 *   <li>Direct off-heap Panama {@link MemorySegment} BLAS Level-1 ({@code cblas_saxpy}, {@code cblas_sscal}, {@code cblas_sdot}, {@code cblas_snrm2})</li>
 *   <li>BLAS Level-3 {@code cblas_sgemm} and strided batched {@code cblas_sgemm_batch_strided}</li>
 *   <li>LAPACK SPD Cholesky ({@code LAPACKE_spotrf}/{@code LAPACKE_spotrs}), symmetric indefinite LDLT ({@code LAPACKE_ssytrf}/{@code LAPACKE_ssytrs}),
 *       and divide-and-conquer symmetric eigensolver ({@code LAPACKE_ssyevd}) for principal inertia axes</li>
 * </ul>
 * Automatically falls back to exact pure-Java arithmetic when native MKL libraries are unavailable or disabled.
 */
public final class BepuMklAccelerator {

    /**
     * Minimum element count before dispatching batch work to native Intel oneMKL VML/BLAS.
     */
    public static final int BATCH_THRESHOLD = 32;

    private static final ThreadLocal<MklScratch> SCRATCH = ThreadLocal.withInitial(MklScratch::new);

    /**
     * Returns true if Intel oneMKL native acceleration is enabled and available.
     */
    public static boolean isActive() {
        if (!BepuEngineDefaults.USE_MKL_ACCELERATION) return false;
        try {
            return MklMath.isNativeAvailable() || MklLoader.isAvailable();
        } catch (Throwable t) {
            return false;
        }
    }

    private BepuMklAccelerator() {
    }

    /**
     * Returns true if direct {@link MKLNative} Panama FFM symbols are loaded and ready.
     */
    public static boolean isDirectNativeActive() {
        if (!BepuEngineDefaults.USE_MKL_ACCELERATION) return false;
        try {
            return MklLoader.isAvailable();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Computes {@code sinOut[i] = sin(in[i])} and {@code cosOut[i] = cos(in[i])} in a SINGLE pass
     * using Intel oneMKL VML {@code vsSinCos} when direct native MKL is active (zero per-call Arena allocation).
     */
    public static void sinCosBatch(float[] in, float[] sinOut, float[] cosOut, int count) {
        if (count <= 0) return;
        if (count >= BATCH_THRESHOLD && isDirectNativeActive()) {
            try {
                MklScratch scratch = SCRATCH.get();
                long bytes = (long) count * Float.BYTES;
                MemorySegment segIn = scratch.ensureA(bytes);
                MemorySegment segSin = scratch.ensureB(bytes);
                MemorySegment segCos = scratch.ensureC(bytes);
                MemorySegment.copy(in, 0, segIn, ValueLayout.JAVA_FLOAT, 0, count);
                MKLNative.vsSinCos(count, segIn, segSin, segCos);
                MemorySegment.copy(segSin, ValueLayout.JAVA_FLOAT, 0, sinOut, 0, count);
                MemorySegment.copy(segCos, ValueLayout.JAVA_FLOAT, 0, cosOut, 0, count);
                return;
            } catch (Throwable ignored) {
                // Fallback below
            }
        }
        for (int i = 0; i < count; ++i) {
            sinOut[i] = MathHelper.Sin(in[i]);
            cosOut[i] = MathHelper.Cos(in[i]);
        }
    }

    /**
     * Computes {@code out[i] = sin(in[i])} for {@code count} elements using Intel oneMKL VML when active.
     */
    public static void sinBatch(float[] in, float[] out, int count) {
        if (count <= 0) return;
        if (count >= BATCH_THRESHOLD && isActive()) {
            MklMath.sinBatch(in, out, count);
            return;
        }
        for (int i = 0; i < count; ++i) {
            out[i] = MathHelper.Sin(in[i]);
        }
    }

    /**
     * Computes {@code out[i] = cos(in[i])} for {@code count} elements using Intel oneMKL VML when active.
     */
    public static void cosBatch(float[] in, float[] out, int count) {
        if (count <= 0) return;
        if (count >= BATCH_THRESHOLD && isActive()) {
            MklMath.cosBatch(in, out, count);
            return;
        }
        for (int i = 0; i < count; ++i) {
            out[i] = MathHelper.Cos(in[i]);
        }
    }

    /**
     * Zero-copy Panama {@link MemorySegment} single-pass {@code vsSinCos}.
     */
    public static void sinCosSegment(MemorySegment in, MemorySegment sinOut, MemorySegment cosOut, int count) {
        if (count <= 0) return;
        if (count >= BATCH_THRESHOLD && isDirectNativeActive()) {
            MKLNative.vsSinCos(count, in, sinOut, cosOut);
            return;
        }
        for (int i = 0; i < count; ++i) {
            float a = in.getAtIndex(ValueLayout.JAVA_FLOAT, i);
            sinOut.setAtIndex(ValueLayout.JAVA_FLOAT, i, MathHelper.Sin(a));
            cosOut.setAtIndex(ValueLayout.JAVA_FLOAT, i, MathHelper.Cos(a));
        }
    }

    /**
     * Zero-copy off-heap BLAS Level-1 {@code y[i*incY] += alpha * x[i*incX]} via {@code cblas_saxpy}.
     * Ideal for bulk Euler position/velocity integration directly on off-heap Panama segments.
     */
    public static void axpySegment(int count, float alpha, MemorySegment x, int incX, MemorySegment y, int incY) {
        if (count <= 0) return;
        if (count >= BATCH_THRESHOLD && isDirectNativeActive()) {
            MKLNative.cblas_saxpy(count, alpha, x, incX, y, incY);
            return;
        }
        for (int i = 0; i < count; ++i) {
            long xi = (long) i * incX;
            long yi = (long) i * incY;
            float yv = y.getAtIndex(ValueLayout.JAVA_FLOAT, yi);
            float xv = x.getAtIndex(ValueLayout.JAVA_FLOAT, xi);
            y.setAtIndex(ValueLayout.JAVA_FLOAT, yi, yv + alpha * xv);
        }
    }

    /**
     * Computes {@code out[i] = 1 / sqrt(in[i])} for {@code count} elements using Intel oneMKL VML when active.
     */
    public static void invSqrtBatch(float[] in, float[] out, int count) {
        if (count <= 0) return;
        if (count >= BATCH_THRESHOLD && isActive()) {
            MklMath.invSqrtBatch(in, out, count);
            return;
        }
        for (int i = 0; i < count; ++i) {
            out[i] = 1.0f / (float) Math.sqrt(in[i]);
        }
    }

    /**
     * Computes {@code out[i] = sqrt(in[i])} for {@code count} elements using Intel oneMKL VML when active.
     */
    public static void sqrtBatch(float[] in, float[] out, int count) {
        if (count <= 0) return;
        if (count >= BATCH_THRESHOLD && isActive()) {
            MklMath.sqrtBatch(in, out, count);
            return;
        }
        for (int i = 0; i < count; ++i) {
            out[i] = (float) Math.sqrt(in[i]);
        }
    }

    /**
     * Zero-copy off-heap BLAS Level-1 {@code x[i*incX] *= alpha} via {@code cblas_sscal} (e.g. velocity damping).
     */
    public static void scalSegment(int count, float alpha, MemorySegment x, int incX) {
        if (count <= 0) return;
        if (count >= BATCH_THRESHOLD && isDirectNativeActive()) {
            MKLNative.cblas_sscal(count, alpha, x, incX);
            return;
        }
        for (int i = 0; i < count; ++i) {
            long xi = (long) i * incX;
            x.setAtIndex(ValueLayout.JAVA_FLOAT, xi, x.getAtIndex(ValueLayout.JAVA_FLOAT, xi) * alpha);
        }
    }

    /**
     * Strided batched single-precision GEMM {@code C[b] = A[b] * B[b]} for {@code batchSize} row-major matrices
     * of dimensions {@code (m x k) * (k x n) -> (m x n)} using Intel oneMKL {@code cblas_sgemm_batch_strided}.
     */
    public static void sgemmBatchStrided(float[] a, float[] b, float[] c, int m, int n, int k, int batchSize) {
        if (batchSize <= 0) return;
        int strideA = m * k;
        int strideB = k * n;
        int strideC = m * n;
        if (batchSize >= 8 && isDirectNativeActive()) {
            try {
                MklScratch scratch = SCRATCH.get();
                MemorySegment segA = scratch.ensureA((long) batchSize * strideA * Float.BYTES);
                MemorySegment segB = scratch.ensureB((long) batchSize * strideB * Float.BYTES);
                MemorySegment segC = scratch.ensureC((long) batchSize * strideC * Float.BYTES);
                MemorySegment.copy(a, 0, segA, ValueLayout.JAVA_FLOAT, 0, batchSize * strideA);
                MemorySegment.copy(b, 0, segB, ValueLayout.JAVA_FLOAT, 0, batchSize * strideB);
                MKLNative.cblas_sgemm_batch_strided(
                        MKLNative.CblasRowMajor(),
                        MKLNative.CblasNoTrans(),
                        MKLNative.CblasNoTrans(),
                        m, n, k,
                        1.0f,
                        segA, k, strideA,
                        segB, n, strideB,
                        0.0f,
                        segC, n, strideC,
                        batchSize);
                MemorySegment.copy(segC, ValueLayout.JAVA_FLOAT, 0, c, 0, batchSize * strideC);
                return;
            } catch (Throwable ignored) {
                // Fallback below
            }
        }
        for (int batch = 0; batch < batchSize; ++batch) {
            int baseA = batch * strideA;
            int baseB = batch * strideB;
            int baseC = batch * strideC;
            for (int i = 0; i < m; ++i) {
                int rowA = baseA + i * k;
                int rowC = baseC + i * n;
                for (int j = 0; j < n; ++j) {
                    float sum = 0f;
                    for (int p = 0; p < k; ++p) {
                        sum += a[rowA + p] * b[baseB + p * n + j];
                    }
                    c[rowC + j] = sum;
                }
            }
        }
    }

    /**
     * Row-major single-precision matrix multiplication {@code C(m x n) = A(m x k) * B(k x n)} via Intel oneMKL {@code cblas_sgemm}.
     */
    public static void sgemm(float[] a, float[] b, float[] c, int m, int n, int k) {
        if (isActive()) {
            MklMath.sgemm(a, b, c, m, n, k);
            return;
        }
        for (int i = 0; i < m; ++i) {
            int rowA = i * k;
            int rowC = i * n;
            for (int j = 0; j < n; ++j) {
                float sum = 0f;
                for (int p = 0; p < k; ++p) {
                    sum += a[rowA + p] * b[p * n + j];
                }
                c[rowC + j] = sum;
            }
        }
    }

    /**
     * Solves a symmetric positive-definite (SPD) linear system {@code A * x = b} in-place ({@code b} is overwritten with {@code x})
     * using Intel oneMKL LAPACK Cholesky ({@code LAPACKE_spotrf} + {@code LAPACKE_spotrs}), with automatic
     * Bunch-Kaufman symmetric indefinite fallback ({@code LAPACKE_ssytrf} + {@code LAPACKE_ssytrs}) and pure-Java fallback.
     *
     * @param a Row-major {@code n x n} symmetric matrix (not mutated by caller contract; copied into native scratch).
     * @param b Right-hand side vector of length {@code n}; overwritten with the solution {@code x}.
     * @param n Dimension of the system.
     * @return {@code true} if solved successfully, {@code false} if singular.
     */
    public static boolean solveSymmetricSystem(float[] a, float[] b, int n) {
        if (n <= 0) return true;
        if (isDirectNativeActive()) {
            try {
                MklScratch scratch = SCRATCH.get();
                MemorySegment segA = scratch.ensureA((long) n * n * Float.BYTES);
                MemorySegment segB = scratch.ensureB((long) n * Float.BYTES);
                MemorySegment.copy(a, 0, segA, ValueLayout.JAVA_FLOAT, 0, n * n);
                MemorySegment.copy(b, 0, segB, ValueLayout.JAVA_FLOAT, 0, n);
                int info = MKLNative.LAPACKE_spotrf(MKLNative.LAPACK_ROW_MAJOR(), (byte) 'U', n, segA, n);
                if (info == 0) {
                    info = MKLNative.LAPACKE_spotrs(MKLNative.LAPACK_ROW_MAJOR(), (byte) 'U', n, 1, segA, n, segB, 1);
                    if (info == 0) {
                        MemorySegment.copy(segB, ValueLayout.JAVA_FLOAT, 0, b, 0, n);
                        return true;
                    }
                }
                // Fallback to symmetric indefinite LDLT (Bunch-Kaufman)
                MemorySegment.copy(a, 0, segA, ValueLayout.JAVA_FLOAT, 0, n * n);
                MemorySegment.copy(b, 0, segB, ValueLayout.JAVA_FLOAT, 0, n);
                MemorySegment ipiv = scratch.ensureIpiv((long) n * Integer.BYTES);
                info = MKLNative.LAPACKE_ssytrf(MKLNative.LAPACK_ROW_MAJOR(), (byte) 'U', n, segA, n, ipiv);
                if (info == 0) {
                    info = MKLNative.LAPACKE_ssytrs(MKLNative.LAPACK_ROW_MAJOR(), (byte) 'U', n, 1, segA, n, ipiv, segB, 1);
                    if (info == 0) {
                        MemorySegment.copy(segB, ValueLayout.JAVA_FLOAT, 0, b, 0, n);
                        return true;
                    }
                }
            } catch (Throwable ignored) {
                // Fall through to pure Java solver
            }
        }
        return solveGaussianFallback(a, b, n);
    }

    /**
     * Computes all eigenvalues and eigenvectors of a real symmetric {@code n x n} matrix (e.g. a {@code 3x3}
     * inertia tensor for principal-axis diagonalization) via Intel oneMKL {@code LAPACKE_ssyevd}.
     *
     * @param a              Row-major {@code n x n} symmetric matrix; overwritten with orthonormal eigenvectors in columns.
     * @param eigenvaluesOut Output array of length {@code n} receiving ascending eigenvalues.
     * @param n              Matrix dimension.
     * @return {@code true} if decomposition converged.
     */
    public static boolean symmetricEigenDecomposition(float[] a, float[] eigenvaluesOut, int n) {
        if (n <= 0) return true;
        if (isDirectNativeActive()) {
            try {
                MklScratch scratch = SCRATCH.get();
                MemorySegment segA = scratch.ensureA((long) n * n * Float.BYTES);
                MemorySegment segW = scratch.ensureB((long) n * Float.BYTES);
                MemorySegment.copy(a, 0, segA, ValueLayout.JAVA_FLOAT, 0, n * n);
                int info = MKLNative.LAPACKE_ssyevd(MKLNative.LAPACK_ROW_MAJOR(), (byte) 'V', (byte) 'U', n, segA, n, segW);
                if (info == 0) {
                    MemorySegment.copy(segA, ValueLayout.JAVA_FLOAT, 0, a, 0, n * n);
                    MemorySegment.copy(segW, ValueLayout.JAVA_FLOAT, 0, eigenvaluesOut, 0, n);
                    return true;
                }
            } catch (Throwable ignored) {
                // Fall through to Jacobi fallback
            }
        }
        return jacobiSymmetricEigenFallback(a, eigenvaluesOut, n);
    }

    /**
     * Batch orientation integration with per-body {@code halfDts} accelerated via Intel oneMKL VML
     * ({@code vsSinCos} + {@code invSqrtBatch}). Updates {@code count} body orientations in-place.
     */
    public static void integrateOrientationsBatch(
            float[] qx, float[] qy, float[] qz, float[] qw,
            float[] wx, float[] wy, float[] wz,
            float[] halfDts, int count) {
        if (count <= 0) return;
        float[] speedSq = new float[count];
        float[] invSpeed = new float[count];
        float[] halfAngles = new float[count];
        float[] sinHalf = new float[count];
        float[] cosHalf = new float[count];

        for (int i = 0; i < count; ++i) {
            float s2 = wx[i] * wx[i] + wy[i] * wy[i] + wz[i] * wz[i];
            speedSq[i] = s2 > 1e-24f ? s2 : 1.0f;
        }
        invSqrtBatch(speedSq, invSpeed, count);
        for (int i = 0; i < count; ++i) {
            float s2 = wx[i] * wx[i] + wy[i] * wy[i] + wz[i] * wz[i];
            halfAngles[i] = s2 > 1e-24f ? (s2 * invSpeed[i]) * halfDts[i] : 0f;
        }
        sinCosBatch(halfAngles, sinHalf, cosHalf, count);

        for (int i = 0; i < count; ++i) {
            float s2 = wx[i] * wx[i] + wy[i] * wy[i] + wz[i] * wz[i];
            if (s2 <= 1e-24f) continue;
            float scale = sinHalf[i] * invSpeed[i];
            float dqx = wx[i] * scale;
            float dqy = wy[i] * scale;
            float dqz = wz[i] * scale;
            float dqw = cosHalf[i];

            float ax = qx[i], ay = qy[i], az = qz[i], aw = qw[i];
            float nx = aw * dqx + ax * dqw + az * dqy - ay * dqz;
            float ny = aw * dqy + ay * dqw + ax * dqz - az * dqx;
            float nz = aw * dqz + az * dqw + ay * dqx - ax * dqy;
            float nw = aw * dqw - ax * dqx - ay * dqy - az * dqz;
            float invLen = 1.0f / (float) Math.sqrt(nx * nx + ny * ny + nz * nz + nw * nw);
            qx[i] = nx * invLen;
            qy[i] = ny * invLen;
            qz[i] = nz * invLen;
            qw[i] = nw * invLen;
        }
    }

    /**
     * Batch orientation integration accelerated via Intel oneMKL VML ({@code vsSinCos} + {@code invSqrtBatch}):
     * updates {@code count} body orientations in-place given angular velocities and {@code dt}.
     */
    public static void integrateOrientationsBatch(
            float[] qx, float[] qy, float[] qz, float[] qw,
            float[] wx, float[] wy, float[] wz,
            int count, float dt) {
        if (count <= 0) return;
        float halfDt = 0.5f * dt;
        float[] speedSq = new float[count];
        float[] invSpeed = new float[count];
        float[] halfAngles = new float[count];
        float[] sinHalf = new float[count];
        float[] cosHalf = new float[count];

        for (int i = 0; i < count; ++i) {
            float s2 = wx[i] * wx[i] + wy[i] * wy[i] + wz[i] * wz[i];
            speedSq[i] = s2 > 1e-24f ? s2 : 1.0f;
        }
        invSqrtBatch(speedSq, invSpeed, count);
        for (int i = 0; i < count; ++i) {
            float s2 = wx[i] * wx[i] + wy[i] * wy[i] + wz[i] * wz[i];
            halfAngles[i] = s2 > 1e-24f ? (s2 * invSpeed[i]) * halfDt : 0f;
        }
        // Single-pass MKL VML vsSinCos cuts trig memory traffic in half
        sinCosBatch(halfAngles, sinHalf, cosHalf, count);

        for (int i = 0; i < count; ++i) {
            float s2 = wx[i] * wx[i] + wy[i] * wy[i] + wz[i] * wz[i];
            if (s2 <= 1e-24f) continue;
            float scale = sinHalf[i] * invSpeed[i];
            float dqx = wx[i] * scale;
            float dqy = wy[i] * scale;
            float dqz = wz[i] * scale;
            float dqw = cosHalf[i];

            float ax = qx[i], ay = qy[i], az = qz[i], aw = qw[i];
            float nx = aw * dqx + ax * dqw + az * dqy - ay * dqz;
            float ny = aw * dqy + ay * dqw + ax * dqz - az * dqx;
            float nz = aw * dqz + az * dqw + ay * dqx - ax * dqy;
            float nw = aw * dqw - ax * dqx - ay * dqy - az * dqz;
            float invLen = 1.0f / (float) Math.sqrt(nx * nx + ny * ny + nz * nz + nw * nw);
            qx[i] = nx * invLen;
            qy[i] = ny * invLen;
            qz[i] = nz * invLen;
            qw[i] = nw * invLen;
        }
    }

    private static boolean solveGaussianFallback(float[] a, float[] b, int n) {
        double[][] m = new double[n][n];
        double[] rhs = new double[n];
        for (int i = 0; i < n; ++i) {
            rhs[i] = b[i];
            for (int j = 0; j < n; ++j) m[i][j] = a[i * n + j];
        }
        for (int k = 0; k < n; ++k) {
            int piv = k;
            double maxAbs = Math.abs(m[k][k]);
            for (int i = k + 1; i < n; ++i) {
                double v = Math.abs(m[i][k]);
                if (v > maxAbs) {
                    maxAbs = v;
                    piv = i;
                }
            }
            if (maxAbs < 1e-18) return false;
            if (piv != k) {
                double[] tmp = m[k];
                m[k] = m[piv];
                m[piv] = tmp;
                double tb = rhs[k];
                rhs[k] = rhs[piv];
                rhs[piv] = tb;
            }
            double diag = m[k][k];
            for (int i = k + 1; i < n; ++i) {
                double factor = m[i][k] / diag;
                for (int j = k + 1; j < n; ++j) m[i][j] -= factor * m[k][j];
                rhs[i] -= factor * rhs[k];
            }
        }
        for (int i = n - 1; i >= 0; --i) {
            double sum = rhs[i];
            for (int j = i + 1; j < n; ++j) sum -= m[i][j] * rhs[j];
            rhs[i] = sum / m[i][i];
        }
        for (int i = 0; i < n; ++i) b[i] = (float) rhs[i];
        return true;
    }

    private static boolean jacobiSymmetricEigenFallback(float[] a, float[] wOut, int n) {
        double[][] m = new double[n][n];
        double[][] v = new double[n][n];
        for (int i = 0; i < n; ++i) {
            v[i][i] = 1.0;
            for (int j = 0; j < n; ++j) m[i][j] = a[i * n + j];
        }
        for (int iter = 0; iter < 64 * n; ++iter) {
            int p = 0, q = 1;
            double maxOff = 0.0;
            for (int i = 0; i < n; ++i) {
                for (int j = i + 1; j < n; ++j) {
                    double abs = Math.abs(m[i][j]);
                    if (abs > maxOff) {
                        maxOff = abs;
                        p = i;
                        q = j;
                    }
                }
            }
            if (maxOff < 1e-10) break;
            double diff = m[q][q] - m[p][p];
            double t;
            if (Math.abs(m[p][q]) < Math.abs(diff) * 1e-36) {
                t = m[p][q] / diff;
            } else {
                double phi = diff / (2.0 * m[p][q]);
                t = 1.0 / (Math.abs(phi) + Math.sqrt(phi * phi + 1.0));
                if (phi < 0.0) t = -t;
            }
            double c = 1.0 / Math.sqrt(1.0 + t * t);
            double s = t * c;
            double tau = s / (1.0 + c);
            double h = t * m[p][q];
            m[p][p] -= h;
            m[q][q] += h;
            m[p][q] = 0.0;
            m[q][p] = 0.0;
            for (int i = 0; i < n; ++i) {
                if (i != p && i != q) {
                    double ip = m[i][p];
                    double iq = m[i][q];
                    m[i][p] = m[p][i] = ip - s * (iq + ip * tau);
                    m[i][q] = m[q][i] = iq + s * (ip - iq * tau);
                }
                double vip = v[i][p];
                double viq = v[i][q];
                v[i][p] = vip - s * (viq + vip * tau);
                v[i][q] = viq + s * (vip - viq * tau);
            }
        }
        // Sort ascending by eigenvalue
        int[] order = new int[n];
        for (int i = 0; i < n; ++i) order[i] = i;
        for (int i = 0; i < n; ++i) {
            for (int j = i + 1; j < n; ++j) {
                if (m[order[j]][order[j]] < m[order[i]][order[i]]) {
                    int tmp = order[i];
                    order[i] = order[j];
                    order[j] = tmp;
                }
            }
        }
        for (int j = 0; j < n; ++j) {
            wOut[j] = (float) m[order[j]][order[j]];
            for (int i = 0; i < n; ++i) {
                a[i * n + j] = (float) v[i][order[j]];
            }
        }
        return true;
    }

    private static final class MklScratch {
        private final Arena arena = Arena.ofAuto();
        private MemorySegment segA = MemorySegment.NULL;
        private MemorySegment segB = MemorySegment.NULL;
        private MemorySegment segC = MemorySegment.NULL;
        private MemorySegment segIpiv = MemorySegment.NULL;

        MemorySegment ensureA(long bytes) {
            if (segA.byteSize() < bytes) segA = arena.allocate(Math.max(bytes, 4096L), 64);
            return segA;
        }

        MemorySegment ensureB(long bytes) {
            if (segB.byteSize() < bytes) segB = arena.allocate(Math.max(bytes, 4096L), 64);
            return segB;
        }

        MemorySegment ensureC(long bytes) {
            if (segC.byteSize() < bytes) segC = arena.allocate(Math.max(bytes, 4096L), 64);
            return segC;
        }

        MemorySegment ensureIpiv(long bytes) {
            if (segIpiv.byteSize() < bytes) segIpiv = arena.allocate(Math.max(bytes, 1024L), 64);
            return segIpiv;
        }
    }
}
