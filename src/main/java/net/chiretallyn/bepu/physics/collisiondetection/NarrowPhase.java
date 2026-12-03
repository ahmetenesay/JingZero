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
import net.chiretallyn.bepu.physics.collidables.Collidable;
import net.chiretallyn.bepu.physics.collidables.CollidableReference;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.physics.collidables.TypedIndex;
import net.chiretallyn.bepu.physics.constraints.IConstraintDescription;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Turns broad phase overlaps into contact manifolds and manages contact constraints in the solver.
 * Integrates {@code NarrowPhase.cs}, {@code NarrowPhasePreflush.cs}, {@code NarrowPhasePendingConstraintAdds.cs},
 * {@code NarrowPhaseConstraintUpdate.cs}, and {@code NarrowPhaseCCDContinuations.cs}.
 * <p>Source: {@code BepuPhysics/CollisionDetection/NarrowPhase*.cs}</p>
 */
public final class NarrowPhase<TCallbacks extends INarrowPhaseCallbacks> {

    public final Simulation Simulation;
    public final BufferPool Pool;
    public final Bodies Bodies;
    public final Statics Statics;
    public final Solver Solver;
    public final Shapes Shapes;
    public final SweepTaskRegistry SweepTaskRegistry;
    public final CollisionTaskRegistry CollisionTaskRegistry;
    public final ConstraintRemover ConstraintRemover;
    public final PairCache PairCache;
    public final FreshnessChecker FreshnessChecker;
    public final TCallbacks Callbacks;

    float timestepDuration;
    OverlapWorker[] overlapWorkers;
    private ContactConstraintAccessor[] contactConstraintAccessors = new ContactConstraintAccessor[net.chiretallyn.bepu.physics.collisiondetection.PairCache.CollisionConstraintTypeCount];

    // ---- Pending Constraint Add Structures (NarrowPhasePendingConstraintAdds.cs) ----

    public NarrowPhase(Simulation simulation, CollisionTaskRegistry collisionTaskRegistry,
                       SweepTaskRegistry sweepTaskRegistry, TCallbacks callbacks, int initialSetCapacity) {
        this(simulation, collisionTaskRegistry, sweepTaskRegistry, callbacks, initialSetCapacity, 2048, 128);
    }

    // ---- CCD Continuations (NarrowPhaseCCDContinuations.cs) ----

    public NarrowPhase(Simulation simulation, CollisionTaskRegistry collisionTaskRegistry,
                       SweepTaskRegistry sweepTaskRegistry, TCallbacks callbacks,
                       int initialSetCapacity, int minimumMappingSize, int minimumPendingSize) {
        this.Simulation = simulation;
        this.Pool = simulation.BufferPool;
        this.Shapes = simulation.Shapes;
        this.Bodies = simulation.Bodies;
        this.Statics = simulation.Statics;
        this.Solver = simulation.Solver;
        this.ConstraintRemover = simulation.constraintRemover;
        this.Callbacks = callbacks;
        this.CollisionTaskRegistry = collisionTaskRegistry;
        this.SweepTaskRegistry = sweepTaskRegistry;
        this.PairCache = new PairCache(simulation.BufferPool, initialSetCapacity, minimumMappingSize, minimumPendingSize);
        this.FreshnessChecker = new FreshnessChecker(this);
    }

    public static boolean IsContactConstraintType(int constraintTypeId) {
        return constraintTypeId >= 0 && constraintTypeId < net.chiretallyn.bepu.physics.collisiondetection.PairCache.CollisionConstraintTypeCount;
    }

    public static int ExtractContactConstraintBodyCount(int contactConstraintTypeId) {
        return (contactConstraintTypeId <= 3 || (contactConstraintTypeId >= 8 && contactConstraintTypeId <= 14)) ? 1 : 2;
    }

