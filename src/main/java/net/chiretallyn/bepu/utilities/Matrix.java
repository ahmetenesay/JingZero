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
 * Provides row-vector 4x4 matrix math.
 * <p>Source: {@code BepuUtilities/Matrix.cs}</p>
 */
public final class Matrix {

    public static final UnmanagedCodec<Matrix> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 64;
        }

        @Override
        public int alignment() {
            return 16;
        }

        @Override
        public Matrix create() {
            return new Matrix();
        }

        @Override
        public void read(MemorySegment seg, long off, Matrix dst) {
            Vector4.CODEC.read(seg, off, dst.X);
            Vector4.CODEC.read(seg, off + 16L, dst.Y);
            Vector4.CODEC.read(seg, off + 32L, dst.Z);
            Vector4.CODEC.read(seg, off + 48L, dst.W);
        }

        @Override
        public void write(MemorySegment seg, long off, Matrix src) {
            Vector4.CODEC.write(seg, off, src.X);
            Vector4.CODEC.write(seg, off + 16L, src.Y);
            Vector4.CODEC.write(seg, off + 32L, src.Z);
            Vector4.CODEC.write(seg, off + 48L, src.W);
        }
    };

    /**
     * Row 1 of the matrix.
     */
    public final Vector4 X = new Vector4();
    /**
     * Row 2 of the matrix.
     */
    public final Vector4 Y = new Vector4();
    /**
     * Row 3 of the matrix.
     */
    public final Vector4 Z = new Vector4();
    /**
     * Row 4 of the matrix.
     */
    public final Vector4 W = new Vector4();

    public Matrix() {
    }

    public Matrix(Matrix other) {
        copyFrom(other);
    }

    public static Matrix Identity() {
        Matrix m = new Matrix();
        m.X.set(1f, 0f, 0f, 0f);
        m.Y.set(0f, 1f, 0f, 0f);
        m.Z.set(0f, 0f, 1f, 0f);
        m.W.set(0f, 0f, 0f, 1f);
        return m;
    }

    public static void Transpose(Matrix m, Matrix transposed) {
        float xy = m.X.Y, xz = m.X.Z, xw = m.X.W;
        float yx = m.Y.X, yz = m.Y.Z, yw = m.Y.W;
        float zx = m.Z.X, zy = m.Z.Y, zw = m.Z.W;
        float wx = m.W.X, wy = m.W.Y, wz = m.W.Z;
        transposed.X.set(m.X.X, yx, zx, wx);
        transposed.Y.set(xy, m.Y.Y, zy, wy);
        transposed.Z.set(xz, yz, m.Z.Z, wz);
        transposed.W.set(xw, yw, zw, m.W.W);
    }

    public static Matrix Transpose(Matrix m) {
        Matrix t = new Matrix();
        Transpose(m, t);
        return t;
    }

    /**
     * Transforms a vector with a transposed matrix.
     */
    public static void TransformTranspose(Vector4 v, Matrix m, Vector4 result) {
        float rx = Vector4.Dot(v, m.X);
        float ry = Vector4.Dot(v, m.Y);
        float rz = Vector4.Dot(v, m.Z);
        float rw = Vector4.Dot(v, m.W);
        result.set(rx, ry, rz, rw);
    }

    /**
     * Transforms a vector with a matrix.
     */
    public static void Transform(Vector4 v, Matrix m, Vector4 result) {
        float vx = v.X, vy = v.Y, vz = v.Z, vw = v.W;
        result.set(
                m.X.X * vx + m.Y.X * vy + m.Z.X * vz + m.W.X * vw,
                m.X.Y * vx + m.Y.Y * vy + m.Z.Y * vz + m.W.Y * vw,
                m.X.Z * vx + m.Y.Z * vy + m.Z.Z * vz + m.W.Z * vw,
                m.X.W * vx + m.Y.W * vy + m.Z.W * vz + m.W.W * vw);
    }

    /**
     * Transforms a 3D vector with implicit W = 1.
     */
    public static void Transform(Vector3 v, Matrix m, Vector4 result) {
        float vx = v.X, vy = v.Y, vz = v.Z;
        result.set(
                m.X.X * vx + m.Y.X * vy + m.Z.X * vz + m.W.X,
                m.X.Y * vx + m.Y.Y * vy + m.Z.Y * vz + m.W.Y,
                m.X.Z * vx + m.Y.Z * vy + m.Z.Z * vz + m.W.Z,
                m.X.W * vx + m.Y.W * vy + m.Z.W * vz + m.W.W);
    }

    /**
     * Multiplies two 4x4 matrices (safe when result aliases inputs).
     */
    public static void Multiply(Matrix a, Matrix b, Matrix result) {
        float axx = a.X.X, axy = a.X.Y, axz = a.X.Z, axw = a.X.W;
        float ayx = a.Y.X, ayy = a.Y.Y, ayz = a.Y.Z, ayw = a.Y.W;
        float azx = a.Z.X, azy = a.Z.Y, azz = a.Z.Z, azw = a.Z.W;
        float awx = a.W.X, awy = a.W.Y, awz = a.W.Z, aww = a.W.W;

        float bxx = b.X.X, bxy = b.X.Y, bxz = b.X.Z, bxw = b.X.W;
        float byx = b.Y.X, byy = b.Y.Y, byz = b.Y.Z, byw = b.Y.W;
        float bzx = b.Z.X, bzy = b.Z.Y, bzz = b.Z.Z, bzw = b.Z.W;
        float bwx = b.W.X, bwy = b.W.Y, bwz = b.W.Z, bww = b.W.W;

        result.X.set(
                axx * bxx + axy * byx + axz * bzx + axw * bwx,
                axx * bxy + axy * byy + axz * bzy + axw * bwy,
                axx * bxz + axy * byz + axz * bzz + axw * bwz,
                axx * bxw + axy * byw + axz * bzw + axw * bww);
        result.Y.set(
                ayx * bxx + ayy * byx + ayz * bzx + ayw * bwx,
                ayx * bxy + ayy * byy + ayz * bzy + ayw * bwy,
                ayx * bxz + ayy * byz + ayz * bzz + ayw * bwz,
                ayx * bxw + ayy * byw + ayz * bzw + ayw * bww);
        result.Z.set(
                azx * bxx + azy * byx + azz * bzx + azw * bwx,
                azx * bxy + azy * byy + azz * bzy + azw * bwy,
                azx * bxz + azy * byz + azz * bzz + azw * bwz,
                azx * bxw + azy * byw + azz * bzw + azw * bww);
        result.W.set(
                awx * bxx + awy * byx + awz * bzx + aww * bwx,
                awx * bxy + awy * byy + awz * bzy + aww * bwy,
                awx * bxz + awy * byz + awz * bzz + aww * bwz,
                awx * bxw + awy * byw + awz * bzw + aww * bww);
    }

    public static Matrix Multiply(Matrix a, Matrix b) {
        Matrix res = new Matrix();
        Multiply(a, b, res);
        return res;
    }

    public static void CreateFromAxisAngle(Vector3 axis, float angle, Matrix result) {
        float xx = axis.X * axis.X, yy = axis.Y * axis.Y, zz = axis.Z * axis.Z;
        float xy = axis.X * axis.Y, xz = axis.X * axis.Z, yz = axis.Y * axis.Z;
        float sinAngle = (float) Math.sin(angle);
        float oneMinusCosAngle = 1f - (float) Math.cos(angle);
        result.X.set(1f + oneMinusCosAngle * (xx - 1f), axis.Z * sinAngle + oneMinusCosAngle * xy, -axis.Y * sinAngle + oneMinusCosAngle * xz, 0f);
        result.Y.set(-axis.Z * sinAngle + oneMinusCosAngle * xy, 1f + oneMinusCosAngle * (yy - 1f), axis.X * sinAngle + oneMinusCosAngle * yz, 0f);
        result.Z.set(axis.Y * sinAngle + oneMinusCosAngle * xz, -axis.X * sinAngle + oneMinusCosAngle * yz, 1f + oneMinusCosAngle * (zz - 1f), 0f);
        result.W.set(0f, 0f, 0f, 1f);
    }

    public static Matrix CreateFromAxisAngle(Vector3 axis, float angle) {
        Matrix r = new Matrix();
        CreateFromAxisAngle(axis, angle, r);
        return r;
    }

    public static void CreateFromQuaternion(Quaternion quaternion, Matrix result) {
        float qX2 = quaternion.X + quaternion.X;
        float qY2 = quaternion.Y + quaternion.Y;
        float qZ2 = quaternion.Z + quaternion.Z;
        float XX = qX2 * quaternion.X, YY = qY2 * quaternion.Y, ZZ = qZ2 * quaternion.Z;
        float XY = qX2 * quaternion.Y, XZ = qX2 * quaternion.Z, XW = qX2 * quaternion.W;
        float YZ = qY2 * quaternion.Z, YW = qY2 * quaternion.W, ZW = qZ2 * quaternion.W;
        result.X.set(1f - YY - ZZ, XY + ZW, XZ - YW, 0f);
        result.Y.set(XY - ZW, 1f - XX - ZZ, YZ + XW, 0f);
        result.Z.set(XZ + YW, YZ - XW, 1f - XX - YY, 0f);
        result.W.set(0f, 0f, 0f, 1f);
    }

    public static Matrix CreateFromQuaternion(Quaternion quaternion) {
        Matrix r = new Matrix();
        CreateFromQuaternion(quaternion, r);
        return r;
    }

    public static void CreatePerspectiveFieldOfView(float fieldOfView, float aspectRatio, float nearClip, float farClip, Matrix perspective) {
        float h = 1f / (float) Math.tan(fieldOfView * 0.5f);
        float w = h / aspectRatio;
        float m33 = farClip / (nearClip - farClip);
        perspective.X.set(w, 0f, 0f, 0f);
        perspective.Y.set(0f, h, 0f, 0f);
        perspective.Z.set(0f, 0f, m33, -1f);
        perspective.W.set(0f, 0f, nearClip * m33, 0f);
    }

    public static void CreatePerspectiveFieldOfViewLH(float fieldOfView, float aspectRatio, float nearClip, float farClip, Matrix perspective) {
        float h = 1f / (float) Math.tan(fieldOfView * 0.5f);
        float w = h / aspectRatio;
        float m33 = farClip / (farClip - nearClip);
        perspective.X.set(w, 0f, 0f, 0f);
        perspective.Y.set(0f, h, 0f, 0f);
        perspective.Z.set(0f, 0f, m33, 1f);
        perspective.W.set(0f, 0f, -nearClip * m33, 0f);
    }

    public static void CreatePerspectiveFromFieldOfViews(float verticalFieldOfView, float horizontalFieldOfView, float nearClip, float farClip, Matrix perspective) {
        float h = 1f / (float) Math.tan(verticalFieldOfView * 0.5f);
        float w = 1f / (float) Math.tan(horizontalFieldOfView * 0.5f);
        float m33 = farClip / (nearClip - farClip);
        perspective.X.set(w, 0f, 0f, 0f);
        perspective.Y.set(0f, h, 0f, 0f);
        perspective.Z.set(0f, 0f, m33, -1f);
        perspective.W.set(0f, 0f, nearClip * m33, 0f);
    }

    public static void CreateOrthographic(float left, float right, float bottom, float top, float zNear, float zFar, Matrix projection) {
        float width = right - left, height = top - bottom, depth = zFar - zNear;
        projection.X.set(2f / width, 0f, 0f, 0f);
        projection.Y.set(0f, 2f / height, 0f, 0f);
        projection.Z.set(0f, 0f, -1f / depth, 0f);
        projection.W.set((left + right) / -width, (top + bottom) / -height, zNear / -depth, 1f);
    }

    /**
     * Inverts the 4x4 matrix.
     */
    public static void Invert(Matrix m, Matrix inverted) {
        float s0 = m.X.X * m.Y.Y - m.Y.X * m.X.Y;
        float s1 = m.X.X * m.Y.Z - m.Y.X * m.X.Z;
        float s2 = m.X.X * m.Y.W - m.Y.X * m.X.W;
        float s3 = m.X.Y * m.Y.Z - m.Y.Y * m.X.Z;
        float s4 = m.X.Y * m.Y.W - m.Y.Y * m.X.W;
        float s5 = m.X.Z * m.Y.W - m.Y.Z * m.X.W;

        float c5 = m.Z.Z * m.W.W - m.W.Z * m.Z.W;
        float c4 = m.Z.Y * m.W.W - m.W.Y * m.Z.W;
        float c3 = m.Z.Y * m.W.Z - m.W.Y * m.Z.Z;
        float c2 = m.Z.X * m.W.W - m.W.X * m.Z.W;
        float c1 = m.Z.X * m.W.Z - m.W.X * m.Z.Z;
        float c0 = m.Z.X * m.W.Y - m.W.X * m.Z.Y;

        float invDet = 1.0f / (s0 * c5 - s1 * c4 + s2 * c3 + s3 * c2 - s4 * c1 + s5 * c0);

        float m11 = m.X.X, m12 = m.X.Y, m13 = m.X.Z, m14 = m.X.W;
        float m21 = m.Y.X, m22 = m.Y.Y, m23 = m.Y.Z, m24 = m.Y.W;
        float m31 = m.Z.X, m32 = m.Z.Y, m33 = m.Z.Z, m34 = m.Z.W;
        float m41 = m.W.X, m42 = m.W.Y, m43 = m.W.Z, m44 = m.W.W;

        inverted.X.set(
                invDet * (m22 * c5 - m23 * c4 + m24 * c3),
                invDet * (-m12 * c5 + m13 * c4 - m14 * c3),
                invDet * (m42 * s5 - m43 * s4 + m44 * s3),
                invDet * (-m32 * s5 + m33 * s4 - m34 * s3));
        inverted.Y.set(
                invDet * (-m21 * c5 + m23 * c2 - m24 * c1),
                invDet * (m11 * c5 - m13 * c2 + m14 * c1),
                invDet * (-m41 * s5 + m43 * s2 - m44 * s1),
                invDet * (m31 * s5 - m33 * s2 + m34 * s1));
        inverted.Z.set(
                invDet * (m21 * c4 - m22 * c2 + m24 * c0),
                invDet * (-m11 * c4 + m12 * c2 - m14 * c0),
                invDet * (m41 * s4 - m42 * s2 + m44 * s0),
                invDet * (-m31 * s4 + m32 * s2 - m34 * s0));
        inverted.W.set(
                invDet * (-m21 * c3 + m22 * c1 - m23 * c0),
                invDet * (m11 * c3 - m12 * c1 + m13 * c0),
                invDet * (-m41 * s3 + m42 * s1 - m43 * s0),
                invDet * (m31 * s3 - m32 * s1 + m33 * s0));
    }

    public static Matrix Invert(Matrix m) {
        Matrix inv = new Matrix();
        Invert(m, inv);
        return inv;
    }

    public static void CreateLookAt(Vector3 position, Vector3 target, Vector3 upVector, Matrix viewMatrix) {
        CreateView(position, Vector3.Subtract(target, position), upVector, viewMatrix);
    }

    public static void CreateView(Vector3 position, Vector3 forward, Vector3 upVector, Matrix viewMatrix) {
        float length = forward.Length();
        Vector3 z = Vector3.Divide(forward, -length);
        Vector3 x = Vector3.Normalize(Vector3.Cross(upVector, z));
        Vector3 y = Vector3.Cross(z, x);
        viewMatrix.X.set(x.X, y.X, z.X, 0f);
        viewMatrix.Y.set(x.Y, y.Y, z.Y, 0f);
        viewMatrix.Z.set(x.Z, y.Z, z.Z, 0f);
        viewMatrix.W.set(-Vector3.Dot(x, position), -Vector3.Dot(y, position), -Vector3.Dot(z, position), 1f);
    }

    public static void CreateRigid(Matrix3x3 rotation, Vector3 position, Matrix world) {
        world.X.set(rotation.X.X, rotation.X.Y, rotation.X.Z, 0f);
        world.Y.set(rotation.Y.X, rotation.Y.Y, rotation.Y.Z, 0f);
        world.Z.set(rotation.Z.X, rotation.Z.Y, rotation.Z.Z, 0f);
        world.W.set(position.X, position.Y, position.Z, 1f);
    }

    public static void CreateRigid(Quaternion rotation, Vector3 position, Matrix world) {
        Matrix3x3 rotMat = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(rotation, rotMat);
        CreateRigid(rotMat, position, world);
    }

    public static void CreateFrom3x3(Matrix3x3 matrix3x3, Matrix matrix4x4) {
        matrix4x4.X.set(matrix3x3.X.X, matrix3x3.X.Y, matrix3x3.X.Z, 0f);
        matrix4x4.Y.set(matrix3x3.Y.X, matrix3x3.Y.Y, matrix3x3.Y.Z, 0f);
        matrix4x4.Z.set(matrix3x3.Z.X, matrix3x3.Z.Y, matrix3x3.Z.Z, 0f);
        matrix4x4.W.set(0f, 0f, 0f, 1f);
    }

    public static Matrix CreateFrom3x3(Matrix3x3 matrix3x3) {
        Matrix r = new Matrix();
        CreateFrom3x3(matrix3x3, r);
        return r;
    }

    public void copyFrom(Matrix other) {
        X.copyFrom(other.X);
        Y.copyFrom(other.Y);
        Z.copyFrom(other.Z);
        W.copyFrom(other.W);
    }

    public Vector3 GetTranslation() {
        return new Vector3(W.X, W.Y, W.Z);
    }

    public void SetTranslation(Vector3 value) {
        W.set(value.X, value.Y, value.Z, W.W);
    }
}
