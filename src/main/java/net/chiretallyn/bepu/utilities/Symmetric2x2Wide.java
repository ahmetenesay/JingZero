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
 * Stores the lower left triangle (including diagonal) of a wide SIMD 2x2 matrix.
 * <p>Source: {@code BepuUtilities/Symmetric2x2Wide.cs}</p>
 */
public final class Symmetric2x2Wide {

    public FloatVector XX = BepuSimd.FLOAT_ZERO;
    public FloatVector YX = BepuSimd.FLOAT_ZERO;
    public FloatVector YY = BepuSimd.FLOAT_ZERO;

    public Symmetric2x2Wide() {
    }

    public static void SandwichScale(Matrix2x3Wide m, FloatVector scale, Symmetric2x2Wide result) {
        result.XX = scale.mul(m.X.X.mul(m.X.X).add(m.X.Y.mul(m.X.Y)).add(m.X.Z.mul(m.X.Z)));
        result.YX = scale.mul(m.Y.X.mul(m.X.X).add(m.Y.Y.mul(m.X.Y)).add(m.Y.Z.mul(m.X.Z)));
        result.YY = scale.mul(m.Y.X.mul(m.Y.X).add(m.Y.Y.mul(m.Y.Y)).add(m.Y.Z.mul(m.Y.Z)));
    }

    public static void Scale(Symmetric2x2Wide t, FloatVector scale, Symmetric2x2Wide result) {
        result.XX = t.XX.mul(scale);
        result.YX = t.YX.mul(scale);
        result.YY = t.YY.mul(scale);
    }

    public static void Add(Symmetric2x2Wide a, Symmetric2x2Wide b, Symmetric2x2Wide result) {
        result.XX = a.XX.add(b.XX);
        result.YX = a.YX.add(b.YX);
        result.YY = a.YY.add(b.YY);
    }

    public static void Subtract(Symmetric2x2Wide a, Symmetric2x2Wide b, Symmetric2x2Wide result) {
        result.XX = a.XX.sub(b.XX);
        result.YX = a.YX.sub(b.YX);
        result.YY = a.YY.sub(b.YY);
    }

    public static void InvertWithoutOverlap(Symmetric2x2Wide m, Symmetric2x2Wide inverse) {
        FloatVector det = m.YX.mul(m.YX).sub(m.XX.mul(m.YY));
        jdk.incubator.vector.VectorMask<Float> valid = det.abs().compare(jdk.incubator.vector.VectorOperators.GT, 1e-30f);
        FloatVector safeDet = BepuSimd.FLOAT_ONE.blend(det, valid);
        FloatVector denom = BepuSimd.FLOAT_ZERO.blend(BepuSimd.FLOAT_ONE.div(safeDet), valid);
        inverse.XX = m.YY.neg().mul(denom);
        inverse.YX = m.YX.mul(denom);
        inverse.YY = m.XX.neg().mul(denom);
    }

    public static void TransformWithoutOverlap(Vector2Wide v, Symmetric2x2Wide m, Vector2Wide result) {
        result.X = v.X.mul(m.XX).add(v.Y.mul(m.YX));
        result.Y = v.X.mul(m.YX).add(v.Y.mul(m.YY));
    }

    public static void MultiplyTransposed(Matrix2x3Wide a, Symmetric2x2Wide b, Matrix2x3Wide result) {
        result.X.X = a.X.X.mul(b.XX).add(a.Y.X.mul(b.YX));
        result.X.Y = a.X.Y.mul(b.XX).add(a.Y.Y.mul(b.YX));
        result.X.Z = a.X.Z.mul(b.XX).add(a.Y.Z.mul(b.YX));
        result.Y.X = a.X.X.mul(b.YX).add(a.Y.X.mul(b.YY));
        result.Y.Y = a.X.Y.mul(b.YX).add(a.Y.Y.mul(b.YY));
        result.Y.Z = a.X.Z.mul(b.YX).add(a.Y.Z.mul(b.YY));
    }

    public static void CompleteMatrixSandwich(Matrix2x3Wide a, Matrix2x3Wide b, Symmetric2x2Wide result) {
        result.XX = a.X.X.mul(b.X.X).add(a.X.Y.mul(b.X.Y)).add(a.X.Z.mul(b.X.Z));
        result.YX = a.Y.X.mul(b.X.X).add(a.Y.Y.mul(b.X.Y)).add(a.Y.Z.mul(b.X.Z));
        result.YY = a.Y.X.mul(b.Y.X).add(a.Y.Y.mul(b.Y.Y)).add(a.Y.Z.mul(b.Y.Z));
    }
}
