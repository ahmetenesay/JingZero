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
package net.chiretallyn.bepu.physics.constraints;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.ConstraintHandle;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;

/**
 * Stores the raw AOSOA formatted off-heap data associated with constraints in a type batch,
 * along with zero-allocation Panama {@link MemorySegment} vector/lane access helpers.
 * <p>Source: {@code BepuPhysics/Constraints/TypeBatch.cs}</p>
 */
public final class TypeBatch {
    public Buffer<Byte> BodyReferences = new Buffer<>(UnmanagedCodec.BYTE);
    public Buffer<Byte> PrestepData = new Buffer<>(UnmanagedCodec.BYTE);
    public Buffer<Byte> AccumulatedImpulses = new Buffer<>(UnmanagedCodec.BYTE);
    public Buffer<ConstraintHandle> IndexToHandle = new Buffer<>(ConstraintHandle.CODEC);
    public int ConstraintCount;
    public int TypeId;

    public static long vectorByteSize() {
        return (long) BepuSimd.VECTOR_WIDTH * 4L;
    }

    public static long bundleOffset(int bundleIndex, int vectorsPerBundle) {
        return (long) bundleIndex * vectorsPerBundle * BepuSimd.VECTOR_WIDTH * 4L;
    }

    // =========================================================================
    // Direct Panama MemorySegment AOSOA Bundle / Lane Helpers
    // =========================================================================

