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
 * Wide SIMD 3x3 matrix backed by Java Vector API {@link FloatVector}.
 * <p>Source: {@code BepuUtilities/Matrix3x3Wide.cs}</p>
 */
public final class Matrix3x3Wide {

    /**
     * First row of the matrix.
     */
    public final Vector3Wide X = new Vector3Wide();
    /**
     * Second row of the matrix.
     */
    public final Vector3Wide Y = new Vector3Wide();
    /**
     * Third row of the matrix.
     */
    public final Vector3Wide Z = new Vector3Wide();

    public Matrix3x3Wide() {
    }

    public static void Broadcast(Matrix3x3 source, Matrix3x3Wide broadcasted) {
        Vector3Wide.Broadcast(source.X, broadcasted.X);
        Vector3Wide.Broadcast(source.Y, broadcasted.Y);
        Vector3Wide.Broadcast(source.Z, broadcasted.Z);
    }

    public static void CreateIdentity(Matrix3x3Wide identity) {
        identity.X.X = BepuSimd.FLOAT_ONE;
        identity.X.Y = BepuSimd.FLOAT_ZERO;
        identity.X.Z = BepuSimd.FLOAT_ZERO;
        identity.Y.X = BepuSimd.FLOAT_ZERO;
        identity.Y.Y = BepuSimd.FLOAT_ONE;
        identity.Y.Z = BepuSimd.FLOAT_ZERO;
        identity.Z.X = BepuSimd.FLOAT_ZERO;
        identity.Z.Y = BepuSimd.FLOAT_ZERO;
        identity.Z.Z = BepuSimd.FLOAT_ONE;
    }

    public static Matrix3x3Wide CreateIdentity() {
        Matrix3x3Wide identity = new Matrix3x3Wide();
        CreateIdentity(identity);
        return identity;
    }

    public static void Multiply(Matrix3x3Wide a, Matrix3x3Wide b, Matrix3x3Wide result) {
        FloatVector xx = a.X.X.mul(b.X.X).add(a.X.Y.mul(b.Y.X)).add(a.X.Z.mul(b.Z.X));
        FloatVector xy = a.X.X.mul(b.X.Y).add(a.X.Y.mul(b.Y.Y)).add(a.X.Z.mul(b.Z.Y));
        FloatVector xz = a.X.X.mul(b.X.Z).add(a.X.Y.mul(b.Y.Z)).add(a.X.Z.mul(b.Z.Z));
        FloatVector yx = a.Y.X.mul(b.X.X).add(a.Y.Y.mul(b.Y.X)).add(a.Y.Z.mul(b.Z.X));
        FloatVector yy = a.Y.X.mul(b.X.Y).add(a.Y.Y.mul(b.Y.Y)).add(a.Y.Z.mul(b.Z.Y));
        FloatVector yz = a.Y.X.mul(b.X.Z).add(a.Y.Y.mul(b.Y.Z)).add(a.Y.Z.mul(b.Z.Z));
        FloatVector zx = a.Z.X.mul(b.X.X).add(a.Z.Y.mul(b.Y.X)).add(a.Z.Z.mul(b.Z.X));
        FloatVector zy = a.Z.X.mul(b.X.Y).add(a.Z.Y.mul(b.Y.Y)).add(a.Z.Z.mul(b.Z.Y));
        FloatVector zz = a.Z.X.mul(b.X.Z).add(a.Z.Y.mul(b.Y.Z)).add(a.Z.Z.mul(b.Z.Z));
        result.X.X = xx;
        result.X.Y = xy;
        result.X.Z = xz;
        result.Y.X = yx;
        result.Y.Y = yy;
        result.Y.Z = yz;
        result.Z.X = zx;
        result.Z.Y = zy;
        result.Z.Z = zz;
    }

    public static void Add(Matrix3x3Wide a, Matrix3x3Wide b, Matrix3x3Wide result) {
        Vector3Wide.Add(a.X, b.X, result.X);
        Vector3Wide.Add(a.Y, b.Y, result.Y);
        Vector3Wide.Add(a.Z, b.Z, result.Z);
    }

