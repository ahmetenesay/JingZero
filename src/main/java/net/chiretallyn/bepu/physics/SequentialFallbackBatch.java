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

import net.chiretallyn.bepu.physics.constraints.TypeBatch;
import net.chiretallyn.bepu.physics.constraints.TypeProcessor;
import net.chiretallyn.bepu.utilities.collections.IndexSet;
import net.chiretallyn.bepu.utilities.collections.PrimitiveComparer;
import net.chiretallyn.bepu.utilities.collections.QuickDictionary;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

/**
 * Contains constraints that could not belong to any lower constraint batch due to their involved bodies.
 * All of the contained constraints will be solved sequentially in the fallback batch.
 * <p>Source: {@code BepuPhysics/SequentialFallbackBatch.cs}</p>
 */
public final class SequentialFallbackBatch {

    /**
     * Maps active body index (or inactive body handle) to the count of constraints referencing it in the fallback batch.
     */
    QuickDictionary<Integer, Integer, PrimitiveComparer<Integer>> dynamicBodyConstraintCounts;

    public SequentialFallbackBatch() {
        this.dynamicBodyConstraintCounts = null;
    }

    public static void ValidateSetReferences(Solver solver, int setIndex) {
        ConstraintSet set = solver.Sets[setIndex];
        assert set != null && set.Allocated();
        if (set.Batches.size() > solver.FallbackBatchThreshold()) {
            assert set.SequentialFallback.dynamicBodyConstraintCounts != null && set.SequentialFallback.dynamicBodyConstraintCounts.Keys.Allocated();
            QuickDictionary<Integer, Integer, PrimitiveComparer<Integer>> counts = set.SequentialFallback.dynamicBodyConstraintCounts;
            for (int i = 0; i < counts.Count; ++i) {
                assert counts.Values.get(i) > 0;
            }
            ConstraintBatch batch = set.Batches.get(solver.FallbackBatchThreshold());
            for (int typeBatchIndex = 0; typeBatchIndex < batch.TypeBatches.size(); ++typeBatchIndex) {
                TypeBatch typeBatch = batch.TypeBatches.get(typeBatchIndex);
                int bodiesPerConstraint = solver.TypeProcessors[typeBatch.TypeId].BodiesPerConstraint();
                int[] connectedBodies = new int[bodiesPerConstraint];
                for (int constraintIndex = 0; constraintIndex < typeBatch.ConstraintCount; ++constraintIndex) {
                    ConstraintHandle constraintHandle = typeBatch.IndexToHandle.get(constraintIndex);
                    if (constraintHandle.Value < 0) continue;
                    HandyEnumerators.PassthroughReferenceCollector collector = new HandyEnumerators.PassthroughReferenceCollector(connectedBodies);
                    solver.EnumerateConnectedDynamicBodies(constraintHandle, collector);
                    for (int i = 0; i < collector.Index; ++i) {
                        assert counts.IndexOf(connectedBodies[i]) >= 0;
                    }
                }
            }
        }
    }

    static SequentialFallbackBatch CreateFrom(SequentialFallbackBatch sourceBatch, BufferPool pool) {
        SequentialFallbackBatch targetBatch = new SequentialFallbackBatch();
        if (sourceBatch != null && sourceBatch.dynamicBodyConstraintCounts != null && sourceBatch.dynamicBodyConstraintCounts.Keys.Allocated()) {
            QuickDictionary<Integer, Integer, PrimitiveComparer<Integer>> src = sourceBatch.dynamicBodyConstraintCounts;
            targetBatch.dynamicBodyConstraintCounts = new QuickDictionary<>(Math.max(1, src.Count), pool, PrimitiveComparer.INT, UnmanagedCodec.INT, UnmanagedCodec.INT);
            for (int i = 0; i < src.Count; ++i) {
                targetBatch.dynamicBodyConstraintCounts.AddUnsafely(src.Keys.get(i), src.Values.get(i));
            }
        }
        return targetBatch;
    }

    public static void ValidateReferences(Solver solver) {
        for (int i = 0; i < solver.Sets.length; ++i) {
            if (solver.Sets[i] != null && solver.Sets[i].Allocated()) {
                ValidateSetReferences(solver, i);
            }
        }
    }

    public boolean Allocated() {
        return dynamicBodyConstraintCounts != null && dynamicBodyConstraintCounts.Keys.Allocated();
    }

    /**
     * Gets the number of bodies in the fallback batch.
     */
    public int BodyCount() {
        return dynamicBodyConstraintCounts != null && dynamicBodyConstraintCounts.Keys.Allocated()
                ? dynamicBodyConstraintCounts.Count : 0;
    }

