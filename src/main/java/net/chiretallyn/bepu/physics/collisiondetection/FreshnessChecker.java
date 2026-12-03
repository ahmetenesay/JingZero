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
package net.chiretallyn.bepu.physics.collisiondetection;

/**
 * Inspects pair freshness flags after narrow phase overlap processing and enqueues stale contact constraints for removal.
 * <p>Source: {@code BepuPhysics/CollisionDetection/FreshnessChecker.cs}</p>
 */
public final class FreshnessChecker {
    private final PairCache pairCache;
    private final ConstraintRemover constraintRemover;

    public FreshnessChecker(NarrowPhase narrowPhase) {
        this.pairCache = narrowPhase.PairCache;
        this.constraintRemover = narrowPhase.ConstraintRemover;
    }

    /**
     * Checks all active pairs in {@code [start, end)} and schedules stale ones for removal.
     */
    public void CheckFreshnessInRegion(int workerIndex, int start, int end) {
        byte[] freshness = pairCache.PairFreshness;
        WorkerPairCache workerPending = pairCache.WorkerPendingChanges[workerIndex];
        for (int i = start; i < end; ++i) {
            if (freshness[i] == 0) {
                CollidablePair pair = pairCache.Mapping.Keys.get(i);
                PairCache.ConstraintCache cache = pairCache.Mapping.Values.get(i);
                constraintRemover.EnqueueRemoval(workerIndex, cache.ConstraintHandle);
                workerPending.Remove(pair);
            }
        }
    }
}
