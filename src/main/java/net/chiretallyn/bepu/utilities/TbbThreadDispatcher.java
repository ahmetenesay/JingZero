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

import net.chiretallyn.bepu.utilities.memory.WorkerBufferPools;
import net.chiretallyn.jing_zero.threading.TbbParallel;
import net.chiretallyn.jing_zero.threading.TbbTaskArena;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.chiretallyn.tbb.TbbLoader;

import java.util.function.IntConsumer;

/**
 * Default JingZero {@link IThreadDispatcher} powered by Intel oneTBB ({@link TbbTaskArena#COMPUTE_ARENA},
 * {@link TbbParallel#parallelForBlocked}, and {@link TbbThreadingBridge}) with {@code tbbmalloc}-backed
 * {@link WorkerBufferPools}.
 * <p>
 * Automatically falls back to an internal {@link ThreadDispatcher} when native oneTBB libraries are not loaded
 * (e.g. in standalone unit test environments).
 * </p>
 */
public final class TbbThreadDispatcher implements IThreadDispatcher, AutoCloseable {

    private final int threadCount;
    private final WorkerBufferPools workerPools;
    private final boolean nativeTbbActive;
    private final ThreadDispatcher fallbackDispatcher;

    private volatile Object unmanagedContext;
    private volatile Object managedContext;

    private static volatile TbbThreadDispatcher DEFAULT_INSTANCE;

    /**
     * Returns a shared default oneTBB thread dispatcher instance.
     */
    public static TbbThreadDispatcher getDefault() {
        TbbThreadDispatcher inst = DEFAULT_INSTANCE;
        if (inst == null) {
            synchronized (TbbThreadDispatcher.class) {
                inst = DEFAULT_INSTANCE;
                if (inst == null) {
                    inst = new TbbThreadDispatcher();
                    DEFAULT_INSTANCE = inst;
                }
            }
        }
        return inst;
    }

    /**
     * Creates a default oneTBB dispatcher scaled to the host compute arena concurrency.
     */
    public TbbThreadDispatcher() {
        this(defaultWorkerCount(), 16384);
    }

    /**
     * Creates a oneTBB dispatcher with the specified thread count.
     *
     * @param threadCount Number of worker slots.
     */
    public TbbThreadDispatcher(int threadCount) {
        this(threadCount, 16384);
    }

    /**
     * Creates a oneTBB dispatcher with the specified thread count and worker pool block allocation size.
     *
     * @param threadCount                   Number of worker slots.
     * @param threadPoolBlockAllocationSize Minimum block allocation size per worker pool.
     */
    public TbbThreadDispatcher(int threadCount, int threadPoolBlockAllocationSize) {
        if (threadCount <= 0) {
            throw new IllegalArgumentException("Thread count must be positive.");
        }
        this.threadCount = threadCount;
        boolean tbbOk = false;
        try {
            TbbLoader.ensureLoaded();
            tbbOk = TbbLoader.isLoaded();
            if (tbbOk && !TbbThreadingBridge.isInitialized()) {
                TbbThreadingBridge.init();
            }
        } catch (Throwable ignored) {
            tbbOk = false;
        }
        this.nativeTbbActive = tbbOk;
        if (tbbOk) {
            this.workerPools = new WorkerBufferPools(threadCount, threadPoolBlockAllocationSize);
            this.fallbackDispatcher = null;
        } else {
            this.fallbackDispatcher = new ThreadDispatcher(threadCount, threadPoolBlockAllocationSize);
            this.workerPools = this.fallbackDispatcher.WorkerPools();
        }
    }

    private static int defaultWorkerCount() {
        try {
            TbbLoader.ensureLoaded();
            if (TbbLoader.isLoaded()) {
                int c = TbbTaskArena.COMPUTE_ARENA.getMaxConcurrency();
                if (c > 0) return c;
            }
        } catch (Throwable ignored) {
        }
        return Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    /**
     * Returns true if native Intel oneTBB scheduling is active.
     */
    public boolean isNativeTbbActive() {
        return nativeTbbActive;
    }

    @Override
    public int ThreadCount() {
        return threadCount;
    }

    @Override
    public Object UnmanagedContext() {
        return nativeTbbActive ? unmanagedContext : fallbackDispatcher.UnmanagedContext();
    }

    @Override
    public Object ManagedContext() {
        return nativeTbbActive ? managedContext : fallbackDispatcher.ManagedContext();
    }

    @Override
    public WorkerBufferPools WorkerPools() {
        return workerPools;
    }

    @Override
    public void DispatchWorkers(ThreadDispatcherWorker workerBody, int maximumWorkerCount, Object unmanagedContext, Object managedContext) {
        if (!nativeTbbActive) {
            fallbackDispatcher.DispatchWorkers(workerBody, maximumWorkerCount, unmanagedContext, managedContext);
            return;
        }
        int workersToRun = Math.min(threadCount, maximumWorkerCount);
        if (workersToRun <= 0) return;
        this.unmanagedContext = unmanagedContext;
        this.managedContext = managedContext;
        try {
            if (workersToRun == 1) {
                workerBody.accept(0, this);
            } else {
                TbbTaskArena.COMPUTE_ARENA.execute(() ->
                        TbbParallel.parallelForBlocked(0L, workersToRun, 1L, (start, end) -> {
                            for (long w = start; w < end; ++w) {
                                workerBody.accept((int) w, this);
                            }
                        }));
            }
        } finally {
            this.unmanagedContext = null;
            this.managedContext = null;
        }
    }

    @Override
    public void DispatchWorkers(IntConsumer workerBody, int maximumWorkerCount, Object unmanagedContext, Object managedContext) {
        if (!nativeTbbActive) {
            fallbackDispatcher.DispatchWorkers(workerBody, maximumWorkerCount, unmanagedContext, managedContext);
            return;
        }
        int workersToRun = Math.min(threadCount, maximumWorkerCount);
        if (workersToRun <= 0) return;
        this.unmanagedContext = unmanagedContext;
        this.managedContext = managedContext;
        try {
            if (workersToRun == 1) {
                workerBody.accept(0);
            } else {
                TbbTaskArena.COMPUTE_ARENA.execute(() ->
                        TbbParallel.parallelForBlocked(0L, workersToRun, 1L, (start, end) -> {
                            for (long w = start; w < end; ++w) {
                                workerBody.accept((int) w);
                            }
                        }));
            }
        } finally {
            this.unmanagedContext = null;
            this.managedContext = null;
        }
    }

    /**
     * Releases worker pools and any fallback threads.
     */
    public void Dispose() {
        if (fallbackDispatcher != null) {
            fallbackDispatcher.Dispose();
        } else {
            workerPools.Dispose();
        }
    }

    @Override
    public void close() {
        Dispose();
    }
}