    private void Allocate(BodyHandle[] dynamicBodyHandles, int count, Bodies bodies, BufferPool pool, boolean active, int minimumBodyCapacity) {
        EnsureCapacity(Math.max(BodyCount() + count, minimumBodyCapacity), pool);
        for (int i = 0; i < count; ++i) {
            int bodyReference;
            if (active) {
                Bodies.BodyMemoryLocation loc = bodies.HandleToLocation.get(dynamicBodyHandles[i].Value);
                assert loc.SetIndex == 0 : "When creating a fallback batch for the active set, all bodies must be active.";
                bodyReference = loc.Index;
            } else {
                bodyReference = dynamicBodyHandles[i].Value;
            }
            int existing = dynamicBodyConstraintCounts.IndexOf(bodyReference);
            if (existing >= 0) {
                dynamicBodyConstraintCounts.Values.set(existing, dynamicBodyConstraintCounts.Values.get(existing) + 1);
            } else {
                dynamicBodyConstraintCounts.AddUnsafely(bodyReference, 1);
            }
        }
    }

    void AllocateForActive(BodyHandle[] dynamicBodyHandles, int count, Bodies bodies, BufferPool pool, int minimumBodyCapacity) {
        Allocate(dynamicBodyHandles, count, bodies, pool, true, minimumBodyCapacity);
    }

    void AllocateForActive(BodyHandle[] dynamicBodyHandles, int count, Bodies bodies, BufferPool pool) {
        AllocateForActive(dynamicBodyHandles, count, bodies, pool, 8);
    }

    void AllocateForInactive(BodyHandle[] dynamicBodyHandles, int count, Bodies bodies, BufferPool pool, int minimumBodyCapacity) {
        Allocate(dynamicBodyHandles, count, bodies, pool, false, minimumBodyCapacity);
    }

    void AllocateForInactive(BodyHandle[] dynamicBodyHandles, int count, Bodies bodies, BufferPool pool) {
        AllocateForInactive(dynamicBodyHandles, count, bodies, pool, 8);
    }

    /**
     * Removes a constraint from a body in the fallback batch.
     *
     * @param bodyReference       Body associated with a constraint in the fallback batch.
     * @param allocationIdsToFree Allocation buffer IDs that should be freed once execution is back in a safe context.
     * @return True if the body was dynamic and no longer has any constraints associated with it in the fallback batch.
     */
    boolean RemoveOneBodyReferenceFromDynamicsSet(int bodyReference, QuickList<Integer> allocationIdsToFree) {
        if (dynamicBodyConstraintCounts == null || !dynamicBodyConstraintCounts.Keys.Allocated()) {
            return false;
        }
        int[] indices = new int[2];
        if (!dynamicBodyConstraintCounts.GetTableIndices(bodyReference, indices)) {
            return false;
        }
        int tableIndex = indices[0];
        int elementIndex = indices[1];
        int constraintCount = dynamicBodyConstraintCounts.Values.get(elementIndex) - 1;
        if (constraintCount == 0) {
            dynamicBodyConstraintCounts.FastRemove(tableIndex, elementIndex);
            if (dynamicBodyConstraintCounts.Count == 0) {
                allocationIdsToFree.AddUnsafely(dynamicBodyConstraintCounts.Keys.Id);
                allocationIdsToFree.AddUnsafely(dynamicBodyConstraintCounts.Values.Id);
                allocationIdsToFree.AddUnsafely(dynamicBodyConstraintCounts.Table.Id);
                dynamicBodyConstraintCounts = null;
            }
            return true;
        } else {
            dynamicBodyConstraintCounts.Values.set(elementIndex, constraintCount);
            return false;
        }
    }

    /**
     * Removes a body from the fallback batch's dynamic body constraint counts if it is present.
     */
    boolean TryRemoveDynamicBodyFromTracking(int bodyReference, QuickList<Integer> allocationIdsToFree) {
        if (dynamicBodyConstraintCounts != null && dynamicBodyConstraintCounts.Keys.Allocated()) {
            int[] indices = new int[2];
            if (dynamicBodyConstraintCounts.GetTableIndices(bodyReference, indices)) {
                dynamicBodyConstraintCounts.FastRemove(indices[0], indices[1]);
                if (dynamicBodyConstraintCounts.Count == 0) {
                    allocationIdsToFree.AddUnsafely(dynamicBodyConstraintCounts.Keys.Id);
                    allocationIdsToFree.AddUnsafely(dynamicBodyConstraintCounts.Values.Id);
                    allocationIdsToFree.AddUnsafely(dynamicBodyConstraintCounts.Table.Id);
                    dynamicBodyConstraintCounts = null;
                }
                return true;
            }
        }
        return false;
    }

