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
 * Builds compact sleeping pair cache sets when islands go to sleep.
 * <p>Source: {@code BepuPhysics/CollisionDetection/InactiveSetBuilder.cs}</p>
 */
public final class InactiveSetBuilder {

    public final List<SleepingPair> Pairs;

    public InactiveSetBuilder(BufferPool pool, int initialPairCapacity) {
        this.Pairs = new ArrayList<>(Math.max(4, initialPairCapacity));
    }

    public int Add(BufferPool pool, CollidablePair pair, PairCache.ConstraintCache cache) {
        int pairIndex = Pairs.size();
        Pairs.add(new SleepingPair(pair, cache.copy()));
        return pairIndex;
    }

    public SleepingSet FinalizeSet(BufferPool pool) {
        SleepingSet set = new SleepingSet();
        if (!Pairs.isEmpty()) {
            set.Pairs = new ArrayList<>(Pairs);
            Pairs.clear();
        }
        return set;
    }

    public void Dispose(BufferPool pool) {
        Pairs.clear();
    }

    public static final class SleepingPair {
        public CollidablePair Pair;
        public PairCache.ConstraintCache Cache;

        public SleepingPair(CollidablePair pair, PairCache.ConstraintCache cache) {
            this.Pair = pair;
            this.Cache = cache;
        }
    }

    public static final class SleepingSet {
        public List<SleepingPair> Pairs;

        public boolean Allocated() {
            return Pairs != null;
        }

        public void Dispose(BufferPool pool) {
            Pairs = null;
        }
    }
}
