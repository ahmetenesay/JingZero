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
 * Block-partitioned wide SIMD 6x6 symmetric matrix ({@code A(3x3)}, {@code B(3x3)}, {@code D(3x3)})
 * with analytical block inversion and LDLT linear solve.
 * <p>Source: {@code BepuUtilities/Symmetric6x6Wide.cs}</p>
 */
public final class Symmetric6x6Wide {

    public final Symmetric3x3Wide A = new Symmetric3x3Wide();
    public final Matrix3x3Wide B = new Matrix3x3Wide();
    public final Symmetric3x3Wide D = new Symmetric3x3Wide();

    public Symmetric6x6Wide() {
    }

    public static void Scale(Symmetric6x6Wide m, FloatVector scale, Symmetric6x6Wide result) {
        Symmetric3x3Wide.Scale(m.A, scale, result.A);
        Matrix3x3Wide.Scale(m.B, scale, result.B);
        Symmetric3x3Wide.Scale(m.D, scale, result.D);
    }

    public static void Invert(Symmetric3x3Wide a, Matrix3x3Wide b, Symmetric3x3Wide d, Symmetric6x6Wide result) {
        Symmetric3x3Wide invD = new Symmetric3x3Wide();
        Symmetric3x3Wide.Invert(d, invD);
        Matrix3x3Wide bInvD = new Matrix3x3Wide();
        Symmetric3x3Wide.MultiplyWithoutOverlap(b, invD, bInvD);
        Symmetric3x3Wide bInvDBT = new Symmetric3x3Wide();
        Symmetric3x3Wide.CompleteMatrixSandwichByTranspose(bInvD, b, bInvDBT);
        Symmetric3x3Wide resultAInverse = new Symmetric3x3Wide();
        Symmetric3x3Wide.Subtract(a, bInvDBT, resultAInverse);
        Symmetric3x3Wide.Invert(resultAInverse, result.A);

        Matrix3x3Wide negatedResultB = new Matrix3x3Wide();
        Symmetric3x3Wide.Multiply(result.A, bInvD, negatedResultB);
        Matrix3x3Wide.Negate(negatedResultB, result.B);
        Symmetric3x3Wide.CompleteMatrixSandwichTranspose(bInvD, negatedResultB, result.D);
        Symmetric3x3Wide.Add(result.D, invD, result.D);
    }

    public static void Invert(Symmetric6x6Wide m, Symmetric6x6Wide result) {
        Invert(m.A, m.B, m.D, result);
    }

    public static void TransformWithoutOverlap(Vector3Wide v0, Vector3Wide v1, Symmetric6x6Wide m, Vector3Wide result0, Vector3Wide result1) {
        result0.X = v0.X.mul(m.A.XX).add(v0.Y.mul(m.A.YX)).add(v0.Z.mul(m.A.ZX)).add(v1.X.mul(m.B.X.X)).add(v1.Y.mul(m.B.X.Y)).add(v1.Z.mul(m.B.X.Z));
        result0.Y = v0.X.mul(m.A.YX).add(v0.Y.mul(m.A.YY)).add(v0.Z.mul(m.A.ZY)).add(v1.X.mul(m.B.Y.X)).add(v1.Y.mul(m.B.Y.Y)).add(v1.Z.mul(m.B.Y.Z));
        result0.Z = v0.X.mul(m.A.ZX).add(v0.Y.mul(m.A.ZY)).add(v0.Z.mul(m.A.ZZ)).add(v1.X.mul(m.B.Z.X)).add(v1.Y.mul(m.B.Z.Y)).add(v1.Z.mul(m.B.Z.Z));

        result1.X = v0.X.mul(m.B.X.X).add(v0.Y.mul(m.B.Y.X)).add(v0.Z.mul(m.B.Z.X)).add(v1.X.mul(m.D.XX)).add(v1.Y.mul(m.D.YX)).add(v1.Z.mul(m.D.ZX));
        result1.Y = v0.X.mul(m.B.X.Y).add(v0.Y.mul(m.B.Y.Y)).add(v0.Z.mul(m.B.Z.Y)).add(v1.X.mul(m.D.YX)).add(v1.Y.mul(m.D.YY)).add(v1.Z.mul(m.D.ZY));
        result1.Z = v0.X.mul(m.B.X.Z).add(v0.Y.mul(m.B.Y.Z)).add(v0.Z.mul(m.B.Z.Z)).add(v1.X.mul(m.D.ZX)).add(v1.Y.mul(m.D.ZY)).add(v1.Z.mul(m.D.ZZ));
    }