    public static float readLaneFloat(MemorySegment seg, long bundleBase, int vecSlot, int innerIndex) {
        return seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, bundleBase + ((long) vecSlot * BepuSimd.VECTOR_WIDTH + innerIndex) * 4L);
    }

    public static void writeLaneFloat(MemorySegment seg, long bundleBase, int vecSlot, int innerIndex, float value) {
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, bundleBase + ((long) vecSlot * BepuSimd.VECTOR_WIDTH + innerIndex) * 4L, value);
    }

    public static Vector3 readLaneVector3(MemorySegment seg, long bundleBase, int startVecSlot, int innerIndex) {
        return new Vector3(
                readLaneFloat(seg, bundleBase, startVecSlot, innerIndex),
                readLaneFloat(seg, bundleBase, startVecSlot + 1, innerIndex),
                readLaneFloat(seg, bundleBase, startVecSlot + 2, innerIndex));
    }

    public static void writeLaneVector3(MemorySegment seg, long bundleBase, int startVecSlot, int innerIndex, Vector3 v) {
        writeLaneFloat(seg, bundleBase, startVecSlot, innerIndex, v.X);
        writeLaneFloat(seg, bundleBase, startVecSlot + 1, innerIndex, v.Y);
        writeLaneFloat(seg, bundleBase, startVecSlot + 2, innerIndex, v.Z);
    }

    public static Quaternion readLaneQuaternion(MemorySegment seg, long bundleBase, int startVecSlot, int innerIndex) {
        return new Quaternion(
                readLaneFloat(seg, bundleBase, startVecSlot, innerIndex),
                readLaneFloat(seg, bundleBase, startVecSlot + 1, innerIndex),
                readLaneFloat(seg, bundleBase, startVecSlot + 2, innerIndex),
                readLaneFloat(seg, bundleBase, startVecSlot + 3, innerIndex));
    }

    public static void writeLaneQuaternion(MemorySegment seg, long bundleBase, int startVecSlot, int innerIndex, Quaternion q) {
        writeLaneFloat(seg, bundleBase, startVecSlot, innerIndex, q.X);
        writeLaneFloat(seg, bundleBase, startVecSlot + 1, innerIndex, q.Y);
        writeLaneFloat(seg, bundleBase, startVecSlot + 2, innerIndex, q.Z);
        writeLaneFloat(seg, bundleBase, startVecSlot + 3, innerIndex, q.W);
    }

    public static SpringSettings readLaneSpring(MemorySegment seg, long bundleBase, int startVecSlot, int innerIndex) {
        return SpringSettings.fromRaw(
                readLaneFloat(seg, bundleBase, startVecSlot, innerIndex),
                readLaneFloat(seg, bundleBase, startVecSlot + 1, innerIndex));
    }

    public static void writeLaneSpring(MemorySegment seg, long bundleBase, int startVecSlot, int innerIndex, SpringSettings s) {
        writeLaneFloat(seg, bundleBase, startVecSlot, innerIndex, s.AngularFrequency);
        writeLaneFloat(seg, bundleBase, startVecSlot + 1, innerIndex, s.TwiceDampingRatio);
    }

    public static MotorSettings readLaneMotor(MemorySegment seg, long bundleBase, int startVecSlot, int innerIndex) {
        return MotorSettings.fromRaw(
                readLaneFloat(seg, bundleBase, startVecSlot, innerIndex),
                readLaneFloat(seg, bundleBase, startVecSlot + 1, innerIndex));
    }

    public static void writeLaneMotor(MemorySegment seg, long bundleBase, int startVecSlot, int innerIndex, MotorSettings m) {
        writeLaneFloat(seg, bundleBase, startVecSlot, innerIndex, m.MaximumForce);
        writeLaneFloat(seg, bundleBase, startVecSlot + 1, innerIndex, m.Damping);
    }

    public static ServoSettings readLaneServo(MemorySegment seg, long bundleBase, int startVecSlot, int innerIndex) {
        return new ServoSettings(
                readLaneFloat(seg, bundleBase, startVecSlot, innerIndex),
                readLaneFloat(seg, bundleBase, startVecSlot + 1, innerIndex),
                readLaneFloat(seg, bundleBase, startVecSlot + 2, innerIndex));
    }

    public static void writeLaneServo(MemorySegment seg, long bundleBase, int startVecSlot, int innerIndex, ServoSettings s) {
        writeLaneFloat(seg, bundleBase, startVecSlot, innerIndex, s.MaximumSpeed);
        writeLaneFloat(seg, bundleBase, startVecSlot + 1, innerIndex, s.BaseSpeed);
        writeLaneFloat(seg, bundleBase, startVecSlot + 2, innerIndex, s.MaximumForce);
    }

    public static FloatVector readFloatVector(MemorySegment seg, long bundleBase, int vecSlot) {
        return FloatVector.fromMemorySegment(BepuSimd.FLOAT_SPECIES, seg,
                bundleBase + (long) vecSlot * BepuSimd.VECTOR_WIDTH * 4L, ByteOrder.nativeOrder());
    }

    public static void writeFloatVector(MemorySegment seg, long bundleBase, int vecSlot, FloatVector v) {
        v.intoMemorySegment(seg, bundleBase + (long) vecSlot * BepuSimd.VECTOR_WIDTH * 4L, ByteOrder.nativeOrder());
    }

    public static IntVector readIntVector(MemorySegment seg, long bundleBase, int vecSlot) {
        return IntVector.fromMemorySegment(BepuSimd.INT_SPECIES, seg,
                bundleBase + (long) vecSlot * BepuSimd.VECTOR_WIDTH * 4L, ByteOrder.nativeOrder());
    }

    public static void writeIntVector(MemorySegment seg, long bundleBase, int vecSlot, IntVector v) {
        v.intoMemorySegment(seg, bundleBase + (long) vecSlot * BepuSimd.VECTOR_WIDTH * 4L, ByteOrder.nativeOrder());
    }

    public static Vector2Wide readVector2Wide(MemorySegment seg, long bundleBase, int startVecSlot) {
        Vector2Wide v = new Vector2Wide();
        v.X = readFloatVector(seg, bundleBase, startVecSlot);
        v.Y = readFloatVector(seg, bundleBase, startVecSlot + 1);
        return v;
    }

    public static void writeVector2Wide(MemorySegment seg, long bundleBase, int startVecSlot, Vector2Wide v) {
        writeFloatVector(seg, bundleBase, startVecSlot, v.X);
        writeFloatVector(seg, bundleBase, startVecSlot + 1, v.Y);
    }

    public static Vector3Wide readVector3Wide(MemorySegment seg, long bundleBase, int startVecSlot) {
        Vector3Wide v = new Vector3Wide();
        v.X = readFloatVector(seg, bundleBase, startVecSlot);
        v.Y = readFloatVector(seg, bundleBase, startVecSlot + 1);
        v.Z = readFloatVector(seg, bundleBase, startVecSlot + 2);
        return v;
    }

    public static void writeVector3Wide(MemorySegment seg, long bundleBase, int startVecSlot, Vector3Wide v) {
        writeFloatVector(seg, bundleBase, startVecSlot, v.X);
        writeFloatVector(seg, bundleBase, startVecSlot + 1, v.Y);
        writeFloatVector(seg, bundleBase, startVecSlot + 2, v.Z);
    }

    public static QuaternionWide readQuaternionWide(MemorySegment seg, long bundleBase, int startVecSlot) {
        QuaternionWide q = new QuaternionWide();
        q.X = readFloatVector(seg, bundleBase, startVecSlot);
        q.Y = readFloatVector(seg, bundleBase, startVecSlot + 1);
        q.Z = readFloatVector(seg, bundleBase, startVecSlot + 2);
        q.W = readFloatVector(seg, bundleBase, startVecSlot + 3);
        return q;
    }

    public static SpringSettings.SpringSettingsWide readSpringWide(MemorySegment seg, long bundleBase, int startVecSlot) {
        SpringSettings.SpringSettingsWide s = new SpringSettings.SpringSettingsWide();
        s.AngularFrequency = readFloatVector(seg, bundleBase, startVecSlot);
        s.TwiceDampingRatio = readFloatVector(seg, bundleBase, startVecSlot + 1);
        return s;
    }

    public static MotorSettings.MotorSettingsWide readMotorWide(MemorySegment seg, long bundleBase, int startVecSlot) {
        MotorSettings.MotorSettingsWide m = new MotorSettings.MotorSettingsWide();
        m.MaximumForce = readFloatVector(seg, bundleBase, startVecSlot);
        m.Damping = readFloatVector(seg, bundleBase, startVecSlot + 1);
        return m;
    }

    public static ServoSettings.ServoSettingsWide readServoWide(MemorySegment seg, long bundleBase, int startVecSlot) {
        ServoSettings.ServoSettingsWide s = new ServoSettings.ServoSettingsWide();
        s.MaximumSpeed = readFloatVector(seg, bundleBase, startVecSlot);
        s.BaseSpeed = readFloatVector(seg, bundleBase, startVecSlot + 1);
        s.MaximumForce = readFloatVector(seg, bundleBase, startVecSlot + 2);
        return s;
    }

    /**
     * Gets the number of SIMD bundles occupied by {@link #ConstraintCount} constraints.
     */
    public int BundleCount() {
        return BundleIndexing.GetBundleCount(ConstraintCount);
    }

    /**
     * Releases all off-heap buffers owned by this type batch back to the pool.
     */
    public void Dispose(BufferPool pool) {
        if (BodyReferences.Allocated()) {
            pool.Return(BodyReferences);
            BodyReferences = new Buffer<>(UnmanagedCodec.BYTE);
        }
        if (PrestepData.Allocated()) {
            pool.Return(PrestepData);
            PrestepData = new Buffer<>(UnmanagedCodec.BYTE);
        }
        if (AccumulatedImpulses.Allocated()) {
            pool.Return(AccumulatedImpulses);
            AccumulatedImpulses = new Buffer<>(UnmanagedCodec.BYTE);
        }
        if (IndexToHandle.Allocated()) {
            pool.Return(IndexToHandle);
            IndexToHandle = new Buffer<>(ConstraintHandle.CODEC);
        }
        ConstraintCount = 0;
    }
}
