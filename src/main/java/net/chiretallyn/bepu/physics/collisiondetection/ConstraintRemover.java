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

import net.chiretallyn.bepu.physics.*;
import net.chiretallyn.bepu.physics.constraints.TypeBatch;
import net.chiretallyn.bepu.utilities.IThreadDispatcher;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.*;

/**
 * Accumulates constraints to remove from multiple threads, and efficiently removes them all as a batch.
 * <p>Source: {@code BepuPhysics/CollisionDetection/ConstraintRemover.cs}</p>
 */
public final class ConstraintRemover {
    final Solver solver;
    final Bodies bodies;
    final BufferPool pool;
    private WorkerCache[] workerCaches;
    private List<RemovalsForTypeBatch> mergedTypeBatchRemovals;
    private int threadCount;

    public ConstraintRemover(BufferPool pool, Bodies bodies, Solver solver) {
        this.pool = pool;
        this.bodies = bodies;
        this.solver = solver;
    }

    public void Prepare(IThreadDispatcher dispatcher) {
        threadCount = dispatcher == null ? 1 : dispatcher.ThreadCount();
        workerCaches = new WorkerCache[threadCount];
        for (int i = 0; i < threadCount; ++i) {
            workerCaches[i] = new WorkerCache();
        }
    }

    public void EnqueueRemoval(int workerIndex, ConstraintHandle constraintHandle) {
        workerCaches[workerIndex].enqueue(constraintHandle, solver, bodies);
    }

    /**
     * Merges per-worker removal lists into per-type-batch jobs.
     *
     * @return Number of type-batch removal jobs created.
     */
    public int CreateFlushJobs(boolean deterministic) {
        Map<Long, RemovalsForTypeBatch> merged = new LinkedHashMap<>();
        for (int w = 0; w < threadCount; ++w) {
            for (Map.Entry<Long, RemovalsForTypeBatch> entry : workerCaches[w].map.entrySet()) {
                RemovalsForTypeBatch src = entry.getValue();
                RemovalsForTypeBatch dst = merged.computeIfAbsent(entry.getKey(), k -> {
                    RemovalsForTypeBatch r = new RemovalsForTypeBatch();
                    r.BatchIndex = src.BatchIndex;
                    r.TypeBatchIndex = src.TypeBatchIndex;
                    return r;
                });
                dst.ConstraintHandlesToRemove.addAll(src.ConstraintHandlesToRemove);
                dst.PerBodyRemovalTargets.addAll(src.PerBodyRemovalTargets);
            }
        }
        mergedTypeBatchRemovals = new ArrayList<>(merged.values());
        if (deterministic) {
            mergedTypeBatchRemovals.sort(Comparator.comparingInt((RemovalsForTypeBatch r) -> r.BatchIndex)
                    .thenComparingInt(r -> r.TypeBatchIndex));
            for (RemovalsForTypeBatch r : mergedTypeBatchRemovals) {
                r.ConstraintHandlesToRemove.sort(Comparator.comparingInt(h -> h.Value));
            }
        }
        return mergedTypeBatchRemovals.size();
    }

    public void RemoveConstraintsFromBodyLists() {
        for (RemovalsForTypeBatch bucket : mergedTypeBatchRemovals) {
            for (PerBodyRemovalTarget t : bucket.PerBodyRemovalTargets) {
                Bodies.BodyMemoryLocation loc = bodies.HandleToLocation.get(t.BodyHandle.Value);
                if (loc.SetIndex == 0) {
                    if (bodies.RemoveConstraintReference(loc.Index, t.ConstraintHandle)
                            && Bodies.IsEncodedKinematicReference(t.EncodedBodyIndex)) {
                        solver.ConstrainedKinematicHandles.FastRemove(t.BodyHandle.Value);
                    }
                }
            }
        }
    }

    public void ReturnConstraintHandles() {
        for (RemovalsForTypeBatch bucket : mergedTypeBatchRemovals) {
            for (ConstraintHandle handle : bucket.ConstraintHandlesToRemove) {
                solver.HandlePool.Return(handle.Value, pool);
                solver.HandleToConstraint.set(handle.Value, new ConstraintLocation(-1, -1, -1, -1));
            }
        }
    }

    public void RemoveConstraintsFromBatchReferencedHandles() {
        int fallbackThreshold = solver.FallbackBatchThreshold();
        for (RemovalsForTypeBatch bucket : mergedTypeBatchRemovals) {
            if (bucket.BatchIndex < fallbackThreshold) {
                var referenced = solver.batchReferencedHandles.get(bucket.BatchIndex);
                for (PerBodyRemovalTarget t : bucket.PerBodyRemovalTargets) {
                    if (Bodies.IsEncodedDynamicReference(t.EncodedBodyIndex)) {
                        referenced.Remove(t.BodyHandle.Value);
                    }
                }
            }
        }
    }

    public void RemoveConstraintsFromFallbackBatchReferencedHandles() {
        int fallbackThreshold = solver.FallbackBatchThreshold();
        if (solver.ActiveSet().Batches.size() <= fallbackThreshold) return;
        SequentialFallbackBatch fallback = solver.ActiveSet().SequentialFallback;
        var fallbackReferencedHandles = solver.batchReferencedHandles.get(fallbackThreshold);
        for (RemovalsForTypeBatch bucket : mergedTypeBatchRemovals) {
            if (bucket.BatchIndex >= fallbackThreshold) {
                for (PerBodyRemovalTarget t : bucket.PerBodyRemovalTargets) {
                    if (Bodies.IsEncodedDynamicReference(t.EncodedBodyIndex)) {
                        int bodyIndex = t.EncodedBodyIndex & Bodies.BodyReferenceMask;
                        if (fallback.Remove(bodyIndex, pool)) {
                            fallbackReferencedHandles.Remove(t.BodyHandle.Value);
                        }
                    }
                }
            }
        }
    }

