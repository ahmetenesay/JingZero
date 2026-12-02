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
 * Collection of pools used by worker threads.
 * <p>Source: {@code BepuUtilities/Memory/WorkerBufferPools.cs}</p>
 */
public class WorkerBufferPools implements AutoCloseable {

    private final BufferPool[] pools;

    /**
     * Gets or sets the default block capacity for any newly created arena subpools.
     */
    public int DefaultBlockCapacity;

    /**
     * Creates a new set of worker pools with default block capacity of 16384 bytes.
     *
     * @param initialWorkerCount Initial number of workers to allocate space for.
     */
    public WorkerBufferPools(int initialWorkerCount) {
        this(initialWorkerCount, 16384);
    }

    /**
     * Creates a new set of worker pools.
     *
     * @param initialWorkerCount   Initial number of workers to allocate space for.
     * @param defaultBlockCapacity Default block capacity in thread pools.
     */
    public WorkerBufferPools(int initialWorkerCount, int defaultBlockCapacity) {
        this.pools = new BufferPool[initialWorkerCount];
        this.DefaultBlockCapacity = defaultBlockCapacity;
        for (int i = 0; i < pools.length; ++i) {
            pools[i] = new BufferPool(defaultBlockCapacity);
        }
    }

    /**
     * Gets the pool associated with this worker.
     *
     * @param workerIndex Worker index of the pool to look up.
     * @return Pool associated with the given worker.
     */
    public BufferPool get(int workerIndex) {
        return pools[workerIndex];
    }

    /**
     * Returns the number of worker pools managed by this instance.
     *
     * @return Number of worker pools.
     */
    public int WorkerCount() {
        return pools.length;
    }

    /**
     * Clears all allocations from worker pools. Pools can still be used after being cleared.
     * <p>This does not take any locks and should not be called if any other threads may be using any of the involved pools.</p>
     */
    public void Clear() {
        for (BufferPool pool : pools) {
            pool.Clear();
        }
    }

    /**
     * Disposes all worker pools. Pools cannot be used after being disposed.
     */
    public void Dispose() {
        for (BufferPool pool : pools) {
            pool.Clear();
        }
    }

    @Override
    public void close() {
        Dispose();
    }

    /**
     * Gets the total number of bytes allocated from native memory by all worker pools.
     * Includes memory that is not currently in use by external allocators.
     *
     * @return Total number of bytes allocated from native memory by all worker pools.
     */
    public long GetTotalAllocatedByteCount() {
        long sum = 0L;
        for (BufferPool pool : pools) {
            sum += pool.GetTotalAllocatedByteCount();
        }
        return sum;
    }
}
