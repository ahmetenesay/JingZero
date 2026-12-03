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
package net.chiretallyn.bepu.physics;

import jdk.incubator.vector.FloatVector;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Symmetric3x3;
import net.chiretallyn.bepu.utilities.Symmetric3x3Wide;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Stores the inverse inertia tensor and inverse mass for a body (32-byte native layout).
 */
public final class BodyInertia {

    public static final int BYTE_SIZE = 32;
    public static final UnmanagedCodec<BodyInertia> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public BodyInertia read(MemorySegment seg, long off) {
            BodyInertia bi = new BodyInertia();
            readInto(seg, off, bi);
            return bi;
        }

        @Override
        public void write(MemorySegment seg, long off, BodyInertia v) {
            if (v == null) seg.asSlice(off, BYTE_SIZE).fill((byte) 0);
            else writeTo(seg, off, v);
        }
    };

    /**
     * Inverse of the body's inertia tensor.
     */
    public Symmetric3x3 InverseInertiaTensor;
    /**
     * Inverse of the body's mass.
     */
    public float InverseMass;

    public BodyInertia() {
        this.InverseInertiaTensor = new Symmetric3x3();
        this.InverseMass = 0f;
    }

    public BodyInertia(Symmetric3x3 inverseInertiaTensor, float inverseMass) {
        this.InverseInertiaTensor = inverseInertiaTensor.copy();
        this.InverseMass = inverseMass;
    }

    public static void readInto(MemorySegment seg, long off, BodyInertia dst) {
        dst.InverseInertiaTensor.XX = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off);
        dst.InverseInertiaTensor.YX = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4);
        dst.InverseInertiaTensor.YY = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8);
        dst.InverseInertiaTensor.ZX = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12);
        dst.InverseInertiaTensor.ZY = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16);
        dst.InverseInertiaTensor.ZZ = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20);
        dst.InverseMass = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24);
    }

    public static void writeTo(MemorySegment seg, long off, BodyInertia src) {
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, src.InverseInertiaTensor.XX);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, src.InverseInertiaTensor.YX);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, src.InverseInertiaTensor.YY);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12, src.InverseInertiaTensor.ZX);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16, src.InverseInertiaTensor.ZY);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20, src.InverseInertiaTensor.ZZ);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24, src.InverseMass);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 28, 0f);
    }

    public BodyInertia copy() {
        return new BodyInertia(InverseInertiaTensor, InverseMass);
    }

    public void setFrom(BodyInertia other) {
        this.InverseInertiaTensor.setFrom(other.InverseInertiaTensor);
        this.InverseMass = other.InverseMass;
    }

    @Override
    public String toString() {
        return InverseMass + ", " + InverseInertiaTensor;
    }

    /**
     * Wide SIMD bundle of {@link BodyInertia}.
     */
    public static final class BodyInertiaWide {
        public Symmetric3x3Wide InverseInertiaTensor;
        public FloatVector InverseMass;

        public BodyInertiaWide() {
            this.InverseInertiaTensor = new Symmetric3x3Wide();
            this.InverseMass = BepuSimd.FLOAT_ZERO;
        }

        public static void WriteSlot(BodyInertia src, int slot, BodyInertiaWide dst) {
            Symmetric3x3Wide.WriteSlot(src.InverseInertiaTensor, slot, dst.InverseInertiaTensor);
            dst.InverseMass = dst.InverseMass.withLane(slot, src.InverseMass);
        }

        public static void ReadSlot(BodyInertiaWide src, int slot, BodyInertia dst) {
            Symmetric3x3Wide.ReadSlot(src.InverseInertiaTensor, slot, dst.InverseInertiaTensor);
            dst.InverseMass = src.InverseMass.lane(slot);
        }

        public static void Broadcast(BodyInertia src, BodyInertiaWide dst) {
            Symmetric3x3Wide.Broadcast(src.InverseInertiaTensor, dst.InverseInertiaTensor);
            dst.InverseMass = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, src.InverseMass);
        }
    }
}
