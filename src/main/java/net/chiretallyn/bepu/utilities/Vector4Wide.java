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
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;

/**
 * Four dimensional vector with {@link BepuSimd#VECTOR_WIDTH} SIMD lanes backed by Java Vector API {@link FloatVector}.
 * <p>Source: {@code BepuUtilities/Vector4Wide.cs}</p>
 */
public final class Vector4Wide {

    public static final UnmanagedCodec<Vector4Wide> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BepuSimd.VECTOR_BYTE_SIZE * 4;
        }

        @Override
        public int alignment() {
            return BepuSimd.VECTOR_BYTE_SIZE;
        }

        @Override
        public Vector4Wide create() {
            return new Vector4Wide();
        }

        @Override
        public void read(MemorySegment seg, long off, Vector4Wide dst) {
            long s = BepuSimd.VECTOR_BYTE_SIZE;
            dst.X = BepuSimd.loadFloat(seg, off);
            dst.Y = BepuSimd.loadFloat(seg, off + s);
            dst.Z = BepuSimd.loadFloat(seg, off + s * 2L);
            dst.W = BepuSimd.loadFloat(seg, off + s * 3L);
        }

        @Override
        public void write(MemorySegment seg, long off, Vector4Wide src) {
            long s = BepuSimd.VECTOR_BYTE_SIZE;
            BepuSimd.storeFloat(seg, off, src.X);
            BepuSimd.storeFloat(seg, off + s, src.Y);
            BepuSimd.storeFloat(seg, off + s * 2L, src.Z);
            BepuSimd.storeFloat(seg, off + s * 3L, src.W);
        }
    };

    public FloatVector X = BepuSimd.FLOAT_ZERO;
    public FloatVector Y = BepuSimd.FLOAT_ZERO;
    public FloatVector Z = BepuSimd.FLOAT_ZERO;
    public FloatVector W = BepuSimd.FLOAT_ZERO;

    public Vector4Wide() {
    }

    public Vector4Wide(FloatVector x, FloatVector y, FloatVector z, FloatVector w) {
        this.X = x;
        this.Y = y;
        this.Z = z;
        this.W = w;
    }

    public static void Broadcast(Vector4 source, Vector4Wide broadcasted) {
        broadcasted.X = BepuSimd.broadcast(source.X);
        broadcasted.Y = BepuSimd.broadcast(source.Y);
        broadcasted.Z = BepuSimd.broadcast(source.Z);
        broadcasted.W = BepuSimd.broadcast(source.W);
    }

    public static void Add(Vector4Wide a, Vector4Wide b, Vector4Wide result) {
        result.X = a.X.add(b.X);
        result.Y = a.Y.add(b.Y);
        result.Z = a.Z.add(b.Z);
        result.W = a.W.add(b.W);
    }

    public static void Add(Vector4Wide v, FloatVector s, Vector4Wide result) {
        result.X = v.X.add(s);
        result.Y = v.Y.add(s);
        result.Z = v.Z.add(s);
        result.W = v.W.add(s);
    }

    public static void Subtract(Vector4Wide a, Vector4Wide b, Vector4Wide result) {
        result.X = a.X.sub(b.X);
        result.Y = a.Y.sub(b.Y);
        result.Z = a.Z.sub(b.Z);
        result.W = a.W.sub(b.W);
    }

    public static FloatVector Dot(Vector4Wide a, Vector4Wide b) {
        return a.X.mul(b.X).add(a.Y.mul(b.Y)).add(a.Z.mul(b.Z)).add(a.W.mul(b.W));
    }

    public static void Min(Vector4Wide a, Vector4Wide b, Vector4Wide result) {
        result.X = a.X.min(b.X);
        result.Y = a.Y.min(b.Y);
        result.Z = a.Z.min(b.Z);
        result.W = a.W.min(b.W);
    }

    public static void Max(Vector4Wide a, Vector4Wide b, Vector4Wide result) {
        result.X = a.X.max(b.X);
        result.Y = a.Y.max(b.Y);
        result.Z = a.Z.max(b.Z);
        result.W = a.W.max(b.W);
    }

    public static void Scale(Vector4Wide vector, FloatVector scalar, Vector4Wide result) {
        result.X = vector.X.mul(scalar);
        result.Y = vector.Y.mul(scalar);
        result.Z = vector.Z.mul(scalar);
        result.W = vector.W.mul(scalar);
    }

    public static void Abs(Vector4Wide vector, Vector4Wide result) {
        result.X = vector.X.abs();
        result.Y = vector.Y.abs();
        result.Z = vector.Z.abs();
        result.W = vector.W.abs();
    }

    public static void Negate(Vector4Wide v, Vector4Wide result) {
        result.X = v.X.neg();
        result.Y = v.Y.neg();
        result.Z = v.Z.neg();
        result.W = v.W.neg();
    }

    public static FloatVector LengthSquared(Vector4Wide v) {
        return v.X.mul(v.X).add(v.Y.mul(v.Y)).add(v.Z.mul(v.Z)).add(v.W.mul(v.W));
    }

    public static FloatVector Length(Vector4Wide v) {
        return LengthSquared(v).sqrt();
    }

    public static FloatVector Distance(Vector4Wide a, Vector4Wide b) {
        Vector4Wide diff = new Vector4Wide();
        Subtract(b, a, diff);
        return Length(diff);
    }

    public static void Normalize(Vector4Wide v, Vector4Wide result) {
        Scale(v, BepuSimd.FLOAT_ONE.div(Length(v)), result);
    }

    public static void ConditionalSelect(IntVector condition, Vector4Wide left, Vector4Wide right, Vector4Wide result) {
        result.X = BepuSimd.conditionalSelect(condition, left.X, right.X);
        result.Y = BepuSimd.conditionalSelect(condition, left.Y, right.Y);
        result.Z = BepuSimd.conditionalSelect(condition, left.Z, right.Z);
        result.W = BepuSimd.conditionalSelect(condition, left.W, right.W);
    }

    public static void ReadSlot(Vector4Wide wide, int slotIndex, Vector4 narrow) {
        narrow.set(wide.X.lane(slotIndex), wide.Y.lane(slotIndex), wide.Z.lane(slotIndex), wide.W.lane(slotIndex));
    }

    public static void ReadFirst(Vector4Wide source, Vector4 target) {
        ReadSlot(source, 0, target);
    }

    public static void WriteFirst(Vector4 source, Vector4Wide targetSlot) {
        WriteSlot(source, 0, targetSlot);
    }

    public static void WriteSlot(Vector4 source, int slotIndex, Vector4Wide target) {
        target.X = target.X.withLane(slotIndex, source.X);
        target.Y = target.Y.withLane(slotIndex, source.Y);
        target.Z = target.Z.withLane(slotIndex, source.Z);
        target.W = target.W.withLane(slotIndex, source.W);
    }

    @Override
    public String toString() {
        return "<" + X + ", " + Y + ", " + Z + ", " + W + ">";
    }
}
