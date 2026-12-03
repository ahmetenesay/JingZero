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

import net.chiretallyn.bepu.physics.collidables.CollidableReference;
import net.chiretallyn.bepu.physics.collisiondetection.PairCache;
import net.chiretallyn.bepu.physics.constraints.*;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.collections.IndexSet;
import net.chiretallyn.bepu.utilities.collections.PrimitiveComparer;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.collections.QuickSet;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.IdPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Holds and solves constraints between bodies in a simulation, with substepped integration
 * and multithreaded work-stealing dispatch (defaulting to Intel oneTBB via {@link TbbThreadDispatcher}).
 * <p>Sources: {@code BepuPhysics/Solver.cs}, {@code BepuPhysics/Solver_Solve.cs}</p>
 */
public abstract class Solver implements AutoCloseable {

    public final Bodies bodies;
    /**
     * Pool to retrieve constraint handles from when creating new constraints.
     */
    public final IdPool HandlePool;
    public final BufferPool pool;
    /**
     * Synchronization lock for concurrent additions to {@link #ConstrainedKinematicHandles}.
     */
    final Object constrainedKinematicLock = new Object();
    private final int fallbackBatchThreshold;
    private final List<SubstepEvent> substepStartedListeners = new CopyOnWriteArrayList<>();
    private final List<SubstepEvent> substepEndedListeners = new CopyOnWriteArrayList<>();
    /**
     * All constraint sets. Slot 0 is the active set; later slots contain inactive sleeping islands.
     */
    public ConstraintSet[] Sets;
    /**
     * Per-batch sets of referenced dynamic body handles for the active set.
     */
    public ArrayList<IndexSet> batchReferencedHandles;
    /**
     * Set of type processors indexed by constraint type id.
     */
    public TypeProcessor[] TypeProcessors = new TypeProcessor[0];
    /**
     * Mapping from constraint handle value to its memory location.
     */
    public Buffer<ConstraintLocation> HandleToConstraint = new Buffer<>(ConstraintLocation.CODEC);
    /**
     * Set of body handles associated with constrained kinematic bodies.
     */
    public QuickSet<Integer, PrimitiveComparer<Integer>> ConstrainedKinematicHandles;
    public SolveDescription.SubstepVelocityIterationScheduler VelocityIterationScheduler;
    protected int substepCount;
    PairCache pairCache;
    IslandAwakener awakener;
    private int velocityIterationCount;
    private int minimumCapacityPerTypeBatch;
    private int[] minimumInitialCapacityPerTypeBatch = new int[0];
    protected Solver(Bodies bodies, BufferPool pool, SolveDescription solveDescription,
                     int initialCapacity, int initialIslandCapacity, int minimumCapacityPerTypeBatch) {
        setSubstepCount(solveDescription.SubstepCount);
        setVelocityIterationCount(solveDescription.VelocityIterationCount);
        this.VelocityIterationScheduler = solveDescription.VelocityIterationScheduler;
        this.fallbackBatchThreshold = solveDescription.FallbackBatchThreshold;
        this.minimumCapacityPerTypeBatch = Math.max(1, minimumCapacityPerTypeBatch);
        this.bodies = bodies;
        this.pool = pool;
        this.HandlePool = new IdPool(128, pool);
        this.Sets = new ConstraintSet[0];
        ResizeSetsCapacity(Math.max(1, initialIslandCapacity + 1), 0);
        this.Sets[0] = new ConstraintSet(pool, fallbackBatchThreshold + 1);
        this.batchReferencedHandles = new ArrayList<>(fallbackBatchThreshold + 1);
        ResizeHandleCapacity(Math.max(1, initialCapacity));
        this.ConstrainedKinematicHandles = new QuickSet<>(Math.max(8, bodies.HandleToLocation.Length()), pool, PrimitiveComparer.INT, UnmanagedCodec.INT);
    }

    public ConstraintSet ActiveSet() {
        return Sets[0];
    }

    public int FallbackBatchThreshold() {
        return fallbackBatchThreshold;
    }

    public int SubstepCount() {
        return substepCount;
    }

    public void setSubstepCount(int value) {
        if (value < 1) throw new IllegalArgumentException("Substep count must be positive.");
        substepCount = value;
    }

    public int VelocityIterationCount() {
        return velocityIterationCount;
    }

    public void setVelocityIterationCount(int value) {
        if (value < 1) throw new IllegalArgumentException("Iteration count must be positive.");
        velocityIterationCount = value;
    }

    public int MinimumCapacityPerTypeBatch() {
        return minimumCapacityPerTypeBatch;
    }

    public void setMinimumCapacityPerTypeBatch(int value) {
        minimumCapacityPerTypeBatch = Math.max(1, value);
    }

    public void addSubstepStarted(SubstepEvent listener) {
        if (listener != null) substepStartedListeners.add(listener);
    }

    public void addSubstepEnded(SubstepEvent listener) {
        if (listener != null) substepEndedListeners.add(listener);
    }

    protected void OnSubstepStarted(int substepIndex) {
        for (SubstepEvent e : substepStartedListeners) e.onSubstep(substepIndex);
    }

    protected void OnSubstepEnded(int substepIndex) {
        for (SubstepEvent e : substepEndedListeners) e.onSubstep(substepIndex);
    }

    public void SetMinimumCapacityForType(int typeId, int minimumInitialCapacityForType) {
        if (typeId < 0) throw new IllegalArgumentException("Type id must be nonnegative.");
        if (minimumInitialCapacityForType < 0) throw new IllegalArgumentException("Capacity must be nonnegative.");
        if (typeId >= minimumInitialCapacityPerTypeBatch.length) {
            minimumInitialCapacityPerTypeBatch = Arrays.copyOf(minimumInitialCapacityPerTypeBatch, typeId + 1);
        }
        minimumInitialCapacityPerTypeBatch[typeId] = minimumInitialCapacityForType;
    }

    public int GetMinimumCapacityForType(int typeId) {
        assert typeId >= 0;
        if (typeId >= minimumInitialCapacityPerTypeBatch.length) return minimumCapacityPerTypeBatch;
        return Math.max(minimumInitialCapacityPerTypeBatch[typeId], minimumCapacityPerTypeBatch);
    }

    public void ResetPerTypeInitialCapacities() {
        Arrays.fill(minimumInitialCapacityPerTypeBatch, 0);
    }

    /**
     * Registers a constraint type with the solver using a sample description instance.
     */
    public <TDescription extends IConstraintDescription<TDescription>> void Register(TDescription sampleDescription) {
        int typeId = sampleDescription.ConstraintTypeId();
        assert typeId >= 0;
        if (TypeProcessors == null || typeId >= TypeProcessors.length) {
            TypeProcessors = TypeProcessors == null ? new TypeProcessor[typeId + 1] : Arrays.copyOf(TypeProcessors, typeId + 1);
        }
        if (TypeProcessors[typeId] == null) {
            TypeProcessor processor = sampleDescription.CreateTypeProcessor();
            TypeProcessors[typeId] = processor;
            processor.Initialize(typeId);
        }
    }

