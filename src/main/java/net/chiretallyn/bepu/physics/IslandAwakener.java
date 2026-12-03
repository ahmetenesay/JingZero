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

import net.chiretallyn.bepu.physics.collidables.Collidable;
import net.chiretallyn.bepu.physics.collidables.CollidableReference;
import net.chiretallyn.bepu.physics.collisiondetection.BroadPhase;
import net.chiretallyn.bepu.physics.collisiondetection.PairCache;
import net.chiretallyn.bepu.physics.constraints.TypeBatch;
import net.chiretallyn.bepu.physics.constraints.TypeProcessor;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.BoundingBox;
import net.chiretallyn.bepu.utilities.IThreadDispatcher;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.collections.IndexSet;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Provides functionality for efficiently waking up sleeping bodies and constraint islands.
 * <p>Source: {@code BepuPhysics/IslandAwakener.cs}</p>
 */
public class IslandAwakener {
    private final Solver solver;
    private final Statics statics;
    private final Bodies bodies;
    private final BroadPhase broadPhase;
    private final IslandSleeper sleeper;
    private final BufferPool pool;
    private final AtomicInteger jobIndex = new AtomicInteger(-1);
    PairCache pairCache;
    private int jobCount;
    private boolean resetActivityStates;
    private QuickList<Integer> uniqueSetIndices;
    private ArrayList<PhaseOneJob> phaseOneJobs;
    private ArrayList<PhaseTwoJob> phaseTwoJobs;

    public IslandAwakener(Bodies bodies, Statics statics, Solver solver, BroadPhase broadPhase, IslandSleeper sleeper, BufferPool pool) {
        this.bodies = bodies;
        this.statics = statics;
        this.solver = solver;
        this.broadPhase = broadPhase;
        this.sleeper = sleeper;
        this.pool = pool;
    }

    /**
     * Wakes up a body if it is sleeping. All bodies reachable via the constraint graph are also awakened.
     */
    public void AwakenBody(BodyHandle bodyHandle) {
        bodies.ValidateExistingHandle(bodyHandle);
        AwakenSet(bodies.HandleToLocation.get(bodyHandle.Value).SetIndex);
    }

    /**
     * Wakes up any sleeping bodies associated with a constraint.
     */
    public void AwakenConstraint(ConstraintHandle constraintHandle) {
        AwakenSet(solver.HandleToConstraint.get(constraintHandle.Value).SetIndex);
    }

    /**
     * Wakes up all bodies and constraints within a sleeping set. Does nothing if {@code setIndex == 0}.
     */
    public void AwakenSet(int setIndex) {
        if (setIndex > 0) {
            QuickList<Integer> list = new QuickList<>(UnmanagedCodec.INT, 1, pool);
            list.AddUnsafely(setIndex);
            AwakenSets(list, null);
            list.Dispose(pool);
        }
    }

    /**
     * Awakens a list of sleeping set indices on a single thread.
     */
    public void AwakenSets(QuickList<Integer> setIndices) {
        AwakenSets(setIndices, null);
    }

    /**
     * Awakens a list of sleeping set indices.
     */
    public void AwakenSets(QuickList<Integer> setIndices, IThreadDispatcher threadDispatcher) {
        if (setIndices == null || setIndices.Count == 0) {
            return;
        }
        QuickList<Integer> unique = new QuickList<>(UnmanagedCodec.INT, setIndices.Count, pool);
        IndexSet uniqueSet = new IndexSet(pool, bodies.Sets.length);
        AccumulateUniqueIndices(setIndices, uniqueSet, unique);
        uniqueSet.Dispose(pool);

        if (unique.Count == 0) {
            unique.Dispose(pool);
            return;
        }

        int threadCount = threadDispatcher == null ? 1 : threadDispatcher.ThreadCount();
        int[] jobCounts = PrepareJobs(unique, true, threadCount);
        int phaseOneCount = jobCounts[0];
        int phaseTwoCount = jobCounts[1];

        if (threadCount > 1 && phaseOneCount > 1) {
            jobIndex.set(-1);
            jobCount = phaseOneCount;
            threadDispatcher.DispatchWorkers(this::PhaseOneWorker, phaseOneCount);
        } else {
            for (int i = 0; i < phaseOneCount; ++i) {
                ExecutePhaseOneJob(i);
            }
        }

        if (threadCount > 1 && phaseTwoCount > 1) {
            jobIndex.set(-1);
            jobCount = phaseTwoCount;
            threadDispatcher.DispatchWorkers(this::PhaseTwoWorker, phaseTwoCount);
        } else {
            for (int i = 0; i < phaseTwoCount; ++i) {
                ExecutePhaseTwoJob(i);
            }
        }

        DisposeForCompletedAwakenings(unique);
        unique.Dispose(pool);
    }

