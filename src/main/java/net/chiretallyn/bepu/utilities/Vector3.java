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
 * 3-component single-precision floating-point vector corresponding to C# {@code System.Numerics.Vector3}.
 */
public final class Vector3 {

    /**
     * Unmanaged off-heap layout codec (12 bytes, 4-byte aligned).
     */
    public static final UnmanagedCodec<Vector3> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 12;
        }

        @Override
        public int alignment() {
            return 4;
        }

        @Override
        public Vector3 create() {
            return new Vector3();
        }

        @Override
        public void read(MemorySegment segment, long byteOffset, Vector3 dst) {
            dst.X = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset);
            dst.Y = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4L);
            dst.Z = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 8L);
        }

        @Override
        public void write(MemorySegment segment, long byteOffset, Vector3 src) {
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset, src.X);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4L, src.Y);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 8L, src.Z);
        }
    };

    /**
     * X component of the vector.
     */
    public float X;
    /**
     * Y component of the vector.
     */
    public float Y;
    /**
     * Z component of the vector.
     */
    public float Z;

    /**
     * Constructs a zero vector.
     */
    public Vector3() {
    }

    /**
     * Constructs a vector with all components equal to {@code value}.
     */
    public Vector3(float value) {
        this.X = value;
        this.Y = value;
        this.Z = value;
    }

    /**
     * Constructs a vector with the given X, Y, Z components.
     */
    public Vector3(float x, float y, float z) {
        this.X = x;
        this.Y = y;
        this.Z = z;
    }

    /**
     * Constructs a vector from a {@link Vector2} and Z component.
     */
    public Vector3(Vector2 xy, float z) {
        this.X = xy.X;
        this.Y = xy.Y;
        this.Z = z;
    }

    /**
     * Copy constructor.
     */
    public Vector3(Vector3 other) {
        this.X = other.X;
        this.Y = other.Y;
        this.Z = other.Z;
    }

    public static Vector3 Zero() {
        return new Vector3(0f, 0f, 0f);
    }

    public static Vector3 One() {
        return new Vector3(1f, 1f, 1f);
    }

    public static Vector3 UnitX() {
        return new Vector3(1f, 0f, 0f);
    }

    public static Vector3 UnitY() {
        return new Vector3(0f, 1f, 0f);
    }

    public static Vector3 UnitZ() {
        return new Vector3(0f, 0f, 1f);
    }

    /**
     * Computes the dot product of two 3D vectors.
     */
    public static float Dot(Vector3 a, Vector3 b) {
        return a.X * b.X + a.Y * b.Y + a.Z * b.Z;
    }

    /**
     * Computes the cross product {@code a x b} into {@code result}. Safe when {@code result} aliases inputs.
     */
    public static void Cross(Vector3 a, Vector3 b, Vector3 result) {
        float x = a.Y * b.Z - a.Z * b.Y;
        float y = a.Z * b.X - a.X * b.Z;
        float z = a.X * b.Y - a.Y * b.X;
        result.X = x;
        result.Y = y;
        result.Z = z;
    }

    /**
     * Computes the cross product {@code a x b}.
     */
    public static Vector3 Cross(Vector3 a, Vector3 b) {
        return new Vector3(
                a.Y * b.Z - a.Z * b.Y,
                a.Z * b.X - a.X * b.Z,
                a.X * b.Y - a.Y * b.X);
    }

    /**
     * Adds two vectors into {@code result}.
     */
    public static void Add(Vector3 a, Vector3 b, Vector3 result) {
        result.X = a.X + b.X;
        result.Y = a.Y + b.Y;
        result.Z = a.Z + b.Z;
    }

    /**
     * Adds two vectors.
     */
    public static Vector3 Add(Vector3 a, Vector3 b) {
        return new Vector3(a.X + b.X, a.Y + b.Y, a.Z + b.Z);
    }

    /**
     * Subtracts {@code b} from {@code a} into {@code result}.
     */
    public static void Subtract(Vector3 a, Vector3 b, Vector3 result) {
        result.X = a.X - b.X;
        result.Y = a.Y - b.Y;
        result.Z = a.Z - b.Z;
    }

    /**
     * Subtracts {@code b} from {@code a}.
     */
    public static Vector3 Subtract(Vector3 a, Vector3 b) {
        return new Vector3(a.X - b.X, a.Y - b.Y, a.Z - b.Z);
    }

    /**
     * Multiplies a vector by a scalar into {@code result}.
     */
    public static void Multiply(Vector3 a, float s, Vector3 result) {
        result.X = a.X * s;
        result.Y = a.Y * s;
        result.Z = a.Z * s;
    }

    /**
     * Multiplies a vector by a scalar.
     */
    public static Vector3 Multiply(Vector3 a, float s) {
        return new Vector3(a.X * s, a.Y * s, a.Z * s);
    }

    /**
     * Component-wise multiplication into {@code result}.
     */
    public static void Multiply(Vector3 a, Vector3 b, Vector3 result) {
        result.X = a.X * b.X;
        result.Y = a.Y * b.Y;
        result.Z = a.Z * b.Z;
    }

    /**
     * Component-wise multiplication.
     */
    public static Vector3 Multiply(Vector3 a, Vector3 b) {
        return new Vector3(a.X * b.X, a.Y * b.Y, a.Z * b.Z);
    }

    /**
     * Divides a vector by a scalar.
     */
    public static Vector3 Divide(Vector3 a, float s) {
        float inv = 1.0f / s;
        return new Vector3(a.X * inv, a.Y * inv, a.Z * inv);
    }

    /**
     * Component-wise division.
     */
    public static Vector3 Divide(Vector3 a, Vector3 b) {
        return new Vector3(a.X / b.X, a.Y / b.Y, a.Z / b.Z);
    }

    /**
     * Negates a vector into {@code result}.
     */
    public static void Negate(Vector3 v, Vector3 result) {
        result.X = -v.X;
        result.Y = -v.Y;
        result.Z = -v.Z;
    }

    /**
     * Negates a vector.
     */
    public static Vector3 Negate(Vector3 v) {
        return new Vector3(-v.X, -v.Y, -v.Z);
    }

    public static Vector3 add(Vector3 a, Vector3 b) {
        return new Vector3(a.X + b.X, a.Y + b.Y, a.Z + b.Z);
    }

    public static Vector3 subtract(Vector3 a, Vector3 b) {
        return new Vector3(a.X - b.X, a.Y - b.Y, a.Z - b.Z);
    }

    public static Vector3 scale(Vector3 a, float s) {
        return new Vector3(a.X * s, a.Y * s, a.Z * s);
    }

    public static Vector3 multiply(Vector3 a, Vector3 b) {
        return new Vector3(a.X * b.X, a.Y * b.Y, a.Z * b.Z);
    }

    public static Vector3 min(Vector3 a, Vector3 b) {
        return new Vector3(Math.min(a.X, b.X), Math.min(a.Y, b.Y), Math.min(a.Z, b.Z));
    }

    public static Vector3 max(Vector3 a, Vector3 b) {
        return new Vector3(Math.max(a.X, b.X), Math.max(a.Y, b.Y), Math.max(a.Z, b.Z));
    }

    public static Vector3 negate(Vector3 a) {
        return new Vector3(-a.X, -a.Y, -a.Z);
    }

    public Vector3 add(Vector3 b) {
        return new Vector3(X + b.X, Y + b.Y, Z + b.Z);
    }

    public Vector3 subtract(Vector3 b) {
        return new Vector3(X - b.X, Y - b.Y, Z - b.Z);
    }

    public Vector3 scale(float s) {
        return new Vector3(X * s, Y * s, Z * s);
    }

    public Vector3 negate() {
        return new Vector3(-X, -Y, -Z);
    }

    public void addInPlace(Vector3 b) {
        this.X += b.X;
        this.Y += b.Y;
        this.Z += b.Z;
    }

    public void subtractInPlace(Vector3 b) {
        this.X -= b.X;
        this.Y -= b.Y;
        this.Z -= b.Z;
    }

    public void scaleInPlace(float s) {
        this.X *= s;
        this.Y *= s;
        this.Z *= s;
    }

    public void negateInPlace() {
        this.X = -this.X;
        this.Y = -this.Y;
        this.Z = -this.Z;
    }

    public void set(Vector3 other) {
        this.X = other.X;
        this.Y = other.Y;
        this.Z = other.Z;
    }

    /**
     * Component-wise minimum into {@code result}.
     */
    public static void Min(Vector3 a, Vector3 b, Vector3 result) {
        result.X = Math.min(a.X, b.X);
        result.Y = Math.min(a.Y, b.Y);
        result.Z = Math.min(a.Z, b.Z);
    }

    /**
     * Component-wise minimum.
     */
    public static Vector3 Min(Vector3 a, Vector3 b) {
        return new Vector3(Math.min(a.X, b.X), Math.min(a.Y, b.Y), Math.min(a.Z, b.Z));
    }

    /**
     * Component-wise maximum into {@code result}.
     */
    public static void Max(Vector3 a, Vector3 b, Vector3 result) {
        result.X = Math.max(a.X, b.X);
        result.Y = Math.max(a.Y, b.Y);
        result.Z = Math.max(a.Z, b.Z);
    }

    /**
     * Component-wise maximum.
     */
    public static Vector3 Max(Vector3 a, Vector3 b) {
        return new Vector3(Math.max(a.X, b.X), Math.max(a.Y, b.Y), Math.max(a.Z, b.Z));
    }

    /**
     * Component-wise absolute value.
     */
    public static Vector3 Abs(Vector3 v) {
        return new Vector3(Math.abs(v.X), Math.abs(v.Y), Math.abs(v.Z));
    }

    /**
     * Component-wise square root.
     */
    public static Vector3 SquareRoot(Vector3 v) {
        return new Vector3((float) Math.sqrt(v.X), (float) Math.sqrt(v.Y), (float) Math.sqrt(v.Z));
    }

    /**
     * Component-wise clamp between {@code min} and {@code max}.
     */
    public static Vector3 Clamp(Vector3 value, Vector3 min, Vector3 max) {
        return new Vector3(
                Math.max(min.X, Math.min(max.X, value.X)),
                Math.max(min.Y, Math.min(max.Y, value.Y)),
                Math.max(min.Z, Math.min(max.Z, value.Z)));
    }

    /**
     * Linear interpolation between {@code a} and {@code b}.
     */
    public static Vector3 Lerp(Vector3 a, Vector3 b, float t) {
        return new Vector3(
                a.X + (b.X - a.X) * t,
                a.Y + (b.Y - a.Y) * t,
                a.Z + (b.Z - a.Z) * t);
    }

    /**
     * Distance between two 3D points.
     */
    public static float Distance(Vector3 a, Vector3 b) {
        float dx = a.X - b.X;
        float dy = a.Y - b.Y;
        float dz = a.Z - b.Z;
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * Squared distance between two 3D points.
     */
    public static float DistanceSquared(Vector3 a, Vector3 b) {
        float dx = a.X - b.X;
        float dy = a.Y - b.Y;
        float dz = a.Z - b.Z;
        return dx * dx + dy * dy + dz * dz;
    }

    /**
     * Returns a normalized copy of {@code v}.
     */
    public static Vector3 Normalize(Vector3 v) {
        float inv = 1.0f / v.Length();
        return new Vector3(v.X * inv, v.Y * inv, v.Z * inv);
    }

    /**
     * Normalizes {@code v} into {@code result}.
     */
    public static void Normalize(Vector3 v, Vector3 result) {
        float inv = 1.0f / v.Length();
        result.X = v.X * inv;
        result.Y = v.Y * inv;
        result.Z = v.Z * inv;
    }

    /**
     * Sets components in-place and returns {@code this}.
     */
    public Vector3 set(float x, float y, float z) {
        this.X = x;
        this.Y = y;
        this.Z = z;
        return this;
    }

    /**
     * Copies components from {@code other} into {@code this}.
     */
    public Vector3 copyFrom(Vector3 other) {
        this.X = other.X;
        this.Y = other.Y;
        this.Z = other.Z;
        return this;
    }

    /**
     * Returns a new copy of this vector.
     */
    public Vector3 copy() {
        return new Vector3(X, Y, Z);
    }

    /**
     * Gets the component at index 0 (X), 1 (Y), or 2 (Z).
     */
    public float getComponent(int index) {
        return switch (index) {
            case 0 -> X;
            case 1 -> Y;
            case 2 -> Z;
            default -> throw new IndexOutOfBoundsException("Vector3 component index: " + index);
        };
    }

    /**
     * Sets the component at index 0 (X), 1 (Y), or 2 (Z).
     */
    public void setComponent(int index, float value) {
        switch (index) {
            case 0 -> X = value;
            case 1 -> Y = value;
            case 2 -> Z = value;
            default -> throw new IndexOutOfBoundsException("Vector3 component index: " + index);
        }
    }

    /**
     * Returns the Euclidean length of this vector.
     */
    public float Length() {
        return (float) Math.sqrt(X * X + Y * Y + Z * Z);
    }

    /**
     * Returns the squared Euclidean length of this vector.
     */
    public float LengthSquared() {
        return X * X + Y * Y + Z * Z;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof Vector3 o)) return false;
        return Float.floatToIntBits(X) == Float.floatToIntBits(o.X)
                && Float.floatToIntBits(Y) == Float.floatToIntBits(o.Y)
                && Float.floatToIntBits(Z) == Float.floatToIntBits(o.Z);
    }

    @Override
    public int hashCode() {
        int h = Float.hashCode(X);
        h = 31 * h + Float.hashCode(Y);
        h = 31 * h + Float.hashCode(Z);
        return h;
    }

    @Override
    public String toString() {
        return "<" + X + ", " + Y + ", " + Z + ">";
    }
}
