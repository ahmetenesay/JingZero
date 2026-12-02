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
package net.chiretallyn.bepu.utilities.memory;

import java.util.Arrays;

/**
 * Manages a pool of identifier values. Grabbing an id from the pool picks a number that has been picked and returned before,
 * or if none of those are available, the minimum value greater than any existing id.
 * <p>
 * This contrasts with the {@link IdPool} which operates on unmanaged memory. This version only exists to support use cases
 * where the unmanaged version can't be used—for example, in the {@link BufferPool}.
 * </p>
 * <p>Source: {@code BepuUtilities/Memory/ManagedIdPool.cs}</p>
 */
public class ManagedIdPool {

    private int nextIndex;
    private int availableIdCount;
    private int[] availableIds;

    /**
     * Creates a new managed id pool with the given initial capacity.
     *
     * @param initialCapacity Initial capacity of the returned-id stack.
     */
    public ManagedIdPool(int initialCapacity) {
        this.nextIndex = 0;
        this.availableIdCount = 0;
        assert initialCapacity > 0;
        this.availableIds = new int[Math.max(1, initialCapacity)];
    }

    /**
     * Gets the highest value which any index claimed thus far could possibly have.
     * This is not necessarily the current highest claimed index; this value may represent an earlier claim that has already been released.
     * {@code -1} if nothing has ever been claimed.
     *
     * @return Highest possibly claimed id, or -1 if none.
     */
    public int HighestPossiblyClaimedId() {
        return nextIndex - 1;
    }

    /**
     * Gets the number of previously returned ids waiting in the pool.
     *
     * @return Number of available ids.
     */
    public int AvailableIdCount() {
        return availableIdCount;
    }

    /**
     * Gets the capacity of the id pool for returned ids.
     *
     * @return Internal array capacity.
     */
    public int Capacity() {
        return availableIds.length;
    }

    /**
     * Takes an id from the pool.
     *
     * @return Claimed id.
     */
    public int Take() {
        if (availableIdCount > 0) {
            return availableIds[--availableIdCount];
        }
        return nextIndex++;
    }

    /**
     * Returns an id to the pool, resizing the internal stack if needed.
     *
     * @param id Id to return.
     */
    public void Return(int id) {
        if (availableIdCount == availableIds.length) {
            assert availableIdCount > 0;
            InternalResize(availableIdCount * 2);
        }
        ReturnUnsafely(id);
    }

    /**
     * Returns an id to the pool without checking if a resize is required on the available id stack.
     *
     * @param id Id to return.
     */
    public void ReturnUnsafely(int id) {
        assert availableIds.length > availableIdCount;
        availableIds[availableIdCount++] = id;
    }

    /**
     * Resets the IdPool.
     */
    public void Clear() {
        nextIndex = 0;
        availableIdCount = 0;
    }

    private void InternalResize(int newSize) {
        assert availableIds.length != newSize : "Did you really mean to resize this? Nothing changed!";
        availableIds = Arrays.copyOf(availableIds, newSize);
    }

    /**
     * Ensures that the underlying id queue can hold at least a certain number of ids.
     *
     * @param count Number of elements to preallocate space for in the available ids queue.
     */
    public void EnsureCapacity(int count) {
        if (availableIds.length < count) {
            InternalResize(count);
        }
    }

    /**
     * Shrinks the available ids queue to the smallest size that can fit the given count and the current available id count.
     *
     * @param minimumCount Number of elements to guarantee space for in the available ids queue.
     */
    public void Compact(int minimumCount) {
        int targetLength = Math.max(minimumCount, availableIdCount);
        if (availableIds.length > targetLength) {
            InternalResize(targetLength);
        }
    }

    /**
     * Resizes the underlying buffer to the smallest size required to hold the given count and the current available id count.
     *
     * @param count Number of elements to guarantee space for in the available ids queue.
     */
    public void Resize(int count) {
        int targetLength = Math.max(count, availableIdCount);
        if (availableIds.length != targetLength) {
            InternalResize(targetLength);
        }
    }
}
