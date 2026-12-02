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
package net.chiretallyn.bepu.physics;

/**
 * Behaves like a framework SpinWait, but never voluntarily relinquishes the timeslice to off-core threads.
 * <p>Source: {@code BepuPhysics/LocalSpinWait.cs}</p>
 *
 * <p>Remarks:
 * <ol>
 * <li>The framework spinwait relies on spins for quite a while before resorting to any form of timeslice surrender.
 * Empirically, this is not ideal for the solver - if the sync condition isn't met within several nanoseconds, it will tend to be some microseconds away.
 * This spinwait is much more aggressive about moving to yields.</li>
 * <li>After a number of yields, the framework SpinWait will resort to calling Sleep.
 * This widens the potential set of schedulable threads to those not native to the current core. If we permit that transition, it is likely to evict cached solver data.</li>
 * </ol>
 * </p>
 */
public final class LocalSpinWait {
    /**
     * Number of exponential spins before switching to {@link Thread#yield()}.
     */
    public static final int YieldThreshold = 3;
    /**
     * Number of spins performed so far before reaching {@link #YieldThreshold}.
     */
    public int WaitCount;

    /**
     * Performs a single spin iteration, pausing CPU execution or yielding to another thread on the same core.
     */
    public void SpinOnce() {
        if (WaitCount >= YieldThreshold) {
            Thread.yield();
        } else {
            int iterations = 1 << WaitCount;
            for (int i = 0; i < iterations; ++i) {
                Thread.onSpinWait();
            }
            ++WaitCount;
        }
    }

    /**
     * Resets the wait count to zero for reuse.
     */
    public void Reset() {
        WaitCount = 0;
    }
}
