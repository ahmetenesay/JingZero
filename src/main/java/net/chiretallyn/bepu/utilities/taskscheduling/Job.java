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

import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lock-free batch of tasks pushed together onto a {@link TaskStack}.
 * <p>Source: {@code BepuUtilities/TaskScheduling/Job.cs}</p>
 */
final class Job {

    public final Task[] Tasks;
    public final long Tag;
    public final AtomicInteger Counter;
    public volatile Job Previous;

    private Job(Task[] sourceTasks, long tag) {
        this.Tasks = sourceTasks.clone();
        this.Tag = tag;
        this.Counter = new AtomicInteger(sourceTasks.length);
        this.Previous = null;
    }

    public static Job Create(Task[] sourceTasks, long tag, BufferPool pool) {
        return new Job(sourceTasks, tag);
    }

    /**
     * Attempts to pop a task from the job.
     *
     * @param outTask Popped task carrier populated if available.
     * @return True if a task was available to pop, false otherwise.
     */
    boolean TryPop(Task outTask) {
        int newCount = Counter.decrementAndGet();
        if (newCount >= 0) {
            Task t = Tasks[newCount];
            assert t.Function != null;
            outTask.copyFrom(t);
            return true;
        }
        return false;
    }

    public void Dispose(BufferPool pool) {
        Previous = null;
    }
}
