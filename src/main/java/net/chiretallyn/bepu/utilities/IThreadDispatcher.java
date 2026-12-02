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

import java.util.function.IntConsumer;

/**
 * Provides multithreading dispatch primitives, a thread count, and per-thread resource pools for the simulation to use.
 * <p>Source: {@code BepuUtilities/IThreadDispatcher.cs}</p>
 */
public interface IThreadDispatcher {

    /**
     * Gets the number of workers available in the thread dispatcher.
     *
     * @return Number of available independent worker threads.
     */
    int ThreadCount();

    /**
     * Gets the unmanaged/untyped context associated with the current dispatch, if any.
     *
     * @return Unmanaged context object or pointer, or {@code null}.
     */
    Object UnmanagedContext();

    /**
     * Gets the managed context associated with the current dispatch, if any.
     *
     * @return Managed context object, or {@code null}.
     */
    Object ManagedContext();

    /**
     * Dispatches all the available workers up to {@code maximumWorkerCount}.
     *
     * @param workerBody         Worker function receiving {@code (workerIndex, dispatcher)}.
     * @param maximumWorkerCount Maximum number of workers to dispatch.
     * @param unmanagedContext   Unmanaged context of the dispatch.
     * @param managedContext     Managed context of the dispatch.
     */
    void DispatchWorkers(ThreadDispatcherWorker workerBody, int maximumWorkerCount, Object unmanagedContext, Object managedContext);

    /**
     * Dispatches all the available workers with default contexts.
     *
     * @param workerBody Worker function receiving {@code (workerIndex, dispatcher)}.
     */
    default void DispatchWorkers(ThreadDispatcherWorker workerBody) {
        DispatchWorkers(workerBody, Integer.MAX_VALUE, null, null);
    }

    /**
     * Dispatches all the available workers invoking an {@link IntConsumer} with each worker index.
     *
     * @param workerBody         Delegate to be invoked on every worker.
     * @param maximumWorkerCount Maximum number of workers to dispatch.
     * @param unmanagedContext   Unmanaged context of the dispatch.
     * @param managedContext     Managed context of the dispatch.
     */
    void DispatchWorkers(IntConsumer workerBody, int maximumWorkerCount, Object unmanagedContext, Object managedContext);

    /**
     * Dispatches all the available workers with a null context.
     *
     * @param workerBody Delegate to be invoked on every worker.
     */
    default void DispatchWorkers(IntConsumer workerBody) {
        DispatchWorkers(workerBody, Integer.MAX_VALUE, null, null);
    }

    /**
     * Dispatches up to {@code maximumWorkerCount} workers with a null context.
     *
     * @param workerBody         Delegate to be invoked on every worker.
     * @param maximumWorkerCount Maximum number of workers to dispatch.
     */
    default void DispatchWorkers(IntConsumer workerBody, int maximumWorkerCount) {
        DispatchWorkers(workerBody, maximumWorkerCount, null, null);
    }

    /**
     * Gets the set of memory pools associated with thread workers.
     *
     * @return Worker buffer pools.
     */
    WorkerBufferPools WorkerPools();

    /**
     * Function to be invoked on a worker thread in an {@link IThreadDispatcher}.
     */
    @FunctionalInterface
    interface ThreadDispatcherWorker {
        /**
         * Executes worker logic.
         *
         * @param workerIndex Index of the worker executing this function.
         * @param dispatcher  Dispatcher invoking the worker.
         */
        void accept(int workerIndex, IThreadDispatcher dispatcher);
    }
}
