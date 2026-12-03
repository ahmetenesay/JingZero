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
 * Provides simple axis-aligned bounding box functionality (and {@link BoundingBox4} 32-byte padded layout).
 * <p>Source: {@code BepuUtilities/BoundingBox.cs}</p>
 */
public final class BoundingBox {

    /**
     * Location with the lowest X, Y, and Z coordinates in the axis-aligned bounding box.
     */
    public Vector3 Min;

    /**
     * Location with the highest X, Y, and Z coordinates in the axis-aligned bounding box.
     */
    public Vector3 Max;

    /**
     * 32-byte unmanaged codec matching C# {@code [StructLayout(LayoutKind.Explicit, Size = 32)]} (Min at 0, Max at 16).
     */
    public static final UnmanagedCodec<BoundingBox> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 32;
        }

        @Override
        public int alignment() {
            return 16;
        }

        @Override
        public BoundingBox create() {
            return new BoundingBox();
        }

        @Override
        public void read(MemorySegment seg, long off, BoundingBox dst) {
            Vector3.CODEC.read(seg, off, dst.Min);
            Vector3.CODEC.read(seg, off + 16L, dst.Max);
        }

        @Override
        public void write(MemorySegment seg, long off, BoundingBox src) {
            Vector3.CODEC.write(seg, off, src.Min);
            Vector3.CODEC.write(seg, off + 16L, src.Max);
        }
    };

    public BoundingBox() {
        this.Min = new Vector3();
        this.Max = new Vector3();
    }

    /**
     * Constructs a bounding box from the specified minimum and maximum.
     *
     * @param Min Location with the lowest X, Y, and Z coordinates.
     * @param Max Location with the highest X, Y, and Z coordinates.
     */
    public BoundingBox(Vector3 Min, Vector3 Max) {
        this.Min = new Vector3(Min);
        this.Max = new Vector3(Max);
    }

    public Vector3 Min() {
        return Min;
    }

    public Vector3 Max() {
        return Max;
    }

    /**
     * Determines if a bounding box intersects another bounding box.
     */
    public static boolean Intersects(BoundingBox a, BoundingBox b) {
        return Intersects(a.Min, a.Max, b.Min, b.Max);
    }

    /**
     * Determines if a bounding box intersects another bounding box.
     */
    public static boolean Intersects(Vector3 minA, Vector3 maxA, Vector3 minB, Vector3 maxB) {
        return maxA.X >= minB.X & maxA.Y >= minB.Y & maxA.Z >= minB.Z
                & maxB.X >= minA.X & maxB.Y >= minA.Y & maxB.Z >= minA.Z;
    }

    /**
     * Direct off-heap intersection check between two 32-byte AABB layouts in unmanaged memory.
     */
    public static boolean IntersectsUnsafe(MemorySegment segA, long offA, MemorySegment segB, long offB) {
        float aMinX = segA.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA);
        float aMinY = segA.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + 4L);
        float aMinZ = segA.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + 8L);
        float aMaxX = segA.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + 16L);
        float aMaxY = segA.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + 20L);
        float aMaxZ = segA.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + 24L);

        float bMinX = segB.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB);
        float bMinY = segB.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + 4L);
        float bMinZ = segB.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + 8L);
        float bMaxX = segB.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + 16L);
        float bMaxY = segB.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + 20L);
        float bMaxZ = segB.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + 24L);

        return aMaxX >= bMinX & aMaxY >= bMinY & aMaxZ >= bMinZ
                & bMaxX >= aMinX & bMaxY >= aMinY & bMaxZ >= aMinZ;
    }

    /**
     * Computes the volume of the bounding box.
     */
    public static float ComputeVolume(BoundingBox box) {
        float dx = box.Max.X - box.Min.X;
        float dy = box.Max.Y - box.Min.Y;
        float dz = box.Max.Z - box.Min.Z;
        return dx * dy * dz;
    }

    /**
     * Computes a bounding box which contains two other bounding boxes.
     */
    public static void CreateMerged(Vector3 minA, Vector3 maxA, Vector3 minB, Vector3 maxB, Vector3 minOut, Vector3 maxOut) {
        Vector3.Min(minA, minB, minOut);
        Vector3.Max(maxA, maxB, maxOut);
    }

    /**
     * Computes a bounding box which contains two other bounding boxes.
     */
    public static void CreateMerged(BoundingBox a, BoundingBox b, BoundingBox merged) {
        CreateMerged(a.Min, a.Max, b.Min, b.Max, merged.Min, merged.Max);
    }

    /**
     * Creates the smallest possible bounding box that contains a list of points.
     */
    public static BoundingBox CreateFromPoints(Vector3[] points) {
        if (points == null || points.length == 0) {
            throw new IllegalArgumentException("Cannot construct a bounding box from an empty list.");
        }
        BoundingBox aabb = new BoundingBox(points[0], points[0]);
        for (int i = points.length - 1; i >= 1; --i) {
            Vector3.Min(points[i], aabb.Min, aabb.Min);
            Vector3.Max(points[i], aabb.Max, aabb.Max);
        }
        return aabb;
    }

    /**
     * Creates a bounding box from a bounding sphere.
     */
    public static void CreateFromSphere(BoundingSphere boundingSphere, BoundingBox boundingBox) {
        float r = boundingSphere.Radius;
        boundingBox.Min.set(boundingSphere.Center.X - r, boundingSphere.Center.Y - r, boundingSphere.Center.Z - r);
        boundingBox.Max.set(boundingSphere.Center.X + r, boundingSphere.Center.Y + r, boundingSphere.Center.Z + r);
    }

    public void copyFrom(BoundingBox other) {
        Min.copyFrom(other.Min);
        Max.copyFrom(other.Max);
    }

    /**
     * Determines if this bounding box intersects a bounding sphere.
     */
    public boolean Intersects(BoundingSphere boundingSphere) {
        float cx = Math.min(Math.max(boundingSphere.Center.X, Min.X), Max.X);
        float cy = Math.min(Math.max(boundingSphere.Center.Y, Min.Y), Max.Y);
        float cz = Math.min(Math.max(boundingSphere.Center.Z, Min.Z), Max.Z);
        float dx = boundingSphere.Center.X - cx;
        float dy = boundingSphere.Center.Y - cy;
        float dz = boundingSphere.Center.Z - cz;
        return dx * dx + dy * dy + dz * dz <= boundingSphere.Radius * boundingSphere.Radius;
    }

    /**
     * Determines containment state relative to another bounding box.
     */
    public ContainmentType Contains(BoundingBox boundingBox) {
        if (Max.X < boundingBox.Min.X || Min.X > boundingBox.Max.X
                || Max.Y < boundingBox.Min.Y || Min.Y > boundingBox.Max.Y
                || Max.Z < boundingBox.Min.Z || Min.Z > boundingBox.Max.Z) {
            return ContainmentType.Disjoint;
        }
        if (Min.X <= boundingBox.Min.X && Max.X >= boundingBox.Max.X
                && Min.Y <= boundingBox.Min.Y && Max.Y >= boundingBox.Max.Y
                && Min.Z <= boundingBox.Min.Z && Max.Z >= boundingBox.Max.Z) {
            return ContainmentType.Contains;
        }
        return ContainmentType.Intersects;
    }

    @Override
    public String toString() {
        return "(" + Min + ", " + Max + ")";
    }

    /**
     * Represents a bounding box as two {@link Vector4} values (32 bytes).
     */
    public static final class BoundingBox4 {
        public static final UnmanagedCodec<BoundingBox4> CODEC = new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return 32;
            }

            @Override
            public int alignment() {
                return 16;
            }

            @Override
            public BoundingBox4 create() {
                return new BoundingBox4();
            }

            @Override
            public void read(MemorySegment seg, long off, BoundingBox4 dst) {
                Vector4.CODEC.read(seg, off, dst.Min);
                Vector4.CODEC.read(seg, off + 16L, dst.Max);
            }

            @Override
            public void write(MemorySegment seg, long off, BoundingBox4 src) {
                Vector4.CODEC.write(seg, off, src.Min);
                Vector4.CODEC.write(seg, off + 16L, src.Max);
            }
        };

        public final Vector4 Min = new Vector4();
        public final Vector4 Max = new Vector4();

        public BoundingBox4() {
        }

        public BoundingBox4(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
            this.Min.set(minX, minY, minZ, 0f);
            this.Max.set(maxX, maxY, maxZ, 0f);
        }

        @Override
        public String toString() {
            return "(<" + Min.X + ", " + Min.Y + ", " + Min.Z + ">, <" + Max.X + ", " + Max.Y + ", " + Max.Z + ">)";
        }
    }
}
