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
 * 2-component single-precision floating-point vector corresponding to C# {@code System.Numerics.Vector2}.
 */
public final class Vector2 {

    /**
     * Unmanaged off-heap layout codec (8 bytes, 4-byte aligned).
     */
    public static final UnmanagedCodec<Vector2> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 8;
        }

        @Override
        public int alignment() {
            return 4;
        }

        @Override
        public Vector2 create() {
            return new Vector2();
        }

        @Override
        public void read(MemorySegment segment, long byteOffset, Vector2 dst) {
            dst.X = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset);
            dst.Y = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4L);
        }

        @Override
        public void write(MemorySegment segment, long byteOffset, Vector2 src) {
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset, src.X);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4L, src.Y);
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
     * Constructs a zero vector.
     */
    public Vector2() {
    }

    /**
     * Constructs a vector with both components equal to {@code value}.
     */
    public Vector2(float value) {
        this.X = value;
        this.Y = value;
    }

    /**
     * Constructs a vector with the given X and Y components.
     */
    public Vector2(float x, float y) {
        this.X = x;
        this.Y = y;
    }

    /**
     * Copies the given vector.
     */
    public Vector2(Vector2 other) {
        this.X = other.X;
        this.Y = other.Y;
    }

    /**
     * Returns a new zero vector (0, 0).
     */
    public static Vector2 Zero() {
        return new Vector2(0f, 0f);
    }

    /**
     * Returns a new unit vector (1, 1).
     */
    public static Vector2 One() {
        return new Vector2(1f, 1f);
    }

    /**
     * Computes the dot product of two 2D vectors.
     */
    public static float Dot(Vector2 a, Vector2 b) {
        return a.X * b.X + a.Y * b.Y;
    }

    /**
     * Adds two vectors into {@code result}.
     */
    public static void Add(Vector2 a, Vector2 b, Vector2 result) {
        result.X = a.X + b.X;
        result.Y = a.Y + b.Y;
    }

    /**
     * Adds two vectors and returns a new vector.
     */
    public static Vector2 Add(Vector2 a, Vector2 b) {
        return new Vector2(a.X + b.X, a.Y + b.Y);
    }

    /**
     * Subtracts {@code b} from {@code a} into {@code result}.
     */
    public static void Subtract(Vector2 a, Vector2 b, Vector2 result) {
        result.X = a.X - b.X;
        result.Y = a.Y - b.Y;
    }

    /**
     * Subtracts {@code b} from {@code a} and returns a new vector.
     */
    public static Vector2 Subtract(Vector2 a, Vector2 b) {
        return new Vector2(a.X - b.X, a.Y - b.Y);
    }

    /**
     * Scales a vector by a scalar into {@code result}.
     */
    public static void Multiply(Vector2 v, float scalar, Vector2 result) {
        result.X = v.X * scalar;
        result.Y = v.Y * scalar;
    }

    /**
     * Scales a vector by a scalar and returns a new vector.
     */
    public static Vector2 Multiply(Vector2 v, float scalar) {
        return new Vector2(v.X * scalar, v.Y * scalar);
    }

    /**
     * Component-wise minimum of two vectors.
     */
    public static Vector2 Min(Vector2 a, Vector2 b) {
        return new Vector2(Math.min(a.X, b.X), Math.min(a.Y, b.Y));
    }

    /**
     * Component-wise maximum of two vectors.
     */
    public static Vector2 Max(Vector2 a, Vector2 b) {
        return new Vector2(Math.max(a.X, b.X), Math.max(a.Y, b.Y));
    }

    /**
     * Normalizes a vector and returns a new unit vector.
     */
    public static Vector2 Normalize(Vector2 v) {
        float inv = 1.0f / v.Length();
        return new Vector2(v.X * inv, v.Y * inv);
    }

    /**
     * Sets components in-place and returns {@code this}.
     */
    public Vector2 set(float x, float y) {
        this.X = x;
        this.Y = y;
        return this;
    }

    /**
     * Copies components from {@code other} into {@code this}.
     */
    public Vector2 copyFrom(Vector2 other) {
        this.X = other.X;
        this.Y = other.Y;
        return this;
    }

    /**
     * Returns a new copy of this vector.
     */
    public Vector2 copy() {
        return new Vector2(X, Y);
    }

    /**
     * Returns the Euclidean length of this vector.
     */
    public float Length() {
        return (float) Math.sqrt(X * X + Y * Y);
    }

    /**
     * Returns the squared Euclidean length of this vector.
     */
    public float LengthSquared() {
        return X * X + Y * Y;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof Vector2 o)) return false;
        return Float.floatToIntBits(X) == Float.floatToIntBits(o.X)
                && Float.floatToIntBits(Y) == Float.floatToIntBits(o.Y);
    }

    @Override
    public int hashCode() {
        return 31 * Float.hashCode(X) + Float.hashCode(Y);
    }

    @Override
    public String toString() {
        return "<" + X + ", " + Y + ">";
    }
}