    private static FloatVector safeReciprocal(FloatVector d) {
        jdk.incubator.vector.VectorMask<Float> valid = d.abs().compare(jdk.incubator.vector.VectorOperators.GT, 1e-30f);
        FloatVector safe = BepuSimd.FLOAT_ONE.blend(d, valid);
        return BepuSimd.FLOAT_ZERO.blend(BepuSimd.FLOAT_ONE.div(safe), valid);
    }

    /**
     * Solves {@code [v0, v1] = [result0, result1] * [[a, b], [bT, d]]} using LDLT decomposition
     * with branchless zero-pivot guards for unused SIMD lanes.
     */
    public static void LDLTSolve(
            Vector3Wide v0, Vector3Wide v1, Symmetric3x3Wide a, Matrix3x3Wide b, Symmetric3x3Wide d,
            Vector3Wide result0, Vector3Wide result1) {
        FloatVector d1 = a.XX;
        FloatVector inverseD1 = safeReciprocal(d1);
        FloatVector l21 = inverseD1.mul(a.YX);
        FloatVector l31 = inverseD1.mul(a.ZX);
        FloatVector l41 = inverseD1.mul(b.X.X);
        FloatVector l51 = inverseD1.mul(b.X.Y);
        FloatVector l61 = inverseD1.mul(b.X.Z);

        FloatVector d2 = a.YY.sub(l21.mul(l21).mul(d1));
        FloatVector inverseD2 = safeReciprocal(d2);
        FloatVector l32 = inverseD2.mul(a.ZY.sub(l31.mul(l21).mul(d1)));
        FloatVector l42 = inverseD2.mul(b.Y.X.sub(l41.mul(l21).mul(d1)));
        FloatVector l52 = inverseD2.mul(b.Y.Y.sub(l51.mul(l21).mul(d1)));
        FloatVector l62 = inverseD2.mul(b.Y.Z.sub(l61.mul(l21).mul(d1)));

        FloatVector d3 = a.ZZ.sub(l31.mul(l31).mul(d1)).sub(l32.mul(l32).mul(d2));
        FloatVector inverseD3 = safeReciprocal(d3);
        FloatVector l43 = inverseD3.mul(b.Z.X.sub(l41.mul(l31).mul(d1)).sub(l42.mul(l32).mul(d2)));
        FloatVector l53 = inverseD3.mul(b.Z.Y.sub(l51.mul(l31).mul(d1)).sub(l52.mul(l32).mul(d2)));
        FloatVector l63 = inverseD3.mul(b.Z.Z.sub(l61.mul(l31).mul(d1)).sub(l62.mul(l32).mul(d2)));

        FloatVector d4 = d.XX.sub(l41.mul(l41).mul(d1)).sub(l42.mul(l42).mul(d2)).sub(l43.mul(l43).mul(d3));
        FloatVector inverseD4 = safeReciprocal(d4);
        FloatVector l54 = inverseD4.mul(d.YX.sub(l51.mul(l41).mul(d1)).sub(l52.mul(l42).mul(d2)).sub(l53.mul(l43).mul(d3)));
        FloatVector l64 = inverseD4.mul(d.ZX.sub(l61.mul(l41).mul(d1)).sub(l62.mul(l42).mul(d2)).sub(l63.mul(l43).mul(d3)));

        FloatVector d5 = d.YY.sub(l51.mul(l51).mul(d1)).sub(l52.mul(l52).mul(d2)).sub(l53.mul(l53).mul(d3)).sub(l54.mul(l54).mul(d4));
        FloatVector inverseD5 = safeReciprocal(d5);
        FloatVector l65 = inverseD5.mul(d.ZY.sub(l61.mul(l51).mul(d1)).sub(l62.mul(l52).mul(d2)).sub(l63.mul(l53).mul(d3)).sub(l64.mul(l54).mul(d4)));

        FloatVector d6 = d.ZZ.sub(l61.mul(l61).mul(d1)).sub(l62.mul(l62).mul(d2)).sub(l63.mul(l63).mul(d3)).sub(l64.mul(l64).mul(d4)).sub(l65.mul(l65).mul(d5));
        FloatVector inverseD6 = safeReciprocal(d6);

        result0.X = v0.X;
        result0.Y = v0.Y.sub(l21.mul(result0.X));
        result0.Z = v0.Z.sub(l31.mul(result0.X)).sub(l32.mul(result0.Y));
        result1.X = v1.X.sub(l41.mul(result0.X)).sub(l42.mul(result0.Y)).sub(l43.mul(result0.Z));
        result1.Y = v1.Y.sub(l51.mul(result0.X)).sub(l52.mul(result0.Y)).sub(l53.mul(result0.Z)).sub(l54.mul(result1.X));
        result1.Z = v1.Z.sub(l61.mul(result0.X)).sub(l62.mul(result0.Y)).sub(l63.mul(result0.Z)).sub(l64.mul(result1.X)).sub(l65.mul(result1.Y));

        result1.Z = result1.Z.mul(inverseD6);
        result1.Y = result1.Y.mul(inverseD5).sub(l65.mul(result1.Z));
        result1.X = result1.X.mul(inverseD4).sub(l64.mul(result1.Z)).sub(l54.mul(result1.Y));
        result0.Z = result0.Z.mul(inverseD3).sub(l63.mul(result1.Z)).sub(l53.mul(result1.Y)).sub(l43.mul(result1.X));
        result0.Y = result0.Y.mul(inverseD2).sub(l62.mul(result1.Z)).sub(l52.mul(result1.Y)).sub(l42.mul(result1.X)).sub(l32.mul(result0.Z));
        result0.X = result0.X.mul(inverseD1).sub(l61.mul(result1.Z)).sub(l51.mul(result1.Y)).sub(l41.mul(result1.X)).sub(l31.mul(result0.Z)).sub(l21.mul(result0.Y));
    }

