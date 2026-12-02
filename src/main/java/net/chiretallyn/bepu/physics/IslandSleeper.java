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
import net.chiretallyn.bepu.physics.collisiondetection.ConstraintRemover;
import net.chiretallyn.bepu.physics.collisiondetection.InactiveSetBuilder;
import net.chiretallyn.bepu.physics.collisiondetection.PairCache;
import net.chiretallyn.bepu.physics.constraints.TypeBatch;
import net.chiretallyn.bepu.utilities.BoundingBox;
import net.chiretallyn.bepu.utilities.IThreadDispatcher;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.collections.IndexSet;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.IdPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntPredicate;

/**
 * Traverses the constraint graph to identify sleeping simulation islands and moves them into inactive sets.
 * <p>Source: {@code BepuPhysics/IslandSleeper.cs}</p>
 */
public class IslandSleeper {
    private final IdPool setIdPool;
    private final Bodies bodies;
    private final Solver solver;
    private final BroadPhase broadPhase;
    private final ConstraintRemover constraintRemover;
    private final BufferPool pool;
    private final AtomicInteger jobIndex = new AtomicInteger(-1);
    public int InitialIslandBodyCapacity = 1024;
    public int InitialIslandConstraintCapacity = 1024;
    /**
     * Multiplier applied to the active body count used to calculate the number of sleep traversals per timestep.
     */
    public float TestedFractionPerFrame = 0.01f;
    /**
     * Fraction of the active set to target as the number of bodies slept in a given frame.
     */
    public float TargetSleptFraction = 0.005f;
    /**
     * Fraction of the active set to target as the number of bodies traversed for sleeping in a given frame.
     */
    public float TargetTraversedFraction = 0.01f;
    PairCache pairCache;
    private int targetTraversedBodyCountPerThread;
    private int targetSleptBodyCountPerThread;
    private QuickList<Integer> traversalStartBodyIndices;
    private IThreadDispatcher activeThreadDispatcher;
    private boolean forceSleep;
    private int scheduleOffset;
    private WorkerTraversalResults[] workerTraversalResults;
    private ArrayList<GatheringJob> gatheringJobs;
    private int typeBatchConstraintRemovalJobCount;
    private ArrayList<InactiveSetReference> newInactiveSets;
    private ArrayList<RemovalJobType> removalJobs;

    public IslandSleeper(Bodies bodies, Solver solver, BroadPhase broadPhase, ConstraintRemover constraintRemover, BufferPool pool) {
        this.bodies = bodies;
        this.solver = solver;
        this.broadPhase = broadPhase;
        this.constraintRemover = constraintRemover;
        this.pool = pool;
        this.setIdPool = new IdPool(16, pool);
        // Reserve index 0 for the active set.
        this.setIdPool.Take();
    }

    private static boolean PushBody(int bodyIndex, IndexSet consideredBodies, QuickList<Integer> bodyIndices,
                                    QuickList<Integer> visitationStack, BufferPool pool, IntPredicate predicate) {
        if (!consideredBodies.Contains(bodyIndex)) {
            if (!predicate.test(bodyIndex)) {
                return false;
            }
            bodyIndices.Add(bodyIndex, pool);
            consideredBodies.AddUnsafely(bodyIndex);
            visitationStack.Add(bodyIndex, pool);
        }
        return true;
    }

    void ReturnSetId(int id) {
        setIdPool.Return(id, pool);
    }