    private static void redistributeImpulses(int oldContactCount, PairCache.ConstraintCache oldCache, float[] oldImpulses,
                                             int newContactCount, PairCache.ConstraintCache newCache, float[] newImpulses) {
        int unmatchedCount = 0;
        for (int i = 0; i < newContactCount; ++i) {
            newImpulses[i] = -1f;
            int newFid = newCache.getFeatureId(i);
            for (int j = 0; j < oldContactCount; ++j) {
                if (oldCache.getFeatureId(j) == newFid) {
                    newImpulses[i] = oldImpulses[j];
                    oldImpulses[j] = 0f;
                    break;
                }
            }
            if (newImpulses[i] < 0f) ++unmatchedCount;
        }
        if (unmatchedCount > 0) {
            float unmatchedImpulse = 0f;
            for (int i = 0; i < oldContactCount; ++i) unmatchedImpulse += oldImpulses[i];
            float perUnmatched = unmatchedImpulse / unmatchedCount;
            for (int i = 0; i < newContactCount; ++i) {
                if (newImpulses[i] < 0f) newImpulses[i] = perUnmatched;
            }
        }
    }

    private static int getContactConstraintTypeId(boolean convex, boolean twoBody, int contactCount) {
        if (convex) {
            return (contactCount - 1) | (twoBody ? 4 : 0);
        } else {
            return (twoBody ? 15 : 8) + (contactCount - 2);
        }
    }

    public void RegisterContactConstraintAccessor(ContactConstraintAccessor accessor) {
        int id = accessor.ConstraintTypeId;
        if (contactConstraintAccessors.length <= id) {
            contactConstraintAccessors = Arrays.copyOf(contactConstraintAccessors, id + 1);
        }
        contactConstraintAccessors[id] = accessor;
    }

