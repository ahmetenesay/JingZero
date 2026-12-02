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

/**
 * In-place insertion sort routines operating on unmanaged {@link Buffer}s and primitive arrays.
 * <p>Source: {@code BepuUtilities/Collections/InsertionSort.cs}</p>
 */
public final class InsertionSort {

    private InsertionSort() {
    }

    /**
     * Sorts keys and associated values in {@code [start, inclusiveEnd]}.
     */
    public static <TKey, TValue, TComparer extends IComparerRef<TKey>> void Sort(
            Buffer<TKey> keys, Buffer<TValue> values, int start, int inclusiveEnd, TComparer comparer) {
        for (int i = start + 1; i <= inclusiveEnd; ++i) {
            TKey originalKey = keys.Get(i);
            TValue originalValue = values.Get(i);
            int compareIndex;
            for (compareIndex = i - 1; compareIndex >= start; --compareIndex) {
                if (comparer.Compare(originalKey, keys.Get(compareIndex)) < 0) {
                    int upperSlotIndex = compareIndex + 1;
                    keys.CopyTo(compareIndex, keys, upperSlotIndex, 1);
                    values.CopyTo(compareIndex, values, upperSlotIndex, 1);
                } else {
                    break;
                }
            }
            int targetIndex = compareIndex + 1;
            if (targetIndex != i) {
                keys.Set(targetIndex, originalKey);
                values.Set(targetIndex, originalValue);
            }
        }
    }

    /**
     * Sorts keys in {@code [start, inclusiveEnd]}.
     */
    public static <TKey, TComparer extends IComparerRef<TKey>> void Sort(
            Buffer<TKey> keys, int start, int inclusiveEnd, TComparer comparer) {
        for (int i = start + 1; i <= inclusiveEnd; ++i) {
            TKey originalKey = keys.Get(i);
            int compareIndex;
            for (compareIndex = i - 1; compareIndex >= start; --compareIndex) {
                if (comparer.Compare(originalKey, keys.Get(compareIndex)) < 0) {
                    keys.CopyTo(compareIndex, keys, compareIndex + 1, 1);
                } else {
                    break;
                }
            }
            int targetIndex = compareIndex + 1;
            if (targetIndex != i) {
                keys.Set(targetIndex, originalKey);
            }
        }
    }

    /**
     * Zero-boxing int-key + value specialization.
     */
    public static <TValue> void SortIntKeys(Buffer<Integer> keys, Buffer<TValue> values, int start, int inclusiveEnd) {
        for (int i = start + 1; i <= inclusiveEnd; ++i) {
            int originalKey = keys.getInt(i);
            TValue originalValue = values.Get(i);
            int compareIndex;
            for (compareIndex = i - 1; compareIndex >= start; --compareIndex) {
                int ck = keys.getInt(compareIndex);
                if (originalKey < ck) {
                    int upper = compareIndex + 1;
                    keys.setInt(upper, ck);
                    values.CopyTo(compareIndex, values, upper, 1);
                } else {
                    break;
                }
            }
            int targetIndex = compareIndex + 1;
            if (targetIndex != i) {
                keys.setInt(targetIndex, originalKey);
                values.Set(targetIndex, originalValue);
            }
        }
    }
}
