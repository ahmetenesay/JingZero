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
 * 3D orientation quaternion corresponding to C# {@code System.Numerics.Quaternion}.
 */
public final class Quaternion {

    /**
     * Unmanaged off-heap layout codec (16 bytes, 16-byte aligned).
     */
    public static final UnmanagedCodec<Quaternion> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 16;
        }

        @Override
        public int alignment() {
            return 16;
        }

        @Override
        public Quaternion create() {
            return Identity();
        }

        @Override
        public void read(MemorySegment segment, long byteOffset, Quaternion dst) {
            dst.X = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset);
            dst.Y = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4L);
            dst.Z = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 8L);
            dst.W = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 12L);
        }

        @Override
        public void write(MemorySegment segment, long byteOffset, Quaternion src) {
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset, src.X);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4L, src.Y);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 8L, src.Z);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 12L, src.W);
        }
    };

    /**
     * Imaginary X component.
     */
    public float X;
    /**
     * Imaginary Y component.
     */
    public float Y;
    /**
     * Imaginary Z component.
     */
    public float Z;
    /**
     * Real W component.
     */
    public float W;

    /**
     * Constructs a zero quaternion (matching C# {@code default(Quaternion)}).
     */
    public Quaternion() {
    }

    /**
     * Constructs a quaternion with the specified components.
     */
    public Quaternion(float x, float y, float z, float w) {
        this.X = x;
        this.Y = y;
        this.Z = z;
        this.W = w;
    }

    /**
     * Copy constructor.
     */
    public Quaternion(Quaternion other) {
        this.X = other.X;
        this.Y = other.Y;
        this.Z = other.Z;
        this.W = other.W;
    }

    /**
     * Returns a new identity quaternion (0, 0, 0, 1).
     */
    public static Quaternion Identity() {
        return new Quaternion(0f, 0f, 0f, 1f);
    }

    public static float Dot(Quaternion a, Quaternion b) {
        return a.X * b.X + a.Y * b.Y + a.Z * b.Z + a.W * b.W;
    }

    public static Quaternion Normalize(Quaternion q) {
        float inv = 1.0f / q.Length();
        return new Quaternion(q.X * inv, q.Y * inv, q.Z * inv, q.W * inv);
    }

    public static Quaternion Conjugate(Quaternion q) {
        return new Quaternion(-q.X, -q.Y, -q.Z, q.W);
    }

    public static Quaternion CreateFromAxisAngle(Vector3 axis, float angle) {
        float half = angle * 0.5f;
        float s = (float) Math.sin(half);
        float c = (float) Math.cos(half);
        return new Quaternion(axis.X * s, axis.Y * s, axis.Z * s, c);
    }

    public static Quaternion CreateFromYawPitchRoll(float yaw, float pitch, float roll) {
        float halfRoll = roll * 0.5f;
        float sr = (float) Math.sin(halfRoll), cr = (float) Math.cos(halfRoll);
        float halfPitch = pitch * 0.5f;
        float sp = (float) Math.sin(halfPitch), cp = (float) Math.cos(halfPitch);
        float halfYaw = yaw * 0.5f;
        float sy = (float) Math.sin(halfYaw), cy = (float) Math.cos(halfYaw);
        return new Quaternion(
                cy * sp * cr + sy * cp * sr,
                sy * cp * cr - cy * sp * sr,
                cy * cp * sr - sy * sp * cr,
                cy * cp * cr + sy * sp * sr);
    }

    public static Quaternion Multiply(Quaternion a, Quaternion b) {
        float x = a.W * b.X + a.X * b.W + a.Y * b.Z - a.Z * b.Y;
        float y = a.W * b.Y + a.Y * b.W + a.Z * b.X - a.X * b.Z;
        float z = a.W * b.Z + a.Z * b.W + a.X * b.Y - a.Y * b.X;
        float w = a.W * b.W - a.X * b.X - a.Y * b.Y - a.Z * b.Z;
        return new Quaternion(x, y, z, w);
    }

    public static Quaternion Concatenate(Quaternion value1, Quaternion value2) {
        return Multiply(value2, value1);
    }

    public Quaternion set(float x, float y, float z, float w) {
        this.X = x;
        this.Y = y;
        this.Z = z;
        this.W = w;
        return this;
    }

    public static Vector3 Transform(Vector3 v, Quaternion rotation) {
        Vector3 r = new Vector3();
        QuaternionEx.Transform(v, rotation, r);
        return r;
    }

    public Quaternion copyFrom(Quaternion other) {
        this.X = other.X;
        this.Y = other.Y;
        this.Z = other.Z;
        this.W = other.W;
        return this;
    }

    public Quaternion copy() {
        return new Quaternion(X, Y, Z, W);
    }

    public Quaternion set(Quaternion other) {
        return copyFrom(other);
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
        if (!(obj instanceof Quaternion o)) return false;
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