    public static void MultiplyWithoutOverlap(Matrix3x3Wide a, Matrix3x3Wide b, Matrix3x3Wide result) {
        result.X.X = a.X.X.mul(b.X.X).add(a.X.Y.mul(b.Y.X)).add(a.X.Z.mul(b.Z.X));
        result.X.Y = a.X.X.mul(b.X.Y).add(a.X.Y.mul(b.Y.Y)).add(a.X.Z.mul(b.Z.Y));
        result.X.Z = a.X.X.mul(b.X.Z).add(a.X.Y.mul(b.Y.Z)).add(a.X.Z.mul(b.Z.Z));
        result.Y.X = a.Y.X.mul(b.X.X).add(a.Y.Y.mul(b.Y.X)).add(a.Y.Z.mul(b.Z.X));
        result.Y.Y = a.Y.X.mul(b.X.Y).add(a.Y.Y.mul(b.Y.Y)).add(a.Y.Z.mul(b.Z.Y));
        result.Y.Z = a.Y.X.mul(b.X.Z).add(a.Y.Y.mul(b.Y.Z)).add(a.Y.Z.mul(b.Z.Z));
        result.Z.X = a.Z.X.mul(b.X.X).add(a.Z.Y.mul(b.Y.X)).add(a.Z.Z.mul(b.Z.X));
        result.Z.Y = a.Z.X.mul(b.X.Y).add(a.Z.Y.mul(b.Y.Y)).add(a.Z.Z.mul(b.Z.Y));
        result.Z.Z = a.Z.X.mul(b.X.Z).add(a.Z.Y.mul(b.Y.Z)).add(a.Z.Z.mul(b.Z.Z));
    }

    public static void MultiplyTransposedWithoutOverlap(Matrix3x3Wide a, Matrix3x3Wide b, Matrix3x3Wide result) {
        result.X.X = a.X.X.mul(b.X.X).add(a.Y.X.mul(b.Y.X)).add(a.Z.X.mul(b.Z.X));
        result.X.Y = a.X.X.mul(b.X.Y).add(a.Y.X.mul(b.Y.Y)).add(a.Z.X.mul(b.Z.Y));
        result.X.Z = a.X.X.mul(b.X.Z).add(a.Y.X.mul(b.Y.Z)).add(a.Z.X.mul(b.Z.Z));
        result.Y.X = a.X.Y.mul(b.X.X).add(a.Y.Y.mul(b.Y.X)).add(a.Z.Y.mul(b.Z.X));
        result.Y.Y = a.X.Y.mul(b.X.Y).add(a.Y.Y.mul(b.Y.Y)).add(a.Z.Y.mul(b.Z.Y));
        result.Y.Z = a.X.Y.mul(b.X.Z).add(a.Y.Y.mul(b.Y.Z)).add(a.Z.Y.mul(b.Z.Z));
        result.Z.X = a.X.Z.mul(b.X.X).add(a.Y.Z.mul(b.Y.X)).add(a.Z.Z.mul(b.Z.X));
        result.Z.Y = a.X.Z.mul(b.X.Y).add(a.Y.Z.mul(b.Y.Y)).add(a.Z.Z.mul(b.Z.Y));
        result.Z.Z = a.X.Z.mul(b.X.Z).add(a.Y.Z.mul(b.Y.Z)).add(a.Z.Z.mul(b.Z.Z));
    }

