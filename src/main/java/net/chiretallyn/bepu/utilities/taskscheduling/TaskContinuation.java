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

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Stores data relevant to tracking task completion and reporting completion for a continuation.
 * <p>Source: {@code BepuUtilities/TaskScheduling/TaskContinuation.cs}</p>
 */
public final class TaskContinuation {

    /**
     * Number of tasks not yet reported as complete in the continuation.
     */
    public final AtomicInteger RemainingTaskCounter = new AtomicInteger();
    /**
     * Task to run upon completion of the associated task.
     */
    public Task OnCompleted;

    public TaskContinuation() {
    }
}
