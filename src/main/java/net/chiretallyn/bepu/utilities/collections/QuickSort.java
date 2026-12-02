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
 * Median-of-three Quicksort with optional Bentley-McIlroy 3-way partitioning and insertion sort cutoff.
 * <p>Source: {@code BepuUtilities/Collections/Quicksort.cs}</p>
 */
public final class QuickSort {

    private QuickSort() {
    }

    private static <TKey, TValue> void Swap(Buffer<TKey> keys, Buffer<TValue> values, int a, int b) {
        TKey tk = keys.Get(a);
        keys.CopyTo(b, keys, a, 1);
        keys.Set(b, tk);
        TValue tv = values.Get(a);
        values.CopyTo(b, values, a, 1);
        values.Set(b, tv);
    }

    private static <TKey> void Swap(Buffer<TKey> keys, int a, int b) {
        TKey tk = keys.Get(a);
        keys.CopyTo(b, keys, a, 1);
        keys.Set(b, tk);
    }

    /**
     * Finds the median-of-three pivot index across {@code l}, {@code (l+r)/2}, and {@code r}.
     */
    public static <TKey, TComparer extends IComparerRef<TKey>> int FindMO3Index(
            Buffer<TKey> keys, int l, int r, TComparer comparer) {
        TKey first = keys.Get(l);
        int middleIndex = (l + r) >>> 1;
        TKey middle = keys.Get(middleIndex);
        TKey last = keys.Get(r);
        if (comparer.Compare(first, middle) <= 0 && comparer.Compare(first, last) <= 0) {
            return comparer.Compare(middle, last) <= 0 ? middleIndex : r;
        } else if (comparer.Compare(middle, last) <= 0) {
            return comparer.Compare(first, last) <= 0 ? l : r;
        } else {
            return comparer.Compare(first, middle) <= 0 ? l : middleIndex;
        }
    }

    /**
     * Sorts key-value buffers in {@code [l, r]} using Bentley-McIlroy 3-way partitioning.
     */
    public static <TKey, TValue, TComparer extends IComparerRef<TKey>> void SortWithThreeWayPartitioning(
            Buffer<TKey> keys, Buffer<TValue> values, int l, int r, TComparer comparer) {
        if (r - l <= 30) {
            InsertionSort.Sort(keys, values, l, r, comparer);
            return;
        }
        int pivotIndex = FindMO3Index(keys, l, r, comparer);
        TKey pivot = keys.Get(pivotIndex);
        TValue pivotValue = values.Get(pivotIndex);
        keys.CopyTo(r, keys, pivotIndex, 1);
        values.CopyTo(r, values, pivotIndex, 1);

        int i = l - 1;
        int j = r;
        int p = l - 1;
        int q = r;
        if (r <= l) return;
        while (true) {
            while (true) {
                ++i;
                if (comparer.Compare(keys.Get(i), pivot) >= 0) break;
            }
            while (true) {
                --j;
                if (comparer.Compare(pivot, keys.Get(j)) >= 0 || j == l) break;
            }
            if (i >= j) break;
            Swap(keys, values, i, j);
            if (comparer.Compare(keys.Get(i), pivot) == 0) {
                p++;
                Swap(keys, values, p, i);
            }
            if (comparer.Compare(pivot, keys.Get(j)) == 0) {
                q--;
                Swap(keys, values, j, q);
            }
        }
        keys.CopyTo(i, keys, r, 1);
        values.CopyTo(i, values, r, 1);
        keys.Set(i, pivot);
        values.Set(i, pivotValue);
        j = i - 1;
        i = i + 1;
        for (int k = l; k < p; k++, j--) {
            Swap(keys, values, k, j);
        }
        for (int k = r - 1; k > q; k--, i++) {
            Swap(keys, values, i, k);
        }
        SortWithThreeWayPartitioning(keys, values, l, j, comparer);
        SortWithThreeWayPartitioning(keys, values, i, r, comparer);
    }

    /**
     * Sorts key-value buffers in {@code [l, r]}.
     */
    public static <TKey, TValue, TComparer extends IComparerRef<TKey>> void Sort(
            Buffer<TKey> keys, Buffer<TValue> values, int l, int r, TComparer comparer) {
        if (r - l <= 30) {
            InsertionSort.Sort(keys, values, l, r, comparer);
            return;
        }
        int pivotIndex = FindMO3Index(keys, l, r, comparer);
        TKey pivot = keys.Get(pivotIndex);
        TValue pivotValue = values.Get(pivotIndex);
        keys.CopyTo(r, keys, pivotIndex, 1);
        values.CopyTo(r, values, pivotIndex, 1);

        int i = l - 1;
        int j = r;
        while (true) {
            while (true) {
                ++i;
                if (comparer.Compare(keys.Get(i), pivot) >= 0) break;
            }
            while (true) {
                --j;
                if (comparer.Compare(pivot, keys.Get(j)) >= 0 || j <= i) break;
            }
            if (i >= j) break;
            Swap(keys, values, i, j);
        }
        keys.CopyTo(i, keys, r, 1);
        values.CopyTo(i, values, r, 1);
        keys.Set(i, pivot);
        values.Set(i, pivotValue);
        j = i - 1;
        i = i + 1;
        if (j > l) Sort(keys, values, l, j, comparer);
        if (r > i) Sort(keys, values, i, r, comparer);
    }

    /**
     * Sorts a key buffer in {@code [l, r]}.
     */
    public static <TKey, TComparer extends IComparerRef<TKey>> void Sort(
            Buffer<TKey> keys, int l, int r, TComparer comparer) {
        if (r - l <= 30) {
            InsertionSort.Sort(keys, l, r, comparer);
            return;
        }
        int pivotIndex = FindMO3Index(keys, l, r, comparer);
        TKey pivot = keys.Get(pivotIndex);
        keys.CopyTo(r, keys, pivotIndex, 1);

        int i = l - 1;
        int j = r;
        while (true) {
            while (true) {
                ++i;
                if (comparer.Compare(keys.Get(i), pivot) >= 0) break;
            }
            while (true) {
                --j;
                if (comparer.Compare(pivot, keys.Get(j)) >= 0 || j <= i) break;
            }
            if (i >= j) break;
            Swap(keys, i, j);
        }
        keys.CopyTo(i, keys, r, 1);
        keys.Set(i, pivot);
        j = i - 1;
        i = i + 1;
        if (j > l) Sort(keys, l, j, comparer);
        if (r > i) Sort(keys, i, r, comparer);
    }
}
