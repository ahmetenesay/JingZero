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

import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.ThreadScratchStack;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

/**
 * In-place most-significant-byte (MSB) radix sort for 32-bit unsigned/nonnegative integer keys.
 * Uses {@link ThreadScratchStack} for zero-GC stack-allocated bucket buffers.
 * <p>Source: {@code BepuUtilities/Collections/MSBRadixSort.cs}</p>
 */
public final class MSBRadixSort {

    private MSBRadixSort() {
    }

    /**
     * In-place MSB radix sort with caller-provided bucket buffers.
     */
    public static <T> void SortU32(
            Buffer<Integer> keys, Buffer<T> values, int offset,
            Buffer<Integer> bucketCounts, int bucketCountsOffset,
            Buffer<Integer> bucketOriginalStartIndices,
            int keyCount, int shift) {
        if (keyCount < 32) {
            InsertionSort.SortIntKeys(keys, values, offset, offset + keyCount - 1);
            return;
        }
        final int bucketCount = 256;
        bucketCounts.Clear(bucketCountsOffset, bucketCount);
        for (int i = 0; i < keyCount; ++i) {
            int key = keys.getInt(offset + i);
            int b = bucketCountsOffset + ((key >>> shift) & 0xFF);
            bucketCounts.setInt(b, bucketCounts.getInt(b) + 1);
        }
        int sum = 0;
        for (int i = 0; i < bucketCount; ++i) {
            int prev = sum;
            int cnt = bucketCounts.getInt(bucketCountsOffset + i);
            sum += cnt;
            bucketOriginalStartIndices.setInt(i, prev);
            bucketCounts.setInt(bucketCountsOffset + i, prev);
        }

        for (int i = 0; i < bucketCount; ++i) {
            int bucketStartIndex = bucketCounts.getInt(bucketCountsOffset + i);
            int nextStartIndex = (i == bucketCount - 1) ? keyCount : bucketOriginalStartIndices.getInt(i + 1);
            while (bucketStartIndex < nextStartIndex) {
                int localKey = keys.getInt(offset + bucketStartIndex);
                T localValue = values.Get(offset + bucketStartIndex);
                while (true) {
                    int targetBucketIndex = (localKey >>> shift) & 0xFF;
                    if (targetBucketIndex == i) {
                        keys.setInt(offset + bucketStartIndex, localKey);
                        values.Set(offset + bucketStartIndex, localValue);
                        ++bucketStartIndex;
                        bucketCounts.setInt(bucketCountsOffset + i, bucketStartIndex);
                        break;
                    }
                    int targetStart = bucketCounts.getInt(bucketCountsOffset + targetBucketIndex);
                    int tmpK = keys.getInt(offset + targetStart);
                    T tmpV = values.Get(offset + targetStart);
                    keys.setInt(offset + targetStart, localKey);
                    values.Set(offset + targetStart, localValue);
                    localKey = tmpK;
                    localValue = tmpV;
                    bucketCounts.setInt(bucketCountsOffset + targetBucketIndex, targetStart + 1);
                }
            }
        }

        if (shift > 0) {
            int newShift = shift - 8;
            int nextBucketOff = bucketCountsOffset + bucketCount;
            int previousEnd = 0;
            for (int i = 0; i < bucketCount; ++i) {
                int bucketEnd = bucketCounts.getInt(bucketCountsOffset + i);
                int count = bucketEnd - previousEnd;
                if (count > 0) {
                    SortU32(keys, values, offset + previousEnd, bucketCounts, nextBucketOff, bucketOriginalStartIndices, count, newShift);
                }
                previousEnd = bucketEnd;
            }
        }
    }

    /**
     * In-place MSB radix sort using off-heap {@link ThreadScratchStack} (equivalent to C# {@code stackalloc}).
     */
    public static <T> void SortU32(Buffer<Integer> keys, Buffer<T> values, int offset, int keyCount, int shift) {
        if (keyCount < 256) {
            QuickSort.Sort(keys, values, offset, offset + keyCount - 1, PrimitiveComparer.INT);
            return;
        }
        final int bucketCountPower = 7;
        final int bucketCount = 1 << bucketCountPower;
        final int mask = bucketCount - 1;

        ThreadScratchStack scratch = ThreadScratchStack.current();
        long mark = scratch.mark();
        try {
            Buffer<Integer> bucketCounts = scratch.allocateBuffer(bucketCount, UnmanagedCodec.INT);
            Buffer<Integer> bucketOriginalStartIndices = scratch.allocateBuffer(bucketCount, UnmanagedCodec.INT);
            bucketCounts.Clear(0, bucketCount);

            for (int i = 0; i < keyCount; ++i) {
                int key = keys.getInt(offset + i);
                int b = (key >>> shift) & mask;
                bucketCounts.setInt(b, bucketCounts.getInt(b) + 1);
            }
            int sum = 0;
            for (int i = 0; i < bucketCount; ++i) {
                int prev = sum;
                int cnt = bucketCounts.getInt(i);
                sum += cnt;
                bucketOriginalStartIndices.setInt(i, prev);
                bucketCounts.setInt(i, prev);
            }
            for (int i = 0; i < bucketCount; ++i) {
                int bucketStartIndex = bucketCounts.getInt(i);
                int nextStartIndex = (i == bucketCount - 1) ? keyCount : bucketOriginalStartIndices.getInt(i + 1);
                while (bucketStartIndex < nextStartIndex) {
                    int localKey = keys.getInt(offset + bucketStartIndex);
                    T localValue = values.Get(offset + bucketStartIndex);
                    while (true) {
                        int targetBucketIndex = (localKey >>> shift) & mask;
                        if (targetBucketIndex == i) {
                            keys.setInt(offset + bucketStartIndex, localKey);
                            values.Set(offset + bucketStartIndex, localValue);
                            ++bucketStartIndex;
                            bucketCounts.setInt(i, bucketStartIndex);
                            break;
                        }
                        int targetStart = bucketCounts.getInt(targetBucketIndex);
                        int tmpK = keys.getInt(offset + targetStart);
                        T tmpV = values.Get(offset + targetStart);
                        keys.setInt(offset + targetStart, localKey);
                        values.Set(offset + targetStart, localValue);
                        localKey = tmpK;
                        localValue = tmpV;
                        bucketCounts.setInt(targetBucketIndex, targetStart + 1);
                    }
                }
            }
            if (shift > 0) {
                int newShift = Math.max(0, shift - bucketCountPower);
                int previousEnd = 0;
                for (int i = 0; i < bucketCount; ++i) {
                    int bucketEnd = bucketCounts.getInt(i);
                    int count = bucketEnd - previousEnd;
                    if (count > 0) {
                        SortU32(keys, values, offset + previousEnd, count, newShift);
                    }
                    previousEnd = bucketEnd;
                }
            }
        } finally {
            scratch.reset(mark);
        }
    }
}
