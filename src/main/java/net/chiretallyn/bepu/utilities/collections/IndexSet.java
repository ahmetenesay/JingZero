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
import net.chiretallyn.bepu.utilities.memory.IUnmanagedMemoryPool;
import net.chiretallyn.bepu.utilities.memory.SpanHelper;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

/**
 * Collection of unique indices supporting add, remove, and contains operations using packed 64-bit bitfields.
 * <p>Source: {@code BepuUtilities/Collections/IndexSet.cs}</p>
 */
public final class IndexSet {

    private static final int shift = 6;
    private static final int mask = 63;
    /**
     * Packed 64-bit flag bundles. Each bit represents one index's containment state.
     */
    public Buffer<Long> Flags;

    /**
     * Creates an unallocated default IndexSet.
     */
    public IndexSet() {
        this.Flags = new Buffer<>(UnmanagedCodec.LONG);
    }

    /**
     * Creates a new IndexSet backed by {@code pool}.
     *
     * @param pool            Pool to allocate from.
     * @param initialCapacity Initial index capacity.
     */
    public IndexSet(IUnmanagedMemoryPool pool, int initialCapacity) {
        this.Flags = new Buffer<>(UnmanagedCodec.LONG);
        InternalResize(pool, initialCapacity);
    }

    /**
     * Computes the number of 64-bit flag bundles required to represent {@code count} indices.
     *
     * @param count Number of indices.
     * @return Required 64-bit bundle count.
     */
    public static int GetBundleCapacity(int count) {
        return (count + mask) >> shift;
    }

    private void InternalResize(IUnmanagedMemoryPool pool, int capacity) {
        InternalResizeForBundleCount(pool, GetBundleCapacity(capacity));
    }

    private void InternalResizeForBundleCount(IUnmanagedMemoryPool pool, int bundleCapacity) {
        int copyRegionLength = Math.min(bundleCapacity, Flags.Length());
        pool.ResizeToAtLeast(Flags, bundleCapacity, copyRegionLength);
        if (Flags.Length() > copyRegionLength) {
            Flags.Clear(copyRegionLength, Flags.Length() - copyRegionLength);
        }
    }

    /**
     * Checks whether the given index is contained in this set.
     *
     * @param index Index to test.
     * @return True if present, false otherwise.
     */
    public boolean Contains(int index) {
        int packedIndex = index >> shift;
        return packedIndex < Flags.Length() && (Flags.getLong(packedIndex) & (1L << (index & mask))) != 0L;
    }

    /**
     * Gets whether the batch could hold the specified indices (i.e. none are currently present).
     *
     * @param indexList List of indices to check for in the batch.
     * @return True if none of the indices are present in the set, false otherwise.
     */
    public boolean CanFit(int[] indexList) {
        for (int idx : indexList) {
            if (Contains(idx)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Gets whether the batch could hold the specified slice of indices.
     *
     * @param indexList Array of indices.
     * @param count     Number of indices from index 0 to check.
     * @return True if none of the indices are present in the set, false otherwise.
     */
    public boolean CanFit(int[] indexList, int count) {
        for (int i = 0; i < count; ++i) {
            if (Contains(indexList[i])) {
                return false;
            }
        }
        return true;
    }

    private void SetUnsafely(int index, int bundleIndex) {
        long bundle = Flags.getLong(bundleIndex);
        long slot = 1L << (index & mask);
        Flags.setLong(bundleIndex, bundle | slot);
    }

    /**
     * Sets an index in the set to contained without checking capacity or whether it is already set.
     *
     * @param index Index to add.
     */
    public void SetUnsafely(int index) {
        SetUnsafely(index, index >> shift);
    }

    /**
     * Sets an index in the set to contained without checking whether it is already set.
     *
     * @param index Index to add.
     * @param pool  Pool to resize the set if necessary.
     */
    public void Set(int index, IUnmanagedMemoryPool pool) {
        int bundleIndex = index >> shift;
        if (bundleIndex >= Flags.Length()) {
            InternalResizeForBundleCount(pool, SpanHelper.RoundUpToPowerOf2(bundleIndex + 1));
        }
        SetUnsafely(index, bundleIndex);
    }

    /**
     * Marks an index in the set as uncontained without checking whether it is already set.
     *
     * @param index Index to remove.
     */
    public void Unset(int index) {
        int bundleIndex = index >> shift;
        Flags.setLong(bundleIndex, Flags.getLong(bundleIndex) & ~(1L << (index & mask)));
    }

    /**
     * Adds an index to the set without checking capacity.
     *
     * @param index Index to add.
     */
    public void AddUnsafely(int index) {
        assert (Flags.getLong(index >> shift) & (1L << (index & mask))) == 0L : "Cannot add if it's already present!";
        SetUnsafely(index, index >> shift);
    }

    /**
     * Adds an index to the set.
     *
     * @param index Index to add.
     * @param pool  Pool to use to resize the set if necessary.
     */
    public void Add(int index, IUnmanagedMemoryPool pool) {
        int bundleIndex = index >> shift;
        if (bundleIndex >= Flags.Length()) {
            InternalResizeForBundleCount(pool, SpanHelper.RoundUpToPowerOf2(bundleIndex + 1));
        }
        assert (Flags.getLong(bundleIndex) & (1L << (index & mask))) == 0L : "Cannot add if it's already present!";
        SetUnsafely(index, bundleIndex);
    }

    /**
     * Removes an index that is asserted to be present in the set.
     *
     * @param index Index to remove.
     */
    public void Remove(int index) {
        assert (Flags.getLong(index >> shift) & (1L << (index & mask))) != 0L : "If you try to remove an index, it should be present.";
        Unset(index);
    }

    /**
     * Clears all flags in the set.
     */
    public void Clear() {
        Flags.Clear(0, Flags.Length());
    }

    /**
     * Ensures capacity for at least {@code indexCapacity} indices.
     */
    public void EnsureCapacity(int indexCapacity, IUnmanagedMemoryPool pool) {
        if ((Flags.Length() << shift) < indexCapacity) {
            InternalResize(pool, indexCapacity);
        }
    }

    /**
     * Shrinks the set if its backing buffer is larger than required for {@code indexCapacity}.
     */
    public void Compact(int indexCapacity, IUnmanagedMemoryPool pool) {
        int desiredBundleCount = BufferPool.GetCapacityForCountStatic(GetBundleCapacity(indexCapacity), UnmanagedCodec.LONG);
        if (Flags.Length() > desiredBundleCount) {
            InternalResizeForBundleCount(pool, desiredBundleCount);
        }
    }

    /**
     * Resizes the backing buffer to match {@code indexCapacity}.
     */
    public void Resize(int indexCapacity, IUnmanagedMemoryPool pool) {
        int desiredBundleCount = BufferPool.GetCapacityForCountStatic(GetBundleCapacity(indexCapacity), UnmanagedCodec.LONG);
        if (Flags.Length() != desiredBundleCount) {
            InternalResizeForBundleCount(pool, desiredBundleCount);
        }
    }

    /**
     * Disposes the internal buffer.
     *
     * @param pool Pool to return the backing flags buffer to.
     */
    public void Dispose(IUnmanagedMemoryPool pool) {
        assert Flags.Length() > 0 : "Cannot double-dispose.";
        pool.Return(Flags);
    }
}
