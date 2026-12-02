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

import net.chiretallyn.bepu.utilities.BoundingBox;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Child entry inside a 2-wide BVH {@link Node}.
 * <p>
 * Exact 32-byte native layout matching BEPUphysics v2:
 * {@code Min (Vector3 @ 0)}, {@code Index (int @ 12)}, {@code Max (Vector3 @ 16)}, {@code LeafCount (int @ 28)}.
 * </p>
 */
public final class NodeChild {

    /**
     * Byte size of a single {@link NodeChild} in native off-heap memory.
     */
    public static final int BYTE_SIZE = 32;

    /**
     * Byte offsets matching C# {@code [StructLayout(LayoutKind.Explicit)]}.
     */
    public static final long OFFSET_MIN_X = 0;
    public static final long OFFSET_MIN_Y = 4;
    public static final long OFFSET_MIN_Z = 8;
    public static final long OFFSET_INDEX = 12;
    public static final long OFFSET_MAX_X = 16;
    public static final long OFFSET_MAX_Y = 20;
    public static final long OFFSET_MAX_Z = 24;
    public static final long OFFSET_LEAF_COUNT = 28;

    /**
     * Unmanaged codec for storing {@link NodeChild} instances in native {@link net.chiretallyn.bepu.utilities.memory.Buffer}.
     */
    public static final UnmanagedCodec<NodeChild> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public NodeChild read(MemorySegment segment, long byteOffset) {
            NodeChild c = new NodeChild();
            readInto(segment, byteOffset, c);
            return c;
        }

