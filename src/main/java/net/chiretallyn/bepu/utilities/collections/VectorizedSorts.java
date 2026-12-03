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
package net.chiretallyn.bepu.utilities.collections;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.memory.Buffer;

/**
 * Specialized SIMD sorts implemented with Java 25 Vector API ({@link FloatVector}/{@link IntVector}).
 * <p>Source: {@code BepuUtilities/Collections/VectorizedSorts.cs}</p>
 */
public final class VectorizedSorts {

    private VectorizedSorts() {
    }

    /**
     * Computes the mapping from current index to ascending sorted index for all elements in {@code paddedKeys}.
     * The {@code paddedKeys} buffer is not mutated.
     *
     * @param paddedKeys          Padded keys to compute sorted indices for. Length must be a multiple of {@link BepuSimd#VECTOR_WIDTH}.
     * @param paddedTargetIndices Buffer filled with the target sorted index for each slot.
     * @param elementCount        Number of actual elements in {@code paddedKeys}.
     */
    public static void VectorCountingSort(Buffer<Float> paddedKeys, Buffer<Integer> paddedTargetIndices, int elementCount) {
        final int width = BepuSimd.VECTOR_WIDTH;
        assert paddedKeys.Length() == paddedTargetIndices.Length()
                && paddedKeys.Length() % width == 0
                && paddedKeys.Length() >= elementCount
                : "Keys and target indices must be pre-padded to a multiple of BepuSimd.VECTOR_WIDTH.";

        final IntVector indexOffsets = BepuSimd.LANE_INDICES;
        final IntVector oneMask = BepuSimd.INT_ONE;

        for (int i = 0; i < elementCount; i += width) {
            FloatVector values = BepuSimd.loadFloat(paddedKeys.Memory, (long) i << 2);
            IntVector counts = BepuSimd.INT_ZERO;

            // All indices strictly before the current bundle: <= breaks ties in favor of earlier index.
            for (int j = 0; j < i; ++j) {
                FloatVector testVector = BepuSimd.broadcast(paddedKeys.getFloat(j));
                IntVector slotPrecedesValue = BepuSimd.lessThanOrEqual(testVector, values);
                counts = counts.add(slotPrecedesValue.and(oneMask));
            }

            // Indices overlapping the current bundle: check relative lane index on equality.
            int endOfEqualityTesting = Math.min(i + width, elementCount);
            IntVector slotIndex = BepuSimd.broadcast(i).add(indexOffsets);
            for (int j = i; j < endOfEqualityTesting; ++j) {
                FloatVector testVector = BepuSimd.broadcast(paddedKeys.getFloat(j));
                IntVector slotIsLesser = BepuSimd.lessThan(testVector, values);
                IntVector slotIndexIsLesser = BepuSimd.lessThan(BepuSimd.broadcast(j), slotIndex);
                IntVector slotIsEqual = BepuSimd.equals(testVector, values);
                IntVector slotPrecedesValue = slotIsLesser.or(slotIsEqual.and(slotIndexIsLesser));
                counts = counts.add(slotPrecedesValue.and(oneMask));
            }

            // Indices strictly after the current bundle: strict < only.
            for (int j = endOfEqualityTesting; j < elementCount; ++j) {
                FloatVector testVector = BepuSimd.broadcast(paddedKeys.getFloat(j));
                IntVector slotPrecedesValue = BepuSimd.lessThan(testVector, values);
                counts = counts.add(slotPrecedesValue.and(oneMask));
            }

            BepuSimd.storeInt(paddedTargetIndices.Memory, (long) i << 2, counts);
        }
    }

    /**
     * Java-array overload of {@link #VectorCountingSort(Buffer, Buffer, int)}.
     */
    public static void VectorCountingSort(float[] paddedKeys, int[] paddedTargetIndices, int elementCount) {
        final int width = BepuSimd.VECTOR_WIDTH;
        final IntVector indexOffsets = BepuSimd.LANE_INDICES;
        final IntVector oneMask = BepuSimd.INT_ONE;

        for (int i = 0; i < elementCount; i += width) {
            if (i + width <= paddedKeys.length && i + width <= paddedTargetIndices.length) {
                FloatVector values = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, paddedKeys, i);
                IntVector counts = BepuSimd.INT_ZERO;

                for (int j = 0; j < i; ++j) {
                    FloatVector testVector = BepuSimd.broadcast(paddedKeys[j]);
                    IntVector slotPrecedesValue = BepuSimd.lessThanOrEqual(testVector, values);
                    counts = counts.add(slotPrecedesValue.and(oneMask));
                }

                int endOfEqualityTesting = Math.min(i + width, elementCount);
                IntVector slotIndex = BepuSimd.broadcast(i).add(indexOffsets);
                for (int j = i; j < endOfEqualityTesting; ++j) {
                    FloatVector testVector = BepuSimd.broadcast(paddedKeys[j]);
                    IntVector slotIsLesser = BepuSimd.lessThan(testVector, values);
                    IntVector slotIndexIsLesser = BepuSimd.lessThan(BepuSimd.broadcast(j), slotIndex);
                    IntVector slotIsEqual = BepuSimd.equals(testVector, values);
                    IntVector slotPrecedesValue = slotIsLesser.or(slotIsEqual.and(slotIndexIsLesser));
                    counts = counts.add(slotPrecedesValue.and(oneMask));
                }

                for (int j = endOfEqualityTesting; j < elementCount; ++j) {
                    FloatVector testVector = BepuSimd.broadcast(paddedKeys[j]);
                    IntVector slotPrecedesValue = BepuSimd.lessThan(testVector, values);
                    counts = counts.add(slotPrecedesValue.and(oneMask));
                }

                counts.intoArray(paddedTargetIndices, i);
            } else {
                for (int k = i; k < elementCount; ++k) {
                    float val = paddedKeys[k];
                    int count = 0;
                    for (int j = 0; j < k; ++j) {
                        if (paddedKeys[j] <= val) count++;
                    }
                    for (int j = k + 1; j < elementCount; ++j) {
                        if (paddedKeys[j] < val) count++;
                    }
                    paddedTargetIndices[k] = count;
                }
            }
        }
    }
}
