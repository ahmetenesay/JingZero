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

/**
 * Description of a task to be submitted to a {@link TaskStack}.
 * <p>Source: {@code BepuUtilities/TaskScheduling/Task.cs}</p>
 */
public final class Task {

    /**
     * Function to be executed by the task.
     */
    public TaskFunction Function;
    /**
     * Context to be passed into {@link #Function}.
     */
    public Object Context;
    /**
     * Continuation to be notified after this task completes, if any.
     */
    public ContinuationHandle Continuation;
    /**
     * User-provided identifier of this task.
     */
    public long Id;
    public Task() {
        this.Continuation = ContinuationHandle.Null;
    }

    public Task(TaskFunction function) {
        this(function, null, 0L, ContinuationHandle.Null);
    }

    public Task(TaskFunction function, Object context) {
        this(function, context, 0L, ContinuationHandle.Null);
    }

    public Task(TaskFunction function, Object context, long taskId) {
        this(function, context, taskId, ContinuationHandle.Null);
    }

    /**
     * Creates a new task.
     *
     * @param function     Function to be executed by the task.
     * @param context      Context to pass to {@code function}.
     * @param taskId       Id of this task.
     * @param continuation Continuation to notify upon completion, if any.
     */
    public Task(TaskFunction function, Object context, long taskId, ContinuationHandle continuation) {
        this.Function = function;
        this.Context = context;
        this.Id = taskId;
        this.Continuation = continuation == null ? ContinuationHandle.Null : continuation;
    }

    /**
     * Copies fields from {@code other} into {@code this}.
     */
    public void copyFrom(Task other) {
        this.Function = other.Function;
        this.Context = other.Context;
        this.Continuation = other.Continuation;
        this.Id = other.Id;
    }

    /**
     * Runs the task and, if necessary, notifies the associated continuation of its completion.
     *
     * @param workerIndex Worker index to pass to the function.
     * @param dispatcher  Dispatcher running this task.
     */
    public void Run(int workerIndex, IThreadDispatcher dispatcher) {
        assert !Continuation.Completed() && Function != null;
        Function.invoke(Id, Context, workerIndex, dispatcher);
        if (Continuation.Initialized()) {
            Continuation.NotifyTaskCompleted(workerIndex, dispatcher);
        }
    }

    /**
     * Functional interface matching BEPU's C# task function pointer signature
     * {@code delegate*<long, void*, int, IThreadDispatcher, void>}.
     */
    @FunctionalInterface
    public interface TaskFunction {
        void invoke(long id, Object context, int workerIndex, IThreadDispatcher dispatcher);
    }
}
