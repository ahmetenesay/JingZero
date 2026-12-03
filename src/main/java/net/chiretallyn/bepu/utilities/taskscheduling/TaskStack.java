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

import java.util.concurrent.atomic.AtomicReference;

/**
 * Manages a lock-free linked stack of tasks for cooperative work-stealing execution.
 * <p>Source: {@code BepuUtilities/TaskScheduling/TaskStack.cs}</p>
 */
public final class TaskStack {

    private final AtomicReference<Job> head = new AtomicReference<>(null);
    private Worker[] workers;
    private volatile boolean stop;

    /**
     * Constructs a new parallel task stack with default capacities (128 jobs, 128 continuations per block).
     */
    public TaskStack(BufferPool pool, IThreadDispatcher dispatcher, int workerCount) {
        this(pool, dispatcher, workerCount, 128, 128);
    }

    /**
     * Constructs a new parallel task stack.
     *
     * @param pool                      Buffer pool to allocate non-thread allocated resources from.
     * @param dispatcher                Thread dispatcher to pull thread pools from for thread allocations.
     * @param workerCount               Number of workers to allocate space for.
     * @param initialWorkerJobCapacity  Initial number of jobs to allocate space for in each worker.
     * @param continuationBlockCapacity Number of slots in each block of continuations per worker.
     */
    public TaskStack(BufferPool pool, IThreadDispatcher dispatcher, int workerCount, int initialWorkerJobCapacity, int continuationBlockCapacity) {
        this.workers = new Worker[workerCount];
        for (int i = 0; i < workerCount; ++i) {
            workers[i] = new Worker(i, dispatcher, initialWorkerJobCapacity, continuationBlockCapacity);
        }
        Reset(dispatcher);
    }

    /**
     * Convenience task function for requesting a stop on a {@link TaskStack} context.
     */
    public static void RequestStopTaskFunction(long id, Object untypedContext, int workerIndex, IThreadDispatcher dispatcher) {
        ((TaskStack) untypedContext).RequestStop();
    }

    /**
     * Creates a task representing a stop request.
     */
    public static Task GetRequestStopTask(TaskStack stack) {
        return new Task(TaskStack::RequestStopTaskFunction, stack);
    }

    /**
     * Worker loop popping and executing tasks until stopped.
     */
    public static void DispatchWorkerFunction(int workerIndex, IThreadDispatcher dispatcher) {
        TaskStack taskStack = (TaskStack) dispatcher.UnmanagedContext();
        int spin = 0;
        while (true) {
            switch (taskStack.TryPopAndRun(workerIndex, dispatcher)) {
                case Stop -> {
                    return;
                }
                case Success -> spin = 0;
                default -> {
                    if (++spin < 16) Thread.onSpinWait();
                    else Thread.yield();
                }
            }
        }
    }

    /**
     * Dispatches workers on {@code dispatcher} to execute tasks from {@code taskStack}.
     */
    public static void DispatchWorkers(IThreadDispatcher dispatcher, TaskStack taskStack, int maximumWorkerCount, Object managedContext) {
        dispatcher.DispatchWorkers(TaskStack::DispatchWorkerFunction, maximumWorkerCount, taskStack, managedContext);
    }

    public static void DispatchWorkers(IThreadDispatcher dispatcher, TaskStack taskStack, int maximumWorkerCount) {
        DispatchWorkers(dispatcher, taskStack, maximumWorkerCount, null);
    }

    public static void DispatchWorkers(IThreadDispatcher dispatcher, TaskStack taskStack) {
        DispatchWorkers(dispatcher, taskStack, Integer.MAX_VALUE, null);
    }

    /**
     * Returns the stack to a fresh state without reallocating.
     */
    public void Reset(IThreadDispatcher dispatcher) {
        for (Worker worker : workers) {
            worker.Reset(dispatcher.WorkerPools().get(worker.WorkerIndex));
        }
        stop = false;
        head.set(null);
    }

    /**
     * Returns resources held by the {@link TaskStack} to pools.
     */
    public void Dispose(BufferPool pool, IThreadDispatcher dispatcher) {
        for (Worker worker : workers) {
            worker.Dispose(dispatcher.WorkerPools().get(worker.WorkerIndex));
        }
        workers = null;
    }

    /**
     * Gets the approximate number of active tasks.
     */
    public int ApproximateTaskCount() {
        int sum = 0;
        Job job = head.get();
        while (job != null) {
            sum += Math.max(0, job.Counter.get());
            job = job.Previous;
        }
        return sum;
    }

    /**
     * Gets the approximate number of active continuations.
     */
    public int ApproximateContinuationCount() {
        int sum = 0;
        for (Worker worker : workers) {
            ContinuationBlock block = worker.ContinuationHead;
            while (block != null) {
                sum += block.Count;
                block = block.Previous;
            }
        }
        return sum;
    }

