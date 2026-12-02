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
 * Wide SIMD 2x3 matrix backed by Java Vector API {@link FloatVector}.
 * <p>Source: {@code BepuUtilities/Matrix2x3Wide.cs}</p>
 */
public final class Matrix2x3Wide {

    /**
     * First row of the matrix.
     */
    public final Vector3Wide X = new Vector3Wide();
    /**
     * Second row of the matrix.
     */
    public final Vector3Wide Y = new Vector3Wide();

    public Matrix2x3Wide() {
    }

    public static void MultiplyWithoutOverlap(Matrix2x3Wide a, Matrix3x3Wide b, Matrix2x3Wide result) {
        result.X.X = a.X.X.mul(b.X.X).add(a.X.Y.mul(b.Y.X)).add(a.X.Z.mul(b.Z.X));
        result.X.Y = a.X.X.mul(b.X.Y).add(a.X.Y.mul(b.Y.Y)).add(a.X.Z.mul(b.Z.Y));
        result.X.Z = a.X.X.mul(b.X.Z).add(a.X.Y.mul(b.Y.Z)).add(a.X.Z.mul(b.Z.Z));
        result.Y.X = a.Y.X.mul(b.X.X).add(a.Y.Y.mul(b.Y.X)).add(a.Y.Z.mul(b.Z.X));
        result.Y.Y = a.Y.X.mul(b.X.Y).add(a.Y.Y.mul(b.Y.Y)).add(a.Y.Z.mul(b.Z.Y));
        result.Y.Z = a.Y.X.mul(b.X.Z).add(a.Y.Y.mul(b.Y.Z)).add(a.Y.Z.mul(b.Z.Z));
    }

    public static void MultiplyWithoutOverlap(Matrix2x2Wide a, Matrix2x3Wide b, Matrix2x3Wide result) {
        result.X.X = a.X.X.mul(b.X.X).add(a.X.Y.mul(b.Y.X));
        result.X.Y = a.X.X.mul(b.X.Y).add(a.X.Y.mul(b.Y.Y));
        result.X.Z = a.X.X.mul(b.X.Z).add(a.X.Y.mul(b.Y.Z));
        result.Y.X = a.Y.X.mul(b.X.X).add(a.Y.Y.mul(b.Y.X));
        result.Y.Y = a.Y.X.mul(b.X.Y).add(a.Y.Y.mul(b.Y.Y));
        result.Y.Z = a.Y.X.mul(b.X.Z).add(a.Y.Y.mul(b.Y.Z));
    }

    public static void MultiplyTransposedWithoutOverlap(Matrix2x2Wide a, Matrix2x3Wide b, Matrix2x3Wide result) {
        result.X.X = a.X.X.mul(b.X.X).add(a.Y.X.mul(b.Y.X));
        result.X.Y = a.X.X.mul(b.X.Y).add(a.Y.X.mul(b.Y.Y));
        result.X.Z = a.X.X.mul(b.X.Z).add(a.Y.X.mul(b.Y.Z));
        result.Y.X = a.X.Y.mul(b.X.X).add(a.Y.Y.mul(b.Y.X));
        result.Y.Y = a.X.Y.mul(b.X.Y).add(a.Y.Y.mul(b.Y.Y));
        result.Y.Z = a.X.Y.mul(b.X.Z).add(a.Y.Y.mul(b.Y.Z));
    }

    public static void MultiplyByTransposeWithoutOverlap(Matrix2x3Wide a, Matrix2x3Wide b, Matrix2x2Wide result) {
        result.X.X = a.X.X.mul(b.X.X).add(a.X.Y.mul(b.X.Y)).add(a.X.Z.mul(b.X.Z));
        result.X.Y = a.X.X.mul(b.Y.X).add(a.X.Y.mul(b.Y.Y)).add(a.X.Z.mul(b.Y.Z));
        result.Y.X = a.Y.X.mul(b.X.X).add(a.Y.Y.mul(b.X.Y)).add(a.Y.Z.mul(b.X.Z));
        result.Y.Y = a.Y.X.mul(b.Y.X).add(a.Y.Y.mul(b.Y.Y)).add(a.Y.Z.mul(b.Y.Z));
    }

    public static void TransformByTransposeWithoutOverlap(Vector3Wide v, Matrix2x3Wide m, Vector2Wide result) {
        result.X = v.X.mul(m.X.X).add(v.Y.mul(m.X.Y)).add(v.Z.mul(m.X.Z));
        result.Y = v.X.mul(m.Y.X).add(v.Y.mul(m.Y.Y)).add(v.Z.mul(m.Y.Z));
    }

    public static void Negate(Matrix2x3Wide m, Matrix2x3Wide result) {
        Vector3Wide.Negate(m.X, result.X);
        Vector3Wide.Negate(m.Y, result.Y);
    }

    public static void Scale(Matrix2x3Wide m, FloatVector scale, Matrix2x3Wide result) {
        result.X.X = m.X.X.mul(scale);
        result.X.Y = m.X.Y.mul(scale);
        result.X.Z = m.X.Z.mul(scale);
        result.Y.X = m.Y.X.mul(scale);
        result.Y.Y = m.Y.Y.mul(scale);
        result.Y.Z = m.Y.Z.mul(scale);
    }

    public static void Transform(Vector2Wide v, Matrix2x3Wide m, Vector3Wide result) {
        result.X = v.X.mul(m.X.X).add(v.Y.mul(m.Y.X));
        result.Y = v.X.mul(m.X.Y).add(v.Y.mul(m.Y.Y));
        result.Z = v.X.mul(m.X.Z).add(v.Y.mul(m.Y.Z));
    }

    public static void Add(Matrix2x3Wide a, Matrix2x3Wide b, Matrix2x3Wide result) {
        Vector3Wide.Add(a.X, b.X, result.X);
        Vector3Wide.Add(a.Y, b.Y, result.Y);
    }
}
