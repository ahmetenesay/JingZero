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

/**
 * Stores per-child overlap collections and query bounds for compound-compound and compound-mesh pairs.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/CompoundPairOverlaps.cs}</p>
 */
public record CompoundPairOverlaps(PairEntry[] Pairs) {

    public CompoundPairOverlaps(int pairCount) {
        this(new PairEntry[pairCount]);
        for (int i = 0; i < pairCount; ++i) {
            this.Pairs[i] = new PairEntry();
        }
    }

    public void InitPair(int pairIndex, int childCountA) {
        PairEntry e = Pairs[pairIndex];
        e.ChildOverlaps = new ConvexCompoundTaskOverlaps.ChildOverlapsCollection[childCountA];
        e.ChildQueries = new OverlapQueryForPair[childCountA];
        for (int i = 0; i < childCountA; ++i) {
            e.ChildOverlaps[i] = new ConvexCompoundTaskOverlaps.ChildOverlapsCollection();
            e.ChildQueries[i] = new OverlapQueryForPair();
        }
    }

    public void Dispose(BufferPool pool) {
        for (int i = 0; i < Pairs.length; ++i) {
            Pairs[i] = null;
        }
    }

    public static final class PairEntry {
        public ConvexCompoundTaskOverlaps.ChildOverlapsCollection[] ChildOverlaps;
        public OverlapQueryForPair[] ChildQueries;
    }
}
