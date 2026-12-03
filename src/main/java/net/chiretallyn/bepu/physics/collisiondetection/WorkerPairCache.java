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

import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-worker pending pair additions and removals accumulated during narrow phase execution.
 * <p>Source: {@code BepuPhysics/CollisionDetection/WorkerPairCache.cs}</p>
 */
public final class WorkerPairCache {

    public final List<PendingAdd> PendingAdds;
    public final List<CollidablePair> PendingRemoves;
    public WorkerPairCache(BufferPool pool, int pendingCapacity) {
        this.PendingAdds = new ArrayList<>(Math.max(16, pendingCapacity));
        this.PendingRemoves = new ArrayList<>(Math.max(16, pendingCapacity));
    }

    public int Add(CollidablePair pair, PairCache.ConstraintCache cache) {
        int idx = PendingAdds.size();
        PendingAdds.add(new PendingAdd(pair, cache));
        return idx;
    }

    public void Remove(CollidablePair pair) {
        PendingRemoves.add(pair);
    }

    public void Dispose(BufferPool pool) {
        PendingAdds.clear();
        PendingRemoves.clear();
    }

    public static final class PendingAdd {
        public CollidablePair Pair;
        public PairCache.ConstraintCache Cache;

        public PendingAdd(CollidablePair pair, PairCache.ConstraintCache cache) {
            this.Pair = pair;
            this.Cache = cache;
        }
    }
}
