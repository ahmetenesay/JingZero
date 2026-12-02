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

import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Linear and angular velocity for a body (32-byte native layout).
 */
public final class BodyVelocity {

    public static final int BYTE_SIZE = 32;
    public static final UnmanagedCodec<BodyVelocity> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public BodyVelocity read(MemorySegment seg, long off) {
            BodyVelocity v = new BodyVelocity();
            readInto(seg, off, v);
            return v;
        }

        @Override
        public void write(MemorySegment seg, long off, BodyVelocity v) {
            if (v == null) seg.asSlice(off, BYTE_SIZE).fill((byte) 0);
            else writeTo(seg, off, v);
        }
    };

    /**
     * Linear velocity associated with the body.
     */
    public Vector3 Linear;
    /**
     * Angular velocity associated with the body.
     */
    public Vector3 Angular;

    public BodyVelocity() {
        this.Linear = new Vector3();
        this.Angular = new Vector3();
    }

    public BodyVelocity(Vector3 linear) {
        this.Linear = new Vector3(linear.X, linear.Y, linear.Z);
        this.Angular = new Vector3();
    }

    public BodyVelocity(Vector3 linear, Vector3 angular) {
        this.Linear = new Vector3(linear.X, linear.Y, linear.Z);
        this.Angular = new Vector3(angular.X, angular.Y, angular.Z);
    }

    public static void readInto(MemorySegment seg, long off, BodyVelocity dst) {
        dst.Linear.X = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off);
        dst.Linear.Y = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4);
        dst.Linear.Z = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8);
        dst.Angular.X = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16);
        dst.Angular.Y = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20);
        dst.Angular.Z = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24);
    }

    public static void writeTo(MemorySegment seg, long off, BodyVelocity src) {
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, src.Linear.X);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4, src.Linear.Y);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, src.Linear.Z);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12, 0f);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16, src.Angular.X);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20, src.Angular.Y);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24, src.Angular.Z);
        seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 28, 0f);
    }

    public BodyVelocity copy() {
        return new BodyVelocity(Linear, Angular);
    }

    public void setFrom(BodyVelocity other) {
        this.Linear.set(other.Linear);
        this.Angular.set(other.Angular);
    }

    @Override
    public String toString() {
        return Linear + ", " + Angular;
    }
}