    public void TryRemoveBodyFromConstrainedKinematicsAndRemoveAllConstraintsForBodyFromFallbackBatch(BodyHandle bodyHandle, int bodyIndex) {
        solver.ConstrainedKinematicHandles.Remove(bodyHandle.Value);
        if (solver.ActiveSet().SequentialFallback.Allocated()) {
            solver.ActiveSet().SequentialFallback.RemoveAllForBody(bodyIndex, pool);
            int fallbackThreshold = solver.FallbackBatchThreshold();
            if (fallbackThreshold < solver.batchReferencedHandles.size()) {
                solver.batchReferencedHandles.get(fallbackThreshold).Unset(bodyHandle.Value);
            }
        }
    }

    public void RemoveConstraintsFromTypeBatch(int jobIndex) {
        RemovalsForTypeBatch bucket = mergedTypeBatchRemovals.get(jobIndex);
        ConstraintBatch cb = solver.ActiveSet().Batches.get(bucket.BatchIndex);
        TypeBatch tb = cb.TypeBatches.get(bucket.TypeBatchIndex);
        var processor = solver.TypeProcessors[tb.TypeId];
        boolean isFallback = bucket.BatchIndex >= solver.FallbackBatchThreshold();
        for (ConstraintHandle handle : bucket.ConstraintHandlesToRemove) {
            ConstraintLocation loc = solver.HandleToConstraint.get(handle.Value);
            int indexInTypeBatch = loc.IndexInTypeBatch;
            if (indexInTypeBatch >= 0 && indexInTypeBatch < tb.ConstraintCount) {
                processor.Remove(tb, indexInTypeBatch, solver.HandleToConstraint, isFallback);
            }
        }
    }

    public void Postflush() {
        // Remove any empty type batches or trailing empty constraint batches
        ConstraintSet activeSet = solver.ActiveSet();
        for (int bi = activeSet.Batches.size() - 1; bi >= 0; --bi) {
            ConstraintBatch cb = activeSet.Batches.get(bi);
            for (int tbi = cb.TypeBatches.size() - 1; tbi >= 0; --tbi) {
                TypeBatch tb = cb.TypeBatches.get(tbi);
                if (tb.ConstraintCount == 0) {
                    cb.RemoveTypeBatchIfEmpty(tb, tbi, pool);
                }
            }
            if (cb.TypeBatches.isEmpty() && bi == activeSet.Batches.size() - 1) {
                cb.Dispose(pool);
                activeSet.Batches.remove(bi);
                if (bi < solver.batchReferencedHandles.size()) {
                    solver.batchReferencedHandles.get(bi).Dispose(pool);
                    solver.batchReferencedHandles.remove(bi);
                }
            }
        }
        workerCaches = null;
        mergedTypeBatchRemovals = null;
    }

    static final class PerBodyRemovalTarget {
        int EncodedBodyIndex;
        ConstraintHandle ConstraintHandle;
        int BatchIndex;
        BodyHandle BodyHandle;
    }

    static final class RemovalsForTypeBatch {
        final List<ConstraintHandle> ConstraintHandlesToRemove = new ArrayList<>();
        final List<PerBodyRemovalTarget> PerBodyRemovalTargets = new ArrayList<>();
        int BatchIndex;
        int TypeBatchIndex;
    }

    private static final class WorkerCache {
        final Map<Long, RemovalsForTypeBatch> map = new LinkedHashMap<>();

        void enqueue(ConstraintHandle constraintHandle, Solver solver, Bodies bodies) {
            ConstraintLocation loc = solver.HandleToConstraint.get(constraintHandle.Value);
            assert loc.SetIndex == 0 : "ConstraintRemover requires target constraint to be active.";
            int batchIdx = loc.BatchIndex;
            ConstraintBatch cb = solver.ActiveSet().Batches.get(batchIdx);
            int typeBatchIdx = cb.TypeIndexToTypeBatchIndex.get(loc.TypeId);
            long key = ((long) batchIdx << 32) | (typeBatchIdx & 0xFFFFFFFFL);
            RemovalsForTypeBatch bucket = map.computeIfAbsent(key, k -> {
                RemovalsForTypeBatch r = new RemovalsForTypeBatch();
                r.BatchIndex = batchIdx;
                r.TypeBatchIndex = typeBatchIdx;
                return r;
            });
            bucket.ConstraintHandlesToRemove.add(constraintHandle);

            TypeBatch tb = cb.TypeBatches.get(typeBatchIdx);
            solver.EnumerateConnectedRawBodyReferences(tb, loc.IndexInTypeBatch, encodedBodyIdx -> {
                PerBodyRemovalTarget t = new PerBodyRemovalTarget();
                t.EncodedBodyIndex = encodedBodyIdx;
                t.ConstraintHandle = constraintHandle;
                t.BatchIndex = batchIdx;
                t.BodyHandle = bodies.ActiveSet().IndexToHandle.get(encodedBodyIdx & Bodies.BodyReferenceMask);
                bucket.PerBodyRemovalTargets.add(t);
            });
        }
    }
}
