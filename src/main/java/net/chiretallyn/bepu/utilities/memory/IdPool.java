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

/**
 * Manages a pool of identifier values backed by unmanaged memory. Grabbing an id from the pool picks a number
 * that has been picked and returned before, or if none of those are available, the minimum value greater than any existing id.
 * <p>Source: {@code BepuUtilities/Memory/IdPool.cs}</p>
 */
public final class IdPool {

    private int nextIndex;
    private int availableIdCount;
    private Buffer<Integer> availableIds;

    /**
     * Creates an unallocated default IdPool.
     */
    public IdPool() {
        this.availableIds = new Buffer<>(UnmanagedCodec.INT);
    }

    /**
     * Creates a new unmanaged IdPool.
     *
     * @param initialCapacity Initial capacity of the returned-id buffer.
     * @param pool            Memory pool to allocate from.
     */
    public IdPool(int initialCapacity, IUnmanagedMemoryPool pool) {
        this.nextIndex = 0;
        this.availableIdCount = 0;
        this.availableIds = pool.TakeAtLeast(initialCapacity, UnmanagedCodec.INT);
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
     * @return Number of waiting returned ids.
     */
    public int AvailableIdCount() {
        return availableIdCount;
    }

    /**
     * Gets the capacity of the available ids buffer.
     *
     * @return Current capacity.
     */
    public int Capacity() {
        return availableIds.Length();
    }

    /**
     * Gets whether the id pool has backing resources allocated to it and is ready to use.
     *
     * @return True if allocated.
     */
    public boolean Allocated() {
        return availableIds.Allocated();
    }

    /**
     * Takes an id from the pool.
     *
     * @return Claimed id.
     */
    public int Take() {
        assert availableIds.Allocated();
        if (availableIdCount > 0) {
            return availableIds.getInt(--availableIdCount);
        }
        return nextIndex++;
    }

    /**
     * Returns an id to the pool, growing the backing buffer via {@code pool} if full.
     *
     * @param id   Id to return.
     * @param pool Pool for resizing if required.
     */
    public void Return(int id, IUnmanagedMemoryPool pool) {
        assert availableIds.Allocated();
        if (availableIdCount == availableIds.Length()) {
            Buffer<Integer> oldAvailableIds = availableIds;
            availableIds = pool.TakeAtLeast(Math.max(availableIdCount * 2, availableIds.Length()), UnmanagedCodec.INT);
            oldAvailableIds.CopyTo(0, availableIds, 0, availableIdCount);
            pool.Return(oldAvailableIds);
        }
        ReturnUnsafely(id);
    }

    /**
     * Returns an id to the pool without checking if a resize is required on the available id stack.
     *
     * @param id Id to return.
     */
    public void ReturnUnsafely(int id) {
        assert availableIds.Allocated() && availableIds.Length() > availableIdCount;
        availableIds.setInt(availableIdCount++, id);
    }

    /**
     * Resets the IdPool.
     */
    public void Clear() {
        nextIndex = 0;
        availableIdCount = 0;
    }

    private void InternalResize(int newSize, IUnmanagedMemoryPool pool) {
        Buffer<Integer> oldAvailableIds = availableIds;
        availableIds = pool.TakeAtLeast(newSize, UnmanagedCodec.INT);
        assert oldAvailableIds.Length() != availableIds.Length() : "Did you really mean to resize this? Nothing changed!";
        oldAvailableIds.CopyTo(0, availableIds, 0, availableIdCount);
        pool.Return(oldAvailableIds);
    }

    /**
     * Ensures that the underlying id queue can hold at least a certain number of ids.
     *
     * @param count Number of elements to preallocate space for in the available ids queue.
     * @param pool  Pool to pull resized spans from.
     */
    public void EnsureCapacity(int count, IUnmanagedMemoryPool pool) {
        if (!availableIds.Allocated()) {
            this.nextIndex = 0;
            this.availableIdCount = 0;
            this.availableIds = pool.TakeAtLeast(count, UnmanagedCodec.INT);
        } else if (availableIds.Length() < count) {
            InternalResize(count, pool);
        }
    }

    /**
     * Shrinks the available ids queue to the smallest size that can fit the given count and the current available id count.
     *
     * @param minimumCount Number of elements to guarantee space for in the available ids queue.
     * @param pool         Pool to pull resized spans from.
     */
    public void Compact(int minimumCount, IUnmanagedMemoryPool pool) {
        assert availableIds.Allocated();
        int targetLength = BufferPool.GetCapacityForCountStatic(Math.max(minimumCount, availableIdCount), UnmanagedCodec.INT);
        if (availableIds.Length() > targetLength) {
            InternalResize(targetLength, pool);
        }
    }

    /**
     * Resizes the underlying buffer to the smallest size required to hold the given count and the current available id count.
     *
     * @param count Number of elements to guarantee space for in the available ids queue.
     * @param pool  Pool to pull resized spans from.
     */
    public void Resize(int count, IUnmanagedMemoryPool pool) {
        if (!availableIds.Allocated()) {
            this.nextIndex = 0;
            this.availableIdCount = 0;
            this.availableIds = pool.TakeAtLeast(count, UnmanagedCodec.INT);
        } else {
            int targetLength = BufferPool.GetCapacityForCountStatic(Math.max(count, availableIdCount), UnmanagedCodec.INT);
            if (availableIds.Length() != targetLength) {
                InternalResize(targetLength, pool);
            }
        }
    }

    /**
     * Returns underlying memory to the pool.
     * <p>The IdPool can be reused only if {@link #EnsureCapacity} or {@link #Resize} is called.</p>
     *
     * @param pool Pool to return memory to.
     */
    public void Dispose(IUnmanagedMemoryPool pool) {
        pool.Return(availableIds);
        nextIndex = 0;
        availableIdCount = 0;
    }
}