    void Remove(Solver solver, BufferPool bufferPool, ConstraintBatch batch, IndexSet fallbackBatchHandles, int typeId, int indexInTypeBatch) {
        TypeProcessor typeProcessor = solver.TypeProcessors[typeId];
        int bodyCount = typeProcessor.BodiesPerConstraint();
        int[] bodyIndices = new int[bodyCount];
        HandyEnumerators.PassthroughReferenceCollector enumerator = new HandyEnumerators.PassthroughReferenceCollector(bodyIndices);
        QuickList<Integer> allocationIdsToFree = new QuickList<>(UnmanagedCodec.INT, 3 + bodyCount * 2, bufferPool);
        solver.EnumerateConnectedRawBodyReferences(batch.GetTypeBatch(typeId), indexInTypeBatch, enumerator);
        for (int i = 0; i < bodyCount; ++i) {
            int rawBodyIndex = bodyIndices[i];
            if (Bodies.IsEncodedDynamicReference(rawBodyIndex)) {
                int bodyIndex = rawBodyIndex & Bodies.BodyReferenceMask;
                if (RemoveOneBodyReferenceFromDynamicsSet(bodyIndex, allocationIdsToFree)) {
                    fallbackBatchHandles.Remove(solver.bodies.ActiveSet().IndexToHandle.get(bodyIndex).Value);
                }
            }
        }
        for (int i = 0; i < allocationIdsToFree.Count; ++i) {
            bufferPool.ReturnUnsafely(allocationIdsToFree.get(i));
        }
        allocationIdsToFree.Dispose(bufferPool);
    }

    void UpdateForDynamicBodyMemoryMove(int originalBodyIndex, int newBodyLocation) {
        assert dynamicBodyConstraintCounts != null && dynamicBodyConstraintCounts.Keys.Allocated()
                && !dynamicBodyConstraintCounts.ContainsKey(newBodyLocation);
        int[] indices = new int[2];
        dynamicBodyConstraintCounts.GetTableIndices(originalBodyIndex, indices);
        int references = dynamicBodyConstraintCounts.Values.get(indices[1]);
        dynamicBodyConstraintCounts.FastRemove(indices[0], indices[1]);
        dynamicBodyConstraintCounts.AddUnsafely(newBodyLocation, references);
    }

    void UpdateForBodyMemorySwap(int a, int b) {
        int indexA = dynamicBodyConstraintCounts.IndexOf(a);
        int indexB = dynamicBodyConstraintCounts.IndexOf(b);
        assert indexA >= 0 && indexB >= 0;
        int valA = dynamicBodyConstraintCounts.Values.get(indexA);
        dynamicBodyConstraintCounts.Values.set(indexA, dynamicBodyConstraintCounts.Values.get(indexB));
        dynamicBodyConstraintCounts.Values.set(indexB, valA);
    }

    /**
     * Decrements a single constraint reference for {@code bodyReference} in the fallback batch and releases storage if empty.
     *
     * @return {@code true} if the body no longer has any constraints in the fallback batch.
     */
    public boolean Remove(int bodyReference, BufferPool bufferPool) {
        QuickList<Integer> toFree = new QuickList<>(UnmanagedCodec.INT, 4, bufferPool);
        boolean removedBody = RemoveOneBodyReferenceFromDynamicsSet(bodyReference, toFree);
        for (int i = 0; i < toFree.Count; ++i) {
            bufferPool.ReturnUnsafely(toFree.get(i));
        }
        toFree.Dispose(bufferPool);
        return removedBody;
    }

    /**
     * Removes all fallback-batch tracking references for {@code bodyReference} and releases storage if empty.
     */
    public void RemoveAllForBody(int bodyReference, BufferPool bufferPool) {
        QuickList<Integer> toFree = new QuickList<>(UnmanagedCodec.INT, 4, bufferPool);
        TryRemoveDynamicBodyFromTracking(bodyReference, toFree);
        for (int i = 0; i < toFree.Count; ++i) {
            bufferPool.ReturnUnsafely(toFree.get(i));
        }
        toFree.Dispose(bufferPool);
    }

    void EnsureCapacity(int bodyCapacity, BufferPool pool) {
        if (dynamicBodyConstraintCounts != null && dynamicBodyConstraintCounts.Keys.Allocated()) {
            dynamicBodyConstraintCounts.EnsureCapacity(bodyCapacity, pool);
        } else {
            dynamicBodyConstraintCounts = new QuickDictionary<>(Math.max(1, bodyCapacity), pool, PrimitiveComparer.INT, UnmanagedCodec.INT, UnmanagedCodec.INT);
        }
    }

    public void Compact(BufferPool pool) {
        if (dynamicBodyConstraintCounts != null && dynamicBodyConstraintCounts.Keys.Allocated()) {
            dynamicBodyConstraintCounts.Compact(pool);
        }
    }

    public void Dispose(BufferPool pool) {
        if (dynamicBodyConstraintCounts != null && dynamicBodyConstraintCounts.Keys.Allocated()) {
            dynamicBodyConstraintCounts.Dispose(pool);
            dynamicBodyConstraintCounts = null;
        }
    }
}