    public static void MultiplyByTransposeWithoutOverlap(Matrix3x3Wide a, Matrix3x3Wide b, Matrix3x3Wide result) {
        result.X.X = a.X.X.mul(b.X.X).add(a.X.Y.mul(b.X.Y)).add(a.X.Z.mul(b.X.Z));
        result.X.Y = a.X.X.mul(b.Y.X).add(a.X.Y.mul(b.Y.Y)).add(a.X.Z.mul(b.Y.Z));
        result.X.Z = a.X.X.mul(b.Z.X).add(a.X.Y.mul(b.Z.Y)).add(a.X.Z.mul(b.Z.Z));
        result.Y.X = a.Y.X.mul(b.X.X).add(a.Y.Y.mul(b.X.Y)).add(a.Y.Z.mul(b.X.Z));
        result.Y.Y = a.Y.X.mul(b.Y.X).add(a.Y.Y.mul(b.Y.Y)).add(a.Y.Z.mul(b.Y.Z));
        result.Y.Z = a.Y.X.mul(b.Z.X).add(a.Y.Y.mul(b.Z.Y)).add(a.Y.Z.mul(b.Z.Z));
        result.Z.X = a.Z.X.mul(b.X.X).add(a.Z.Y.mul(b.X.Y)).add(a.Z.Z.mul(b.X.Z));
        result.Z.Y = a.Z.X.mul(b.Y.X).add(a.Z.Y.mul(b.Y.Y)).add(a.Z.Z.mul(b.Y.Z));
        result.Z.Z = a.Z.X.mul(b.Z.X).add(a.Z.Y.mul(b.Z.Y)).add(a.Z.Z.mul(b.Z.Z));
    }

    public static void TransformWithoutOverlap(Vector3Wide v, Matrix3x3Wide m, Vector3Wide result) {
        result.X = v.X.mul(m.X.X).add(v.Y.mul(m.Y.X)).add(v.Z.mul(m.Z.X));
        result.Y = v.X.mul(m.X.Y).add(v.Y.mul(m.Y.Y)).add(v.Z.mul(m.Z.Y));
        result.Z = v.X.mul(m.X.Z).add(v.Y.mul(m.Y.Z)).add(v.Z.mul(m.Z.Z));
    }

    public static void TransformByTransposedWithoutOverlap(Vector3Wide v, Matrix3x3Wide m, Vector3Wide result) {
        result.X = v.X.mul(m.X.X).add(v.Y.mul(m.X.Y)).add(v.Z.mul(m.X.Z));
        result.Y = v.X.mul(m.Y.X).add(v.Y.mul(m.Y.Y)).add(v.Z.mul(m.Y.Z));
        result.Z = v.X.mul(m.Z.X).add(v.Y.mul(m.Z.Y)).add(v.Z.mul(m.Z.Z));
    }

    public static void Transform(Vector3Wide v, Matrix3x3Wide m, Vector3Wide result) {
        FloatVector x = v.X.mul(m.X.X).add(v.Y.mul(m.Y.X)).add(v.Z.mul(m.Z.X));
        FloatVector y = v.X.mul(m.X.Y).add(v.Y.mul(m.Y.Y)).add(v.Z.mul(m.Z.Y));
        FloatVector z = v.X.mul(m.X.Z).add(v.Y.mul(m.Y.Z)).add(v.Z.mul(m.Z.Z));
        result.X = x;
        result.Y = y;
        result.Z = z;
    }

    public static void Invert(Matrix3x3Wide m, Matrix3x3Wide inverse) {
        FloatVector m11 = m.Y.Y.mul(m.Z.Z).sub(m.Z.Y.mul(m.Y.Z));
        FloatVector m21 = m.Y.Z.mul(m.Z.X).sub(m.Z.Z.mul(m.Y.X));
        FloatVector m31 = m.Y.X.mul(m.Z.Y).sub(m.Z.X.mul(m.Y.Y));
        FloatVector detInv = BepuSimd.FLOAT_ONE.div(m11.mul(m.X.X).add(m21.mul(m.X.Y)).add(m31.mul(m.X.Z)));
        FloatVector m12 = m.Z.Y.mul(m.X.Z).sub(m.X.Y.mul(m.Z.Z));
        FloatVector m22 = m.Z.Z.mul(m.X.X).sub(m.X.Z.mul(m.Z.X));
        FloatVector m32 = m.Z.X.mul(m.X.Y).sub(m.X.X.mul(m.Z.Y));
        FloatVector m13 = m.X.Y.mul(m.Y.Z).sub(m.Y.Y.mul(m.X.Z));
        FloatVector m23 = m.X.Z.mul(m.Y.X).sub(m.Y.Z.mul(m.X.X));
        FloatVector m33 = m.X.X.mul(m.Y.Y).sub(m.Y.X.mul(m.X.Y));
        inverse.X.X = m11.mul(detInv);
        inverse.Y.X = m21.mul(detInv);
        inverse.Z.X = m31.mul(detInv);
        inverse.X.Y = m12.mul(detInv);
        inverse.Y.Y = m22.mul(detInv);
        inverse.Z.Y = m32.mul(detInv);
        inverse.X.Z = m13.mul(detInv);
        inverse.Y.Z = m23.mul(detInv);
        inverse.Z.Z = m33.mul(detInv);
    }