    void PhaseOneWorker(int workerIndex) {
        while (true) {
            int idx = jobIndex.incrementAndGet();
            if (idx >= jobCount) break;
            ExecutePhaseOneJob(idx);
        }
    }

    void PhaseTwoWorker(int workerIndex) {
        while (true) {
            int idx = jobIndex.incrementAndGet();
            if (idx >= jobCount) break;
            ExecutePhaseTwoJob(idx);
        }
    }

    public void ExecutePhaseOneJob(int index) {
        PhaseOneJob job = phaseOneJobs.get(index);
        switch (job.Type) {
            case PairCache -> {
                if (pairCache != null) {
                    for (int i = 0; i < uniqueSetIndices.Count; ++i) {
                        pairCache.AwakenSet(uniqueSetIndices.get(i));
                    }
                }
            }
            case UpdateBatchReferencedHandles -> {
                IndexSet targetBatchReferencedHandles = solver.batchReferencedHandles.get(job.BatchIndex);
                for (int i = 0; i < uniqueSetIndices.Count; ++i) {
                    int setIndex = uniqueSetIndices.get(i);
                    ConstraintSet sourceSet = solver.Sets[setIndex];
                    if (sourceSet != null && sourceSet.Allocated() && sourceSet.Batches.size() > job.BatchIndex) {
                        ConstraintBatch batch = sourceSet.Batches.get(job.BatchIndex);
                        for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                            TypeBatch tb = batch.TypeBatches.get(tbi);
                            solver.TypeProcessors[tb.TypeId].AddWakingBodyHandlesToBatchReferences(tb, targetBatchReferencedHandles);
                        }
                    }
                }
            }
            case MoveFallbackBatchBodies -> {
                SequentialFallbackBatch target = solver.ActiveSet().SequentialFallback;
                for (int i = 0; i < uniqueSetIndices.Count; ++i) {
                    int setIndex = uniqueSetIndices.get(i);
                    ConstraintSet srcSet = solver.Sets[setIndex];
                    if (srcSet == null || !srcSet.Allocated()) continue;
                    SequentialFallbackBatch source = srcSet.SequentialFallback;
                    if (source != null && source.BodyCount() > 0) {
                        for (int j = 0; j < source.dynamicBodyConstraintCounts.Count; ++j) {
                            int bodyHandleVal = source.dynamicBodyConstraintCounts.Keys.get(j);
                            int count = source.dynamicBodyConstraintCounts.Values.get(j);
                            Bodies.BodyMemoryLocation loc = bodies.HandleToLocation.get(bodyHandleVal);
                            assert loc.SetIndex == 0;
                            target.dynamicBodyConstraintCounts.AddUnsafely(loc.Index, count);
                        }
                    }
                }
            }
            case CopyBodyRegion -> {
                BodySet sourceSet = bodies.Sets[job.SourceSet];
                BodySet targetSet = bodies.ActiveSet();
                sourceSet.Collidables.CopyTo(job.SourceStart, targetSet.Collidables, job.TargetStart, job.Count);
                System.arraycopy(sourceSet.Constraints, job.SourceStart, targetSet.Constraints, job.TargetStart, job.Count);
                sourceSet.DynamicsState.CopyTo(job.SourceStart, targetSet.DynamicsState, job.TargetStart, job.Count);
                for (int i = 0; i < job.Count; ++i) {
                    int sourceBodyIndex = i + job.SourceStart;
                    if (Bodies.IsKinematic(sourceSet.DynamicsState.get(sourceBodyIndex).Inertia.Local)
                            && sourceSet.Constraints[sourceBodyIndex] != null
                            && sourceSet.Constraints[sourceBodyIndex].Count > 0) {
                        synchronized (solver.constrainedKinematicLock) {
                            solver.ConstrainedKinematicHandles.AddUnsafely(sourceSet.IndexToHandle.get(sourceBodyIndex).Value);
                        }
                    }
                }
                sourceSet.Activity.CopyTo(job.SourceStart, targetSet.Activity, job.TargetStart, job.Count);
                if (resetActivityStates) {
                    for (int targetIndex = job.TargetStart + job.Count - 1; targetIndex >= job.TargetStart; --targetIndex) {
                        BodyProperties.BodyActivity act = targetSet.Activity.get(targetIndex);
                        act.TimestepsUnderThresholdCount = 0;
                        act.SleepCandidate = false;
                        targetSet.Activity.set(targetIndex, act);
                    }
                }
                sourceSet.IndexToHandle.CopyTo(job.SourceStart, targetSet.IndexToHandle, job.TargetStart, job.Count);
            }
        }
    }

    public void ExecutePhaseTwoJob(int index) {
        PhaseTwoJob job = phaseTwoJobs.get(index);
        switch (job.Type) {
            case BroadPhase -> {
                BodySet activeSet = bodies.ActiveSet();
                CollidableReference[] movedLeafOut = new CollidableReference[1];
                Vector3 min = new Vector3();
                Vector3 max = new Vector3();
                for (int i = 0; i < uniqueSetIndices.Count; ++i) {
                    BodySet sleepingBodySet = bodies.Sets[uniqueSetIndices.get(i)];
                    for (int j = 0; j < sleepingBodySet.Count; ++j) {
                        Bodies.BodyMemoryLocation loc = bodies.HandleToLocation.get(sleepingBodySet.IndexToHandle.get(j).Value);
                        assert loc.SetIndex == 0;
                        Collidable col = activeSet.Collidables.get(loc.Index);
                        int broadPhaseIndex = col.BroadPhaseIndex;
                        if (broadPhaseIndex >= 0) {
                            broadPhase.GetStaticBounds(broadPhaseIndex, min, max);
                            BoundingBox bounds = new BoundingBox(min.copy(), max.copy());
                            int staticIndexToRemove = broadPhaseIndex;
                            col.BroadPhaseIndex = broadPhase.AddActive(broadPhase.StaticLeaves.get(broadPhaseIndex), bounds);
                            activeSet.Collidables.set(loc.Index, col);

                            if (broadPhase.RemoveStaticAt(staticIndexToRemove, movedLeafOut)) {
                                CollidableReference movedLeaf = movedLeafOut[0];
                                if (movedLeaf.Mobility() == CollidableReference.CollidableMobility.Static) {
                                    Statics.Static s = statics.GetDirectReference(movedLeaf.StaticHandle());
                                    s.BroadPhaseIndex = staticIndexToRemove;
                                    statics.SetDirectReference(movedLeaf.StaticHandle(), s);
                                } else {
                                    bodies.UpdateCollidableBroadPhaseIndex(movedLeaf.BodyHandle(), staticIndexToRemove);
                                }
                            }
                        }
                    }
                }
            }
            case CopyConstraintRegion -> {
                solver.TypeProcessors[job.TypeId].CopySleepingToActive(
                        job.SourceSet, job.Batch, job.SourceTypeBatch, job.TargetTypeBatch,
                        job.SourceStart, job.TargetStart, job.Count, bodies, solver);
            }
            case AddFallbackTypeBatchConstraints -> {
                for (int i = 0; i < job.Sources.size(); ++i) {
                    FallbackAddSource src = job.Sources.get(i);
                    solver.TypeProcessors[job.TypeId].AddSleepingToActiveForFallback(
                            src.SourceSet, src.SourceTypeBatchIndex, job.TargetTypeBatch, bodies, solver);
                }
            }
        }
    }

    public void AccumulateUniqueIndices(QuickList<Integer> candidateSetIndices, IndexSet uniqueSet, QuickList<Integer> outUniqueSetIndices) {
        for (int i = 0; i < candidateSetIndices.Count; ++i) {
            int candidate = candidateSetIndices.get(i);
            if (candidate > 0 && !uniqueSet.Contains(candidate)) {
                uniqueSet.AddUnsafely(candidate);
                outUniqueSetIndices.Add(candidate, pool);
            }
        }
        if (outUniqueSetIndices.Count > 1) {
            int[] arr = new int[outUniqueSetIndices.Count];
            for (int i = 0; i < arr.length; ++i) arr[i] = outUniqueSetIndices.get(i);
            Arrays.sort(arr);
            for (int i = 0; i < arr.length; ++i) outUniqueSetIndices.set(i, arr[i]);
        }
    }

    public int[] PrepareJobs(QuickList<Integer> setIndices, boolean resetActivityStates, int threadCount) {
        if (setIndices.Count == 0) {
            return new int[]{0, 0};
        }
        this.uniqueSetIndices = setIndices;
        this.resetActivityStates = resetActivityStates;

        int newBodyCount = 0;
        int highestNewBatchCount = 0;
        int highestRequiredTypeId = 0;
        int additionalRequiredFallbackCapacity = 0;
        for (int i = 0; i < setIndices.Count; ++i) {
            int setIndex = setIndices.get(i);
            newBodyCount += bodies.Sets[setIndex].Count;
            ConstraintSet constraintSet = solver.Sets[setIndex];
            if (constraintSet != null && constraintSet.Allocated()) {
                int setBatchCount = constraintSet.Batches.size();
                if (highestNewBatchCount < setBatchCount) highestNewBatchCount = setBatchCount;
                additionalRequiredFallbackCapacity += constraintSet.SequentialFallback.BodyCount();
                for (int batchIndex = 0; batchIndex < setBatchCount; ++batchIndex) {
                    ConstraintBatch batch = constraintSet.Batches.get(batchIndex);
                    for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                        int typeId = batch.TypeBatches.get(tbi).TypeId;
                        if (highestRequiredTypeId < typeId) highestRequiredTypeId = typeId;
                    }
                }
            }
        }
        int typeCap = highestRequiredTypeId + 1;
        int[][] constraintCounts = new int[highestNewBatchCount][typeCap];

        int newPairCount = 0;
        for (int i = 0; i < setIndices.Count; ++i) {
            int setIndex = setIndices.get(i);
            ConstraintSet constraintSet = solver.Sets[setIndex];
            if (constraintSet != null && constraintSet.Allocated()) {
                for (int batchIndex = 0; batchIndex < constraintSet.Batches.size(); ++batchIndex) {
                    ConstraintBatch batch = constraintSet.Batches.get(batchIndex);
                    for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                        TypeBatch tb = batch.TypeBatches.get(tbi);
                        constraintCounts[batchIndex][tb.TypeId] += tb.ConstraintCount;
                    }
                }
            }
            if (pairCache != null && setIndex < pairCache.SleepingSets.length && pairCache.SleepingSets[setIndex] != null && pairCache.SleepingSets[setIndex].Allocated()) {
                newPairCount += pairCache.SleepingSets[setIndex].Pairs.size();
            }
        }

        bodies.EnsureCapacity(bodies.ActiveSet().Count + newBodyCount);
        solver.ConstrainedKinematicHandles.EnsureCapacity(solver.ConstrainedKinematicHandles.Count + newBodyCount, pool);
        broadPhase.EnsureCapacity(broadPhase.ActiveTree.LeafCount + newBodyCount, broadPhase.StaticTree.LeafCount);

        if (additionalRequiredFallbackCapacity > 0) {
            solver.ActiveSet().SequentialFallback.EnsureCapacity(solver.ActiveSet().SequentialFallback.BodyCount() + additionalRequiredFallbackCapacity, pool);
        }
        while (solver.ActiveSet().Batches.size() < highestNewBatchCount) {
            solver.ActiveSet().Batches.add(new ConstraintBatch(pool));
            solver.batchReferencedHandles.add(new IndexSet(pool, bodies.HandlePool.HighestPossiblyClaimedId() + 1));
        }

        for (int batchIndex = 0; batchIndex < highestNewBatchCount; ++batchIndex) {
            ConstraintBatch batch = solver.ActiveSet().Batches.get(batchIndex);
            batch.EnsureTypeMapSize(pool, typeCap);
            solver.batchReferencedHandles.get(batchIndex).EnsureCapacity(bodies.HandlePool.HighestPossiblyClaimedId() + 1, pool);
            for (int typeId = 0; typeId < typeCap; ++typeId) {
                int countForType = constraintCounts[batchIndex][typeId];
                if (batchIndex == solver.FallbackBatchThreshold()) {
                    countForType *= BepuSimd.VECTOR_WIDTH;
                }
                if (countForType > 0) {
                    TypeProcessor tp = solver.TypeProcessors[typeId];
                    TypeBatch tb = batch.GetOrCreateTypeBatch(typeId, tp, countForType, pool);
                    int targetCapacity = countForType + tb.ConstraintCount;
                    if (targetCapacity > tb.IndexToHandle.Length()) {
                        tp.Resize(tb, targetCapacity, pool);
                    }
                }
            }
        }
        if (pairCache != null && newPairCount > 0) {
            pairCache.Mapping.EnsureCapacity(pairCache.Mapping.Count() + newPairCount, pool);
        }

        phaseOneJobs = new ArrayList<>(Math.max(32, highestNewBatchCount + 4));
        PhaseOneJob pcJob = new PhaseOneJob();
        pcJob.Type = PhaseOneJobType.PairCache;
        phaseOneJobs.add(pcJob);

        PhaseOneJob fbJob = new PhaseOneJob();
        fbJob.Type = PhaseOneJobType.MoveFallbackBatchBodies;
        phaseOneJobs.add(fbJob);

        for (int batchIndex = 0; batchIndex < highestNewBatchCount; ++batchIndex) {
            PhaseOneJob rhJob = new PhaseOneJob();
            rhJob.Type = PhaseOneJobType.UpdateBatchReferencedHandles;
            rhJob.BatchIndex = batchIndex;
            phaseOneJobs.add(rhJob);
        }

        phaseTwoJobs = new ArrayList<>(32);
        PhaseTwoJob bpJob = new PhaseTwoJob();
        bpJob.Type = PhaseTwoJobType.BroadPhase;
        phaseTwoJobs.add(bpJob);

        BodySet activeBodySet = bodies.ActiveSet();
        ConstraintSet activeSolverSet = solver.ActiveSet();
        Map<Integer, ArrayList<FallbackAddSource>> targetFallbackSources = new HashMap<>();

        for (int i = 0; i < uniqueSetIndices.Count; ++i) {
            int sourceSetIndex = uniqueSetIndices.get(i);
            BodySet sourceBodySet = bodies.Sets[sourceSetIndex];
            final int bodyJobSize = 64;
            int setJobCount = Math.max(1, sourceBodySet.Count / bodyJobSize);
            int baseBodiesPerJob = sourceBodySet.Count / setJobCount;
            int remainder = sourceBodySet.Count - baseBodiesPerJob * setJobCount;
            int prevSourceEnd = 0;
            for (int ji = 0; ji < setJobCount; ++ji) {
                PhaseOneJob job = new PhaseOneJob();
                job.Type = PhaseOneJobType.CopyBodyRegion;
                job.SourceSet = sourceSetIndex;
                job.SourceStart = prevSourceEnd;
                job.TargetStart = activeBodySet.Count;
                job.Count = ji >= remainder ? baseBodiesPerJob : baseBodiesPerJob + 1;
                prevSourceEnd += job.Count;
                activeBodySet.Count += job.Count;
                for (int j = 0; j < job.Count; ++j) {
                    BodyHandle bh = sourceBodySet.IndexToHandle.get(job.SourceStart + j);
                    bodies.HandleToLocation.set(bh.Value, new Bodies.BodyMemoryLocation(0, job.TargetStart + j));
                }
                phaseOneJobs.add(job);
            }

            ConstraintSet sourceSolverSet = solver.Sets[sourceSetIndex];
            if (sourceSolverSet == null || !sourceSolverSet.Allocated()) continue;

            int fallbackIndex = solver.FallbackBatchThreshold();
            int syncBatchCount = Math.min(sourceSolverSet.Batches.size(), fallbackIndex);
            final int constraintJobSize = 32;
            for (int batchIndex = 0; batchIndex < syncBatchCount; ++batchIndex) {
                ConstraintBatch srcBatch = sourceSolverSet.Batches.get(batchIndex);
                ConstraintBatch dstBatch = activeSolverSet.Batches.get(batchIndex);
                for (int srcTbi = 0; srcTbi < srcBatch.TypeBatches.size(); ++srcTbi) {
                    TypeBatch srcTb = srcBatch.TypeBatches.get(srcTbi);
                    int dstTbi = dstBatch.TypeIndexToTypeBatchIndex.get(srcTb.TypeId);
                    TypeBatch dstTb = dstBatch.TypeBatches.get(dstTbi);
                    int cJobCount = Math.max(1, srcTb.ConstraintCount / constraintJobSize);
                    int basePerJob = srcTb.ConstraintCount / cJobCount;
                    int cRem = srcTb.ConstraintCount - basePerJob * cJobCount;
                    int prevEnd = 0;
                    for (int ji = 0; ji < cJobCount; ++ji) {
                        PhaseTwoJob job = new PhaseTwoJob();
                        job.Type = PhaseTwoJobType.CopyConstraintRegion;
                        job.TypeId = srcTb.TypeId;
                        job.Batch = batchIndex;
                        job.SourceSet = sourceSetIndex;
                        job.SourceTypeBatch = srcTbi;
                        job.TargetTypeBatch = dstTbi;
                        job.Count = ji >= cRem ? basePerJob : basePerJob + 1;
                        job.SourceStart = prevEnd;
                        job.TargetStart = dstTb.ConstraintCount;
                        prevEnd += job.Count;
                        int oldBundles = dstTb.BundleCount();
                        dstTb.ConstraintCount += job.Count;
                        if (dstTb.BundleCount() != oldBundles) {
                            int bodiesPerConstraint = solver.TypeProcessors[job.TypeId].BodiesPerConstraint();
                            long bundleStartByte = (long) (dstTb.BundleCount() - 1) * bodiesPerConstraint * BepuSimd.VECTOR_WIDTH * 4L;
                            int intCount = bodiesPerConstraint * BepuSimd.VECTOR_WIDTH;
                            for (int k = 0; k < intCount; ++k) {
                                dstTb.BodyReferences.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, bundleStartByte + (long) k * 4L, -1);
                            }
                        }
                        phaseTwoJobs.add(job);
                    }
                }
            }
            if (sourceSolverSet.Batches.size() > fallbackIndex) {
                ConstraintBatch srcBatch = sourceSolverSet.Batches.get(fallbackIndex);
                ConstraintBatch dstBatch = activeSolverSet.Batches.get(fallbackIndex);
                for (int srcTbi = 0; srcTbi < srcBatch.TypeBatches.size(); ++srcTbi) {
                    TypeBatch srcTb = srcBatch.TypeBatches.get(srcTbi);
                    int dstTbi = dstBatch.TypeIndexToTypeBatchIndex.get(srcTb.TypeId);
                    targetFallbackSources.computeIfAbsent(dstTbi, k -> new ArrayList<>())
                            .add(new FallbackAddSource(sourceSetIndex, srcTbi));
                }
            }
        }

        for (Map.Entry<Integer, ArrayList<FallbackAddSource>> entry : targetFallbackSources.entrySet()) {
            PhaseTwoJob job = new PhaseTwoJob();
            job.Type = PhaseTwoJobType.AddFallbackTypeBatchConstraints;
            job.TargetTypeBatch = entry.getKey();
            job.Sources = entry.getValue();
            job.TypeId = solver.ActiveSet().Batches.get(solver.FallbackBatchThreshold()).TypeBatches.get(job.TargetTypeBatch).TypeId;
            phaseTwoJobs.add(job);
        }

        return new int[]{phaseOneJobs.size(), phaseTwoJobs.size()};
    }

    public void DisposeForCompletedAwakenings(QuickList<Integer> setIndices) {
        for (int i = 0; i < setIndices.Count; ++i) {
            int setIndex = setIndices.get(i);
            BodySet bodySet = bodies.Sets[setIndex];
            if (bodySet != null && bodySet.Allocated()) {
                bodySet.DisposeBuffers(pool);
            }
            ConstraintSet constraintSet = solver.Sets[setIndex];
            if (constraintSet != null && constraintSet.Allocated()) {
                constraintSet.Dispose(pool);
            }
            if (pairCache != null && setIndex < pairCache.SleepingSets.length && pairCache.SleepingSets[setIndex] != null && pairCache.SleepingSets[setIndex].Allocated()) {
                pairCache.SleepingSets[setIndex].Dispose(pool);
            }
            sleeper.ReturnSetId(setIndex);
        }
        uniqueSetIndices = null;
        phaseOneJobs = null;
        phaseTwoJobs = null;
    }

    private enum PhaseOneJobType {
        PairCache,
        MoveFallbackBatchBodies,
        UpdateBatchReferencedHandles,
        CopyBodyRegion
    }

    private enum PhaseTwoJobType {
        BroadPhase,
        CopyConstraintRegion,
        AddFallbackTypeBatchConstraints
    }

    private static final class PhaseOneJob {
        PhaseOneJobType Type;
        int BatchIndex;
        int SourceSet;
        int SourceStart;
        int TargetStart;
        int Count;
    }

    private static final class FallbackAddSource {
        int SourceSet;
        int SourceTypeBatchIndex;

        FallbackAddSource(int sourceSet, int sourceTypeBatchIndex) {
            this.SourceSet = sourceSet;
            this.SourceTypeBatchIndex = sourceTypeBatchIndex;
        }
    }

    private static final class PhaseTwoJob {
        PhaseTwoJobType Type;
        // CopyConstraintRegion
        int SourceStart;
        int TargetStart;
        int Count;
        int SourceSet;
        int TypeId;
        int Batch;
        int SourceTypeBatch;
        int TargetTypeBatch;
        // AddFallbackTypeBatchConstraints
        ArrayList<FallbackAddSource> Sources;
    }
}
