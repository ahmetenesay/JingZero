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
import java.lang.foreign.ValueLayout;

/**
 * Lower left triangle (including diagonal) of a symmetric 3x3 matrix.
 * <p>Source: {@code BepuUtilities/Symmetric3x3.cs}</p>
 */
public final class Symmetric3x3 {

    public static final UnmanagedCodec<Symmetric3x3> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 24;
        }

        @Override
        public int alignment() {
            return 4;
        }

        @Override
        public Symmetric3x3 create() {
            return new Symmetric3x3();
        }

        @Override
        public void read(MemorySegment seg, long off, Symmetric3x3 dst) {
            dst.XX = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off);
            dst.YX = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4L);
            dst.YY = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8L);
            dst.ZX = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12L);
            dst.ZY = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16L);
            dst.ZZ = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20L);
        }

        @Override
        public void write(MemorySegment seg, long off, Symmetric3x3 src) {
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, src.XX);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4L, src.YX);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8L, src.YY);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12L, src.ZX);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16L, src.ZY);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20L, src.ZZ);
        }
    };

    /**
     * First row, first column.
     */
    public float XX;
    /**
     * Second row, first column.
     */
    public float YX;
    /**
     * Second row, second column.
     */
    public float YY;
    /**
     * Third row, first column.
     */
    public float ZX;
    /**
     * Third row, second column.
     */
    public float ZY;
    /**
     * Third row, third column.
     */
    public float ZZ;

    public Symmetric3x3() {
    }

    public Symmetric3x3(float xx, float yx, float yy, float zx, float zy, float zz) {
        this.XX = xx;
        this.YX = yx;
        this.YY = yy;
        this.ZX = zx;
        this.ZY = zy;
        this.ZZ = zz;
    }

    /**
     * Computes {@code transpose(r) * m * r} for a symmetric matrix {@code m} and rotation matrix {@code r}.
     */
    public static void RotationSandwich(Matrix3x3 r, Symmetric3x3 m, Symmetric3x3 sandwich) {
        float i11 = r.X.X * m.XX + r.Y.X * m.YX + r.Z.X * m.ZX;
        float i12 = r.X.X * m.YX + r.Y.X * m.YY + r.Z.X * m.ZY;
        float i13 = r.X.X * m.ZX + r.Y.X * m.ZY + r.Z.X * m.ZZ;

        float i21 = r.X.Y * m.XX + r.Y.Y * m.YX + r.Z.Y * m.ZX;
        float i22 = r.X.Y * m.YX + r.Y.Y * m.YY + r.Z.Y * m.ZY;
        float i23 = r.X.Y * m.ZX + r.Y.Y * m.ZY + r.Z.Y * m.ZZ;

        float i31 = r.X.Z * m.XX + r.Y.Z * m.YX + r.Z.Z * m.ZX;
        float i32 = r.X.Z * m.YX + r.Y.Z * m.YY + r.Z.Z * m.ZY;
        float i33 = r.X.Z * m.ZX + r.Y.Z * m.ZY + r.Z.Z * m.ZZ;

        sandwich.XX = i11 * r.X.X + i12 * r.Y.X + i13 * r.Z.X;
        sandwich.YX = i21 * r.X.X + i22 * r.Y.X + i23 * r.Z.X;
        sandwich.YY = i21 * r.X.Y + i22 * r.Y.Y + i23 * r.Z.Y;
        sandwich.ZX = i31 * r.X.X + i32 * r.Y.X + i33 * r.Z.X;
        sandwich.ZY = i31 * r.X.Y + i32 * r.Y.Y + i33 * r.Z.Y;
        sandwich.ZZ = i31 * r.X.Z + i32 * r.Y.Z + i33 * r.Z.Z;
    }

    /**
     * Computes the determinant of a symmetric 3x3 matrix.
     */
    public static float Determinant(Symmetric3x3 m) {
        float m11 = m.YY * m.ZZ - m.ZY * m.ZY;
        float m21 = m.ZY * m.ZX - m.ZZ * m.YX;
        float m31 = m.YX * m.ZY - m.ZX * m.YY;
        return m11 * m.XX + m21 * m.YX + m31 * m.ZX;
    }

    /**
     * Inverts the given symmetric matrix.
     */
    public static Symmetric3x3 Invert(Symmetric3x3 m) {
        Symmetric3x3 inv = new Symmetric3x3();
        Invert(m, inv);
        return inv;
    }

    /**
     * Inverts the given symmetric matrix into {@code inverse}. Safe when {@code m == inverse}.
     */
    public static void Invert(Symmetric3x3 m, Symmetric3x3 inverse) {
        float m11 = m.YY * m.ZZ - m.ZY * m.ZY;
        float m21 = m.ZY * m.ZX - m.ZZ * m.YX;
        float m31 = m.YX * m.ZY - m.ZX * m.YY;
        float detInv = 1f / (m11 * m.XX + m21 * m.YX + m31 * m.ZX);

        float m22 = m.ZZ * m.XX - m.ZX * m.ZX;
        float m32 = m.ZX * m.YX - m.XX * m.ZY;
        float m33 = m.XX * m.YY - m.YX * m.YX;

        inverse.XX = m11 * detInv;
        inverse.YX = m21 * detInv;
        inverse.ZX = m31 * detInv;
        inverse.YY = m22 * detInv;
        inverse.ZY = m32 * detInv;
        inverse.ZZ = m33 * detInv;
    }

    public static void Add(Symmetric3x3 a, Symmetric3x3 b, Symmetric3x3 result) {
        result.XX = a.XX + b.XX;
        result.YX = a.YX + b.YX;
        result.YY = a.YY + b.YY;
        result.ZX = a.ZX + b.ZX;
        result.ZY = a.ZY + b.ZY;
        result.ZZ = a.ZZ + b.ZZ;
    }

    public static void Subtract(Symmetric3x3 a, Symmetric3x3 b, Symmetric3x3 result) {
        result.XX = a.XX - b.XX;
        result.YX = a.YX - b.YX;
        result.YY = a.YY - b.YY;
        result.ZX = a.ZX - b.ZX;
        result.ZY = a.ZY - b.ZY;
        result.ZZ = a.ZZ - b.ZZ;
    }

    public static void Add(Matrix3x3 a, Symmetric3x3 b, Matrix3x3 result) {
        result.X.set(a.X.X + b.XX, a.X.Y + b.YX, a.X.Z + b.ZX);
        result.Y.set(a.Y.X + b.YX, a.Y.Y + b.YY, a.Y.Z + b.ZY);
        result.Z.set(a.Z.X + b.ZX, a.Z.Y + b.ZY, a.Z.Z + b.ZZ);
    }

    public static void Subtract(Matrix3x3 a, Symmetric3x3 b, Matrix3x3 result) {
        result.X.set(a.X.X - b.XX, a.X.Y - b.YX, a.X.Z - b.ZX);
        result.Y.set(a.Y.X - b.YX, a.Y.Y - b.YY, a.Y.Z - b.ZY);
        result.Z.set(a.Z.X - b.ZX, a.Z.Y - b.ZY, a.Z.Z - b.ZZ);
    }

    public static void Scale(Symmetric3x3 m, float scale, Symmetric3x3 scaled) {
        scaled.XX = m.XX * scale;
        scaled.YX = m.YX * scale;
        scaled.YY = m.YY * scale;
        scaled.ZX = m.ZX * scale;
        scaled.ZY = m.ZY * scale;
        scaled.ZZ = m.ZZ * scale;
    }

    public static void MultiplyWithoutOverlap(Symmetric3x3 a, Symmetric3x3 b, Symmetric3x3 result) {
        float ayxbyx = a.YX * b.YX;
        float azxbzx = a.ZX * b.ZX;
        float azybzy = a.ZY * b.ZY;
        result.XX = a.XX * b.XX + ayxbyx + azxbzx;
        result.YX = a.YX * b.XX + a.YY * b.YX + a.ZY * b.ZX;
        result.YY = ayxbyx + a.YY * b.YY + azybzy;
        result.ZX = a.ZX * b.XX + a.ZY * b.YX + a.ZZ * b.ZX;
        result.ZY = a.ZX * b.YX + a.ZY * b.YY + a.ZZ * b.ZY;
        result.ZZ = azxbzx + azybzy + a.ZZ * b.ZZ;
    }

    public static void Multiply(Matrix3x3 a, Symmetric3x3 b, Matrix3x3 result) {
        float axx = a.X.X, axy = a.X.Y, axz = a.X.Z;
        float ayx = a.Y.X, ayy = a.Y.Y, ayz = a.Y.Z;
        float azx = a.Z.X, azy = a.Z.Y, azz = a.Z.Z;
        result.X.set(axx * b.XX + axy * b.YX + axz * b.ZX, axx * b.YX + axy * b.YY + axz * b.ZY, axx * b.ZX + axy * b.ZY + axz * b.ZZ);
        result.Y.set(ayx * b.XX + ayy * b.YX + ayz * b.ZX, ayx * b.YX + ayy * b.YY + ayz * b.ZY, ayx * b.ZX + ayy * b.ZY + ayz * b.ZZ);
        result.Z.set(azx * b.XX + azy * b.YX + azz * b.ZX, azx * b.YX + azy * b.YY + azz * b.ZY, azx * b.ZX + azy * b.ZY + azz * b.ZZ);
    }

    /**
     * Transforms a vector by a symmetric matrix without aliasing.
     */
    public static void TransformWithoutOverlap(Vector3 v, Symmetric3x3 m, Vector3 result) {
        result.X = v.X * m.XX + v.Y * m.YX + v.Z * m.ZX;
        result.Y = v.X * m.YX + v.Y * m.YY + v.Z * m.ZY;
        result.Z = v.X * m.ZX + v.Y * m.ZY + v.Z * m.ZZ;
    }

    /**
     * Transforms a vector by a symmetric matrix and returns a new vector.
     */
    public static Vector3 Transform(Vector3 v, Symmetric3x3 m) {
        return new Vector3(
                v.X * m.XX + v.Y * m.YX + v.Z * m.ZX,
                v.X * m.YX + v.Y * m.YY + v.Z * m.ZY,
                v.X * m.ZX + v.Y * m.ZY + v.Z * m.ZZ);
    }

    public void copyFrom(Symmetric3x3 other) {
        this.XX = other.XX;
        this.YX = other.YX;
        this.YY = other.YY;
        this.ZX = other.ZX;
        this.ZY = other.ZY;
        this.ZZ = other.ZZ;
    }

    public void setFrom(Symmetric3x3 other) {
        copyFrom(other);
    }

    public Symmetric3x3 copy() {
        return new Symmetric3x3(XX, YX, YY, ZX, ZY, ZZ);
    }

    public void setZero() {
        XX = 0f;
        YX = 0f;
        YY = 0f;
        ZX = 0f;
        ZY = 0f;
        ZZ = 0f;
    }

    public void clear() {
        XX = YX = YY = ZX = ZY = ZZ = 0f;
    }

    @Override
    public String toString() {
        return "x: " + XX + ", y: " + YX + ", " + YY + ", z: " + ZX + ", " + ZY + ", " + ZZ;
    }
}
