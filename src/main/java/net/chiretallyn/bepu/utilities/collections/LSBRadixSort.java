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
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

/**
 * Least-significant-byte (LSB) radix sort over integer keys and unmanaged value buffers.
 * <p>Source: {@code BepuUtilities/Collections/LSBRadixSort.cs}</p>
 */
public final class LSBRadixSort {

    private LSBRadixSort() {
    }

    private static <T> void ReorderForByte(
            Buffer<Integer> sourceKeys, int srcOff,
            Buffer<Integer> targetKeys, int dstOff,
            Buffer<T> sourceValues, Buffer<T> targetValues,
            int keyCount, Buffer<Integer> indices, int indicesOff, int shift) {
        for (int i = 0; i < keyCount; ++i) {
            int key = sourceKeys.getInt(srcOff + i);
            int bucketSlot = indicesOff + ((key >>> shift) & 0xFF);
            int bucketStartIndex = indices.getInt(bucketSlot);
            targetKeys.setInt(dstOff + bucketStartIndex, key);
            sourceValues.CopyTo(srcOff + i, targetValues, dstOff + bucketStartIndex, 1);
            indices.setInt(bucketSlot, bucketStartIndex + 1);
        }
    }

    public static <T> void SortU32(
            Buffer<Integer> keys, Buffer<T> values,
            Buffer<Integer> keysScratch, Buffer<T> valuesScratch,
            int startIndex, Buffer<Integer> bucketCounts, int keyCount) {
        for (int i = 0; i < keyCount; ++i) {
            int key = keys.getInt(startIndex + i);
            int b0 = key & 0xFF;
            int b1 = 256 + ((key >>> 8) & 0xFF);
            int b2 = 512 + ((key >>> 16) & 0xFF);
            int b3 = 768 + ((key >>> 24) & 0xFF);
            bucketCounts.setInt(b0, bucketCounts.getInt(b0) + 1);
            bucketCounts.setInt(b1, bucketCounts.getInt(b1) + 1);
            bucketCounts.setInt(b2, bucketCounts.getInt(b2) + 1);
            bucketCounts.setInt(b3, bucketCounts.getInt(b3) + 1);
        }
        int sum0 = 0, sum1 = 0, sum2 = 0, sum3 = 0;
        for (int i = 0; i < 256; ++i) {
            int c0 = bucketCounts.getInt(i);
            int c1 = bucketCounts.getInt(256 + i);
            int c2 = bucketCounts.getInt(512 + i);
            int c3 = bucketCounts.getInt(768 + i);
            bucketCounts.setInt(i, sum0);
            bucketCounts.setInt(256 + i, sum1);
            bucketCounts.setInt(512 + i, sum2);
            bucketCounts.setInt(768 + i, sum3);
            sum0 += c0;
            sum1 += c1;
            sum2 += c2;
            sum3 += c3;
        }
        ReorderForByte(keys, startIndex, keysScratch, startIndex, values, valuesScratch, keyCount, bucketCounts, 0, 0);
        ReorderForByte(keysScratch, startIndex, keys, startIndex, valuesScratch, values, keyCount, bucketCounts, 256, 8);
        ReorderForByte(keys, startIndex, keysScratch, startIndex, values, valuesScratch, keyCount, bucketCounts, 512, 16);
        ReorderForByte(keysScratch, startIndex, keys, startIndex, valuesScratch, values, keyCount, bucketCounts, 768, 24);
    }

    public static <T> void SortU24(
            Buffer<Integer> inputKeys, Buffer<T> inputValues,
            Buffer<Integer> outputKeys, Buffer<T> outputValues,
            int startIndex, Buffer<Integer> bucketCounts, int keyCount) {
        for (int i = 0; i < keyCount; ++i) {
            int key = inputKeys.getInt(startIndex + i);
            int b0 = key & 0xFF;
            int b1 = 256 + ((key >>> 8) & 0xFF);
            int b2 = 512 + ((key >>> 16) & 0xFF);
            bucketCounts.setInt(b0, bucketCounts.getInt(b0) + 1);
            bucketCounts.setInt(b1, bucketCounts.getInt(b1) + 1);
            bucketCounts.setInt(b2, bucketCounts.getInt(b2) + 1);
        }
        int sum0 = 0, sum1 = 0, sum2 = 0;
        for (int i = 0; i < 256; ++i) {
            int c0 = bucketCounts.getInt(i);
            int c1 = bucketCounts.getInt(256 + i);
            int c2 = bucketCounts.getInt(512 + i);
            bucketCounts.setInt(i, sum0);
            bucketCounts.setInt(256 + i, sum1);
            bucketCounts.setInt(512 + i, sum2);
            sum0 += c0;
            sum1 += c1;
            sum2 += c2;
        }
        ReorderForByte(inputKeys, startIndex, outputKeys, startIndex, inputValues, outputValues, keyCount, bucketCounts, 0, 0);
        ReorderForByte(outputKeys, startIndex, inputKeys, startIndex, outputValues, inputValues, keyCount, bucketCounts, 256, 8);
        ReorderForByte(inputKeys, startIndex, outputKeys, startIndex, inputValues, outputValues, keyCount, bucketCounts, 512, 16);
    }

