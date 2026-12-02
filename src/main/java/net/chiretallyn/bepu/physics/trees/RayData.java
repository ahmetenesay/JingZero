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
package net.chiretallyn.bepu.physics.trees;

import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Original ray origin, direction, and identifier passed to ray leaf testers.
 */
public final class RayData {

    /**
     * Byte size of {@link RayData} in native memory (28 bytes).
     */
    public static final int BYTE_SIZE = 28;

    public static final UnmanagedCodec<RayData> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public RayData read(MemorySegment segment, long byteOffset) {
            RayData d = new RayData();
            d.Origin.X = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset);
            d.Origin.Y = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4);
            d.Origin.Z = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 8);
            d.Id = segment.get(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + 12);
            d.Direction.X = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 16);
            d.Direction.Y = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 20);
            d.Direction.Z = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 24);
            return d;
        }

        @Override
        public void write(MemorySegment segment, long byteOffset, RayData value) {
            if (value == null) {
                segment.asSlice(byteOffset, BYTE_SIZE).fill((byte) 0);
                return;
            }
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset, value.Origin.X);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4, value.Origin.Y);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 8, value.Origin.Z);
            segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + 12, value.Id);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 16, value.Direction.X);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 20, value.Direction.Y);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 24, value.Direction.Z);
        }
    };

    public Vector3 Origin;
    public int Id;
    public Vector3 Direction;

    public RayData() {
        this.Origin = new Vector3();
        this.Direction = new Vector3();
    }

    public RayData(Vector3 origin, int id, Vector3 direction) {
        this.Origin = new Vector3(origin.X, origin.Y, origin.Z);
        this.Id = id;
        this.Direction = new Vector3(direction.X, direction.Y, direction.Z);
    }
}