    public static void CreateCrossProduct(Vector3Wide v, Matrix3x3Wide skew) {
        skew.X.X = BepuSimd.FLOAT_ZERO;
        skew.X.Y = v.Z.neg();
        skew.X.Z = v.Y;
        skew.Y.X = v.Z;
        skew.Y.Y = BepuSimd.FLOAT_ZERO;
        skew.Y.Z = v.X.neg();
        skew.Z.X = v.Y.neg();
        skew.Z.Y = v.X;
        skew.Z.Z = BepuSimd.FLOAT_ZERO;
    }

    public static void Negate(Matrix3x3Wide m, Matrix3x3Wide result) {
        Vector3Wide.Negate(m.X, result.X);
        Vector3Wide.Negate(m.Y, result.Y);
        Vector3Wide.Negate(m.Z, result.Z);
    }

    public static void Scale(Matrix3x3Wide m, FloatVector scale, Matrix3x3Wide result) {
        Vector3Wide.Scale(m.X, scale, result.X);
        Vector3Wide.Scale(m.Y, scale, result.Y);
        Vector3Wide.Scale(m.Z, scale, result.Z);
    }

    public static void CreateFromQuaternion(QuaternionWide q, Matrix3x3Wide result) {
        FloatVector qX2 = q.X.add(q.X), qY2 = q.Y.add(q.Y), qZ2 = q.Z.add(q.Z);
        FloatVector YY = qY2.mul(q.Y), ZZ = qZ2.mul(q.Z);
        FloatVector XY = qX2.mul(q.Y), ZW = qZ2.mul(q.W);
        FloatVector XZ = qX2.mul(q.Z), YW = qY2.mul(q.W);
        FloatVector XX = qX2.mul(q.X), XW = qX2.mul(q.W), YZ = qY2.mul(q.Z);
        result.X.X = BepuSimd.FLOAT_ONE.sub(YY).sub(ZZ);
        result.X.Y = XY.add(ZW);
        result.X.Z = XZ.sub(YW);
        result.Y.X = XY.sub(ZW);
        result.Y.Y = BepuSimd.FLOAT_ONE.sub(XX).sub(ZZ);
        result.Y.Z = YZ.add(XW);
        result.Z.X = XZ.add(YW);
        result.Z.Y = YZ.sub(XW);
        result.Z.Z = BepuSimd.FLOAT_ONE.sub(XX).sub(YY);
    }

    public static void Subtract(Matrix3x3Wide a, Matrix3x3Wide b, Matrix3x3Wide result) {
        Vector3Wide.Subtract(a.X, b.X, result.X);
        Vector3Wide.Subtract(a.Y, b.Y, result.Y);
        Vector3Wide.Subtract(a.Z, b.Z, result.Z);
    }

    public static void ReadFirst(Matrix3x3Wide source, Matrix3x3 target) {
        ReadSlot(source, 0, target);
    }

    public static void ReadSlot(Matrix3x3Wide wide, int slotIndex, Matrix3x3 narrow) {
        Vector3Wide.ReadSlot(wide.X, slotIndex, narrow.X);
        Vector3Wide.ReadSlot(wide.Y, slotIndex, narrow.Y);
        Vector3Wide.ReadSlot(wide.Z, slotIndex, narrow.Z);
    }

    public void copyFrom(Matrix3x3Wide other) {
        X.copyFrom(other.X);
        Y.copyFrom(other.Y);
        Z.copyFrom(other.Z);
    }
}
