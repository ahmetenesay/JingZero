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

/**
 * Stores a block of task continuations that maintains a reference to previous blocks.
 * <p>Source: {@code BepuUtilities/TaskScheduling/ContinuationBlock.cs}</p>
 */
final class ContinuationBlock {

    public final TaskContinuation[] Continuations;
    public ContinuationBlock Previous;
    public int Count;

    private ContinuationBlock(int continuationCapacity) {
        this.Continuations = new TaskContinuation[continuationCapacity];
        for (int i = 0; i < continuationCapacity; ++i) {
            this.Continuations[i] = new TaskContinuation();
        }
        this.Count = 0;
        this.Previous = null;
    }

    public static ContinuationBlock Create(int continuationCapacity, BufferPool pool) {
        return new ContinuationBlock(continuationCapacity);
    }

    public TaskContinuation TryAllocateContinuation() {
        if (Count < Continuations.length) {
            return Continuations[Count++];
        }
        return null;
    }

    public void Dispose(BufferPool pool) {
        ContinuationBlock prev = Previous;
        Previous = null;
        Count = 0;
        if (prev != null) {
            prev.Dispose(pool);
        }
    }
}
