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
 * Refers to a continuation within a {@link TaskStack}.
 * <p>Source: {@code BepuUtilities/TaskScheduling/ContinuationHandle.cs}</p>
 */
public final class ContinuationHandle {

    /**
     * Gets a null continuation handle.
     */
    public static final ContinuationHandle Null = new ContinuationHandle(null);

    private final TaskContinuation continuation;

    ContinuationHandle(TaskContinuation continuation) {
        this.continuation = continuation;
    }

    /**
     * Gets whether the tasks associated with this continuation have completed.
     * If the continuation has not been initialized, this returns false.
     *
     * @return True if initialized and remaining task counter {@code <= 0}.
     */
    public boolean Completed() {
        return Initialized() && continuation.RemainingTaskCounter.get() <= 0;
    }

    /**
     * Retrieves the underlying continuation data for this handle.
     *
     * @return Backing {@link TaskContinuation}.
     */
    public TaskContinuation Continuation() {
        return continuation;
    }

    /**
     * Gets whether this handle ever represented an allocated handle.
     *
     * @return True if backed by a non-null continuation.
     */
    public boolean Initialized() {
        return continuation != null;
    }

    /**
     * Notifies the continuation that one task was completed.
     *
     * @param workerIndex Worker index to pass to the continuation's delegate, if any.
     * @param dispatcher  Dispatcher to pass to the continuation's delegate, if any.
     */
    public void NotifyTaskCompleted(int workerIndex, IThreadDispatcher dispatcher) {
        assert !Completed();
        int counter = continuation.RemainingTaskCounter.decrementAndGet();
        assert counter >= 0 : "The counter should not go negative. Was notify called too many times?";
        if (counter == 0) {
            if (continuation.OnCompleted != null && continuation.OnCompleted.Function != null) {
                continuation.OnCompleted.Function.invoke(
                        continuation.OnCompleted.Id,
                        continuation.OnCompleted.Context,
                        workerIndex,
                        dispatcher);
            }
        }
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof ContinuationHandle other && other.continuation == this.continuation;
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(continuation);
    }
}
