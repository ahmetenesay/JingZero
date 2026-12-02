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
 * Two dimensional vector with {@link BepuSimd#VECTOR_WIDTH} SIMD lanes backed by Java Vector API {@link FloatVector}.
 * <p>Source: {@code BepuUtilities/Vector2Wide.cs}</p>
 */
public final class Vector2Wide {

    public static final UnmanagedCodec<Vector2Wide> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BepuSimd.VECTOR_BYTE_SIZE * 2;
        }

        @Override
        public int alignment() {
            return BepuSimd.VECTOR_BYTE_SIZE;
        }

        @Override
        public Vector2Wide create() {
            return new Vector2Wide();
        }

        @Override
        public void read(MemorySegment seg, long off, Vector2Wide dst) {
            dst.X = BepuSimd.loadFloat(seg, off);
            dst.Y = BepuSimd.loadFloat(seg, off + BepuSimd.VECTOR_BYTE_SIZE);
        }

        @Override
        public void write(MemorySegment seg, long off, Vector2Wide src) {
            BepuSimd.storeFloat(seg, off, src.X);
            BepuSimd.storeFloat(seg, off + BepuSimd.VECTOR_BYTE_SIZE, src.Y);
        }
    };

    /**
     * First component of the vector.
     */
    public FloatVector X = BepuSimd.FLOAT_ZERO;
    /**
     * Second component of the vector.
     */
    public FloatVector Y = BepuSimd.FLOAT_ZERO;

    public Vector2Wide() {
    }

    public Vector2Wide(FloatVector x, FloatVector y) {
        this.X = x;
        this.Y = y;
    }

    public static void Add(Vector2Wide a, Vector2Wide b, Vector2Wide result) {
        result.X = a.X.add(b.X);
        result.Y = a.Y.add(b.Y);
    }

    public static Vector2Wide Add(Vector2Wide a, Vector2Wide b) {
        return new Vector2Wide(a.X.add(b.X), a.Y.add(b.Y));
    }

    public static void Subtract(Vector2Wide a, Vector2Wide b, Vector2Wide result) {
        result.X = a.X.sub(b.X);
        result.Y = a.Y.sub(b.Y);
    }

    public static FloatVector Dot(Vector2Wide a, Vector2Wide b) {
        return a.X.mul(b.X).add(a.Y.mul(b.Y));
    }

    public static void Scale(Vector2Wide vector, FloatVector scalar, Vector2Wide result) {
        result.X = vector.X.mul(scalar);
        result.Y = vector.Y.mul(scalar);
    }

    public static void Negate(Vector2Wide v, Vector2Wide result) {
        result.X = v.X.neg();
        result.Y = v.Y.neg();
    }

    public static void ConditionallyNegate(IntVector shouldNegate, Vector2Wide v) {
        v.X = BepuSimd.conditionalSelect(shouldNegate, v.X.neg(), v.X);
        v.Y = BepuSimd.conditionalSelect(shouldNegate, v.Y.neg(), v.Y);
    }

    public static void ConditionallyNegate(IntVector shouldNegate, Vector2Wide v, Vector2Wide negated) {
        negated.X = BepuSimd.conditionalSelect(shouldNegate, v.X.neg(), v.X);
        negated.Y = BepuSimd.conditionalSelect(shouldNegate, v.Y.neg(), v.Y);
    }

    public static void ConditionalSelect(IntVector condition, Vector2Wide left, Vector2Wide right, Vector2Wide result) {
        result.X = BepuSimd.conditionalSelect(condition, left.X, right.X);
        result.Y = BepuSimd.conditionalSelect(condition, left.Y, right.Y);
    }

    public static FloatVector LengthSquared(Vector2Wide v) {
        return v.X.mul(v.X).add(v.Y.mul(v.Y));
    }

    public static FloatVector Length(Vector2Wide v) {
        return LengthSquared(v).sqrt();
    }

    public static FloatVector PerpDot(Vector2Wide a, Vector2Wide b) {
        return a.Y.mul(b.X).sub(a.X.mul(b.Y));
    }

    public static void Broadcast(Vector2 source, Vector2Wide broadcasted) {
        broadcasted.X = BepuSimd.broadcast(source.X);
        broadcasted.Y = BepuSimd.broadcast(source.Y);
    }

    public static void ReadFirst(Vector2Wide source, Vector2 target) {
        target.X = source.X.lane(0);
        target.Y = source.Y.lane(0);
    }

    public static void ReadSlot(Vector2Wide wide, int slotIndex, Vector2 narrow) {
        narrow.X = wide.X.lane(slotIndex);
        narrow.Y = wide.Y.lane(slotIndex);
    }

    public static void WriteFirst(Vector2 source, Vector2Wide targetSlot) {
        targetSlot.X = targetSlot.X.withLane(0, source.X);
        targetSlot.Y = targetSlot.Y.withLane(0, source.Y);
    }

    public static void WriteSlot(Vector2 source, int slotIndex, Vector2Wide target) {
        target.X = target.X.withLane(slotIndex, source.X);
        target.Y = target.Y.withLane(slotIndex, source.Y);
    }

    public void copyFrom(Vector2Wide other) {
        this.X = other.X;
        this.Y = other.Y;
    }

    @Override
    public String toString() {
        return "<" + X + ", " + Y + ">";
    }
}
