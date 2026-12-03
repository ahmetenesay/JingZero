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
package net.chiretallyn.bepu.physics.collisiondetection.sweeptasks;

import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.ConvexCompoundTaskOverlaps;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Stores per-child swept overlap lists for compound-compound and compound-mesh sweep queries.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/CompoundPairSweepOverlaps.cs}</p>
 */
public final class CompoundPairSweepOverlaps {

    public final int ChildCount;
    private final ConvexCompoundTaskOverlaps.ChildOverlapsCollection[] childOverlaps;

    public CompoundPairSweepOverlaps(BufferPool pool, int childCount) {
        this.ChildCount = childCount;
        this.childOverlaps = new ConvexCompoundTaskOverlaps.ChildOverlapsCollection[childCount];
        for (int i = 0; i < childCount; ++i) {
            this.childOverlaps[i] = new ConvexCompoundTaskOverlaps.ChildOverlapsCollection();
        }
    }

    public ConvexCompoundTaskOverlaps.ChildOverlapsCollection GetOverlapsForChild(int childIndex) {
        return childOverlaps[childIndex];
    }

    public void Dispose(BufferPool pool) {
        for (int i = 0; i < ChildCount; ++i) {
            childOverlaps[i].Count = 0;
            childOverlaps[i].Overlaps = null;
        }
    }
}
