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

import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorOperators;

/**
 * Some helpers for indexing into SIMD vector bundles dynamically sized from {@link BepuSimd#FLOAT_SPECIES}.
 * <p>Source: {@code BepuUtilities/BundleIndexing.cs}</p>
 */
public final class BundleIndexing {

    /**
     * Number of lanes in a SIMD bundle ({@code FloatVector.SPECIES_PREFERRED.length()}).
     */
    public static final int VectorWidth = BepuSimd.VECTOR_WIDTH;

    /**
     * Gets the mask value such that {@code x & VectorMask} computes {@code x % VectorWidth}.
     */
    public static final int VectorMask = BepuSimd.VECTOR_MASK;

    /**
     * Gets the shift value such that {@code x >> VectorShift} divides {@code x} by {@code VectorWidth}.
     */
    public static final int VectorShift = BepuSimd.VECTOR_SHIFT;

    private BundleIndexing() {
    }

    /**
     * Computes the bundle index for a linear element index.
     */
    public static int GetBundleIndex(int linearIndex) {
        return linearIndex >> VectorShift;
    }

    /**
     * Computes the inner lane index for a linear element index.
     */
    public static int GetInnerIndex(int linearIndex) {
        return linearIndex & VectorMask;
    }

    /**
     * Computes both {@code bundleIndex} and {@code indexInBundle} into a 2-element int array.
     */
    public static void GetBundleIndices(int linearIndex, int[] outBundleAndInner) {
        outBundleAndInner[0] = linearIndex >> VectorShift;
        outBundleAndInner[1] = linearIndex & VectorMask;
    }

    /**
     * Computes the number of SIMD bundles required to hold {@code elementCount} elements.
     */
    public static int GetBundleCount(int elementCount) {
        return (elementCount + VectorMask) >> VectorShift;
    }

    /**
     * Creates a lane mask where lanes {@code >= countInBundle} are {@code -1} and earlier lanes are {@code 0}.
     */
    public static IntVector CreateTrailingMaskForCountInBundle(int countInBundle) {
        return BepuSimd.lessThanOrEqual(BepuSimd.broadcast(countInBundle), BepuSimd.LANE_INDICES);
    }

    /**
     * Creates a lane mask where lanes {@code < countInBundle} are {@code -1} and trailing lanes are {@code 0}.
     */
    public static IntVector CreateMaskForCountInBundle(int countInBundle) {
        return BepuSimd.greaterThan(BepuSimd.broadcast(countInBundle), BepuSimd.LANE_INDICES);
    }

    /**
     * Gets the first lane index where {@code v} has its sign bit set ({@code -1}), or {@code -1} if none.
     */
    public static int GetFirstSetLaneIndex(IntVector v) {
        long bits = v.compare(VectorOperators.LT, 0).toLong();
        return bits == 0L ? -1 : Long.numberOfTrailingZeros(bits);
    }

    /**
     * Gets the number of lanes that occur at or before the last set lane.
     * In other words, if the lanes in the vector are {@code (-1, 0, -1, 0)}, returns {@code 3}.
     *
     * @param v Vector to examine.
     * @return Number of lanes at or before the last set lane.
     */
    public static int GetLastSetLaneCount(IntVector v) {
        long bits = v.compare(VectorOperators.LT, 0).toLong();
        return bits == 0L ? 0 : 64 - Long.numberOfLeadingZeros(bits);
    }
}
