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

/**
 * Default Intel oneMKL acceleration bridge for BEPUphysics v2 batch linear algebra,
 * VML batch transcendental/invSqrt evaluation, pose integration, and mass/inertia tensor operations.
 * <p>
 * Automatically routes batches above threshold through {@link MklMath} ({@code cblas_sgemm}, VML)
 * when {@link BepuEngineDefaults#USE_MKL_ACCELERATION} and native MKL libraries are available,
 * with exact mathematical fallback otherwise.
 * </p>
 */
public final class BepuMklAccelerator {

    /**
     * Minimum element count before dispatching batch work to native Intel oneMKL VML/BLAS.
     */
    public static final int BATCH_THRESHOLD = 32;

    private BepuMklAccelerator() {
    }

    /**
     * Returns true if Intel oneMKL native acceleration is enabled and available.
     */
    public static boolean isActive() {
        if (!BepuEngineDefaults.USE_MKL_ACCELERATION) return false;
        try {
            return MklMath.isNativeAvailable();
        } catch (Throwable t) {
            return false;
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
     * Batch orientation integration accelerated via Intel oneMKL VML ({@code sinBatch}/{@code cosBatch}/{@code invSqrtBatch}):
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
        sinBatch(halfAngles, sinHalf, count);
        cosBatch(halfAngles, cosHalf, count);

        for (int i = 0; i < count; ++i) {
            float s2 = wx[i] * wx[i] + wy[i] * wy[i] + wz[i] * wz[i];
            if (s2 <= 1e-24f) continue;
            float scale = sinHalf[i] * invSpeed[i];
            float dqx = wx[i] * scale;
            float dqy = wy[i] * scale;
            float dqz = wz[i] * scale;
            float dqw = cosHalf[i];

            float ax = qx[i], ay = qy[i], az = qz[i], aw = qw[i];
            // Concatenate(q, dq)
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
}