    /**
     * Checks whether the given constraint handle refers to an existing constraint in the solver.
     */
    public boolean ConstraintExists(ConstraintHandle constraintHandle) {
        return constraintHandle.Value >= 0
                && constraintHandle.Value <= HandlePool.HighestPossiblyClaimedId()
                && constraintHandle.Value < HandleToConstraint.Length()
                && HandleToConstraint.get(constraintHandle.Value).SetIndex >= 0;
    }

    /**
     * Gets a temporary direct reference to the constraint associated with a handle.
     */
    public ConstraintReference GetConstraintReference(ConstraintHandle handle) {
        assert ConstraintExists(handle);
        ConstraintLocation loc = HandleToConstraint.get(handle.Value);
        return new ConstraintReference(Sets[loc.SetIndex].Batches.get(loc.BatchIndex).GetTypeBatch(loc.TypeId), loc.IndexInTypeBatch);
    }

    /**
     * Counts the number of constraints in a particular type batch.
     */
    public int CountConstraintsInTypeBatch(int setIndex, int batchIndex, int typeBatchIndex) {
        TypeBatch tb = Sets[setIndex].Batches.get(batchIndex).TypeBatches.get(typeBatchIndex);
        if (setIndex == 0 && batchIndex >= fallbackBatchThreshold) {
            int count = 0;
            for (int i = 0; i < tb.ConstraintCount; ++i) {
                if (tb.IndexToHandle.get(i).Value >= 0) ++count;
            }
            return count;
        }
        return tb.ConstraintCount;
    }