    /**
     * Solves a single lane's 6x6 symmetric system using Intel oneMKL LAPACK Cholesky / Bunch-Kaufman
     * ({@link BepuMklAccelerator#solveSymmetricSystem(float[], float[], int)}) for high-condition-number coupled systems.
     */
    public static boolean SolveLaneMkl(Symmetric6x6Wide m, int lane, float[] rhs6) {
        float[] mat = {
                m.A.XX.lane(lane), m.A.YX.lane(lane), m.A.ZX.lane(lane), m.B.X.X.lane(lane), m.B.X.Y.lane(lane), m.B.X.Z.lane(lane),
                m.A.YX.lane(lane), m.A.YY.lane(lane), m.A.ZY.lane(lane), m.B.Y.X.lane(lane), m.B.Y.Y.lane(lane), m.B.Y.Z.lane(lane),
                m.A.ZX.lane(lane), m.A.ZY.lane(lane), m.A.ZZ.lane(lane), m.B.Z.X.lane(lane), m.B.Z.Y.lane(lane), m.B.Z.Z.lane(lane),
                m.B.X.X.lane(lane), m.B.Y.X.lane(lane), m.B.Z.X.lane(lane), m.D.XX.lane(lane), m.D.YX.lane(lane), m.D.ZX.lane(lane),
                m.B.X.Y.lane(lane), m.B.Y.Y.lane(lane), m.B.Z.Y.lane(lane), m.D.YX.lane(lane), m.D.YY.lane(lane), m.D.ZY.lane(lane),
                m.B.X.Z.lane(lane), m.B.Y.Z.lane(lane), m.B.Z.Z.lane(lane), m.D.ZX.lane(lane), m.D.ZY.lane(lane), m.D.ZZ.lane(lane)
        };
        return BepuMklAccelerator.solveSymmetricSystem(mat, rhs6, 6);
    }
}
