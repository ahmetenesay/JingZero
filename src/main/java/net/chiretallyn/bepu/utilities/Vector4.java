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
 * 4-component single-precision floating-point vector corresponding to C# {@code System.Numerics.Vector4}.
 */
public final class Vector4 {

    /**
     * Unmanaged off-heap layout codec (16 bytes, 16-byte aligned).
     */
    public static final UnmanagedCodec<Vector4> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 16;
        }

        @Override
        public int alignment() {
            return 16;
        }

        @Override
        public Vector4 create() {
            return new Vector4();
        }

        @Override
        public void read(MemorySegment segment, long byteOffset, Vector4 dst) {
            dst.X = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset);
            dst.Y = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4L);
            dst.Z = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 8L);
            dst.W = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 12L);
        }

        @Override
        public void write(MemorySegment segment, long byteOffset, Vector4 src) {
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset, src.X);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4L, src.Y);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 8L, src.Z);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 12L, src.W);
        }
    };

    /**
     * X component.
     */
    public float X;
    /**
     * Y component.
     */
    public float Y;
    /**
     * Z component.
     */
    public float Z;
    /**
     * W component.
     */
    public float W;

    public Vector4() {
    }

    public Vector4(float value) {
        this.X = value;
        this.Y = value;
        this.Z = value;
        this.W = value;
    }

    public Vector4(float x, float y, float z, float w) {
        this.X = x;
        this.Y = y;
        this.Z = z;
        this.W = w;
    }

    public Vector4(Vector3 xyz, float w) {
        this.X = xyz.X;
        this.Y = xyz.Y;
        this.Z = xyz.Z;
        this.W = w;
    }

    public Vector4(Vector4 other) {
        this.X = other.X;
        this.Y = other.Y;
        this.Z = other.Z;
        this.W = other.W;
    }

    public static Vector4 Zero() {
        return new Vector4(0f, 0f, 0f, 0f);
    }

    public static Vector4 One() {
        return new Vector4(1f, 1f, 1f, 1f);
    }

    public static float Dot(Vector4 a, Vector4 b) {
        return a.X * b.X + a.Y * b.Y + a.Z * b.Z + a.W * b.W;
    }

    public static Vector4 Add(Vector4 a, Vector4 b) {
        return new Vector4(a.X + b.X, a.Y + b.Y, a.Z + b.Z, a.W + b.W);
    }

    public static Vector4 Subtract(Vector4 a, Vector4 b) {
        return new Vector4(a.X - b.X, a.Y - b.Y, a.Z - b.Z, a.W - b.W);
    }

    public static Vector4 Multiply(Vector4 a, float s) {
        return new Vector4(a.X * s, a.Y * s, a.Z * s, a.W * s);
    }

    public static Vector4 Min(Vector4 a, Vector4 b) {
        return new Vector4(Math.min(a.X, b.X), Math.min(a.Y, b.Y), Math.min(a.Z, b.Z), Math.min(a.W, b.W));
    }

    public static Vector4 Max(Vector4 a, Vector4 b) {
        return new Vector4(Math.max(a.X, b.X), Math.max(a.Y, b.Y), Math.max(a.Z, b.Z), Math.max(a.W, b.W));
    }

    public Vector4 set(float x, float y, float z, float w) {
        this.X = x;
        this.Y = y;
        this.Z = z;
        this.W = w;
        return this;
    }

    public Vector4 set(Vector4 other) {
        return copyFrom(other);
    }

    public Vector4 copyFrom(Vector4 other) {
        this.X = other.X;
        this.Y = other.Y;
        this.Z = other.Z;
        this.W = other.W;
        return this;
    }

    public Vector4 copy() {
        return new Vector4(X, Y, Z, W);
    }

    public float Length() {
        return (float) Math.sqrt(X * X + Y * Y + Z * Z + W * W);
    }

    public float LengthSquared() {
        return X * X + Y * Y + Z * Z + W * W;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof Vector4 o)) return false;
        return Float.floatToIntBits(X) == Float.floatToIntBits(o.X)
                && Float.floatToIntBits(Y) == Float.floatToIntBits(o.Y)
                && Float.floatToIntBits(Z) == Float.floatToIntBits(o.Z)
                && Float.floatToIntBits(W) == Float.floatToIntBits(o.W);
    }

    @Override
    public int hashCode() {
        int h = Float.hashCode(X);
        h = 31 * h + Float.hashCode(Y);
        h = 31 * h + Float.hashCode(Z);
        h = 31 * h + Float.hashCode(W);
        return h;
    }

    @Override
    public String toString() {
        return "<" + X + ", " + Y + ", " + Z + ", " + W + ">";
    }
}