    /**
     * Gets the total number of constraints across all sets, batches, and types.
     */
    public int CountConstraints() {
        int count = 0;
        for (int setIndex = 0; setIndex < Sets.length; ++setIndex) {
            ConstraintSet set = Sets[setIndex];
            if (set != null && set.Allocated()) {
                for (int bi = 0; bi < set.Batches.size(); ++bi) {
                    ConstraintBatch batch = set.Batches.get(bi);
                    for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                        count += CountConstraintsInTypeBatch(setIndex, bi, tbi);
                    }
                }
            }
        }
        return count;
    }

    /**
     * Attempts to locate a candidate batch for a new contact constraint between two collidables.
     */
    public int FindCandidateBatch(CollidableReference a, CollidableReference b) {
        int syncBatchCount = Math.min(ActiveSet().Batches.size(), fallbackBatchThreshold);
        boolean aDyn = a.Mobility() == CollidableReference.CollidableMobility.Dynamic;
        if (aDyn && b.Mobility() == CollidableReference.CollidableMobility.Dynamic) {
            int ha = a.BodyHandle().Value;
            int hb = b.BodyHandle().Value;
            for (int bi = 0; bi < syncBatchCount; ++bi) {
                if (!batchReferencedHandles.get(bi).Contains(ha) && !batchReferencedHandles.get(bi).Contains(hb)) {
                    return bi;
                }
            }
        } else {
            int dynHandle = (aDyn ? a.BodyHandle() : b.BodyHandle()).Value;
            for (int bi = 0; bi < syncBatchCount; ++bi) {
                if (!batchReferencedHandles.get(bi).Contains(dynHandle)) {
                    return bi;
                }
            }
        }
        return syncBatchCount;
    }

    public ConstraintReference AllocateInBatch(int targetBatchIndex, ConstraintHandle constraintHandle,
                                               BodyHandle[] dynamicBodyHandles, int dynamicCount,
                                               int[] encodedBodyIndices, int encodedCount, int typeId) {
        ConstraintBatch batch = ActiveSet().Batches.get(targetBatchIndex);
        for (int j = 0; j < encodedCount; ++j) {
            int enc = encodedBodyIndices[j];
            if (Bodies.IsEncodedKinematicReference(enc)) {
                ConstrainedKinematicHandles.Add(bodies.ActiveSet().IndexToHandle.get(enc & Bodies.BodyReferenceMask).Value, pool);
            }
        }
        TypeProcessor tp = TypeProcessors[typeId];
        assert tp.BodiesPerConstraint() == encodedCount;
        TypeBatch typeBatch = batch.GetOrCreateTypeBatch(typeId, tp, GetMinimumCapacityForType(typeId), pool);
        int indexInTypeBatch = (targetBatchIndex == fallbackBatchThreshold)
                ? tp.AllocateInTypeBatchForFallback(typeBatch, constraintHandle, encodedBodyIndices, pool)
                : tp.AllocateInTypeBatch(typeBatch, constraintHandle, encodedBodyIndices, pool);

        IndexSet handlesSet = batchReferencedHandles.get(targetBatchIndex);
        for (int i = 0; i < dynamicCount; ++i) {
            handlesSet.Set(dynamicBodyHandles[i].Value, pool);
        }
        if (targetBatchIndex == fallbackBatchThreshold) {
            ActiveSet().SequentialFallback.AllocateForActive(dynamicBodyHandles, dynamicCount, bodies, pool);
        }
        return new ConstraintReference(typeBatch, indexInTypeBatch);
    }

    public int GetBlockingBodyHandles(BodyHandle[] bodyHandles, BodyHandle[] blockingOut, int[] encodedBodyIndicesOut) {
        int blockingCount = 0;
        Buffer<BodyProperties.BodyDynamics> solverStates = bodies.ActiveSet().DynamicsState;
        for (int i = 0; i < bodyHandles.length; ++i) {
            Bodies.BodyMemoryLocation loc = bodies.HandleToLocation.get(bodyHandles[i].Value);
            assert loc.SetIndex == 0;
            if (Bodies.IsKinematic(solverStates.get(loc.Index).Inertia.Local)) {
                encodedBodyIndicesOut[i] = loc.Index | Bodies.KinematicMask;
            } else {
                blockingOut[blockingCount++] = bodyHandles[i];
                encodedBodyIndicesOut[i] = loc.Index;
            }
        }
        return blockingCount;
    }

    public int AllocateNewConstraintBatch() {
        ConstraintSet set = ActiveSet();
        set.Batches.add(new ConstraintBatch(pool, Math.max(1, TypeProcessors.length)));
        batchReferencedHandles.add(new IndexSet(pool, Math.max(1, bodies.ActiveSet().Count)));
        return set.Batches.size() - 1;
    }

    public ConstraintHandle TryAllocateInBatch(int typeId, int targetBatchIndex,
                                               BodyHandle[] dynamicBodyHandles, int dynamicCount,
                                               int[] encodedBodyIndices, int encodedCount,
                                               ConstraintReference[] refOut) {
        ConstraintSet set = ActiveSet();
        assert targetBatchIndex <= set.Batches.size();
        if (targetBatchIndex == set.Batches.size()) {
            AllocateNewConstraintBatch();
        } else if (targetBatchIndex < fallbackBatchThreshold) {
            int[] dynInts = new int[dynamicCount];
            for (int i = 0; i < dynamicCount; ++i) dynInts[i] = dynamicBodyHandles[i].Value;
            if (!batchReferencedHandles.get(targetBatchIndex).CanFit(dynInts, dynamicCount)) {
                if (refOut != null) refOut[0] = null;
                return new ConstraintHandle(-1);
            }
        }
        ConstraintHandle handle = new ConstraintHandle(HandlePool.Take());
        ConstraintReference reference = AllocateInBatch(targetBatchIndex, handle, dynamicBodyHandles, dynamicCount, encodedBodyIndices, encodedCount, typeId);
        if (handle.Value >= HandleToConstraint.Length()) {
            ResizeHandleCapacity(Math.max(HandleToConstraint.Length() * 2, handle.Value + 1));
        }
        HandleToConstraint.set(handle.Value, new ConstraintLocation(0, targetBatchIndex, typeId, reference.IndexInTypeBatch()));
        if (refOut != null) refOut[0] = reference;
        return handle;
    }

    /**
     * Applies a constraint description without waking up the connected island.
     */
    public <TDescription extends IConstraintDescription<TDescription>> void ApplyDescriptionWithoutWaking(
            ConstraintReference constraintReference, TDescription description) {
        int bundleIndex = BundleIndexing.GetBundleIndex(constraintReference.IndexInTypeBatch());
        int innerIndex = BundleIndexing.GetInnerIndex(constraintReference.IndexInTypeBatch());
        description.ApplyDescription(constraintReference.TypeBatch(), bundleIndex, innerIndex);
    }

    public <TDescription extends IConstraintDescription<TDescription>> void ApplyDescriptionWithoutWaking(
            ConstraintHandle constraintHandle, TDescription description) {
        ApplyDescriptionWithoutWaking(GetConstraintReference(constraintHandle), description);
    }

    public <TDescription extends IConstraintDescription<TDescription>> void ApplyDescription(
            ConstraintHandle constraintHandle, TDescription description) {
        awakener.AwakenConstraint(constraintHandle);
        ApplyDescriptionWithoutWaking(constraintHandle, description);
    }

    private <TDescription extends IConstraintDescription<TDescription>> ConstraintHandle AddInternal(
            BodyHandle[] bodyHandles, TDescription description) {
        ConstraintSet set = ActiveSet();
        BodyHandle[] blocking = new BodyHandle[bodyHandles.length];
        int[] encoded = new int[bodyHandles.length];
        int blockingCount = GetBlockingBodyHandles(bodyHandles, blocking, encoded);
        ConstraintReference[] refOut = new ConstraintReference[1];
        for (int i = 0; i <= set.Batches.size(); ++i) {
            ConstraintHandle h = TryAllocateInBatch(description.ConstraintTypeId(), i, blocking, blockingCount, encoded, bodyHandles.length, refOut);
            if (h.Value >= 0) {
                ApplyDescriptionWithoutWaking(refOut[0], description);
                return h;
            }
        }
        throw new IllegalStateException("Failed to allocate constraint in any batch.");
    }

    /**
     * Allocates a constraint slot and sets up a constraint with the specified description.
     */
    public <TDescription extends IConstraintDescription<TDescription>> ConstraintHandle Add(
            BodyHandle[] bodyHandles, TDescription description) {
        int typeId = description.ConstraintTypeId();
        assert typeId >= 0 && typeId < TypeProcessors.length && TypeProcessors[typeId] != null : "Constraint type not registered.";
        assert bodyHandles.length == TypeProcessors[typeId].BodiesPerConstraint();
        for (BodyHandle bh : bodyHandles) {
            awakener.AwakenBody(bh);
        }
        ConstraintHandle handle = AddInternal(bodyHandles, description);
        for (int i = 0; i < bodyHandles.length; ++i) {
            BodyHandle bh = bodyHandles[i];
            bodies.ValidateExistingHandle(bh);
            bodies.AddConstraint(bodies.HandleToLocation.get(bh.Value).Index, handle, i);
        }
        return handle;
    }

    public <TDescription extends IConstraintDescription<TDescription>> ConstraintHandle Add(
            BodyHandle bodyHandle, TDescription description) {
        return Add(new BodyHandle[]{bodyHandle}, description);
    }

    public <TDescription extends IConstraintDescription<TDescription>> ConstraintHandle Add(
            BodyHandle bodyHandleA, BodyHandle bodyHandleB, TDescription description) {
        return Add(new BodyHandle[]{bodyHandleA, bodyHandleB}, description);
    }

    public <TDescription extends IConstraintDescription<TDescription>> ConstraintHandle Add(
            BodyHandle bodyHandleA, BodyHandle bodyHandleB, BodyHandle bodyHandleC, TDescription description) {
        return Add(new BodyHandle[]{bodyHandleA, bodyHandleB, bodyHandleC}, description);
    }

    public <TDescription extends IConstraintDescription<TDescription>> ConstraintHandle Add(
            BodyHandle bodyHandleA, BodyHandle bodyHandleB, BodyHandle bodyHandleC, BodyHandle bodyHandleD, TDescription description) {
        return Add(new BodyHandle[]{bodyHandleA, bodyHandleB, bodyHandleC, bodyHandleD}, description);
    }

    public void RemoveBatchIfEmpty(ConstraintBatch batch, int batchIndex) {
        if (batch.TypeBatches.isEmpty()) {
            ConstraintSet set = ActiveSet();
            if (batchIndex == set.Batches.size() - 1) {
                while (!set.Batches.isEmpty()) {
                    int lastIndex = set.Batches.size() - 1;
                    ConstraintBatch lastBatch = set.Batches.get(lastIndex);
                    if (lastBatch.TypeBatches.isEmpty()) {
                        lastBatch.Dispose(pool);
                        set.Batches.remove(lastIndex);
                        batchReferencedHandles.get(lastIndex).Dispose(pool);
                        batchReferencedHandles.remove(lastIndex);
                    } else {
                        break;
                    }
                }
            }
        }
    }

    public void RemoveFromBatch(int batchIndex, int typeId, int indexInTypeBatch) {
        ConstraintBatch batch = ActiveSet().Batches.get(batchIndex);
        if (batchIndex == fallbackBatchThreshold) {
            ActiveSet().SequentialFallback.Remove(this, pool, batch, batchReferencedHandles.get(batchIndex), typeId, indexInTypeBatch);
        } else {
            batch.RemoveBodyHandlesFromBatchForConstraint(typeId, indexInTypeBatch, batchIndex, this);
        }
        batch.Remove(typeId, indexInTypeBatch, batchIndex == fallbackBatchThreshold, this);
        RemoveBatchIfEmpty(batch, batchIndex);
    }

    /**
     * Removes the constraint associated with the given handle.
     */
    public void Remove(ConstraintHandle handle) {
        assert ConstraintExists(handle);
        ConstraintLocation loc = HandleToConstraint.get(handle.Value);
        if (loc.SetIndex > 0) {
            awakener.AwakenConstraint(handle);
            loc = HandleToConstraint.get(handle.Value);
        }
        assert loc.SetIndex == 0;
        EnumerateConnectedRawBodyReferences(handle, encodedBodyIndex -> {
            int bodyIndex = encodedBodyIndex & Bodies.BodyReferenceMask;
            if (bodies.RemoveConstraintReference(bodyIndex, handle) && Bodies.IsEncodedKinematicReference(encodedBodyIndex)) {
                ConstrainedKinematicHandles.FastRemove(bodies.ActiveSet().IndexToHandle.get(bodyIndex).Value);
            }
        });

        if (pairCache != null) {
            pairCache.RemoveReferenceIfContactConstraint(handle, loc.TypeId);
        }
        RemoveFromBatch(loc.BatchIndex, loc.TypeId, loc.IndexInTypeBatch);
        loc.SetIndex = -1;
        HandleToConstraint.set(handle.Value, loc);
        HandlePool.Return(handle.Value, pool);
    }

    /**
     * Retrieves a constraint description from a constraint reference.
     */
    public <TDescription extends IConstraintDescription<TDescription>> TDescription GetDescription(
            ConstraintReference ref, TDescription targetDescription) {
        int bundleIndex = BundleIndexing.GetBundleIndex(ref.IndexInTypeBatch());
        int innerIndex = BundleIndexing.GetInnerIndex(ref.IndexInTypeBatch());
        return targetDescription.BuildDescription(ref.TypeBatch(), bundleIndex, innerIndex);
    }

    /**
     * Retrieves a constraint description from a constraint handle.
     */
    public <TDescription extends IConstraintDescription<TDescription>> TDescription GetDescription(
            ConstraintHandle handle, TDescription targetDescription) {
        return GetDescription(GetConstraintReference(handle), targetDescription);
    }

    private boolean UpdateConstraintsForBodyMemoryMove(int originalIndex, int newIndex) {
        QuickList<BodySet.BodyConstraintReference> list = bodies.ActiveSet().Constraints[newIndex];
        if (list == null) return false;
        boolean bodyShouldBePresentInFallback = false;
        for (int i = 0; i < list.Count; ++i) {
            BodySet.BodyConstraintReference c = list.get(i);
            ConstraintLocation loc = HandleToConstraint.get(c.ConnectingConstraintHandle.Value);
            boolean bodyIsKinematic = TypeProcessors[loc.TypeId].UpdateForBodyMemoryMove(
                    ActiveSet().Batches.get(loc.BatchIndex).GetTypeBatch(loc.TypeId),
                    loc.IndexInTypeBatch, c.BodyIndexInConstraint, newIndex);
            if (!bodyIsKinematic && loc.BatchIndex == fallbackBatchThreshold) {
                bodyShouldBePresentInFallback = true;
            }
        }
        return bodyShouldBePresentInFallback;
    }

    void UpdateForBodyMemoryMove(int originalBodyIndex, int newBodyLocation) {
        if (UpdateConstraintsForBodyMemoryMove(originalBodyIndex, newBodyLocation)) {
            ActiveSet().SequentialFallback.UpdateForDynamicBodyMemoryMove(originalBodyIndex, newBodyLocation);
        }
    }

    public void ScaleAccumulatedImpulses(ConstraintSet set, float scale) {
        for (int bi = 0; bi < set.Batches.size(); ++bi) {
            ConstraintBatch batch = set.Batches.get(bi);
            for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                TypeBatch tb = batch.TypeBatches.get(tbi);
                TypeProcessors[tb.TypeId].ScaleAccumulatedImpulses(tb, scale);
            }
        }
    }

    public void ScaleActiveAccumulatedImpulses(float scale) {
        ScaleAccumulatedImpulses(ActiveSet(), scale);
    }

    public void ScaleAccumulatedImpulses(float scale) {
        for (ConstraintSet set : Sets) {
            if (set != null && set.Allocated()) ScaleAccumulatedImpulses(set, scale);
        }
    }

    public void EnumerateAccumulatedImpulses(ConstraintHandle constraintHandle, HandyEnumerators.IFloatForEach enumerator) {
        ConstraintLocation loc = HandleToConstraint.get(constraintHandle.Value);
        TypeBatch tb = Sets[loc.SetIndex].Batches.get(loc.BatchIndex).GetTypeBatch(loc.TypeId);
        TypeProcessors[loc.TypeId].EnumerateAccumulatedImpulses(tb, loc.IndexInTypeBatch, enumerator);
    }

    public float GetAccumulatedImpulseMagnitudeSquared(ConstraintHandle constraintHandle) {
        float[] sum = new float[1];
        EnumerateAccumulatedImpulses(constraintHandle, impulse -> sum[0] += impulse * impulse);
        return sum[0];
    }

    public float GetAccumulatedImpulseMagnitude(ConstraintHandle constraintHandle) {
        return (float) Math.sqrt(GetAccumulatedImpulseMagnitudeSquared(constraintHandle));
    }

    public void TryRemoveDynamicBodyFromFallback(BodyHandle bodyHandle, int bodyIndex, QuickList<Integer> allocationIdsToFree) {
        if (ActiveSet().SequentialFallback.TryRemoveDynamicBodyFromTracking(bodyIndex, allocationIdsToFree)) {
            batchReferencedHandles.get(fallbackBatchThreshold).Unset(bodyHandle.Value);
        }
    }

    void UpdateReferencesForBodyBecomingKinematic(BodyHandle bodyHandle, int bodyIndex) {
        QuickList<BodySet.BodyConstraintReference> constraints = bodies.ActiveSet().Constraints[bodyIndex];
        boolean presentInFallback = false;
        for (int i = constraints.Count - 1; i >= 0; --i) {
            BodySet.BodyConstraintReference constraint = constraints.get(i);
            ConstraintHandle constraintHandle = constraint.ConnectingConstraintHandle;
            int[] dynamicCount = new int[1];
            EnumerateConnectedDynamicBodies(constraintHandle, idx -> ++dynamicCount[0]);
            if (dynamicCount[0] == 1) {
                Remove(constraintHandle);
            } else {
                ConstraintLocation loc = HandleToConstraint.get(constraintHandle.Value);
                TypeBatch tb = Sets[loc.SetIndex].Batches.get(loc.BatchIndex).GetTypeBatch(loc.TypeId);
                int bodiesPerConstraint = TypeProcessors[loc.TypeId].BodiesPerConstraint();
                int lanes = BepuSimd.VECTOR_WIDTH;
                int intsPerBundle = lanes * bodiesPerConstraint;
                int bundleIndex = BundleIndexing.GetBundleIndex(loc.IndexInTypeBatch);
                int innerIndex = BundleIndexing.GetInnerIndex(loc.IndexInTypeBatch);
                long byteOff = ((long) intsPerBundle * bundleIndex + (long) constraint.BodyIndexInConstraint * lanes + innerIndex) * 4L;
                int oldVal = tb.BodyReferences.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, byteOff);
                tb.BodyReferences.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, byteOff, oldVal | Bodies.KinematicMask);
                if (loc.BatchIndex < fallbackBatchThreshold) {
                    batchReferencedHandles.get(loc.BatchIndex).Remove(bodyHandle.Value);
                } else {
                    presentInFallback = true;
                }
            }
        }
        if (presentInFallback) {
            QuickList<Integer> ids = new QuickList<>(UnmanagedCodec.INT, 3, pool);
            TryRemoveDynamicBodyFromFallback(bodyHandle, bodyIndex, ids);
            for (int i = 0; i < ids.Count; ++i) pool.ReturnUnsafely(ids.get(i));
            ids.Dispose(pool);
        }
        if (constraints.Count > 0) {
            ConstrainedKinematicHandles.Add(bodyHandle.Value, pool);
        }
    }

    void UpdateReferencesForBodyBecomingDynamic(BodyHandle bodyHandle, int bodyIndex) {
        QuickList<BodySet.BodyConstraintReference> constraints = bodies.ActiveSet().Constraints[bodyIndex];
        Buffer<BodyHandle> indexToHandle = bodies.ActiveSet().IndexToHandle;
        for (int ci = 0; ci < constraints.Count; ++ci) {
            BodySet.BodyConstraintReference constraint = constraints.get(ci);
            BodyHandle[] dynHandles = new BodyHandle[4];
            int[] dynInts = new int[4];
            int[] encoded = new int[4];
            int[] counts = new int[2]; // [0]=dynCount, [1]=encCount
            EnumerateConnectedRawBodyReferences(constraint.ConnectingConstraintHandle, raw -> {
                if (Bodies.IsEncodedDynamicReference(raw)) {
                    BodyHandle h = indexToHandle.get(raw);
                    dynHandles[counts[0]] = h;
                    dynInts[counts[0]] = h.Value;
                    counts[0]++;
                }
                encoded[counts[1]++] = raw;
            });
            dynHandles[counts[0]] = bodyHandle;
            dynInts[counts[0]] = bodyHandle.Value;
            counts[0]++;
            encoded[constraint.BodyIndexInConstraint] &= Bodies.BodyReferenceMask;

            int syncCount = Math.min(ActiveSet().Batches.size(), fallbackBatchThreshold);
            boolean fallbackExists = ActiveSet().Batches.size() > fallbackBatchThreshold;
            ConstraintLocation loc = HandleToConstraint.get(constraint.ConnectingConstraintHandle.Value);
            ConstraintBatch batch = ActiveSet().Batches.get(loc.BatchIndex);
            TypeBatch tb = batch.GetTypeBatch(loc.TypeId);
            int targetBatchIndex = -1;
            for (int bi = 0; bi < syncCount; ++bi) {
                if (batchReferencedHandles.get(bi).CanFit(dynInts, counts[0])) {
                    targetBatchIndex = bi;
                    break;
                }
            }
            if (targetBatchIndex == -1) {
                targetBatchIndex = fallbackExists ? fallbackBatchThreshold : AllocateNewConstraintBatch();
            }
            TypeProcessors[loc.TypeId].TransferConstraint(tb, loc.BatchIndex, loc.IndexInTypeBatch, this, bodies, targetBatchIndex,
                    dynHandles, counts[0], encoded, counts[1]);
        }
        if (constraints.Count > 0) {
            ConstrainedKinematicHandles.FastRemove(bodyHandle.Value);
        }
    }

    private void EnumerateConnectedBodyReferencesInternal(TypeBatch typeBatch, int indexInTypeBatch, int mode, HandyEnumerators.IIntForEach enumerator) {
        int bodiesPerConstraint = TypeProcessors[typeBatch.TypeId].BodiesPerConstraint();
        int lanes = BepuSimd.VECTOR_WIDTH;
        long bytesPerVector = (long) lanes * 4L;
        long bytesPerBundle = (long) bodiesPerConstraint * bytesPerVector;
        int bundleIndex = BundleIndexing.GetBundleIndex(indexInTypeBatch);
        int innerIndex = BundleIndexing.GetInnerIndex(indexInTypeBatch);
        long startByte = (long) bundleIndex * bytesPerBundle + (long) innerIndex * 4L;
        for (int i = 0; i < bodiesPerConstraint; ++i) {
            int raw = typeBatch.BodyReferences.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, startByte + (long) i * bytesPerVector);
            if (mode == 0) {
                enumerator.LoopBody(raw);
            } else if (mode == 1) {
                enumerator.LoopBody(raw & Bodies.BodyReferenceMask);
            } else {
                if (Bodies.IsEncodedDynamicReference(raw)) {
                    enumerator.LoopBody(raw & Bodies.BodyReferenceMask);
                }
            }
        }
    }

    public void EnumerateConnectedRawBodyReferences(TypeBatch typeBatch, int indexInTypeBatch, HandyEnumerators.IIntForEach enumerator) {
        EnumerateConnectedBodyReferencesInternal(typeBatch, indexInTypeBatch, 0, enumerator);
    }

    public void EnumerateConnectedRawBodyReferences(ConstraintHandle constraintHandle, HandyEnumerators.IIntForEach enumerator) {
        ConstraintLocation loc = HandleToConstraint.get(constraintHandle.Value);
        TypeBatch tb = Sets[loc.SetIndex].Batches.get(loc.BatchIndex).GetTypeBatch(loc.TypeId);
        EnumerateConnectedBodyReferencesInternal(tb, loc.IndexInTypeBatch, 0, enumerator);
    }

    public void EnumerateConnectedBodyReferences(TypeBatch typeBatch, int indexInTypeBatch, HandyEnumerators.IIntForEach enumerator) {
        EnumerateConnectedBodyReferencesInternal(typeBatch, indexInTypeBatch, 1, enumerator);
    }

    public void EnumerateConnectedBodyReferences(ConstraintHandle constraintHandle, HandyEnumerators.IIntForEach enumerator) {
        ConstraintLocation loc = HandleToConstraint.get(constraintHandle.Value);
        TypeBatch tb = Sets[loc.SetIndex].Batches.get(loc.BatchIndex).GetTypeBatch(loc.TypeId);
        EnumerateConnectedBodyReferencesInternal(tb, loc.IndexInTypeBatch, 1, enumerator);
    }

    public void EnumerateConnectedDynamicBodies(TypeBatch typeBatch, int indexInTypeBatch, HandyEnumerators.IIntForEach enumerator) {
        EnumerateConnectedBodyReferencesInternal(typeBatch, indexInTypeBatch, 2, enumerator);
    }

    public void EnumerateConnectedDynamicBodies(ConstraintHandle constraintHandle, HandyEnumerators.IIntForEach enumerator) {
        ConstraintLocation loc = HandleToConstraint.get(constraintHandle.Value);
        TypeBatch tb = Sets[loc.SetIndex].Batches.get(loc.BatchIndex).GetTypeBatch(loc.TypeId);
        EnumerateConnectedBodyReferencesInternal(tb, loc.IndexInTypeBatch, 2, enumerator);
    }

    public void Clear() {
        for (IndexSet is : batchReferencedHandles) is.Dispose(pool);
        batchReferencedHandles.clear();
        ConstrainedKinematicHandles.Clear();
        ActiveSet().Clear(pool);
        for (int i = 1; i < Sets.length; ++i) {
            if (Sets[i] != null && Sets[i].Allocated()) Sets[i].Dispose(pool);
        }
        ConstraintLocation empty = new ConstraintLocation(-1, -1, -1, -1);
        for (int i = 0; i < HandleToConstraint.Length(); ++i) {
            HandleToConstraint.set(i, empty);
        }
        HandlePool.Clear();
    }

    public void EnsureSolverCapacities(int bodyHandleCapacity, int constraintHandleCapacity) {
        if (HandleToConstraint.Length() < constraintHandleCapacity) {
            ResizeHandleCapacity(constraintHandleCapacity);
        }
        int targetBodyCap = Math.max(bodies.HandlePool.HighestPossiblyClaimedId() + 1, bodyHandleCapacity);
        for (IndexSet is : batchReferencedHandles) is.EnsureCapacity(targetBodyCap, pool);
        ConstrainedKinematicHandles.EnsureCapacity(bodyHandleCapacity, pool);
    }

    private void ResizeHandleCapacity(int constraintHandleCapacity) {
        int oldLen = HandleToConstraint.Length();
        HandleToConstraint = pool.ResizeToAtLeast(HandleToConstraint, Math.max(1, constraintHandleCapacity), Math.min(oldLen, constraintHandleCapacity));
        ConstraintLocation empty = new ConstraintLocation(-1, -1, -1, -1);
        for (int i = oldLen; i < HandleToConstraint.Length(); ++i) {
            HandleToConstraint.set(i, empty);
        }
    }

    public void ResizeSolverCapacities(int bodyHandleCapacity, int constraintHandleCapacity) {
        int targetCount = BufferPool.GetCapacityForCount(ConstraintLocation.CODEC, Math.max(constraintHandleCapacity, HandlePool.HighestPossiblyClaimedId() + 1));
        if (HandleToConstraint.Length() != targetCount) {
            ResizeHandleCapacity(targetCount);
        }
        int targetBodyCap = Math.max(bodies.HandlePool.HighestPossiblyClaimedId() + 1, bodyHandleCapacity);
        for (IndexSet is : batchReferencedHandles) is.Resize(targetBodyCap, pool);
        ConstrainedKinematicHandles.Resize(Math.max(ConstrainedKinematicHandles.Count, bodyHandleCapacity), pool);
    }

    void ResizeSetsCapacity(int setsCapacity, int potentiallyAllocatedCount) {
        int targetCap = Math.max(1, setsCapacity);
        if (Sets.length != targetCap) {
            ConstraintSet[] old = Sets;
            Sets = new ConstraintSet[targetCap];
            int copyCount = Math.min(potentiallyAllocatedCount, old.length);
            System.arraycopy(old, 0, Sets, 0, copyCount);
            for (int i = copyCount; i < targetCap; ++i) {
                Sets[i] = new ConstraintSet();
            }
        }
    }

    public void EnsureTypeBatchCapacities() {
        for (ConstraintBatch batch : ActiveSet().Batches) batch.EnsureTypeBatchCapacities(this);
    }

    public void ResizeTypeBatchCapacities() {
        for (ConstraintBatch batch : ActiveSet().Batches) batch.ResizeTypeBatchCapacities(this);
    }

    public void Dispose() {
        for (IndexSet is : batchReferencedHandles) is.Dispose(pool);
        batchReferencedHandles.clear();
        ConstrainedKinematicHandles.Dispose(pool);
        for (ConstraintSet set : Sets) {
            if (set != null && set.Allocated()) set.Dispose(pool);
        }
        if (HandleToConstraint.Allocated()) {
            pool.Return(HandleToConstraint);
            HandleToConstraint = new Buffer<>(ConstraintLocation.CODEC);
        }
        HandlePool.Dispose(pool);
    }

    @Override
    public void close() {
        Dispose();
    }

    public abstract IndexSet PrepareConstraintIntegrationResponsibilities(IThreadDispatcher threadDispatcher);

    public abstract void DisposeConstraintIntegrationResponsibilities();

    public abstract void Solve(float dt, IThreadDispatcher threadDispatcher);

    /**
     * Listener interface for solver substep begin/end events.
     */
    @FunctionalInterface
    public interface SubstepEvent {
        void onSubstep(int substepIndex);
    }

    // =========================================================================
    // Substepped Integration-Aware Solver (ported from Solver_Solve.cs)
    // =========================================================================

    /**
     * Handles integration-aware substepped solving with parallel work-block execution.
     *
     * @param <TIntegrationCallbacks> Type of integration callbacks being used during the substepped solve.
     */
    public static class SubstepSolver<TIntegrationCallbacks extends IPoseIntegratorCallbacks> extends Solver {

        public final PoseIntegrator<TIntegrationCallbacks> PoseIntegrator;

        private IndexSet[][][] integrationFlags;
        private boolean[][] coarseBatchIntegrationResponsibilities;
        private IndexSet mergedConstrainedBodyHandles;

        public SubstepSolver(Bodies bodies, BufferPool pool, SolveDescription solveDescription,
                             int initialCapacity, int initialIslandCapacity, int minimumCapacityPerTypeBatch,
                             PoseIntegrator<TIntegrationCallbacks> poseIntegrator) {
            super(bodies, pool, solveDescription, initialCapacity, initialIslandCapacity, minimumCapacityPerTypeBatch);
            this.PoseIntegrator = poseIntegrator;
        }

        private void WarmStartBlock(boolean allowPoseIntegration, int workerIndex, int batchIndex, int typeBatchIndex,
                                    int startBundle, int endBundle, TypeBatch typeBatch, TypeProcessor typeProcessor,
                                    float dt, float inverseDt) {
            IBatchIntegrationMode mode;
            IndexSet[] flags = null;
            if (batchIndex == 0) {
                mode = IBatchIntegrationMode.BatchShouldAlwaysIntegrate.INSTANCE;
            } else if (coarseBatchIntegrationResponsibilities != null
                    && coarseBatchIntegrationResponsibilities[batchIndex][typeBatchIndex]) {
                mode = IBatchIntegrationMode.BatchShouldConditionallyIntegrate.INSTANCE;
                flags = integrationFlags[batchIndex][typeBatchIndex];
            } else {
                mode = IBatchIntegrationMode.BatchShouldNeverIntegrate.INSTANCE;
            }
            typeProcessor.WarmStart(typeBatch, flags, bodies, PoseIntegrator.Callbacks,
                    mode, allowPoseIntegration, dt, inverseDt, startBundle, endBundle, workerIndex);
        }

        @Override
        public IndexSet PrepareConstraintIntegrationResponsibilities(IThreadDispatcher threadDispatcher) {
            ConstraintSet activeSet = ActiveSet();
            int batchCount = activeSet.Batches.size();
            if (batchCount == 0) {
                mergedConstrainedBodyHandles = new IndexSet();
                return mergedConstrainedBodyHandles;
            }

            integrationFlags = new IndexSet[batchCount][][];
            coarseBatchIntegrationResponsibilities = new boolean[batchCount][];
            for (int batchIndex = 1; batchIndex < batchCount; ++batchIndex) {
                ConstraintBatch batch = activeSet.Batches.get(batchIndex);
                int tbCount = batch.TypeBatches.size();
                integrationFlags[batchIndex] = new IndexSet[tbCount][];
                coarseBatchIntegrationResponsibilities[batchIndex] = new boolean[tbCount];
                for (int tbi = 0; tbi < tbCount; ++tbi) {
                    TypeBatch tb = batch.TypeBatches.get(tbi);
                    int bpc = TypeProcessors[tb.TypeId].BodiesPerConstraint();
                    integrationFlags[batchIndex][tbi] = new IndexSet[bpc];
                    for (int bi = 0; bi < bpc; ++bi) {
                        integrationFlags[batchIndex][tbi][bi] = new IndexSet(pool, Math.max(1, tb.ConstraintCount));
                    }
                }
            }

            int highestBodyId = bodies.HandlePool.HighestPossiblyClaimedId();
            mergedConstrainedBodyHandles = new IndexSet(pool, Math.max(1, highestBodyId + 1));
            IndexSet batch0 = batchReferencedHandles.get(0);
            int copyLen = Math.min(mergedConstrainedBodyHandles.Flags.Length(), batch0.Flags.Length());
            batch0.Flags.CopyTo(0, mergedConstrainedBodyHandles.Flags, 0, copyLen);

            IndexSet[] bodiesFirstObserved = new IndexSet[batchCount];
            boolean[] batchHasAny = new boolean[batchCount];
            for (int batchIndex = 1; batchIndex < batchCount; ++batchIndex) {
                IndexSet batchHandles = batchReferencedHandles.get(batchIndex);
                int flagBundles = Math.min(mergedConstrainedBodyHandles.Flags.Length(), batchHandles.Flags.Length());
                bodiesFirstObserved[batchIndex] = new IndexSet(pool, Math.max(1, flagBundles * 64));
                long horizontal = 0L;
                for (int fi = 0; fi < flagBundles; ++fi) {
                    long m = mergedConstrainedBodyHandles.Flags.get(fi);
                    long b = batchHandles.Flags.get(fi);
                    mergedConstrainedBodyHandles.Flags.set(fi, m | b);
                    long first = (~m) & b;
                    horizontal |= first;
                    bodiesFirstObserved[batchIndex].Flags.set(fi, first);
                }
                batchHasAny[batchIndex] = horizontal != 0L;
            }

            int syncCount = Math.min(batchCount, FallbackBatchThreshold());
            boolean fallbackExists = batchCount > FallbackBatchThreshold();
            for (int bi = 1; bi < syncCount; ++bi) {
                if (!batchHasAny[bi]) continue;
                ConstraintBatch batch = activeSet.Batches.get(bi);
                for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                    coarseBatchIntegrationResponsibilities[bi][tbi] = computeIntegrationResponsibilities(
                            false, bi, tbi, bodiesFirstObserved[bi]);
                }
            }
            if (fallbackExists && batchHasAny[FallbackBatchThreshold()]) {
                int fb = FallbackBatchThreshold();
                ConstraintBatch batch = activeSet.Batches.get(fb);
                for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                    coarseBatchIntegrationResponsibilities[fb][tbi] = computeIntegrationResponsibilities(
                            true, fb, tbi, bodiesFirstObserved[fb]);
                }
            }

            for (int bi = 1; bi < batchCount; ++bi) {
                if (bodiesFirstObserved[bi] != null) bodiesFirstObserved[bi].Dispose(pool);
            }
            for (int i = 0; i < ConstrainedKinematicHandles.Count; ++i) {
                mergedConstrainedBodyHandles.Set(ConstrainedKinematicHandles.Span.get(i), pool);
            }
            return mergedConstrainedBodyHandles;
        }

        private boolean computeIntegrationResponsibilities(boolean isFallback, int batchIndex, int typeBatchIndex, IndexSet firstObserved) {
            IndexSet[] flagsForTypeBatch = integrationFlags[batchIndex][typeBatchIndex];
            TypeBatch tb = ActiveSet().Batches.get(batchIndex).TypeBatches.get(typeBatchIndex);
            int bpc = TypeProcessors[tb.TypeId].BodiesPerConstraint();
            int lanes = BepuSimd.VECTOR_WIDTH;
            int intsPerBundle = lanes * bpc;
            BodySet activeBodySet = bodies.ActiveSet();
            boolean anySet = false;

            for (int bundleIndex = 0; bundleIndex < tb.BundleCount(); ++bundleIndex) {
                int bundleStartConstraint = bundleIndex * lanes;
                int countInBundle = Math.min(lanes, tb.ConstraintCount - bundleStartConstraint);
                long bundleBaseByte = (long) bundleIndex * intsPerBundle * 4L;
                for (int bodyInConstraint = 0; bodyInConstraint < bpc; ++bodyInConstraint) {
                    long vecBase = bundleBaseByte + (long) bodyInConstraint * lanes * 4L;
                    for (int inner = 0; inner < countInBundle; ++inner) {
                        int raw = tb.BodyReferences.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, vecBase + (long) inner * 4L);
                        if (isFallback && raw == -1) continue;
                        if (raw < 0) continue;
                        int bodyIndex = raw & Bodies.BodyReferenceMask;
                        int bodyHandle = activeBodySet.IndexToHandle.get(bodyIndex).Value;
                        if (firstObserved.Contains(bodyHandle)) {
                            int constraintIdx = bundleStartConstraint + inner;
                            if (isFallback) {
                                long earliest = Long.MAX_VALUE;
                                QuickList<BodySet.BodyConstraintReference> cList = activeBodySet.Constraints[bodyIndex];
                                ConstraintBatch fbBatch = ActiveSet().Batches.get(FallbackBatchThreshold());
                                for (int ci = 0; ci < cList.Count; ++ci) {
                                    ConstraintLocation loc = HandleToConstraint.get(cList.get(ci).ConnectingConstraintHandle.Value);
                                    int tbiCand = fbBatch.TypeIndexToTypeBatchIndex.get(loc.TypeId);
                                    long cand = (((long) tbiCand) << 32) | (loc.IndexInTypeBatch & 0xFFFFFFFFL);
                                    if (cand < earliest) earliest = cand;
                                }
                                long curSlot = (((long) typeBatchIndex) << 32) | (constraintIdx & 0xFFFFFFFFL);
                                if (curSlot == earliest) {
                                    flagsForTypeBatch[bodyInConstraint].AddUnsafely(constraintIdx);
                                    anySet = true;
                                }
                            } else {
                                flagsForTypeBatch[bodyInConstraint].AddUnsafely(constraintIdx);
                                anySet = true;
                            }
                        }
                    }
                }
            }
            return anySet;
        }

        @Override
        public void DisposeConstraintIntegrationResponsibilities() {
            if (integrationFlags != null) {
                for (int bi = 1; bi < integrationFlags.length; ++bi) {
                    if (integrationFlags[bi] != null) {
                        for (int tbi = 0; tbi < integrationFlags[bi].length; ++tbi) {
                            if (integrationFlags[bi][tbi] != null) {
                                for (IndexSet is : integrationFlags[bi][tbi]) {
                                    if (is != null) is.Dispose(pool);
                                }
                            }
                        }
                    }
                }
                integrationFlags = null;
                coarseBatchIntegrationResponsibilities = null;
            }
            if (mergedConstrainedBodyHandles != null && mergedConstrainedBodyHandles.Flags.Allocated()) {
                mergedConstrainedBodyHandles.Dispose(pool);
                mergedConstrainedBodyHandles = null;
            }
        }

        @Override
        public void Solve(float totalDt, IThreadDispatcher threadDispatcher) {
            float substepDt = totalDt / substepCount;
            float inverseDt = 1.0f / substepDt;
            PoseIntegrator.Callbacks.PrepareForIntegration(substepDt);

            ConstraintSet activeSet = ActiveSet();
            int batchCount = activeSet.Batches.size();
            if (batchCount == 0 && ConstrainedKinematicHandles.Count == 0) {
                return;
            }

            boolean multithreaded = threadDispatcher != null && threadDispatcher.ThreadCount() > 1 && activeSet.BundleCount() > 4;
            int syncBatchCount = Math.min(batchCount, FallbackBatchThreshold());
            boolean fallbackExists = batchCount > FallbackBatchThreshold();

            for (int substepIndex = 0; substepIndex < substepCount; ++substepIndex) {
                OnSubstepStarted(substepIndex);

                // 1) Incremental substep updates (substep > 0)
                if (substepIndex > 0) {
                    for (int bi = 0; bi < batchCount; ++bi) {
                        ConstraintBatch batch = activeSet.Batches.get(bi);
                        for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                            TypeBatch tb = batch.TypeBatches.get(tbi);
                            TypeProcessor tp = TypeProcessors[tb.TypeId];
                            if (tp.RequiresIncrementalSubstepUpdates()) {
                                tp.IncrementallyUpdateForSubstep(tb, bodies, substepDt, inverseDt, 0, tb.BundleCount());
                            }
                        }
                    }
                }

                // 2) Constrained kinematics prepass
                if (ConstrainedKinematicHandles.Count > 0 && (substepIndex > 0 || PoseIntegrator.Callbacks.IntegrateVelocityForKinematics())) {
                    int kBundles = BundleIndexing.GetBundleCount(ConstrainedKinematicHandles.Count);
                    if (substepIndex == 0) {
                        PoseIntegrator.IntegrateKinematicVelocities(ConstrainedKinematicHandles.Span, ConstrainedKinematicHandles.Count, 0, kBundles, substepDt, 0);
                    } else {
                        PoseIntegrator.IntegrateKinematicPosesAndVelocities(ConstrainedKinematicHandles.Span, ConstrainedKinematicHandles.Count, 0, kBundles, substepDt, 0);
                    }
                }

                // 3) WarmStart each batch
                boolean allowPose = substepIndex > 0;
                for (int bi = 0; bi < syncBatchCount; ++bi) {
                    ConstraintBatch batch = activeSet.Batches.get(bi);
                    if (multithreaded && batch.TypeBatches.size() > 0) {
                        dispatchBatchWarmStart(threadDispatcher, allowPose, bi, batch, substepDt, inverseDt);
                    } else {
                        for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                            TypeBatch tb = batch.TypeBatches.get(tbi);
                            WarmStartBlock(allowPose, 0, bi, tbi, 0, tb.BundleCount(), tb, TypeProcessors[tb.TypeId], substepDt, inverseDt);
                        }
                    }
                }
                if (fallbackExists) {
                    int fb = FallbackBatchThreshold();
                    ConstraintBatch batch = activeSet.Batches.get(fb);
                    for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                        TypeBatch tb = batch.TypeBatches.get(tbi);
                        WarmStartBlock(allowPose, 0, fb, tbi, 0, tb.BundleCount(), tb, TypeProcessors[tb.TypeId], substepDt, inverseDt);
                    }
                }

                // 4) Velocity iterations
                int iterations = VelocityIterationCount();
                if (VelocityIterationScheduler != null) {
                    int scheduled = VelocityIterationScheduler.schedule(substepIndex);
                    if (scheduled > 0) iterations = scheduled;
                }
                for (int iter = 0; iter < iterations; ++iter) {
                    for (int bi = 0; bi < syncBatchCount; ++bi) {
                        ConstraintBatch batch = activeSet.Batches.get(bi);
                        if (multithreaded && batch.TypeBatches.size() > 0) {
                            dispatchBatchSolve(threadDispatcher, bi, batch, substepDt, inverseDt);
                        } else {
                            for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                                TypeBatch tb = batch.TypeBatches.get(tbi);
                                TypeProcessors[tb.TypeId].Solve(tb, bodies, substepDt, inverseDt, 0, tb.BundleCount());
                            }
                        }
                    }
                    if (fallbackExists) {
                        ConstraintBatch batch = activeSet.Batches.get(FallbackBatchThreshold());
                        for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                            TypeBatch tb = batch.TypeBatches.get(tbi);
                            TypeProcessors[tb.TypeId].Solve(tb, bodies, substepDt, inverseDt, 0, tb.BundleCount());
                        }
                    }
                }

                OnSubstepEnded(substepIndex);
            }
        }

        private ArrayList<WorkBlock> buildBlocksForBatch(int batchIndex, ConstraintBatch batch, int workerCount) {
            ArrayList<WorkBlock> blocks = new ArrayList<>(batch.TypeBatches.size() * 2);
            int targetBlocks = Math.max(1, workerCount * 2);
            for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                TypeBatch tb = batch.TypeBatches.get(tbi);
                int bc = tb.BundleCount();
                if (bc == 0) continue;
                int nBlocks = Math.min(bc, Math.max(1, targetBlocks));
                int base = bc / nBlocks;
                int rem = bc - base * nBlocks;
                int start = 0;
                for (int k = 0; k < nBlocks; ++k) {
                    int end = start + base + (k < rem ? 1 : 0);
                    blocks.add(new WorkBlock(batchIndex, tbi, start, end));
                    start = end;
                }
            }
            return blocks;
        }

        private void dispatchBatchWarmStart(IThreadDispatcher dispatcher, boolean allowPose, int batchIndex,
                                            ConstraintBatch batch, float dt, float inverseDt) {
            ArrayList<WorkBlock> blocks = buildBlocksForBatch(batchIndex, batch, dispatcher.ThreadCount());
            if (blocks.size() <= 1) {
                for (WorkBlock b : blocks) {
                    TypeBatch tb = batch.TypeBatches.get(b.TypeBatchIndex);
                    WarmStartBlock(allowPose, 0, b.BatchIndex, b.TypeBatchIndex, b.StartBundle, b.End, tb, TypeProcessors[tb.TypeId], dt, inverseDt);
                }
                return;
            }
            AtomicInteger next = new AtomicInteger(-1);
            dispatcher.DispatchWorkers(workerIndex -> {
                int idx;
                while ((idx = next.incrementAndGet()) < blocks.size()) {
                    WorkBlock b = blocks.get(idx);
                    TypeBatch tb = batch.TypeBatches.get(b.TypeBatchIndex);
                    WarmStartBlock(allowPose, workerIndex, b.BatchIndex, b.TypeBatchIndex, b.StartBundle, b.End, tb, TypeProcessors[tb.TypeId], dt, inverseDt);
                }
            }, blocks.size());
        }

        private void dispatchBatchSolve(IThreadDispatcher dispatcher, int batchIndex, ConstraintBatch batch,
                                        float dt, float inverseDt) {
            ArrayList<WorkBlock> blocks = buildBlocksForBatch(batchIndex, batch, dispatcher.ThreadCount());
            if (blocks.size() <= 1) {
                for (WorkBlock b : blocks) {
                    TypeBatch tb = batch.TypeBatches.get(b.TypeBatchIndex);
                    TypeProcessors[tb.TypeId].Solve(tb, bodies, dt, inverseDt, b.StartBundle, b.End);
                }
                return;
            }
            AtomicInteger next = new AtomicInteger(-1);
            dispatcher.DispatchWorkers(workerIndex -> {
                int idx;
                while ((idx = next.incrementAndGet()) < blocks.size()) {
                    WorkBlock b = blocks.get(idx);
                    TypeBatch tb = batch.TypeBatches.get(b.TypeBatchIndex);
                    TypeProcessors[tb.TypeId].Solve(tb, bodies, dt, inverseDt, b.StartBundle, b.End);
                }
            }, blocks.size());
        }

        private record WorkBlock(int BatchIndex, int TypeBatchIndex, int StartBundle, int End) {
        }
    }
}
