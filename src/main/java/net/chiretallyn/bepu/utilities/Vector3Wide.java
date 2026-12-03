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
 * Three dimensional vector with {@link BepuSimd#VECTOR_WIDTH} SIMD lanes backed by Java Vector API {@link FloatVector}.
 * <p>Source: {@code BepuUtilities/Vector3Wide.cs}</p>
 */
public final class Vector3Wide {

    public static final UnmanagedCodec<Vector3Wide> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BepuSimd.VECTOR_BYTE_SIZE * 3;
        }

        @Override
        public int alignment() {
            return BepuSimd.VECTOR_BYTE_SIZE;
        }

        @Override
        public Vector3Wide create() {
            return new Vector3Wide();
        }

        @Override
        public void read(MemorySegment seg, long off, Vector3Wide dst) {
            long s = BepuSimd.VECTOR_BYTE_SIZE;
            dst.X = BepuSimd.loadFloat(seg, off);
            dst.Y = BepuSimd.loadFloat(seg, off + s);
            dst.Z = BepuSimd.loadFloat(seg, off + s * 2L);
        }

        @Override
        public void write(MemorySegment seg, long off, Vector3Wide src) {
            long s = BepuSimd.VECTOR_BYTE_SIZE;
            BepuSimd.storeFloat(seg, off, src.X);
            BepuSimd.storeFloat(seg, off + s, src.Y);
            BepuSimd.storeFloat(seg, off + s * 2L, src.Z);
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
    /**
     * Third component of the vector.
     */
    public FloatVector Z = BepuSimd.FLOAT_ZERO;

    public Vector3Wide() {
    }

    public Vector3Wide(FloatVector s) {
        this.X = s;
        this.Y = s;
        this.Z = s;
    }

    public Vector3Wide(FloatVector x, FloatVector y, FloatVector z) {
        this.X = x;
        this.Y = y;
        this.Z = z;
    }

    public static void Add(Vector3Wide a, Vector3Wide b, Vector3Wide result) {
        result.X = a.X.add(b.X);
        result.Y = a.Y.add(b.Y);
        result.Z = a.Z.add(b.Z);
    }

    public static void Add(Vector3Wide v, FloatVector s, Vector3Wide result) {
        result.X = v.X.add(s);
        result.Y = v.Y.add(s);
        result.Z = v.Z.add(s);
    }

    public static Vector3Wide Add(Vector3Wide a, Vector3Wide b) {
        return new Vector3Wide(a.X.add(b.X), a.Y.add(b.Y), a.Z.add(b.Z));
    }

    public static void Subtract(Vector3Wide a, Vector3Wide b, Vector3Wide result) {
        result.X = a.X.sub(b.X);
        result.Y = a.Y.sub(b.Y);
        result.Z = a.Z.sub(b.Z);
    }

    public static void Subtract(Vector3Wide v, FloatVector s, Vector3Wide result) {
        result.X = v.X.sub(s);
        result.Y = v.Y.sub(s);
        result.Z = v.Z.sub(s);
    }

    public static void Subtract(FloatVector s, Vector3Wide v, Vector3Wide result) {
        result.X = s.sub(v.X);
        result.Y = s.sub(v.Y);
        result.Z = s.sub(v.Z);
    }

    public static Vector3Wide Subtract(Vector3Wide a, Vector3Wide b) {
        return new Vector3Wide(a.X.sub(b.X), a.Y.sub(b.Y), a.Z.sub(b.Z));
    }

    public static FloatVector Dot(Vector3Wide a, Vector3Wide b) {
        return a.X.mul(b.X).add(a.Y.mul(b.Y)).add(a.Z.mul(b.Z));
    }

    public static void Min(FloatVector s, Vector3Wide v, Vector3Wide result) {
        result.X = s.min(v.X);
        result.Y = s.min(v.Y);
        result.Z = s.min(v.Z);
    }

    public static void Min(Vector3Wide a, Vector3Wide b, Vector3Wide result) {
        result.X = a.X.min(b.X);
        result.Y = a.Y.min(b.Y);
        result.Z = a.Z.min(b.Z);
    }

    public static void Max(FloatVector s, Vector3Wide v, Vector3Wide result) {
        result.X = s.max(v.X);
        result.Y = s.max(v.Y);
        result.Z = s.max(v.Z);
    }

    public static void Max(Vector3Wide a, Vector3Wide b, Vector3Wide result) {
        result.X = a.X.max(b.X);
        result.Y = a.Y.max(b.Y);
        result.Z = a.Z.max(b.Z);
    }

    public static void Scale(Vector3Wide vector, FloatVector scalar, Vector3Wide result) {
        result.X = vector.X.mul(scalar);
        result.Y = vector.Y.mul(scalar);
        result.Z = vector.Z.mul(scalar);
    }

    public static Vector3Wide Scale(Vector3Wide vector, FloatVector scalar) {
        return new Vector3Wide(vector.X.mul(scalar), vector.Y.mul(scalar), vector.Z.mul(scalar));
    }

    public static void Abs(Vector3Wide vector, Vector3Wide result) {
        result.X = vector.X.abs();
        result.Y = vector.Y.abs();
        result.Z = vector.Z.abs();
    }

    public static void Negate(Vector3Wide v, Vector3Wide result) {
        result.X = v.X.neg();
        result.Y = v.Y.neg();
        result.Z = v.Z.neg();
    }

    public static Vector3Wide NegateInPlace(Vector3Wide v) {
        v.X = v.X.neg();
        v.Y = v.Y.neg();
        v.Z = v.Z.neg();
        return v;
    }

    public static void ConditionallyNegate(IntVector shouldNegate, Vector3Wide v) {
        v.X = BepuSimd.conditionalSelect(shouldNegate, v.X.neg(), v.X);
        v.Y = BepuSimd.conditionalSelect(shouldNegate, v.Y.neg(), v.Y);
        v.Z = BepuSimd.conditionalSelect(shouldNegate, v.Z.neg(), v.Z);
    }

    public static void ConditionallyNegate(IntVector shouldNegate, Vector3Wide v, Vector3Wide negated) {
        negated.X = BepuSimd.conditionalSelect(shouldNegate, v.X.neg(), v.X);
        negated.Y = BepuSimd.conditionalSelect(shouldNegate, v.Y.neg(), v.Y);
        negated.Z = BepuSimd.conditionalSelect(shouldNegate, v.Z.neg(), v.Z);
    }

    /**
     * Cross product assuming result does not alias a or b.
     */
    public static void CrossWithoutOverlap(Vector3Wide a, Vector3Wide b, Vector3Wide result) {
        result.X = a.Y.mul(b.Z).sub(a.Z.mul(b.Y));
        result.Y = a.Z.mul(b.X).sub(a.X.mul(b.Z));
        result.Z = a.X.mul(b.Y).sub(a.Y.mul(b.X));
    }

    /**
     * Alias-safe cross product.
     */
    public static void Cross(Vector3Wide a, Vector3Wide b, Vector3Wide result) {
        FloatVector x = a.Y.mul(b.Z).sub(a.Z.mul(b.Y));
        FloatVector y = a.Z.mul(b.X).sub(a.X.mul(b.Z));
        FloatVector z = a.X.mul(b.Y).sub(a.Y.mul(b.X));
        result.X = x;
        result.Y = y;
        result.Z = z;
    }

    public static Vector3Wide Cross(Vector3Wide a, Vector3Wide b) {
        Vector3Wide r = new Vector3Wide();
        CrossWithoutOverlap(a, b, r);
        return r;
    }

    public static FloatVector LengthSquared(Vector3Wide v) {
        return v.X.mul(v.X).add(v.Y.mul(v.Y)).add(v.Z.mul(v.Z));
    }

    public static FloatVector Length(Vector3Wide v) {
        return LengthSquared(v).sqrt();
    }

    public static FloatVector Distance(Vector3Wide a, Vector3Wide b) {
        FloatVector x = b.X.sub(a.X), y = b.Y.sub(a.Y), z = b.Z.sub(a.Z);
        return x.mul(x).add(y.mul(y)).add(z.mul(z)).sqrt();
    }

    public static FloatVector DistanceSquared(Vector3Wide a, Vector3Wide b) {
        FloatVector x = b.X.sub(a.X), y = b.Y.sub(a.Y), z = b.Z.sub(a.Z);
        return x.mul(x).add(y.mul(y)).add(z.mul(z));
    }

    public static void Normalize(Vector3Wide v, Vector3Wide result) {
        FloatVector scale = BepuSimd.FLOAT_ONE.div(Length(v));
        Scale(v, scale, result);
    }

    public static Vector3Wide Normalize(Vector3Wide v) {
        Vector3Wide r = new Vector3Wide();
        Normalize(v, r);
        return r;
    }

    public static void ConditionalSelect(IntVector condition, Vector3Wide left, Vector3Wide right, Vector3Wide result) {
        result.X = BepuSimd.conditionalSelect(condition, left.X, right.X);
        result.Y = BepuSimd.conditionalSelect(condition, left.Y, right.Y);
        result.Z = BepuSimd.conditionalSelect(condition, left.Z, right.Z);
    }

    public static void Multiply(Vector3Wide a, Vector3Wide b, Vector3Wide result) {
        result.X = a.X.mul(b.X);
        result.Y = a.Y.mul(b.Y);
        result.Z = a.Z.mul(b.Z);
    }

    public static void ReadSlot(Vector3Wide wide, int slotIndex, Vector3 narrow) {
        narrow.X = wide.X.lane(slotIndex);
        narrow.Y = wide.Y.lane(slotIndex);
        narrow.Z = wide.Z.lane(slotIndex);
    }

    public static void ReadFirst(Vector3Wide source, Vector3 target) {
        target.X = source.X.lane(0);
        target.Y = source.Y.lane(0);
        target.Z = source.Z.lane(0);
    }

    public static void WriteFirst(Vector3 source, Vector3Wide targetSlot) {
        targetSlot.X = targetSlot.X.withLane(0, source.X);
        targetSlot.Y = targetSlot.Y.withLane(0, source.Y);
        targetSlot.Z = targetSlot.Z.withLane(0, source.Z);
    }

    public static void WriteSlot(Vector3 source, int slotIndex, Vector3Wide target) {
        target.X = target.X.withLane(slotIndex, source.X);
        target.Y = target.Y.withLane(slotIndex, source.Y);
        target.Z = target.Z.withLane(slotIndex, source.Z);
    }

    public static void Broadcast(Vector3 source, Vector3Wide broadcasted) {
        broadcasted.X = BepuSimd.broadcast(source.X);
        broadcasted.Y = BepuSimd.broadcast(source.Y);
        broadcasted.Z = BepuSimd.broadcast(source.Z);
    }

    public static Vector3Wide Broadcast(Vector3 source) {
        return new Vector3Wide(BepuSimd.broadcast(source.X), BepuSimd.broadcast(source.Y), BepuSimd.broadcast(source.Z));
    }

    public static void Rebroadcast(Vector3Wide source, int slotIndex, Vector3Wide broadcasted) {
        broadcasted.X = BepuSimd.broadcast(source.X.lane(slotIndex));
        broadcasted.Y = BepuSimd.broadcast(source.Y.lane(slotIndex));
        broadcasted.Z = BepuSimd.broadcast(source.Z.lane(slotIndex));
    }

    public static Vector3Wide Rebroadcast(Vector3Wide source, int slotIndex) {
        Vector3Wide r = new Vector3Wide();
        Rebroadcast(source, slotIndex, r);
        return r;
    }

    public static void CopySlot(Vector3Wide source, int sourceSlotIndex, Vector3Wide target, int targetSlotIndex) {
        target.X = target.X.withLane(targetSlotIndex, source.X.lane(sourceSlotIndex));
        target.Y = target.Y.withLane(targetSlotIndex, source.Y.lane(sourceSlotIndex));
        target.Z = target.Z.withLane(targetSlotIndex, source.Z.lane(sourceSlotIndex));
    }

    public void copyFrom(Vector3Wide other) {
        this.X = other.X;
        this.Y = other.Y;
        this.Z = other.Z;
    }

    public Vector3Wide copy() {
        return new Vector3Wide(X, Y, Z);
    }

    public void writeSlot(int slotIndex, Vector3 v) {
        this.X = this.X.withLane(slotIndex, v.X);
        this.Y = this.Y.withLane(slotIndex, v.Y);
        this.Z = this.Z.withLane(slotIndex, v.Z);
    }

    public FloatVector LengthSquared() {
        return X.mul(X).add(Y.mul(Y)).add(Z.mul(Z));
    }

    public FloatVector Length() {
        return LengthSquared().sqrt();
    }

    @Override
    public String toString() {
        return "<" + X + ", " + Y + ", " + Z + ">";
    }
}
