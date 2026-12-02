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

import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

/**
 * Provides a pure Java 1:1 {@link IThreadDispatcher} implementation matching BEPUphysics v2. Not reentrant.
 * <p>Note: In JingZero, {@link TbbThreadDispatcher} backed by Intel oneTBB is the default active dispatcher;
 * this class is preserved 1:1 for full API fidelity and fallback compatibility.</p>
 * <p>Source: {@code BepuUtilities/ThreadDispatcher.cs}</p>
 */
public class ThreadDispatcher implements IThreadDispatcher, AutoCloseable {

    private final int threadCount;
    private final Worker[] workers;
    private final Semaphore finished = new Semaphore(0);
    private final WorkerBufferPools workerPools;
    private final AtomicInteger remainingWorkerCounter = new AtomicInteger();
    private volatile WorkerType workerType;
    private volatile IntConsumer managedWorker;
    private volatile ThreadDispatcherWorker unmanagedWorker;
    private volatile Object unmanagedContext;
    private volatile Object managedContext;
    private volatile boolean disposed;

    /**
     * Creates a new thread dispatcher with the given number of threads and default 16384B worker pool block size.
     *
     * @param threadCount Number of threads to dispatch on each invocation.
     */
    public ThreadDispatcher(int threadCount) {
        this(threadCount, 16384);
    }

    /**
     * Creates a new thread dispatcher with the given number of threads.
     *
     * @param threadCount                   Number of threads to dispatch on each invocation.
     * @param threadPoolBlockAllocationSize Size of memory blocks to allocate for thread pools.
     */
    public ThreadDispatcher(int threadCount, int threadPoolBlockAllocationSize) {
        if (threadCount <= 0) {
            throw new IllegalArgumentException("Thread count must be positive.");
        }
        this.threadCount = threadCount;
        this.workers = new Worker[threadCount - 1];
        for (int i = 0; i < workers.length; ++i) {
            final int workerIndex = i + 1;
            final Worker w = new Worker(() -> WorkerLoop(workerIndex), workerIndex);
            workers[i] = w;
            w.thread.start();
        }
        this.workerPools = new WorkerBufferPools(threadCount, threadPoolBlockAllocationSize);
    }

    @Override
    public int ThreadCount() {
        return threadCount;
    }

    @Override
    public WorkerBufferPools WorkerPools() {
        return workerPools;
    }

    @Override
    public Object UnmanagedContext() {
        return unmanagedContext;
    }

    @Override
    public Object ManagedContext() {
        return managedContext;
    }

    private void DispatchThread(int workerIndex) {
        if (workerType == WorkerType.Managed) {
            managedWorker.accept(workerIndex);
        } else {
            unmanagedWorker.accept(workerIndex, this);
        }
        if (remainingWorkerCounter.decrementAndGet() == -1) {
            finished.release();
        }
    }

    private void WorkerLoop(int workerIndex) {
        Semaphore signal = workers[workerIndex - 1].signal;
        while (true) {
            signal.acquireUninterruptibly();
            if (disposed) {
                return;
            }
            DispatchThread(workerIndex);
        }
    }

    private void SignalThreads(int maximumWorkerCount) {
        int maximumWorkersToSignal = maximumWorkerCount - 1;
        int workersToSignal = Math.min(maximumWorkersToSignal, workers.length);
        remainingWorkerCounter.set(workersToSignal);
        for (int i = 0; i < workersToSignal; ++i) {
            workers[i].signal.release();
        }
    }

    @Override
    public void DispatchWorkers(ThreadDispatcherWorker workerBody, int maximumWorkerCount, Object unmanagedContext, Object managedContext) {
        assert this.managedWorker == null && this.unmanagedWorker == null;
        this.unmanagedContext = unmanagedContext;
        this.managedContext = managedContext;
        if (maximumWorkerCount > 1 && threadCount > 1) {
            this.workerType = WorkerType.Unmanaged;
            this.unmanagedWorker = workerBody;
            SignalThreads(maximumWorkerCount);
            DispatchThread(0);
            finished.acquireUninterruptibly();
            this.unmanagedWorker = null;
        } else if (maximumWorkerCount >= 1) {
            workerBody.accept(0, this);
        }
        this.unmanagedContext = null;
        this.managedContext = null;
    }

    @Override
    public void DispatchWorkers(IntConsumer workerBody, int maximumWorkerCount, Object unmanagedContext, Object managedContext) {
        assert this.managedWorker == null && this.unmanagedWorker == null;
        this.unmanagedContext = unmanagedContext;
        this.managedContext = managedContext;
        if (maximumWorkerCount > 1 && threadCount > 1) {
            this.workerType = WorkerType.Managed;
            this.managedWorker = workerBody;
            SignalThreads(maximumWorkerCount);
            DispatchThread(0);
            finished.acquireUninterruptibly();
            this.managedWorker = null;
        } else if (maximumWorkerCount >= 1) {
            workerBody.accept(0);
        }
        this.unmanagedContext = null;
        this.managedContext = null;
    }

    /**
     * Waits for all pending work to complete and then disposes all workers.
     */
    public void Dispose() {
        if (!disposed) {
            disposed = true;
            SignalThreads(threadCount);
            for (Worker worker : workers) {
                try {
                    worker.thread.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            workerPools.Dispose();
        }
    }

    @Override
    public void close() {
        Dispose();
    }

    private enum WorkerType {
        Managed,
        Unmanaged
    }

    private static final class Worker {
        final Thread thread;
        final Semaphore signal = new Semaphore(0);

        Worker(Runnable target, int index) {
            this.thread = new Thread(target, "Bepu-Worker-" + index);
            this.thread.setDaemon(true);
        }
    }
}