    /**
     * Allocates a continuation for a set of tasks.
     */
    public ContinuationHandle AllocateContinuation(int taskCount, int workerIndex, IThreadDispatcher dispatcher, Task onCompleted) {
        return workers[workerIndex].AllocateContinuation(taskCount, dispatcher, onCompleted);
    }

    public ContinuationHandle AllocateContinuation(int taskCount, int workerIndex, IThreadDispatcher dispatcher) {
        return AllocateContinuation(taskCount, workerIndex, dispatcher, null);
    }

    /**
     * Attempts to pop a task matching {@code filter} into {@code outTask}.
     */
    public PopTaskResult TryPop(IJobFilter filter, Task outTask) {
        Job job = head.get();
        while (true) {
            if (job == null) {
                return stop ? PopTaskResult.Stop : PopTaskResult.Empty;
            }
            if (!filter.AllowJob(job.Tag)) {
                job = job.Previous;
                continue;
            }
            if (job.TryPop(outTask)) {
                return PopTaskResult.Success;
            } else {
                head.compareAndSet(job, job.Previous);
                job = head.get();
            }
        }
    }

    /**
     * Attempts to pop any task into {@code outTask}.
     */
    public PopTaskResult TryPop(Task outTask) {
        return TryPop(IJobFilter.AllowAllJobs.INSTANCE, outTask);
    }

    /**
     * Attempts to pop a task matching {@code filter} and run it.
     */
    public PopTaskResult TryPopAndRun(IJobFilter filter, int workerIndex, IThreadDispatcher dispatcher) {
        Task task = new Task();
        PopTaskResult result = TryPop(filter, task);
        if (result == PopTaskResult.Success) {
            task.Run(workerIndex, dispatcher);
        }
        return result;
    }

    /**
     * Attempts to pop any task and run it.
     */
    public PopTaskResult TryPopAndRun(int workerIndex, IThreadDispatcher dispatcher) {
        return TryPopAndRun(IJobFilter.AllowAllJobs.INSTANCE, workerIndex, dispatcher);
    }

    /**
     * Pushes a set of tasks unsafely (single-threaded only).
     */
    public void PushUnsafely(Task[] tasks, int workerIndex, IThreadDispatcher dispatcher, long tag) {
        Job job = workers[workerIndex].AllocateJob(tasks, tag, dispatcher);
        job.Previous = head.get();
        head.set(job);
    }

    public void PushUnsafely(Task task, int workerIndex, IThreadDispatcher dispatcher, long tag) {
        PushUnsafely(new Task[]{task}, workerIndex, dispatcher, tag);
    }

    public void PushUnsafely(Task task, int workerIndex, IThreadDispatcher dispatcher) {
        PushUnsafely(new Task[]{task}, workerIndex, dispatcher, 0L);
    }

    /**
     * Thread-safely pushes a set of tasks onto the stack.
     */
    public void Push(Task[] tasks, int workerIndex, IThreadDispatcher dispatcher, long tag) {
        Job job = workers[workerIndex].AllocateJob(tasks, tag, dispatcher);
        while (true) {
            Job prev = head.get();
            job.Previous = prev;
            if (head.compareAndSet(prev, job)) {
                break;
            }
        }
    }

    public void Push(Task task, int workerIndex, IThreadDispatcher dispatcher, long tag) {
        Push(new Task[]{task}, workerIndex, dispatcher, tag);
    }

    /**
     * Pushes a set of tasks with a freshly allocated continuation.
     */
    public ContinuationHandle AllocateContinuationAndPush(Task[] tasks, int workerIndex, IThreadDispatcher dispatcher, long tag, Task onComplete) {
        ContinuationHandle handle = AllocateContinuation(tasks.length, workerIndex, dispatcher, onComplete);
        for (Task task : tasks) {
            assert !task.Continuation.Initialized();
            task.Continuation = handle;
        }
        Push(tasks, workerIndex, dispatcher, tag);
        return handle;
    }

    public ContinuationHandle AllocateContinuationAndPush(Task task, int workerIndex, IThreadDispatcher dispatcher, long tag, Task onComplete) {
        return AllocateContinuationAndPush(new Task[]{task}, workerIndex, dispatcher, tag, onComplete);
    }

    public ContinuationHandle AllocateContinuationAndPush(Task[] tasks, int workerIndex, IThreadDispatcher dispatcher, long tag) {
        return AllocateContinuationAndPush(tasks, workerIndex, dispatcher, tag, null);
    }

    public ContinuationHandle AllocateContinuationAndPush(Task[] tasks, int workerIndex, IThreadDispatcher dispatcher) {
        return AllocateContinuationAndPush(tasks, workerIndex, dispatcher, 0L, null);
    }