    private boolean EnqueueUnvisitedNeighbors(int bodyIndex, QuickList<Integer> bodyIndices,
                                              QuickList<ConstraintHandle> constraintHandles,
                                              IndexSet consideredBodies, IndexSet consideredConstraints,
                                              QuickList<Integer> visitationStack, QuickList<Integer> scratchConstraintBodies,
                                              BufferPool pool, IntPredicate predicate) {
        QuickList<BodySet.BodyConstraintReference> list = bodies.ActiveSet().Constraints[bodyIndex];
        for (int i = 0; i < list.Count; ++i) {
            BodySet.BodyConstraintReference entry = list.get(i);
            if (!consideredConstraints.Contains(entry.ConnectingConstraintHandle.Value)) {
                constraintHandles.Add(entry.ConnectingConstraintHandle, pool);
                consideredConstraints.AddUnsafely(entry.ConnectingConstraintHandle.Value);
                scratchConstraintBodies.Count = 0;
                solver.EnumerateConnectedBodyReferences(entry.ConnectingConstraintHandle, connectedIdx -> {
                    if (connectedIdx != bodyIndex) {
                        scratchConstraintBodies.Add(connectedIdx, pool);
                    }
                });
                for (int j = 0; j < scratchConstraintBodies.Count; ++j) {
                    if (!PushBody(scratchConstraintBodies.get(j), consideredBodies, bodyIndices, visitationStack, pool, predicate)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * Traverses the active constraint graph collecting bodies that match a predicate.
     */
    public boolean CollectIsland(BufferPool pool, int startingActiveBodyIndex, IntPredicate predicate,
                                 QuickList<Integer> bodyIndices, QuickList<ConstraintHandle> constraintHandles) {
        assert startingActiveBodyIndex >= 0 && startingActiveBodyIndex < bodies.ActiveSet().Count;
        int initialBodyCapacity = Math.max(1, Math.min(InitialIslandBodyCapacity, bodies.ActiveSet().Count));
        IndexSet consideredBodies = new IndexSet(pool, bodies.ActiveSet().Count);
        IndexSet consideredConstraints = new IndexSet(pool, Math.max(1, solver.HandlePool.HighestPossiblyClaimedId() + 1));
        QuickList<Integer> visitationStack = new QuickList<>(UnmanagedCodec.INT, initialBodyCapacity, pool);

        if (!PushBody(startingActiveBodyIndex, consideredBodies, bodyIndices, visitationStack, pool, predicate)) {
            consideredBodies.Dispose(pool);
            consideredConstraints.Dispose(pool);
            visitationStack.Dispose(pool);
            return false;
        }

        QuickList<Integer> scratch = new QuickList<>(UnmanagedCodec.INT, 4, pool);
        boolean disqualified = false;
        while (visitationStack.Count > 0) {
            int nextIndexToVisit = visitationStack.Pop();
            if (!EnqueueUnvisitedNeighbors(nextIndexToVisit, bodyIndices, constraintHandles,
                    consideredBodies, consideredConstraints, visitationStack, scratch, pool, predicate)) {
                disqualified = true;
                break;
            }
        }
        scratch.Dispose(pool);
        consideredBodies.Dispose(pool);
        consideredConstraints.Dispose(pool);
        visitationStack.Dispose(pool);
        return !disqualified;
    }

    private void FindIslands(int workerIndex, BufferPool threadPool) {
        WorkerTraversalResults results = workerTraversalResults[workerIndex];
        results.Islands = new ArrayList<>(16);
        int activeCount = bodies.ActiveSet().Count;
        QuickList<Integer> bodyIndices = new QuickList<>(UnmanagedCodec.INT, Math.max(1, Math.min(InitialIslandBodyCapacity, activeCount)), threadPool);
        QuickList<ConstraintHandle> constraintHandles = new QuickList<>(ConstraintHandle.CODEC,
                Math.max(8, Math.min(InitialIslandConstraintCapacity, solver.HandlePool.HighestPossiblyClaimedId() + 1)), threadPool);

        IndexSet previouslyTraversedBodies = new IndexSet(threadPool, activeCount);
        IntPredicate traversalTest = bodyIndex -> {
            if (previouslyTraversedBodies.Contains(bodyIndex)) return false;
            previouslyTraversedBodies.AddUnsafely(bodyIndex);
            return forceSleep || bodies.ActiveSet().Activity.get(bodyIndex).SleepCandidate;
        };

        int traversedBodies = 0;
        int sleptBodies = 0;

        while (traversedBodies < targetTraversedBodyCountPerThread && sleptBodies < targetSleptBodyCountPerThread) {
            int targetIndex = jobIndex.incrementAndGet();
            if (targetIndex >= traversalStartBodyIndices.Count) break;
            int bodyIndex = traversalStartBodyIndices.get(targetIndex);
            if (CollectIsland(threadPool, bodyIndex, traversalTest, bodyIndices, constraintHandles)) {
                sleptBodies += bodyIndices.Count;
                results.Islands.add(new IslandScaffold(bodyIndices, constraintHandles, solver, threadPool));
            }
            traversedBodies += bodyIndices.Count;
            bodyIndices.Count = 0;
            constraintHandles.Count = 0;
        }
        bodyIndices.Dispose(threadPool);
        constraintHandles.Dispose(threadPool);
        results.TraversedBodies = previouslyTraversedBodies;
    }

    private void FindIslandsWorker(int workerIndex) {
        FindIslands(workerIndex, activeThreadDispatcher.WorkerPools().get(workerIndex));
    }

    private void GatherWorker(int workerIndex) {
        Vector3 min = new Vector3();
        Vector3 max = new Vector3();
        while (true) {
            int index = jobIndex.incrementAndGet();
            if (index >= gatheringJobs.size()) break;
            GatheringJob job = gatheringJobs.get(index);
            if (job.IsBodyJob) {
                BodySet sourceSet = bodies.ActiveSet();
                BodySet targetSet = bodies.Sets[job.TargetSetIndex];
                InactiveSetReference inactiveRef = newInactiveSets.get(job.TargetSetIndexInReferenceList);
                for (int targetIndex = job.StartIndex; targetIndex < job.EndIndex; ++targetIndex) {
                    int sourceIndex = job.SourceIndices.get(targetIndex);
                    targetSet.IndexToHandle.set(targetIndex, sourceSet.IndexToHandle.get(sourceIndex));
                    targetSet.Activity.set(targetIndex, sourceSet.Activity.get(sourceIndex));
                    Collidable sourceCollidable = sourceSet.Collidables.get(sourceIndex);
                    targetSet.Collidables.set(targetIndex, sourceCollidable);
                    targetSet.Constraints[targetIndex] = sourceSet.Constraints[sourceIndex];
                    targetSet.DynamicsState.set(targetIndex, sourceSet.DynamicsState.get(sourceIndex));
                    if (sourceCollidable.Shape.Exists()) {
                        CachedBroadPhaseData bpd = new CachedBroadPhaseData();
                        bpd.Reference = broadPhase.ActiveLeaves.get(sourceCollidable.BroadPhaseIndex);
                        broadPhase.GetActiveBounds(sourceCollidable.BroadPhaseIndex, min, max);
                        bpd.Bounds = new BoundingBox(min.copy(), max.copy());
                        inactiveRef.BroadPhaseData[targetIndex] = bpd;
                    }
                }
            } else {
                TypeBatch targetTypeBatch = solver.Sets[job.TargetSetIndex].Batches.get(job.TargetBatchIndex).TypeBatches.get(job.TargetTypeBatchIndex);
                solver.TypeProcessors[targetTypeBatch.TypeId].GatherActiveConstraints(
                        bodies, solver, job.SourceIndices, job.StartIndex, job.EndIndex, targetTypeBatch);
                for (int indexInTypeBatch = job.StartIndex; indexInTypeBatch < job.EndIndex; ++indexInTypeBatch) {
                    constraintRemover.EnqueueRemoval(workerIndex, targetTypeBatch.IndexToHandle.get(indexInTypeBatch));
                }
            }
        }
    }

    private void TypeBatchConstraintRemovalWorker(int workerIndex) {
        while (true) {
            int index = jobIndex.incrementAndGet();
            if (index >= typeBatchConstraintRemovalJobCount) break;
            constraintRemover.RemoveConstraintsFromTypeBatch(index);
        }
    }

    private void ExecuteRemoval(RemovalJobType jobType) {
        switch (jobType) {
            case RemoveFromBatchReferencedHandles -> constraintRemover.RemoveConstraintsFromBatchReferencedHandles();
            case RemoveBodiesFromActiveSet -> {
                for (int sri = 0; sri < newInactiveSets.size(); ++sri) {
                    int setIndex = newInactiveSets.get(sri).Index;
                    BodySet inactiveBodySet = bodies.Sets[setIndex];
                    for (int bi = 0; bi < inactiveBodySet.Count; ++bi) {
                        BodyHandle bodyHandle = inactiveBodySet.IndexToHandle.get(bi);
                        Bodies.BodyMemoryLocation loc = bodies.HandleToLocation.get(bodyHandle.Value);
                        assert loc.SetIndex == 0;
                        constraintRemover.TryRemoveBodyFromConstrainedKinematicsAndRemoveAllConstraintsForBodyFromFallbackBatch(bodyHandle, loc.Index);
                        bodies.RemoveFromActiveSet(loc.Index);
                        bodies.HandleToLocation.set(bodyHandle.Value, new Bodies.BodyMemoryLocation(setIndex, bi));
                    }
                }
            }
            case AddCollidablesToStaticTree -> {
                for (int sri = 0; sri < newInactiveSets.size(); ++sri) {
                    InactiveSetReference setRef = newInactiveSets.get(sri);
                    BodySet set = bodies.Sets[setRef.Index];
                    for (int bodyIndex = 0; bodyIndex < set.Count; ++bodyIndex) {
                        Collidable col = set.Collidables.get(bodyIndex);
                        if (col.Shape.Exists()) {
                            CachedBroadPhaseData data = setRef.BroadPhaseData[bodyIndex];
                            col.BroadPhaseIndex = broadPhase.AddStatic(data.Reference, data.Bounds);
                        } else {
                            col.BroadPhaseIndex = -1;
                        }
                        set.Collidables.set(bodyIndex, col);
                    }
                }
            }
            case NotifyNarrowPhasePairCache -> {
                if (pairCache != null) {
                    int largestBodyCount = 0;
                    for (int i = 0; i < newInactiveSets.size(); ++i) {
                        int sc = bodies.Sets[newInactiveSets.get(i).Index].Count;
                        if (sc > largestBodyCount) largestBodyCount = sc;
                    }
                    InactiveSetBuilder setBuilder = new InactiveSetBuilder(pool, Math.max(4, largestBodyCount * 4));
                    for (int sri = 0; sri < newInactiveSets.size(); ++sri) {
                        pairCache.SleepTypeBatchPairs(setBuilder, newInactiveSets.get(sri).Index, solver);
                    }
                    setBuilder.Dispose(pool);
                }
            }
        }
    }

    private void ExecuteRemovalWork(int workerIndex) {
        while (true) {
            int idx = jobIndex.incrementAndGet();
            if (idx >= removalJobs.size()) break;
            ExecuteRemoval(removalJobs.get(idx));
        }
    }

    private void Sleep(QuickList<Integer> startBodyIndices, IThreadDispatcher threadDispatcher, boolean deterministic,
                       int targetSleptBodyCount, int targetTraversedBodyCount, boolean forceSleep) {
        if (bodies.ActiveSet().Count == 0 || startBodyIndices.Count == 0) {
            return;
        }
        int threadCount = threadDispatcher == null ? 1 : threadDispatcher.ThreadCount();
        int workerTraversalThreadCount = deterministic ? 1 : threadCount;
        targetSleptBodyCountPerThread = Math.max(1, targetSleptBodyCount / workerTraversalThreadCount);
        targetTraversedBodyCountPerThread = Math.max(1, targetTraversedBodyCount / workerTraversalThreadCount);

        this.traversalStartBodyIndices = startBodyIndices;
        this.workerTraversalResults = new WorkerTraversalResults[workerTraversalThreadCount];
        for (int i = 0; i < workerTraversalThreadCount; ++i) {
            workerTraversalResults[i] = new WorkerTraversalResults();
        }
        this.activeThreadDispatcher = threadDispatcher;
        this.jobIndex.set(-1);
        this.forceSleep = forceSleep;

        if (workerTraversalThreadCount > 1) {
            threadDispatcher.DispatchWorkers(this::FindIslandsWorker);
        } else {
            FindIslands(0, pool);
        }
        this.activeThreadDispatcher = null;

        int totalIslandCount = 0;
        for (int i = 0; i < workerTraversalThreadCount; ++i) {
            totalIslandCount += workerTraversalResults[i].Islands.size();
        }

        if (totalIslandCount == 0) {
            disposeWorkerTraversalResults(workerTraversalThreadCount, threadDispatcher);
            return;
        }

        final int objectsPerGatherJob = 64;
        gatheringJobs = new ArrayList<>(64);
        newInactiveSets = new ArrayList<>(32);
        int sleptBodyCount = 0;

        for (int wi = 0; wi < workerTraversalThreadCount; ++wi) {
            ArrayList<IslandScaffold> workerIslands = workerTraversalResults[wi].Islands;
            for (int j = 0; j < workerIslands.size(); ++j) {
                IslandScaffold island = workerIslands.get(j);
                boolean skip = false;
                for (int prevWi = 0; prevWi < wi; ++prevWi) {
                    if (workerTraversalResults[prevWi].TraversedBodies.Contains(island.BodyIndices.get(0))) {
                        skip = true;
                        break;
                    }
                }
                if (!skip) {
                    int setIndex = setIdPool.Take();
                    int refIdx = newInactiveSets.size();
                    InactiveSetReference newSetRef = new InactiveSetReference();
                    newSetRef.Index = setIndex;
                    newSetRef.BroadPhaseData = new CachedBroadPhaseData[island.BodyIndices.Count];
                    newInactiveSets.add(newSetRef);

                    EnsureSetsCapacity(setIndex + 1);
                    bodies.Sets[setIndex] = new BodySet(island.BodyIndices.Count, pool);
                    bodies.Sets[setIndex].Count = island.BodyIndices.Count;
                    sleptBodyCount += island.BodyIndices.Count;

                    if (!island.Protobatches.isEmpty()) {
                        ConstraintSet constraintSet = new ConstraintSet(pool, island.Protobatches.size());
                        solver.Sets[setIndex] = constraintSet;
                        for (int bi = 0; bi < island.Protobatches.size(); ++bi) {
                            IslandScaffold.IslandScaffoldConstraintBatch srcBatch = island.Protobatches.get(bi);
                            ConstraintBatch dstBatch = new ConstraintBatch(pool, srcBatch.TypeIdToIndex.Length());
                            constraintSet.Batches.add(dstBatch);
                            for (int tbi = 0; tbi < srcBatch.TypeBatches.size(); ++tbi) {
                                IslandScaffold.IslandScaffoldTypeBatch srcTb = srcBatch.TypeBatches.get(tbi);
                                TypeBatch dstTb = dstBatch.CreateNewTypeBatch(srcTb.TypeId, solver.TypeProcessors[srcTb.TypeId], srcTb.Handles.Count, pool);
                                dstTb.ConstraintCount = srcTb.Handles.Count;
                            }
                        }
                        if (island.Protobatches.size() > solver.FallbackBatchThreshold()) {
                            constraintSet.SequentialFallback = SequentialFallbackBatch.CreateFrom(island.FallbackBatch, pool);
                        }
                    }

                    // Schedule body gathering jobs
                    int bJobCount = Math.max(1, island.BodyIndices.Count / objectsPerGatherJob);
                    int bodiesPerJob = island.BodyIndices.Count / bJobCount;
                    int bRem = island.BodyIndices.Count - bodiesPerJob * bJobCount;
                    int prevEnd = 0;
                    for (int k = 0; k < bJobCount; ++k) {
                        int count = k < bRem ? bodiesPerJob + 1 : bodiesPerJob;
                        GatheringJob gjob = new GatheringJob();
                        gjob.IsBodyJob = true;
                        gjob.SourceIndices = island.BodyIndices;
                        gjob.StartIndex = prevEnd;
                        prevEnd += count;
                        gjob.EndIndex = prevEnd;
                        gjob.TargetSetIndex = setIndex;
                        gjob.TargetSetIndexInReferenceList = refIdx;
                        gatheringJobs.add(gjob);
                    }

                    // Schedule constraint gathering jobs
                    for (int bi = 0; bi < island.Protobatches.size(); ++bi) {
                        IslandScaffold.IslandScaffoldConstraintBatch srcBatch = island.Protobatches.get(bi);
                        for (int tbi = 0; tbi < srcBatch.TypeBatches.size(); ++tbi) {
                            IslandScaffold.IslandScaffoldTypeBatch srcTb = srcBatch.TypeBatches.get(tbi);
                            int cJobCount = Math.max(1, srcTb.Handles.Count / objectsPerGatherJob);
                            int cPerJob = srcTb.Handles.Count / cJobCount;
                            int cRem = srcTb.Handles.Count - cPerJob * cJobCount;
                            int cPrevEnd = 0;
                            for (int k = 0; k < cJobCount; ++k) {
                                int count = k < cRem ? cPerJob + 1 : cPerJob;
                                GatheringJob gjob = new GatheringJob();
                                gjob.IsBodyJob = false;
                                gjob.SourceIndices = srcTb.Handles;
                                gjob.StartIndex = cPrevEnd;
                                cPrevEnd += count;
                                gjob.EndIndex = cPrevEnd;
                                gjob.TargetSetIndex = setIndex;
                                gjob.TargetBatchIndex = bi;
                                gjob.TargetTypeBatchIndex = tbi;
                                gatheringJobs.add(gjob);
                            }
                        }
                    }
                }
            }
        }

        constraintRemover.Prepare(threadDispatcher);
        jobIndex.set(-1);
        if (threadCount > 1 && gatheringJobs.size() > 1) {
            threadDispatcher.DispatchWorkers(this::GatherWorker, gatheringJobs.size());
        } else {
            GatherWorker(0);
        }
        disposeWorkerTraversalResults(workerTraversalThreadCount, threadDispatcher);
        gatheringJobs = null;

        broadPhase.EnsureCapacity(broadPhase.ActiveTree.LeafCount, broadPhase.StaticTree.LeafCount + sleptBodyCount);
        typeBatchConstraintRemovalJobCount = constraintRemover.CreateFlushJobs(deterministic);

        removalJobs = new ArrayList<>(4);
        removalJobs.add(RemovalJobType.NotifyNarrowPhasePairCache);
        removalJobs.add(RemovalJobType.RemoveBodiesFromActiveSet);
        removalJobs.add(RemovalJobType.AddCollidablesToStaticTree);
        removalJobs.add(RemovalJobType.RemoveFromBatchReferencedHandles);

        // Execute removals sequentially for safety when modifying shared active/static trees & pair cache
        for (int i = 0; i < removalJobs.size(); ++i) {
            ExecuteRemoval(removalJobs.get(i));
        }
        removalJobs = null;

        jobIndex.set(-1);
        if (threadCount > 1 && typeBatchConstraintRemovalJobCount > 1) {
            threadDispatcher.DispatchWorkers(this::TypeBatchConstraintRemovalWorker, typeBatchConstraintRemovalJobCount);
        } else {
            for (int i = 0; i < typeBatchConstraintRemovalJobCount; ++i) {
                constraintRemover.RemoveConstraintsFromTypeBatch(i);
            }
        }

        for (int i = 0; i < newInactiveSets.size(); ++i) {
            int setIndex = newInactiveSets.get(i).Index;
            ConstraintSet set = solver.Sets[setIndex];
            if (set == null || !set.Allocated()) continue;
            for (int bi = 0; bi < set.Batches.size(); ++bi) {
                ConstraintBatch batch = set.Batches.get(bi);
                for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                    TypeBatch tb = batch.TypeBatches.get(tbi);
                    for (int ci = 0; ci < tb.ConstraintCount; ++ci) {
                        ConstraintHandle handle = tb.IndexToHandle.get(ci);
                        ConstraintLocation loc = solver.HandleToConstraint.get(handle.Value);
                        loc.SetIndex = setIndex;
                        loc.BatchIndex = bi;
                        loc.IndexInTypeBatch = ci;
                        solver.HandleToConstraint.set(handle.Value, loc);
                    }
                }
            }
        }

        newInactiveSets = null;
        constraintRemover.Postflush();
    }

    private void disposeWorkerTraversalResults(int workerCount, IThreadDispatcher threadDispatcher) {
        if (workerCount > 1 && threadDispatcher != null) {
            for (int wi = 0; wi < workerCount; ++wi) {
                workerTraversalResults[wi].Dispose(threadDispatcher.WorkerPools().get(wi));
            }
        } else {
            workerTraversalResults[0].Dispose(pool);
        }
        workerTraversalResults = null;
    }

    /**
     * Forcefully sleeps a list of bodies and all bodies connected to them.
     */
    public void Sleep(QuickList<Integer> bodyIndices, IThreadDispatcher threadDispatcher, boolean deterministic) {
        Sleep(bodyIndices, threadDispatcher, deterministic, Integer.MAX_VALUE, Integer.MAX_VALUE, true);
    }

    /**
     * Forces a single body (by active set index) and its connected island to go to sleep.
     */
    public void Sleep(int bodyIndex) {
        QuickList<Integer> list = new QuickList<>(UnmanagedCodec.INT, 1, pool);
        list.AddUnsafely(bodyIndex);
        Sleep(list, null, false);
        list.Dispose(pool);
    }

    void Update(IThreadDispatcher threadDispatcher, boolean deterministic) {
        int activeCount = bodies.ActiveSet().Count;
        if (activeCount == 0) return;

        int candidateCount = Math.max(1, (int) (activeCount * TestedFractionPerFrame));
        QuickList<Integer> startIndices = new QuickList<>(UnmanagedCodec.INT, candidateCount, pool);
        int spacing = Math.max(1, activeCount / candidateCount);
        if (scheduleOffset >= activeCount) {
            scheduleOffset = 0;
        }
        int index = scheduleOffset;
        for (int i = 0; i < candidateCount; ++i) {
            if (index >= activeCount) index -= activeCount;
            startIndices.AddUnsafely(index);
            index += spacing;
        }
        ++scheduleOffset;

        IThreadDispatcher effectiveDispatcher = activeCount < (2.0f / Math.max(1e-5f, TestedFractionPerFrame)) ? null : threadDispatcher;
        Sleep(startIndices, effectiveDispatcher, deterministic,
                (int) Math.ceil(activeCount * TargetSleptFraction),
                (int) Math.ceil(activeCount * TargetTraversedFraction), false);
        startIndices.Dispose(pool);
    }

    /**
     * Ensures Bodies, Solver, and PairCache can hold at least {@code setsCapacity} sets.
     */
    public void EnsureSetsCapacity(int setsCapacity) {
        int pcLen = pairCache != null ? pairCache.SleepingSets.length : Integer.MAX_VALUE;
        int potentiallyAllocated = Math.min(setIdPool.HighestPossiblyClaimedId() + 1,
                Math.min(bodies.Sets.length, Math.min(solver.Sets.length, pcLen)));
        if (setsCapacity > bodies.Sets.length) {
            bodies.ResizeSetsCapacity(setsCapacity, potentiallyAllocated);
        }
        if (setsCapacity > solver.Sets.length) {
            solver.ResizeSetsCapacity(setsCapacity, potentiallyAllocated);
        }
        if (pairCache != null && setsCapacity > pairCache.SleepingSets.length) {
            pairCache.ResizeSetsCapacity(setsCapacity, potentiallyAllocated);
        }
    }

    public void ResizeSetsCapacity(int setsCapacity) {
        int pcLen = pairCache != null ? pairCache.SleepingSets.length : Integer.MAX_VALUE;
        int potentiallyAllocated = Math.min(setIdPool.HighestPossiblyClaimedId() + 1,
                Math.min(bodies.Sets.length, Math.min(solver.Sets.length, pcLen)));
        int target = Math.max(potentiallyAllocated, setsCapacity);
        bodies.ResizeSetsCapacity(target, potentiallyAllocated);
        solver.ResizeSetsCapacity(target, potentiallyAllocated);
        if (pairCache != null) {
            pairCache.ResizeSetsCapacity(target, potentiallyAllocated);
        }
    }

    public void Clear() {
        setIdPool.Clear();
        setIdPool.Take();
    }

    public void Dispose() {
        setIdPool.Dispose(pool);
    }

    private enum RemovalJobType {
        RemoveFromBatchReferencedHandles,
        NotifyNarrowPhasePairCache,
        AddCollidablesToStaticTree,
        RemoveBodiesFromActiveSet
    }

    private static final class WorkerTraversalResults {
        IndexSet TraversedBodies;
        ArrayList<IslandScaffold> Islands;

        void Dispose(BufferPool pool) {
            if (Islands != null) {
                for (int i = 0; i < Islands.size(); ++i) {
                    Islands.get(i).Dispose(pool);
                }
                Islands.clear();
            }
            if (TraversedBodies != null && TraversedBodies.Flags.Allocated()) {
                TraversedBodies.Dispose(pool);
            }
        }
    }

    private static final class GatheringJob {
        int TargetSetIndex;
        QuickList<Integer> SourceIndices;
        int StartIndex;
        int EndIndex;
        boolean IsBodyJob;
        int TargetSetIndexInReferenceList;
        int TargetBatchIndex;
        int TargetTypeBatchIndex;
    }

    private static final class CachedBroadPhaseData {
        CollidableReference Reference;
        BoundingBox Bounds;
    }

    private static final class InactiveSetReference {
        int Index;
        CachedBroadPhaseData[] BroadPhaseData;
    }
}
