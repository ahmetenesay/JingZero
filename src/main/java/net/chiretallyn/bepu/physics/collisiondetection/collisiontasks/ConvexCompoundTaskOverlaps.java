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
package net.chiretallyn.bepu.physics.collisiondetection.collisiontasks;

import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.Arrays;

/**
 * Stores per-pair local overlap results and query bounds for convex-compound collision batches.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/ConvexCompoundTaskOverlaps.cs}</p>
 */
public final class ConvexCompoundTaskOverlaps implements ICollisionTaskOverlaps<ConvexCompoundTaskOverlaps.ChildOverlapsCollection> {

    public final ChildOverlapsCollection[] PairOverlaps;
    public final OverlapQueryForPair[] PairQueries;
    public ConvexCompoundTaskOverlaps(int pairCount) {
        this.PairOverlaps = new ChildOverlapsCollection[pairCount];
        this.PairQueries = new OverlapQueryForPair[pairCount];
        for (int i = 0; i < pairCount; ++i) {
            this.PairOverlaps[i] = new ChildOverlapsCollection();
            this.PairQueries[i] = new OverlapQueryForPair();
        }
    }

    @Override
    public ChildOverlapsCollection GetOverlapsForPair(int subpairIndex) {
        return PairOverlaps[subpairIndex];
    }

    public OverlapQueryForPair GetQueryForPair(int pairIndex) {
        return PairQueries[pairIndex];
    }

    public void Dispose(BufferPool pool) {
        Arrays.fill(PairOverlaps, null);
    }

    public static final class ChildOverlapsCollection implements ICollisionTaskSubpairOverlaps {
        public int[] Overlaps;
        public int Count;
        public int ChildIndex;

        public int Allocate(BufferPool pool) {
            if (Overlaps == null) {
                Overlaps = new int[8];
            } else if (Count == Overlaps.length) {
                Overlaps = Arrays.copyOf(Overlaps, Overlaps.length * 2);
            }
            return Count++;
        }

        @Override
        public void Add(int value, BufferPool pool) {
            int idx = Allocate(pool);
            Overlaps[idx] = value;
        }

        public void add(int value, BufferPool pool) {
            Add(value, pool);
        }
    }
}
