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
package net.chiretallyn.bepu.utilities.taskscheduling;

import net.chiretallyn.bepu.utilities.IThreadDispatcher;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.ArrayList;

/**
 * Per-worker job and continuation allocator inside a {@link TaskStack}.
 * <p>Source: {@code BepuUtilities/TaskScheduling/Worker.cs}</p>
 */
final class Worker {

    public final ArrayList<Job> AllocatedJobs;
    public final int WorkerIndex;
    public ContinuationBlock ContinuationHead;

    public Worker(int workerIndex, IThreadDispatcher dispatcher, int initialJobCapacity, int continuationBlockCapacity) {
        BufferPool threadPool = dispatcher.WorkerPools().get(workerIndex);
        this.WorkerIndex = workerIndex;
        this.AllocatedJobs = new ArrayList<>(initialJobCapacity);
        this.ContinuationHead = ContinuationBlock.Create(continuationBlockCapacity, threadPool);
    }

    public void Dispose(BufferPool threadPool) {
        for (Job job : AllocatedJobs) {
            job.Dispose(threadPool);
        }
        AllocatedJobs.clear();
        if (ContinuationHead != null) {
            ContinuationHead.Dispose(threadPool);
            ContinuationHead = null;
        }
    }

    void Reset(BufferPool threadPool) {
        for (Job job : AllocatedJobs) {
            job.Dispose(threadPool);
        }
        AllocatedJobs.clear();
        int capacity = ContinuationHead.Continuations.length;
        ContinuationHead.Dispose(threadPool);
        ContinuationHead = ContinuationBlock.Create(capacity, threadPool);
    }

    /**
     * Pushes a set of tasks onto the worker's allocated job list.
     */
    Job AllocateJob(Task[] tasks, long tag, IThreadDispatcher dispatcher) {
        assert tasks.length > 0 : "Probably shouldn't be trying to push zero tasks.";
        BufferPool threadPool = dispatcher.WorkerPools().get(WorkerIndex);
        Job job = Job.Create(tasks, tag, threadPool);
        AllocatedJobs.add(job);
        return job;
    }

    /**
     * Allocates a continuation for a set of tasks.
     */
    public ContinuationHandle AllocateContinuation(int taskCount, IThreadDispatcher dispatcher, Task onCompleted) {
        TaskContinuation continuation = ContinuationHead.TryAllocateContinuation();
        if (continuation == null) {
            ContinuationBlock newBlock = ContinuationBlock.Create(
                    ContinuationHead.Continuations.length,
                    dispatcher.WorkerPools().get(WorkerIndex));
            newBlock.Previous = ContinuationHead;
            ContinuationHead = newBlock;
            continuation = ContinuationHead.TryAllocateContinuation();
            assert continuation != null;
        }
        continuation.OnCompleted = onCompleted;
        continuation.RemainingTaskCounter.set(taskCount);
        return new ContinuationHandle(continuation);
    }
}