        @Override
        public void write(MemorySegment segment, long byteOffset, NodeChild value) {
            if (value == null) {
                segment.asSlice(byteOffset, BYTE_SIZE).fill((byte) 0);
            } else {
                writeTo(segment, byteOffset, value);
            }
        }
    };

    public Vector3 Min;
    public int Index;
    public Vector3 Max;
    public int LeafCount;

    public NodeChild() {
        this.Min = new Vector3();
        this.Max = new Vector3();
    }

    public NodeChild(Vector3 min, int index, Vector3 max, int leafCount) {
        this.Min = new Vector3(min.X, min.Y, min.Z);
        this.Index = index;
        this.Max = new Vector3(max.X, max.Y, max.Z);
        this.LeafCount = leafCount;
    }

    public static void readInto(MemorySegment segment, long byteOffset, NodeChild dst) {
        dst.Min.X = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + OFFSET_MIN_X);
        dst.Min.Y = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + OFFSET_MIN_Y);
        dst.Min.Z = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + OFFSET_MIN_Z);
        dst.Index = segment.get(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_INDEX);
        dst.Max.X = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + OFFSET_MAX_X);
        dst.Max.Y = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + OFFSET_MAX_Y);
        dst.Max.Z = segment.get(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + OFFSET_MAX_Z);
        dst.LeafCount = segment.get(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_LEAF_COUNT);
    }

    public static void writeTo(MemorySegment segment, long byteOffset, NodeChild src) {
        segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + OFFSET_MIN_X, src.Min.X);
        segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + OFFSET_MIN_Y, src.Min.Y);
        segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + OFFSET_MIN_Z, src.Min.Z);
        segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_INDEX, src.Index);
        segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + OFFSET_MAX_X, src.Max.X);
        segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + OFFSET_MAX_Y, src.Max.Y);
        segment.set(ValueLayout.JAVA_FLOAT_UNALIGNED, byteOffset + OFFSET_MAX_Z, src.Max.Z);
        segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset + OFFSET_LEAF_COUNT, src.LeafCount);
    }

    public static boolean intersects(NodeChild a, NodeChild b) {
        return a.Max.X >= b.Min.X && a.Min.X <= b.Max.X
                && a.Max.Y >= b.Min.Y && a.Min.Y <= b.Max.Y
                && a.Max.Z >= b.Min.Z && a.Min.Z <= b.Max.Z;
    }

    public static boolean intersects(NodeChild a, BoundingBox b) {
        return a.Max.X >= b.Min().X && a.Min.X <= b.Max().X
                && a.Max.Y >= b.Min().Y && a.Min.Y <= b.Max().Y
                && a.Max.Z >= b.Min().Z && a.Min.Z <= b.Max().Z;
    }

    public static boolean intersectsSegment(MemorySegment segA, long offA, MemorySegment segB, long offB) {
        float aMaxX = segA.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + OFFSET_MAX_X);
        float bMinX = segB.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + OFFSET_MIN_X);
        if (aMaxX < bMinX) return false;
        float aMinX = segA.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + OFFSET_MIN_X);
        float bMaxX = segB.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + OFFSET_MAX_X);
        if (aMinX > bMaxX) return false;

        float aMaxY = segA.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + OFFSET_MAX_Y);
        float bMinY = segB.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + OFFSET_MIN_Y);
        if (aMaxY < bMinY) return false;
        float aMinY = segA.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + OFFSET_MIN_Y);
        float bMaxY = segB.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + OFFSET_MAX_Y);
        if (aMinY > bMaxY) return false;

        float aMaxZ = segA.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + OFFSET_MAX_Z);
        float bMinZ = segB.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + OFFSET_MIN_Z);
        if (aMaxZ < bMinZ) return false;
        float aMinZ = segA.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + OFFSET_MIN_Z);
        float bMaxZ = segB.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + OFFSET_MAX_Z);
        return aMinZ <= bMaxZ;
    }

    public static boolean intersectsSegmentWithBox(MemorySegment seg, long off, BoundingBox box) {
        float aMaxX = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + OFFSET_MAX_X);
        if (aMaxX < box.Min().X) return false;
        float aMinX = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + OFFSET_MIN_X);
        if (aMinX > box.Max().X) return false;
        float aMaxY = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + OFFSET_MAX_Y);
        if (aMaxY < box.Min().Y) return false;
        float aMinY = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + OFFSET_MIN_Y);
        if (aMinY > box.Max().Y) return false;
        float aMaxZ = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + OFFSET_MAX_Z);
        if (aMaxZ < box.Min().Z) return false;
        float aMinZ = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + OFFSET_MIN_Z);
        return aMinZ <= box.Max().Z;
    }

    public static void createMerged(NodeChild a, NodeChild b, NodeChild out) {
        out.Min.X = Math.min(a.Min.X, b.Min.X);
        out.Min.Y = Math.min(a.Min.Y, b.Min.Y);
        out.Min.Z = Math.min(a.Min.Z, b.Min.Z);
        out.Max.X = Math.max(a.Max.X, b.Max.X);
        out.Max.Y = Math.max(a.Max.Y, b.Max.Y);
        out.Max.Z = Math.max(a.Max.Z, b.Max.Z);
    }

    public static void createMerged(BoundingBox.BoundingBox4 a, NodeChild b, BoundingBox.BoundingBox4 out) {
        out.Min.X = Math.min(a.Min.X, b.Min.X);
        out.Min.Y = Math.min(a.Min.Y, b.Min.Y);
        out.Min.Z = Math.min(a.Min.Z, b.Min.Z);
        out.Min.W = 0f;
        out.Max.X = Math.max(a.Max.X, b.Max.X);
        out.Max.Y = Math.max(a.Max.Y, b.Max.Y);
        out.Max.Z = Math.max(a.Max.Z, b.Max.Z);
        out.Max.W = 0f;
    }

    public NodeChild copy() {
        return new NodeChild(Min, Index, Max, LeafCount);
    }

    public void setFrom(NodeChild other) {
        this.Min.X = other.Min.X;
        this.Min.Y = other.Min.Y;
        this.Min.Z = other.Min.Z;
        this.Index = other.Index;
        this.Max.X = other.Max.X;
        this.Max.Y = other.Max.Y;
        this.Max.Z = other.Max.Z;
        this.LeafCount = other.LeafCount;
    }

    public void setBounds(BoundingBox bounds) {
        this.Min.X = bounds.Min().X;
        this.Min.Y = bounds.Min().Y;
        this.Min.Z = bounds.Min().Z;
        this.Max.X = bounds.Max().X;
        this.Max.Y = bounds.Max().Y;
        this.Max.Z = bounds.Max().Z;
    }

    public void setBounds(BoundingBox.BoundingBox4 bounds) {
        this.Min.X = bounds.Min.X;
        this.Min.Y = bounds.Min.Y;
        this.Min.Z = bounds.Min.Z;
        this.Max.X = bounds.Max.X;
        this.Max.Y = bounds.Max.Y;
        this.Max.Z = bounds.Max.Z;
    }

    public BoundingBox.BoundingBox4 toBoundingBox4() {
        return new BoundingBox.BoundingBox4(Min.X, Min.Y, Min.Z, Max.X, Max.Y, Max.Z);
    }
}