    public ContactConstraintAccessor TryGetContactConstraintAccessor(int constraintTypeId) {
        if (IsContactConstraintType(constraintTypeId) && constraintTypeId < contactConstraintAccessors.length) {
            return contactConstraintAccessors[constraintTypeId];
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public void Prepare(float dt, IThreadDispatcher threadDispatcher) {
        this.timestepDuration = dt;
        int threadCount = threadDispatcher == null ? 1 : threadDispatcher.ThreadCount();
        overlapWorkers = new NarrowPhase.OverlapWorker[threadCount];
        for (int i = 0; i < threadCount; ++i) {
            BufferPool workerPool = threadDispatcher != null ? threadDispatcher.WorkerPools().get(i) : Pool;
            overlapWorkers[i] = new OverlapWorker(i, workerPool);
        }
        PairCache.Prepare(threadDispatcher);
        ConstraintRemover.Prepare(threadDispatcher);
    }

    public void FlushWorkerBatcher(int workerIndex) {
        if (overlapWorkers != null && workerIndex < overlapWorkers.length) {
            overlapWorkers[workerIndex].Batcher.Flush();
        }
    }

    public void HandleOverlap(int workerIndex, CollidableReference a, CollidableReference b) {
        assert a.Packed != b.Packed : "Collidable cannot collide with itself.";
        CollidableReference.CollidableMobility aMob = a.Mobility();
        CollidableReference.CollidableMobility bMob = b.Mobility();
        if (aMob == CollidableReference.CollidableMobility.Static || (bMob != CollidableReference.CollidableMobility.Static
                && a.BodyHandle().Value > b.BodyHandle().Value)) {
            CollidableReference tmp = a;
            a = b;
            b = tmp;
            CollidableReference.CollidableMobility tm = aMob;
            aMob = bMob;
            bMob = tm;
        }
        boolean twoBodies = bMob != CollidableReference.CollidableMobility.Static;
        Bodies.BodyMemoryLocation locA = Bodies.HandleToLocation.get(a.BodyHandle().Value);
        BodySet setA = Bodies.Sets[locA.SetIndex];
        BodyProperties.BodyDynamics stateA = setA.DynamicsState.get(locA.Index);
        Collidable colA = setA.Collidables.get(locA.Index);

        float specB = 0f;
        if (twoBodies) {
            Bodies.BodyMemoryLocation locB = Bodies.HandleToLocation.get(b.BodyHandle().Value);
            specB = Bodies.Sets[locB.SetIndex].Collidables.get(locB.Index).SpeculativeMargin;
        }
        float[] specMarginArr = new float[]{colA.SpeculativeMargin + specB};
        if (!Callbacks.AllowContactGeneration(workerIndex, a, b, specMarginArr)) {
            return;
        }
        float speculativeMargin = specMarginArr[0];
        OverlapWorker worker = overlapWorkers[workerIndex];
        CollidablePair pair = new CollidablePair(a, b);

        if (twoBodies) {
            Bodies.BodyMemoryLocation locB = Bodies.HandleToLocation.get(b.BodyHandle().Value);
            BodySet setB = Bodies.Sets[locB.SetIndex];
            BodyProperties.BodyDynamics stateB = setB.DynamicsState.get(locB.Index);
            Collidable colB = setB.Collidables.get(locB.Index);
            addBatchEntries(workerIndex, worker, pair, colA.Continuity, colB.Continuity,
                    colA.Shape, colB.Shape, colA.BroadPhaseIndex, colB.BroadPhaseIndex,
                    speculativeMargin, stateA.Motion.Pose, stateB.Motion.Pose,
                    stateA.Motion.Velocity, stateB.Motion.Velocity);
        } else {
            Statics.Static staticB = Statics.GetDirectReference(b.StaticHandle());
            addBatchEntries(workerIndex, worker, pair, colA.Continuity, staticB.Continuity,
                    colA.Shape, staticB.Shape, colA.BroadPhaseIndex, staticB.BroadPhaseIndex,
                    speculativeMargin, stateA.Motion.Pose, staticB.Pose,
                    stateA.Motion.Velocity, new BodyVelocity());
        }
    }

    private void addBatchEntries(int workerIndex, OverlapWorker worker, CollidablePair pair,
                                 Collidable.ContinuousDetection contA, Collidable.ContinuousDetection contB,
                                 TypedIndex shapeA, TypedIndex shapeB, int bpIdxA, int bpIdxB,
                                 float speculativeMargin, RigidPose poseA, RigidPose poseB,
                                 BodyVelocity velA, BodyVelocity velB) {
        boolean allowExpansion = contA.AllowExpansionBeyondSpeculativeMargin() || contB.AllowExpansionBeyondSpeculativeMargin();
        float maximumExpansion = allowExpansion ? Float.MAX_VALUE : speculativeMargin;

        ContinuationIndex.CCDContinuationIndex contIdx = new ContinuationIndex.CCDContinuationIndex();
        if (contA.Mode == Collidable.ContinuousDetectionMode.Continuous || contB.Mode == Collidable.ContinuousDetectionMode.Continuous) {
            SweepTaskRegistry.SweepTask sweepTask = SweepTaskRegistry.GetTask(shapeA.Type(), shapeB.Type());
            if (sweepTask != null) {
                boolean aInStatic = pair.A.Mobility() == CollidableReference.CollidableMobility.Static
                        || Bodies.HandleToLocation.get(pair.A.BodyHandle().Value).SetIndex > 0;
                boolean bInStatic = pair.B.Mobility() == CollidableReference.CollidableMobility.Static
                        || Bodies.HandleToLocation.get(pair.B.BodyHandle().Value).SetIndex > 0;
                BoundingBox aBounds = aInStatic ? Simulation.BroadPhase.GetStaticBounds(bpIdxA) : Simulation.BroadPhase.GetActiveBounds(bpIdxA);
                BoundingBox bBounds = bInStatic ? Simulation.BroadPhase.GetStaticBounds(bpIdxB) : Simulation.BroadPhase.GetActiveBounds(bpIdxB);
                float maxRadA = aBounds.Max.subtract(aBounds.Min).Length() * 0.5f;
                float maxRadB = bBounds.Max.subtract(bBounds.Min).Length() * 0.5f;
                Vector3 relLinVel = velB.Linear.subtract(velA.Linear);
                if ((velA.Angular.Length() * maxRadA + velB.Angular.Length() * maxRadB + relLinVel.Length()) * timestepDuration > speculativeMargin) {
                    Object shapeDataA = Shapes.get(shapeA.Type()).GetShapeObject(shapeA.Index());
                    Object shapeDataB = Shapes.get(shapeB.Type()).GetShapeObject(shapeB.Index());
                    float minStep = Math.min(
                            contA.Mode == Collidable.ContinuousDetectionMode.Continuous ? contA.MinimumSweepTimestep : Float.MAX_VALUE,
                            contB.Mode == Collidable.ContinuousDetectionMode.Continuous ? contB.MinimumSweepTimestep : Float.MAX_VALUE);
                    float convThresh = Math.min(
                            contA.Mode == Collidable.ContinuousDetectionMode.Continuous ? contA.SweepConvergenceThreshold : Float.MAX_VALUE,
                            contB.Mode == Collidable.ContinuousDetectionMode.Continuous ? contB.SweepConvergenceThreshold : Float.MAX_VALUE);
                    SweepTaskRegistry.SweepResult res = new SweepTaskRegistry.SweepResult();
                    if (sweepTask.Sweep(shapeDataA, shapeA.Type(), poseA.Orientation, velA,
                            shapeDataB, shapeB.Type(), poseB.Position.subtract(poseA.Position), poseB.Orientation, velB,
                            timestepDuration, minStep, convThresh, 25,
                            (childA, childB) -> Callbacks.AllowContactGeneration(workerIndex, pair, childA, childB),
                            Shapes, SweepTaskRegistry, worker.Batcher.Pool, res)) {
                        contIdx = worker.Batcher.Callbacks.addContinuous(pair, relLinVel, velA.Angular, velB.Angular, res.T1);
                        Quaternion intOriA = PoseIntegration.Integrate(poseA.Orientation, velA.Angular, res.T1);
                        Quaternion intOriB = PoseIntegration.Integrate(poseB.Orientation, velB.Angular, res.T1);
                        Vector3 offsetB = poseB.Position.subtract(poseA.Position).add(relLinVel.scale(res.T1));
                        worker.Batcher.Add(shapeA, shapeB, offsetB, intOriA, intOriB, velA, velB,
                                speculativeMargin, maximumExpansion, new CollisionBatcherContinuations.PairContinuation(contIdx.Packed()));
                    }
                }
            }
        }
        if (!contIdx.Exists()) {
            contIdx = worker.Batcher.Callbacks.addDiscrete(pair);
            worker.Batcher.Add(shapeA, shapeB, poseB.Position.subtract(poseA.Position),
                    poseA.Orientation, poseB.Orientation, velA, velB,
                    speculativeMargin, maximumExpansion, new CollisionBatcherContinuations.PairContinuation(contIdx.Packed()));
        }
    }

    private void updateConstraintsForPair(int workerIndex, CollidablePair pair, ContactManifold.IContactManifold manifold) {
        PairMaterialProperties material = new PairMaterialProperties();
        if (!Callbacks.ConfigureContactManifold(workerIndex, pair, manifold, material)) {
            return;
        }
        int contactCount = manifold.Count();
        if (contactCount <= 0) return;

        boolean twoBodies = pair.B.Mobility() != CollidableReference.CollidableMobility.Static;
        // If both bodies are kinematic, no constraint is needed
        if (pair.A.Mobility() == CollidableReference.CollidableMobility.Kinematic
                && (!twoBodies || pair.B.Mobility() == CollidableReference.CollidableMobility.Kinematic)) {
            return;
        }

        // Nonconvex 1-contact manifolds upgrade cleanly to convex 1-contact
        boolean convex = manifold.Convex();
        ContactManifold.IContactManifold effectiveManifold = manifold;
        if (!convex && contactCount == 1) {
            ContactManifold.ConvexContactManifold cm = new ContactManifold.ConvexContactManifold();
            cm.OffsetB = manifold.OffsetB().copy();
            cm.Normal = manifold.GetNormal(0).copy();
            cm.Count = 1;
            cm.Contacts[0].Offset = manifold.GetOffset(0).copy();
            cm.Contacts[0].Depth = manifold.GetDepth(0);
            cm.Contacts[0].FeatureId = manifold.GetFeatureId(0);
            effectiveManifold = cm;
            convex = true;
        }

        int constraintTypeId = getContactConstraintTypeId(convex, twoBodies, contactCount);
        ContactConstraintAccessor newAccessor = contactConstraintAccessors[constraintTypeId];
        IConstraintDescription<?> description = newAccessor.BuildDescriptionFromManifold(effectiveManifold, material);

        PairCache.ConstraintCache newCache = new PairCache.ConstraintCache();
        for (int i = 0; i < contactCount; ++i) {
            newCache.setFeatureId(i, effectiveManifold.GetFeatureId(i));
        }

        int pairIndex = PairCache.IndexOf(pair);
        if (pairIndex >= 0) {
            PairCache.ConstraintCache oldCache = PairCache.GetCache(pairIndex);
            ConstraintHandle oldHandle = oldCache.ConstraintHandle;
            ConstraintReference oldRef = Solver.GetConstraintReference(oldHandle);
            ContactConstraintAccessor oldAccessor = contactConstraintAccessors[oldRef.TypeBatch.TypeId];
            float[] oldImpulses = new float[oldAccessor.ContactCount];
            oldAccessor.GatherOldImpulses(oldRef, oldImpulses);
            float[] newImpulses = new float[contactCount];
            redistributeImpulses(oldAccessor.ContactCount, oldCache, oldImpulses, contactCount, newCache, newImpulses);

            if (constraintTypeId == oldRef.TypeBatch.TypeId) {
                newCache.ConstraintHandle = oldHandle;
                PairCache.Update(pairIndex, newCache);
                applyDescriptionUnchecked(oldRef, description);
                newAccessor.ScatterNewImpulses(oldRef, newImpulses);
            } else {
                PairCache.PairCacheChangeIndex change = PairCache.Update(pairIndex, newCache);
                enqueuePendingAdd(workerIndex, constraintTypeId, pair, change, description, newImpulses, twoBodies);
                ConstraintRemover.EnqueueRemoval(workerIndex, oldHandle);
            }
        } else {
            PairCache.PairCacheChangeIndex change = PairCache.Add(workerIndex, pair, newCache);
            float[] newImpulses = new float[contactCount];
            enqueuePendingAdd(workerIndex, constraintTypeId, pair, change, description, newImpulses, twoBodies);
            if (twoBodies) {
                Bodies.BodyMemoryLocation locA = Bodies.HandleToLocation.get(pair.A.BodyHandle().Value);
                Bodies.BodyMemoryLocation locB = Bodies.HandleToLocation.get(pair.B.BodyHandle().Value);
                if (locA.SetIndex != locB.SetIndex) {
                    overlapWorkers[workerIndex].PendingSetAwakenings.add(locA.SetIndex > 0 ? locA.SetIndex : locB.SetIndex);
                }
            }
        }
    }

    private void enqueuePendingAdd(int workerIndex, int constraintTypeId, CollidablePair pair,
                                   PairCache.PairCacheChangeIndex change, IConstraintDescription<?> description,
                                   float[] newImpulses, boolean twoBodies) {
        PendingConstraintAdd add = new PendingConstraintAdd();
        add.Pair = pair;
        add.PairCacheChange = change;
        add.ConstraintTypeId = constraintTypeId;
        add.Description = description;
        add.NewImpulses = newImpulses;
        add.BodyHandleA = pair.A.BodyHandle();
        add.BodyHandleB = twoBodies ? pair.B.BodyHandle() : new BodyHandle(-1);
        add.TwoBody = twoBodies;
        overlapWorkers[workerIndex].PendingAdds.add(add);
    }

    // ---- Constraint Update & Impulse Redistribution (NarrowPhaseConstraintUpdate.cs) ----

    public void Flush(IThreadDispatcher threadDispatcher) {
        boolean deterministic = threadDispatcher != null && Simulation.Deterministic;

        // 1. Freshness check: enqueue stale pairs/constraints for removal
        int existingPairCount = PairCache.Mapping.Count();
        if (existingPairCount > 0) {
            FreshnessChecker.CheckFreshnessInRegion(0, 0, existingPairCount);
        }

        // 2. Wake any sleeping islands touched by new contacts
        List<Integer> awakeningList = new ArrayList<>();
        for (OverlapWorker w : overlapWorkers) {
            awakeningList.addAll(w.PendingSetAwakenings);
            w.PendingSetAwakenings.clear();
        }
        if (!awakeningList.isEmpty()) {
            QuickList<Integer> setsToWake = new QuickList<>(UnmanagedCodec.INT, awakeningList.size(), Pool);
            for (int setIdx : awakeningList) setsToWake.Add(setIdx, Pool);
            Simulation.Awakener.AwakenSets(setsToWake, threadDispatcher);
            setsToWake.Dispose(Pool);
        }

        // 3. Remove stale & type-changed constraints first
        int typeBatchJobCount = ConstraintRemover.CreateFlushJobs(deterministic);
        if (typeBatchJobCount > 0) {
            ConstraintRemover.RemoveConstraintsFromBodyLists();
            ConstraintRemover.RemoveConstraintsFromBatchReferencedHandles();
            ConstraintRemover.RemoveConstraintsFromFallbackBatchReferencedHandles();
            for (int i = 0; i < typeBatchJobCount; ++i) {
                ConstraintRemover.RemoveConstraintsFromTypeBatch(i);
            }
            ConstraintRemover.ReturnConstraintHandles();
        }
        ConstraintRemover.Postflush();

        // 4. Add pending new constraints (deterministically sorted if requested)
        List<PendingConstraintAdd> allAdds = new ArrayList<>();
        for (OverlapWorker w : overlapWorkers) {
            allAdds.addAll(w.PendingAdds);
            w.PendingAdds.clear();
        }
        if (deterministic && allAdds.size() > 1) {
            allAdds.sort(Comparator.comparingInt((PendingConstraintAdd a) -> a.ConstraintTypeId)
                    .thenComparingLong(a -> a.Pair.packedKey()));
        }
        for (PendingConstraintAdd add : allAdds) {
            ConstraintHandle handle;
            if (add.TwoBody) {
                handle = addConstraintUnchecked(add.BodyHandleA, add.BodyHandleB, add.Description);
            } else {
                handle = addConstraintUnchecked(add.BodyHandleA, add.Description);
            }
            PairCache.CompleteConstraintAdd(Solver, add.Pair, add.PairCacheChange, handle);
            ConstraintReference ref = Solver.GetConstraintReference(handle);
            ContactConstraintAccessor accessor = contactConstraintAccessors[add.ConstraintTypeId];
            accessor.ScatterNewImpulses(ref, add.NewImpulses);
        }

        // 5. Flush pair cache mapping changes and clean up
        PairCache.FlushMappingChanges();
        PairCache.Postflush();
        for (OverlapWorker w : overlapWorkers) {
            w.Batcher.Callbacks.clear();
        }
        overlapWorkers = null;
    }

    @SuppressWarnings("unchecked")
    private <T extends IConstraintDescription<T>> void applyDescriptionUnchecked(ConstraintReference ref, IConstraintDescription<?> desc) {
        Solver.ApplyDescriptionWithoutWaking(ref, (T) desc);
    }

    @SuppressWarnings("unchecked")
    private <T extends IConstraintDescription<T>> ConstraintHandle addConstraintUnchecked(BodyHandle a, IConstraintDescription<?> desc) {
        return Solver.Add(a, (T) desc);
    }

    @SuppressWarnings("unchecked")
    private <T extends IConstraintDescription<T>> ConstraintHandle addConstraintUnchecked(BodyHandle a, BodyHandle b, IConstraintDescription<?> desc) {
        return Solver.Add(a, b, (T) desc);
    }

    public void Clear() {
        PairCache.Clear();
    }

    public void Dispose() {
        PairCache.Dispose();
        Callbacks.Dispose();
    }

    static final class PendingConstraintAdd {
        CollidablePair Pair;
        PairCache.PairCacheChangeIndex PairCacheChange;
        int ConstraintTypeId;
        IConstraintDescription<?> Description;
        float[] NewImpulses;
        BodyHandle BodyHandleA;
        BodyHandle BodyHandleB;
        boolean TwoBody;
    }

    // ---- Flush Pipeline (NarrowPhasePreflush.cs + NarrowPhase.cs) ----

    static final class ContinuousPair {
        CollidablePair Pair;
        Vector3 RelativeLinearVelocity;
        Vector3 AngularA;
        Vector3 AngularB;
        float T;
    }

    final class WorkerCollisionCallbacks implements CollisionTaskRegistry.ICollisionCallbacks {
        private final int workerIndex;
        private final List<CollidablePair> discretePairs = new ArrayList<>();
        private final List<ContinuousPair> continuousPairs = new ArrayList<>();

        WorkerCollisionCallbacks(int workerIndex) {
            this.workerIndex = workerIndex;
        }

        ContinuationIndex.CCDContinuationIndex addDiscrete(CollidablePair pair) {
            int idx = discretePairs.size();
            discretePairs.add(pair);
            return new ContinuationIndex.CCDContinuationIndex(0, idx);
        }

        ContinuationIndex.CCDContinuationIndex addContinuous(CollidablePair pair, Vector3 relLinVel, Vector3 angA, Vector3 angB, float t) {
            int idx = continuousPairs.size();
            ContinuousPair cp = new ContinuousPair();
            cp.Pair = pair;
            cp.RelativeLinearVelocity = relLinVel.copy();
            cp.AngularA = angA.copy();
            cp.AngularB = angB.copy();
            cp.T = t;
            continuousPairs.add(cp);
            return new ContinuationIndex.CCDContinuationIndex(1, idx);
        }

        private CollidablePair getPair(int pairId) {
            ContinuationIndex.CCDContinuationIndex cid = new ContinuationIndex.CCDContinuationIndex(pairId);
            return cid.Type() == 0 ? discretePairs.get(cid.Index()) : continuousPairs.get(cid.Index()).Pair;
        }

        @Override
        public void OnPairCompleted(int pairId, ContactManifold.IContactManifold manifold) {
            ContinuationIndex.CCDContinuationIndex cid = new ContinuationIndex.CCDContinuationIndex(pairId);
            if (cid.Type() == 0) {
                CollidablePair pair = discretePairs.get(cid.Index());
                updateConstraintsForPair(workerIndex, pair, manifold);
            } else {
                ContinuousPair cp = continuousPairs.get(cid.Index());
                // Rewind future swept manifold back to timestep start for speculative contacts
                int count = manifold.Count();
                Vector3 offsetB = manifold.OffsetB();
                for (int i = 0; i < count; ++i) {
                    Vector3 offset = manifold.GetOffset(i);
                    Vector3 normal = manifold.GetNormal(i);
                    Vector3 angContribA = Vector3.Cross(cp.AngularA, offset);
                    Vector3 angContribB = Vector3.Cross(cp.AngularB, offset.subtract(offsetB));
                    float velAtContact = Vector3.Dot(angContribB.subtract(angContribA).add(cp.RelativeLinearVelocity), normal);
                    manifold.SetDepth(i, manifold.GetDepth(i) - velAtContact * cp.T);
                }
                updateConstraintsForPair(workerIndex, cp.Pair, manifold);
            }
        }

        @Override
        public void OnChildPairCompleted(int pairId, int childA, int childB, ContactManifold.ConvexContactManifold manifold) {
            CollidablePair pair = getPair(pairId);
            if (!Callbacks.ConfigureContactManifold(workerIndex, pair, childA, childB, manifold)) {
                manifold.Count = 0;
            }
        }

        @Override
        public boolean AllowCollisionTesting(int pairId, int childA, int childB) {
            return Callbacks.AllowContactGeneration(workerIndex, getPair(pairId), childA, childB);
        }

        void clear() {
            discretePairs.clear();
            continuousPairs.clear();
        }
    }

    final class OverlapWorker {
        final CollisionBatcher<WorkerCollisionCallbacks> Batcher;
        final List<PendingConstraintAdd> PendingAdds = new ArrayList<>();
        final List<Integer> PendingSetAwakenings = new ArrayList<>();

        OverlapWorker(int workerIndex, BufferPool workerPool) {
            this.Batcher = new CollisionBatcher<>(workerPool, Shapes, CollisionTaskRegistry, timestepDuration,
                    new WorkerCollisionCallbacks(workerIndex));
        }
    }
}
