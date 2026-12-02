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

import jdk.incubator.vector.FloatVector;

/**
 * Block-partitioned wide SIMD 5x5 symmetric matrix ({@code A(3x3)}, {@code B(2x3)}, {@code D(2x2)}).
 * <p>Source: {@code BepuUtilities/Symmetric5x5Wide.cs}</p>
 */
public final class Symmetric5x5Wide {

    /**
     * Upper left 3x3 block of the matrix.
     */
    public final Symmetric3x3Wide A = new Symmetric3x3Wide();
    /**
     * Lower left 2x3 block of the matrix.
     */
    public final Matrix2x3Wide B = new Matrix2x3Wide();
    /**
     * Lower right 2x2 block of the matrix.
     */
    public final Symmetric2x2Wide D = new Symmetric2x2Wide();

    public Symmetric5x5Wide() {
    }

    public static void Scale(Symmetric5x5Wide m, FloatVector scale, Symmetric5x5Wide result) {
        Symmetric3x3Wide.Scale(m.A, scale, result.A);
        Matrix2x3Wide.Scale(m.B, scale, result.B);
        Symmetric2x2Wide.Scale(m.D, scale, result.D);
    }

    public static void Invert(Symmetric3x3Wide a, Matrix2x3Wide b, Symmetric2x2Wide d, Symmetric5x5Wide result) {
        Symmetric2x2Wide invD = new Symmetric2x2Wide();
        Symmetric2x2Wide.InvertWithoutOverlap(d, invD);
        Matrix2x3Wide bTInvD = new Matrix2x3Wide();
        Symmetric2x2Wide.MultiplyTransposed(b, invD, bTInvD);
        Symmetric3x3Wide bTInvDB = new Symmetric3x3Wide();
        Symmetric3x3Wide.CompleteMatrixSandwich(bTInvD, b, bTInvDB);
        Symmetric3x3Wide resultAInverse = new Symmetric3x3Wide();
        Symmetric3x3Wide.Subtract(a, bTInvDB, resultAInverse);
        Symmetric3x3Wide.Invert(resultAInverse, result.A);

        Matrix2x3Wide negatedResultBT = new Matrix2x3Wide();
        Symmetric3x3Wide.MultiplyByTransposed(result.A, bTInvD, negatedResultBT);
        Matrix2x3Wide.Negate(negatedResultBT, result.B);
        Symmetric2x2Wide.CompleteMatrixSandwich(bTInvD, negatedResultBT, result.D);
        Symmetric2x2Wide.Add(result.D, invD, result.D);
    }

    public static void InvertWithoutOverlap(Symmetric5x5Wide m, Symmetric5x5Wide result) {
        Invert(m.A, m.B, m.D, result);
    }

    public static void TransformWithoutOverlap(Vector3Wide v0, Vector2Wide v1, Symmetric5x5Wide m, Vector3Wide result0, Vector2Wide result1) {
        result0.X = v0.X.mul(m.A.XX).add(v0.Y.mul(m.A.YX)).add(v0.Z.mul(m.A.ZX)).add(v1.X.mul(m.B.X.X)).add(v1.Y.mul(m.B.Y.X));
        result0.Y = v0.X.mul(m.A.YX).add(v0.Y.mul(m.A.YY)).add(v0.Z.mul(m.A.ZY)).add(v1.X.mul(m.B.X.Y)).add(v1.Y.mul(m.B.Y.Y));
        result0.Z = v0.X.mul(m.A.ZX).add(v0.Y.mul(m.A.ZY)).add(v0.Z.mul(m.A.ZZ)).add(v1.X.mul(m.B.X.Z)).add(v1.Y.mul(m.B.Y.Z));

        result1.X = v0.X.mul(m.B.X.X).add(v0.Y.mul(m.B.X.Y)).add(v0.Z.mul(m.B.X.Z)).add(v1.X.mul(m.D.XX)).add(v1.Y.mul(m.D.YX));
        result1.Y = v0.X.mul(m.B.Y.X).add(v0.Y.mul(m.B.Y.Y)).add(v0.Z.mul(m.B.Y.Z)).add(v1.X.mul(m.D.YX)).add(v1.Y.mul(m.D.YY));
    }
}
