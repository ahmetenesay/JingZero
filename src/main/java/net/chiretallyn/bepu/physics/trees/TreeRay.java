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
 * Ray representation designed for quicker intersection against axis aligned bounding boxes.
 */
public final class TreeRay {

    /**
     * Byte size of {@link TreeRay} in native memory (28 bytes).
     */
    public static final int BYTE_SIZE = 28;
    public static final long OFFSET_ORIGIN_OVER_DIR = 0;
    public static final long OFFSET_MAXIMUM_T = 12;
    public static final long OFFSET_INVERSE_DIR = 16;

    public static final UnmanagedCodec<TreeRay> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public TreeRay read(MemorySegment segment, long byteOffset) {
            TreeRay r = new TreeRay();
            r.OriginOverDirection.X = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset);
            r.OriginOverDirection.Y = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4);
            r.OriginOverDirection.Z = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 8);
            r.MaximumT = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 12);
            r.InverseDirection.X = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 16);
            r.InverseDirection.Y = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 20);
            r.InverseDirection.Z = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 24);
            return r;
        }

        @Override
        public void write(MemorySegment segment, long byteOffset, TreeRay value) {
            if (value == null) {
                segment.asSlice(byteOffset, BYTE_SIZE).fill((byte) 0);
                return;
            }
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset, value.OriginOverDirection.X);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 4, value.OriginOverDirection.Y);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 8, value.OriginOverDirection.Z);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 12, value.MaximumT);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 16, value.InverseDirection.X);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 20, value.InverseDirection.Y);
            segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + 24, value.InverseDirection.Z);
        }
    };

    public Vector3 OriginOverDirection;
    public float MaximumT;
    public Vector3 InverseDirection;

    public TreeRay() {
        this.OriginOverDirection = new Vector3();
        this.InverseDirection = new Vector3();
    }

    /**
     * Populates a {@link TreeRay} from origin, direction, and maximum parametric distance.
     */
    public static void CreateFrom(Vector3 origin, Vector3 direction, float maximumT, TreeRay treeRay) {
        float invX = (direction.X < 0f ? -1f : 1f) / Math.max(1e-15f, Math.abs(direction.X));
        float invY = (direction.Y < 0f ? -1f : 1f) / Math.max(1e-15f, Math.abs(direction.Y));
        float invZ = (direction.Z < 0f ? -1f : 1f) / Math.max(1e-15f, Math.abs(direction.Z));
        treeRay.InverseDirection.X = invX;
        treeRay.InverseDirection.Y = invY;
        treeRay.InverseDirection.Z = invZ;
        treeRay.MaximumT = maximumT;
        treeRay.OriginOverDirection.X = origin.X * invX;
        treeRay.OriginOverDirection.Y = origin.Y * invY;
        treeRay.OriginOverDirection.Z = origin.Z * invZ;
    }

    /**
     * Populates both {@link RayData} and {@link TreeRay} from origin, direction, maximumT, and ray id.
     */
    public static void CreateFrom(Vector3 origin, Vector3 direction, float maximumT, int id, RayData rayData, TreeRay treeRay) {
        rayData.Origin.X = origin.X;
        rayData.Origin.Y = origin.Y;
        rayData.Origin.Z = origin.Z;
        rayData.Id = id;
        rayData.Direction.X = direction.X;
        rayData.Direction.Y = direction.Y;
        rayData.Direction.Z = direction.Z;
        CreateFrom(origin, direction, maximumT, treeRay);
    }
}
