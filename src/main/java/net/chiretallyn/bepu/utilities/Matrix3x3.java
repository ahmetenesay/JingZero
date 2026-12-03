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

import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;

/**
 * 3 row, 3 column matrix.
 * <p>Source: {@code BepuUtilities/Matrix3x3.cs}</p>
 */
public final class Matrix3x3 {

    public static final UnmanagedCodec<Matrix3x3> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 36;
        }

        @Override
        public int alignment() {
            return 4;
        }

        @Override
        public Matrix3x3 create() {
            return new Matrix3x3();
        }

        @Override
        public void read(MemorySegment seg, long off, Matrix3x3 dst) {
            Vector3.CODEC.read(seg, off, dst.X);
            Vector3.CODEC.read(seg, off + 12L, dst.Y);
            Vector3.CODEC.read(seg, off + 24L, dst.Z);
        }

        @Override
        public void write(MemorySegment seg, long off, Matrix3x3 src) {
            Vector3.CODEC.write(seg, off, src.X);
            Vector3.CODEC.write(seg, off + 12L, src.Y);
            Vector3.CODEC.write(seg, off + 24L, src.Z);
        }
    };

    public final Vector3 X = new Vector3();
    public final Vector3 Y = new Vector3();
    public final Vector3 Z = new Vector3();

    public Matrix3x3() {
    }

    public Matrix3x3(Matrix3x3 other) {
        copyFrom(other);
    }

    /**
     * Gets the 3x3 identity matrix.
     */
    public static Matrix3x3 Identity() {
        Matrix3x3 m = new Matrix3x3();
        m.X.set(1f, 0f, 0f);
        m.Y.set(0f, 1f, 0f);
        m.Z.set(0f, 0f, 1f);
        return m;
    }

    /**
     * Adds two 3x3 matrices.
     */
    public static void Add(Matrix3x3 a, Matrix3x3 b, Matrix3x3 result) {
        Vector3.Add(a.X, b.X, result.X);
        Vector3.Add(a.Y, b.Y, result.Y);
        Vector3.Add(a.Z, b.Z, result.Z);
    }

    /**
     * Scales a 3x3 matrix by a scalar.
     */
    public static void Scale(Matrix3x3 matrix, float scale, Matrix3x3 result) {
        Vector3.Multiply(matrix.X, scale, result.X);
        Vector3.Multiply(matrix.Y, scale, result.Y);
        Vector3.Multiply(matrix.Z, scale, result.Z);
    }

    /**
     * Subtracts matrix {@code b} from {@code a}.
     */
    public static void Subtract(Matrix3x3 a, Matrix3x3 b, Matrix3x3 result) {
        Vector3.Subtract(a.X, b.X, result.X);
        Vector3.Subtract(a.Y, b.Y, result.Y);
        Vector3.Subtract(a.Z, b.Z, result.Z);
    }

    /**
     * Computes the transposed matrix (safe when {@code m == transposed}).
     */
    public static void Transpose(Matrix3x3 m, Matrix3x3 transposed) {
        float xy = m.X.Y, xz = m.X.Z, yx = m.Y.X, yz = m.Y.Z, zx = m.Z.X, zy = m.Z.Y;
        transposed.X.set(m.X.X, yx, zx);
        transposed.Y.set(xy, m.Y.Y, zy);
        transposed.Z.set(xz, yz, m.Z.Z);
    }

    /**
     * Inverts the given 3x3 matrix (safe when {@code m == inverse}).
     */
    public static void Invert(Matrix3x3 m, Matrix3x3 inverse) {
        Vector3 yz = Vector3.Cross(m.Y, m.Z);
        Vector3 zx = Vector3.Cross(m.Z, m.X);
        Vector3 xy = Vector3.Cross(m.X, m.Y);
        float invDet = 1f / Vector3.Dot(m.X, yz);
        inverse.X.set(yz.X * invDet, zx.X * invDet, xy.X * invDet);
        inverse.Y.set(yz.Y * invDet, zx.Y * invDet, xy.Y * invDet);
        inverse.Z.set(yz.Z * invDet, zx.Z * invDet, xy.Z * invDet);
    }

    /**
     * Transforms the row vector {@code v} by {@code m}. Safe when {@code v == result}.
     */
    public static void Transform(Vector3 v, Matrix3x3 m, Vector3 result) {
        float vx = v.X, vy = v.Y, vz = v.Z;
        result.set(
                m.X.X * vx + m.Y.X * vy + m.Z.X * vz,
                m.X.Y * vx + m.Y.Y * vy + m.Z.Y * vz,
                m.X.Z * vx + m.Y.Z * vy + m.Z.Z * vz);
    }

    /**
     * Transforms the row vector {@code v} by {@code transpose(m)}. Safe when {@code v == result}.
     */
    public static void TransformTranspose(Vector3 v, Matrix3x3 m, Vector3 result) {
        float rx = Vector3.Dot(v, m.X);
        float ry = Vector3.Dot(v, m.Y);
        float rz = Vector3.Dot(v, m.Z);
        result.set(rx, ry, rz);
    }

    /**
     * Multiplies {@code a * b} into {@code result}. Safe when {@code result} aliases inputs.
     */
    public static void Multiply(Matrix3x3 a, Matrix3x3 b, Matrix3x3 result) {
        float axx = a.X.X, axy = a.X.Y, axz = a.X.Z;
        float ayx = a.Y.X, ayy = a.Y.Y, ayz = a.Y.Z;
        float azx = a.Z.X, azy = a.Z.Y, azz = a.Z.Z;
        float bxx = b.X.X, bxy = b.X.Y, bxz = b.X.Z;
        float byx = b.Y.X, byy = b.Y.Y, byz = b.Y.Z;
        float bzx = b.Z.X, bzy = b.Z.Y, bzz = b.Z.Z;
        result.X.set(axx * bxx + axy * byx + axz * bzx, axx * bxy + axy * byy + axz * bzy, axx * bxz + axy * byz + axz * bzz);
        result.Y.set(ayx * bxx + ayy * byx + ayz * bzx, ayx * bxy + ayy * byy + ayz * bzy, ayx * bxz + ayy * byz + ayz * bzz);
        result.Z.set(azx * bxx + azy * byx + azz * bzx, azx * bxy + azy * byy + azz * bzy, azx * bxz + azy * byz + azz * bzz);
    }

    /**
     * Multiplies {@code transpose(a) * b} into {@code result}.
     */
    public static void MultiplyTransposed(Matrix3x3 a, Matrix3x3 b, Matrix3x3 result) {
        float axx = a.X.X, axy = a.X.Y, axz = a.X.Z;
        float ayx = a.Y.X, ayy = a.Y.Y, ayz = a.Y.Z;
        float azx = a.Z.X, azy = a.Z.Y, azz = a.Z.Z;
        float bxx = b.X.X, bxy = b.X.Y, bxz = b.X.Z;
        float byx = b.Y.X, byy = b.Y.Y, byz = b.Y.Z;
        float bzx = b.Z.X, bzy = b.Z.Y, bzz = b.Z.Z;
        result.X.set(axx * bxx + ayx * byx + azx * bzx, axx * bxy + ayx * byy + azx * bzy, axx * bxz + ayx * byz + azx * bzz);
        result.Y.set(axy * bxx + ayy * byx + azy * bzx, axy * bxy + ayy * byy + azy * bzy, axy * bxz + ayy * byz + azy * bzz);
        result.Z.set(axz * bxx + ayz * byx + azz * bzx, axz * bxy + ayz * byy + azz * bzy, axz * bxz + ayz * byz + azz * bzz);
    }

    public static void CreateFromMatrix(Matrix matrix, Matrix3x3 matrix3x3) {
        matrix3x3.X.set(matrix.X.X, matrix.X.Y, matrix.X.Z);
        matrix3x3.Y.set(matrix.Y.X, matrix.Y.Y, matrix.Y.Z);
        matrix3x3.Z.set(matrix.Z.X, matrix.Z.Y, matrix.Z.Z);
    }

    public static void CreateFromQuaternion(Quaternion quaternion, Matrix3x3 result) {
        float qX2 = quaternion.X + quaternion.X;
        float qY2 = quaternion.Y + quaternion.Y;
        float qZ2 = quaternion.Z + quaternion.Z;
        float XX = qX2 * quaternion.X, YY = qY2 * quaternion.Y, ZZ = qZ2 * quaternion.Z;
        float XY = qX2 * quaternion.Y, XZ = qX2 * quaternion.Z, XW = qX2 * quaternion.W;
        float YZ = qY2 * quaternion.Z, YW = qY2 * quaternion.W, ZW = qZ2 * quaternion.W;
        result.X.set(1f - YY - ZZ, XY + ZW, XZ - YW);
        result.Y.set(XY - ZW, 1f - XX - ZZ, YZ + XW);
        result.Z.set(XZ + YW, YZ - XW, 1f - XX - YY);
    }

    public static Matrix3x3 CreateFromQuaternion(Quaternion quaternion) {
        Matrix3x3 r = new Matrix3x3();
        CreateFromQuaternion(quaternion, r);
        return r;
    }

    public static void CreateScale(Vector3 scale, Matrix3x3 linearTransform) {
        linearTransform.X.set(scale.X, 0f, 0f);
        linearTransform.Y.set(0f, scale.Y, 0f);
        linearTransform.Z.set(0f, 0f, scale.Z);
    }

    public static void CreateFromAxisAngle(Vector3 axis, float angle, Matrix3x3 result) {
        float xx = axis.X * axis.X, yy = axis.Y * axis.Y, zz = axis.Z * axis.Z;
        float xy = axis.X * axis.Y, xz = axis.X * axis.Z, yz = axis.Y * axis.Z;
        float sinAngle = (float) Math.sin(angle);
        float oneMinusCosAngle = 1f - (float) Math.cos(angle);
        result.X.set(1f + oneMinusCosAngle * (xx - 1f), axis.Z * sinAngle + oneMinusCosAngle * xy, -axis.Y * sinAngle + oneMinusCosAngle * xz);
        result.Y.set(-axis.Z * sinAngle + oneMinusCosAngle * xy, 1f + oneMinusCosAngle * (yy - 1f), axis.X * sinAngle + oneMinusCosAngle * yz);
        result.Z.set(axis.Y * sinAngle + oneMinusCosAngle * xz, -axis.X * sinAngle + oneMinusCosAngle * yz, 1f + oneMinusCosAngle * (zz - 1f));
    }

    public static Matrix3x3 CreateFromAxisAngle(Vector3 axis, float angle) {
        Matrix3x3 r = new Matrix3x3();
        CreateFromAxisAngle(axis, angle, r);
        return r;
    }

    /**
     * Creates a skew-symmetric matrix such that {@code a x v = a * result}.
     */
    public static void CreateCrossProduct(Vector3 v, Matrix3x3 result) {
        result.X.set(0f, -v.Z, v.Y);
        result.Y.set(v.Z, 0f, -v.X);
        result.Z.set(-v.Y, v.X, 0f);
    }

    public static Matrix3x3 Multiply(Matrix3x3 m1, Matrix3x3 m2) {
        Matrix3x3 r = new Matrix3x3();
        Multiply(m1, m2, r);
        return r;
    }

    public static Matrix3x3 Transpose(Matrix3x3 m) {
        Matrix3x3 r = new Matrix3x3();
        Transpose(m, r);
        return r;
    }

    public static Vector3 Transform(Vector3 v, Matrix3x3 m) {
        Vector3 r = new Vector3();
        Transform(v, m, r);
        return r;
    }

    public void copyFrom(Matrix3x3 other) {
        X.copyFrom(other.X);
        Y.copyFrom(other.Y);
        Z.copyFrom(other.Z);
    }

    /**
     * Calculates the determinant of the matrix.
     */
    public float Determinant() {
        return Vector3.Dot(X, Vector3.Cross(Y, Z));
    }
}
