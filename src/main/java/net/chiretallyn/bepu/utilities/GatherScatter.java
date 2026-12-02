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

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * SIMD lane gather/scatter and bundle lane copy/clear utilities operating on {@link FloatVector},
 * {@link IntVector}, and off-heap Panama {@link MemorySegment} bundles.
 * <p>Source: {@code BepuUtilities/GatherScatter.cs}</p>
 */
public final class GatherScatter {

    private GatherScatter() {
    }

    /**
     * Gets the scalar float at lane {@code index} from a {@link FloatVector}.
     */
    public static float Get(FloatVector vector, int index) {
        return vector.lane(index);
    }

    /**
     * Gets the scalar int at lane {@code index} from an {@link IntVector}.
     */
    public static int Get(IntVector vector, int index) {
        return vector.lane(index);
    }

    /**
     * Returns a copy of {@code vector} with lane {@code index} set to {@code value}.
     */
    public static FloatVector Set(FloatVector vector, int index, float value) {
        return vector.withLane(index, value);
    }

    /**
     * Returns a copy of {@code vector} with lane {@code index} set to {@code value}.
     */
    public static IntVector Set(IntVector vector, int index, int value) {
        return vector.withLane(index, value);
    }

    /**
     * Gets lane 0 from a {@link FloatVector}.
     */
    public static float GetFirst(FloatVector vector) {
        return vector.lane(0);
    }

    /**
     * Gets lane 0 from an {@link IntVector}.
     */
    public static int GetFirst(IntVector vector) {
        return vector.lane(0);
    }

    /**
     * Copies a single SIMD lane from one contiguous off-heap bundle segment to another.
     *
     * @param sourceBundle     Source bundle segment.
     * @param sourceOffset     Byte offset of the source bundle.
     * @param sourceInnerIndex Lane index within the source bundle.
     * @param targetBundle     Target bundle segment.
     * @param targetOffset     Byte offset of the target bundle.
     * @param targetInnerIndex Lane index within the target bundle.
     * @param bundleByteSize   Total byte size of the bundle structure.
     */
    public static void CopyLane(
            MemorySegment sourceBundle, long sourceOffset, int sourceInnerIndex,
            MemorySegment targetBundle, long targetOffset, int targetInnerIndex,
            int bundleByteSize) {
        int vectorCount = bundleByteSize / BepuSimd.VECTOR_BYTE_SIZE;
        long stride = BepuSimd.VECTOR_BYTE_SIZE;
        long srcBase = sourceOffset + ((long) sourceInnerIndex << 2);
        long dstBase = targetOffset + ((long) targetInnerIndex << 2);
        for (int i = 0; i < vectorCount; ++i) {
            long delta = i * stride;
            int bits = sourceBundle.get(ValueLayout.JAVA_INT_UNALIGNED, srcBase + delta);
            targetBundle.set(ValueLayout.JAVA_INT_UNALIGNED, dstBase + delta, bits);
        }
    }

    /**
     * Clears a single SIMD lane across all vector fields of an off-heap bundle segment.
     *
     * @param bundle         Target bundle segment.
     * @param bundleOffset   Byte offset of the bundle.
     * @param innerIndex     Lane index to clear.
     * @param bundleByteSize Total byte size of the bundle structure.
     */
    public static void ClearLane(MemorySegment bundle, long bundleOffset, int innerIndex, int bundleByteSize) {
        int vectorCount = bundleByteSize / BepuSimd.VECTOR_BYTE_SIZE;
        long stride = BepuSimd.VECTOR_BYTE_SIZE;
        long laneBase = bundleOffset + ((long) innerIndex << 2);
        for (int i = 0; i < vectorCount; ++i) {
            bundle.set(ValueLayout.JAVA_INT_UNALIGNED, laneBase + i * stride, 0);
        }
    }
}
