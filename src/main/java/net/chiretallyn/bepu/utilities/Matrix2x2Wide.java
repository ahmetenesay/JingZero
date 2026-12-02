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
 * Wide SIMD 2x2 matrix backed by Java Vector API {@link FloatVector}.
 * <p>Source: {@code BepuUtilities/Matrix2x2Wide.cs}</p>
 */
public final class Matrix2x2Wide {

    /**
     * First row of the matrix.
     */
    public final Vector2Wide X = new Vector2Wide();
    /**
     * Second row of the matrix.
     */
    public final Vector2Wide Y = new Vector2Wide();

    public Matrix2x2Wide() {
    }

    public static void MultiplyByTransposeWithoutOverlap(Matrix2x2Wide a, Matrix2x2Wide b, Matrix2x2Wide result) {
        result.X.X = a.X.X.mul(b.X.X).add(a.X.Y.mul(b.X.Y));
        result.X.Y = a.X.X.mul(b.Y.X).add(a.X.Y.mul(b.Y.Y));
        result.Y.X = a.Y.X.mul(b.X.X).add(a.Y.Y.mul(b.X.Y));
        result.Y.Y = a.Y.X.mul(b.Y.X).add(a.Y.Y.mul(b.Y.Y));
    }

    public static void TransformWithoutOverlap(Vector2Wide v, Matrix2x2Wide m, Vector2Wide result) {
        result.X = v.X.mul(m.X.X).add(v.Y.mul(m.Y.X));
        result.Y = v.X.mul(m.X.Y).add(v.Y.mul(m.Y.Y));
    }

    public static void Transform(Vector2Wide v, Matrix2x2Wide m, Vector2Wide result) {
        FloatVector x = v.X.mul(m.X.X).add(v.Y.mul(m.Y.X));
        FloatVector y = v.X.mul(m.X.Y).add(v.Y.mul(m.Y.Y));
        result.X = x;
        result.Y = y;
    }

    public static void Scale(Matrix2x2Wide m, FloatVector scale, Matrix2x2Wide result) {
        result.X.X = m.X.X.mul(scale);
        result.X.Y = m.X.Y.mul(scale);
        result.Y.X = m.Y.X.mul(scale);
        result.Y.Y = m.Y.Y.mul(scale);
    }

    public static void Add(Matrix2x2Wide a, Matrix2x2Wide b, Matrix2x2Wide result) {
        Vector2Wide.Add(a.X, b.X, result.X);
        Vector2Wide.Add(a.Y, b.Y, result.Y);
    }

    public static void Subtract(Matrix2x2Wide a, Matrix2x2Wide b, Matrix2x2Wide result) {
        Vector2Wide.Subtract(a.X, b.X, result.X);
        Vector2Wide.Subtract(a.Y, b.Y, result.Y);
    }

    public static void InvertWithoutOverlap(Matrix2x2Wide m, Matrix2x2Wide inverse) {
        FloatVector detInv = BepuSimd.FLOAT_ONE.div(m.X.X.mul(m.Y.Y).sub(m.X.Y.mul(m.Y.X)));
        inverse.X.X = m.Y.Y.mul(detInv);
        inverse.X.Y = m.X.Y.neg().mul(detInv);
        inverse.Y.X = m.Y.X.neg().mul(detInv);
        inverse.Y.Y = m.X.X.mul(detInv);
    }
}
