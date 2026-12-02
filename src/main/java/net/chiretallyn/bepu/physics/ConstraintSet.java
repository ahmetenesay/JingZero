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

import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.ArrayList;

/**
 * Stores a collection of constraint batches belonging to either the active set or an inactive sleeping island.
 * <p>Source: {@code BepuPhysics/ConstraintSet.cs}</p>
 */
public final class ConstraintSet {
    /**
     * List of constraint batches in this set.
     */
    public ArrayList<ConstraintBatch> Batches;
    /**
     * Fallback batch tracking bodies with constraints beyond {@link Solver#FallbackBatchThreshold}.
     */
    public SequentialFallbackBatch SequentialFallback;
    private boolean allocated;

    /**
     * Constructs an unallocated constraint set.
     */
    public ConstraintSet() {
        this.Batches = null;
        this.SequentialFallback = new SequentialFallbackBatch();
        this.allocated = false;
    }

    /**
     * Constructs an allocated constraint set with the given initial batch capacity.
     *
     * @param pool                 Buffer pool (kept for 1:1 signature compatibility).
     * @param initialBatchCapacity Initial batch capacity.
     */
    public ConstraintSet(BufferPool pool, int initialBatchCapacity) {
        this.Batches = new ArrayList<>(Math.max(1, initialBatchCapacity));
        this.SequentialFallback = new SequentialFallbackBatch();
        this.allocated = true;
    }

    /**
     * Gets the total number of SIMD bundles across all types and batches.
     */
    public int BundleCount() {
        if (!allocated) return 0;
        int count = 0;
        for (int i = 0; i < Batches.size(); ++i) {
            ConstraintBatch batch = Batches.get(i);
            for (int j = 0; j < batch.TypeBatches.size(); ++j) {
                count += batch.TypeBatches.get(j).BundleCount();
            }
        }
        return count;
    }

    /**
     * Gets the total number of constraints across all types and batches.
     */
    public int ConstraintCount() {
        if (!allocated) return 0;
        int count = 0;
        for (int i = 0; i < Batches.size(); ++i) {
            ConstraintBatch batch = Batches.get(i);
            for (int j = 0; j < batch.TypeBatches.size(); ++j) {
                count += batch.TypeBatches.get(j).ConstraintCount;
            }
        }
        return count;
    }

    /**
     * Gets whether this constraint set is allocated.
     */
    public boolean Allocated() {
        return allocated && Batches != null;
    }

    /**
     * Clears all constraint batches in this set without releasing the set itself.
     */
    public void Clear(BufferPool pool) {
        if (Batches != null) {
            for (int i = 0; i < Batches.size(); ++i) {
                Batches.get(i).Dispose(pool);
            }
            Batches.clear();
        }
        if (SequentialFallback != null) {
            SequentialFallback.Dispose(pool);
        }
    }

    /**
     * Disposes all batches and marks this constraint set as unallocated.
     */
    public void Dispose(BufferPool pool) {
        Clear(pool);
        Batches = null;
        SequentialFallback = new SequentialFallbackBatch();
        allocated = false;
    }
}