    public static <T> void SortU16(
            Buffer<Integer> keys, Buffer<T> values,
            Buffer<Integer> keysScratch, Buffer<T> valuesScratch,
            int startIndex, Buffer<Integer> bucketCounts, int keyCount) {
        for (int i = 0; i < keyCount; ++i) {
            int key = keys.getInt(startIndex + i);
            int b0 = key & 0xFF;
            int b1 = 256 + ((key >>> 8) & 0xFF);
            bucketCounts.setInt(b0, bucketCounts.getInt(b0) + 1);
            bucketCounts.setInt(b1, bucketCounts.getInt(b1) + 1);
        }
        int sum0 = 0, sum1 = 0;
        for (int i = 0; i < 256; ++i) {
            int c0 = bucketCounts.getInt(i);
            int c1 = bucketCounts.getInt(256 + i);
            bucketCounts.setInt(i, sum0);
            bucketCounts.setInt(256 + i, sum1);
            sum0 += c0;
            sum1 += c1;
        }
        ReorderForByte(keys, startIndex, keysScratch, startIndex, values, valuesScratch, keyCount, bucketCounts, 0, 0);
        ReorderForByte(keysScratch, startIndex, keys, startIndex, valuesScratch, values, keyCount, bucketCounts, 256, 8);
    }

    public static <T> void SortU8(
            Buffer<Integer> inputKeys, Buffer<T> inputValues,
            Buffer<Integer> outputKeys, Buffer<T> outputValues,
            int startIndex, Buffer<Integer> bucketCounts, int keyCount) {
        for (int i = 0; i < keyCount; ++i) {
            int b0 = inputKeys.getInt(startIndex + i) & 0xFF;
            bucketCounts.setInt(b0, bucketCounts.getInt(b0) + 1);
        }
        int sum0 = 0;
        for (int i = 0; i < 256; ++i) {
            int c0 = bucketCounts.getInt(i);
            bucketCounts.setInt(i, sum0);
            sum0 += c0;
        }
        ReorderForByte(inputKeys, startIndex, outputKeys, startIndex, inputValues, outputValues, keyCount, bucketCounts, 0, 0);
    }

    /**
     * Sorts a set of keys and their associated values using LSB radix sort.
     *
     * @param <TValue>       Type of the values to sort.
     * @param inputKeys      Span containing the keys to sort.
     * @param inputValues    Span containing the values to sort.
     * @param scratchKeys    Scratch buffer to write temporary results into.
     * @param scratchValues  Scratch buffer to write temporary results into.
     * @param startIndex     Start location of the sort.
     * @param count          Number of elements to sort.
     * @param keysUpperBound Upper bound >= all keys in the sort region.
     * @param bufferPool     Pool to pull temporary bucket count buffers from.
     * @return {@link SortResult} referencing the buffer pair containing the sorted output.
     */
    public static <TValue> SortResult<TValue> Sort(
            Buffer<Integer> inputKeys, Buffer<TValue> inputValues,
            Buffer<Integer> scratchKeys, Buffer<TValue> scratchValues,
            int startIndex, int count, int keysUpperBound, BufferPool bufferPool) {
        int bucketSetCount = keysUpperBound < (1 << 16)
                ? (keysUpperBound < (1 << 8) ? 1 : 2)
                : (keysUpperBound < (1 << 24) ? 3 : 4);
        Buffer<Integer> bucketCounts = bufferPool.Take(bucketSetCount * 256, UnmanagedCodec.INT);
        bucketCounts.Clear(0, bucketSetCount * 256);

        SortResult<TValue> result;
        switch (bucketSetCount) {
            case 1 -> {
                SortU8(inputKeys, inputValues, scratchKeys, scratchValues, startIndex, bucketCounts, count);
                result = new SortResult<>(scratchKeys, scratchValues);
            }
            case 2 -> {
                SortU16(inputKeys, inputValues, scratchKeys, scratchValues, startIndex, bucketCounts, count);
                result = new SortResult<>(inputKeys, inputValues);
            }
            case 3 -> {
                SortU24(inputKeys, inputValues, scratchKeys, scratchValues, startIndex, bucketCounts, count);
                result = new SortResult<>(scratchKeys, scratchValues);
            }
            case 4 -> {
                SortU32(inputKeys, inputValues, scratchKeys, scratchValues, startIndex, bucketCounts, count);
                result = new SortResult<>(inputKeys, inputValues);
            }
            default -> throw new IllegalStateException("Invalid bucket set count: " + bucketSetCount);
        }
        bufferPool.Return(bucketCounts);
        return result;
    }

    /**
     * Result pair holding whichever buffer pair received the final sorted pass.
     */
    public record SortResult<TValue>(Buffer<Integer> sortedKeys, Buffer<TValue> sortedValues) {
    }
}