    /**
     * Waits for a continuation to complete, executing eligible tasks while waiting.
     */
    public void WaitForCompletion(IJobFilter filter, ContinuationHandle continuation, int workerIndex, IThreadDispatcher dispatcher) {
        assert continuation.Initialized();
        Task fillerTask = new Task();
        int spin = 0;
        while (!continuation.Completed()) {
            PopTaskResult result = TryPop(filter, fillerTask);
            if (result == PopTaskResult.Stop) {
                return;
            }
            if (result == PopTaskResult.Success) {
                fillerTask.Run(workerIndex, dispatcher);
                spin = 0;
            } else {
                if (++spin < 16) {
                    Thread.onSpinWait();
                } else {
                    Thread.yield();
                }
            }
        }
    }

    public void WaitForCompletion(ContinuationHandle continuation, int workerIndex, IThreadDispatcher dispatcher) {
        WaitForCompletion(IJobFilter.AllowAllJobs.INSTANCE, continuation, workerIndex, dispatcher);
    }

    /**
     * Pushes tasks and blocks until all complete, cooperatively running work.
     */
    public void RunTasks(Task[] tasks, int workerIndex, IThreadDispatcher dispatcher, IJobFilter filter, long tag) {
        if (tasks.length == 0) return;
        ContinuationHandle continuationHandle = ContinuationHandle.Null;
        if (tasks.length > 1) {
            int taskCount = tasks.length - 1;
            Task[] tasksToPush = new Task[taskCount];
            continuationHandle = workers[workerIndex].AllocateContinuation(taskCount, dispatcher, null);
            for (int i = 0; i < taskCount; ++i) {
                Task t = tasks[i + 1];
                assert !t.Continuation.Initialized();
                t.Continuation = continuationHandle;
                tasksToPush[i] = t;
            }
            Push(tasksToPush, workerIndex, dispatcher, tag);
        }
        Task task0 = tasks[0];
        task0.Function.invoke(task0.Id, task0.Context, workerIndex, dispatcher);
        if (tasks.length > 1) {
            WaitForCompletion(filter, continuationHandle, workerIndex, dispatcher);
        }
    }

    public void RunTasks(Task[] tasks, int workerIndex, IThreadDispatcher dispatcher, long tag) {
        RunTasks(tasks, workerIndex, dispatcher, IJobFilter.AllowAllJobs.INSTANCE, tag);
    }

    public void RunTasks(Task[] tasks, int workerIndex, IThreadDispatcher dispatcher) {
        RunTasks(tasks, workerIndex, dispatcher, IJobFilter.AllowAllJobs.INSTANCE, 0L);
    }

    public void RunTask(Task task, int workerIndex, IThreadDispatcher dispatcher, long tag) {
        RunTasks(new Task[]{task}, workerIndex, dispatcher, tag);
    }

    /**
     * Requests that all workers stop once no tasks remain.
     */
    public void RequestStop() {
        stop = true;
    }

    /**
     * Pushes a for loop onto the stack (not thread safe).
     */
    public void PushForUnsafely(Task.TaskFunction function, Object context, int inclusiveStartIndex, int iterationCount, int workerIndex, IThreadDispatcher dispatcher, long tag, ContinuationHandle continuation) {
        Task[] tasks = new Task[iterationCount];
        for (int i = 0; i < iterationCount; ++i) {
            tasks[i] = new Task(function, context, i + inclusiveStartIndex, continuation);
        }
        PushUnsafely(tasks, workerIndex, dispatcher, tag);
    }

    /**
     * Pushes a for loop onto the stack.
     */
    public void PushFor(Task.TaskFunction function, Object context, int inclusiveStartIndex, int iterationCount, int workerIndex, IThreadDispatcher dispatcher, long tag, ContinuationHandle continuation) {
        Task[] tasks = new Task[iterationCount];
        for (int i = 0; i < iterationCount; ++i) {
            tasks[i] = new Task(function, context, i + inclusiveStartIndex, continuation);
        }
        Push(tasks, workerIndex, dispatcher, tag);
    }

    /**
     * Executes a parallel for loop over {@code [inclusiveStartIndex, inclusiveStartIndex + iterationCount)}.
     */
    public void For(Task.TaskFunction function, Object context, int inclusiveStartIndex, int iterationCount, int workerIndex, IThreadDispatcher dispatcher, IJobFilter filter, long tag) {
        if (iterationCount <= 0) return;
        Task[] tasks = new Task[iterationCount];
        for (int i = 0; i < iterationCount; ++i) {
            tasks[i] = new Task(function, context, inclusiveStartIndex + i);
        }
        RunTasks(tasks, workerIndex, dispatcher, filter, tag);
    }

    public void For(Task.TaskFunction function, Object context, int inclusiveStartIndex, int iterationCount, int workerIndex, IThreadDispatcher dispatcher, long tag) {
        For(function, context, inclusiveStartIndex, iterationCount, workerIndex, dispatcher, IJobFilter.AllowAllJobs.INSTANCE, tag);
    }
}
