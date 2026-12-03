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

import net.chiretallyn.bepu.physics.collidables.CollidableReference;
import net.chiretallyn.bepu.physics.trees.*;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.IForEachRef.IBreakableForEach;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Manages scene acceleration structures for collision detection and queries.
 * Integrates {@code BroadPhase.cs} and {@code BroadPhase_Queries.cs}; ray and overlap queries
 * automatically use Intel Embree 4 acceleration via {@link Tree} when enabled, with 1:1 BEPU BVH fallback.
 * <p>Source: {@code BepuPhysics/CollisionDetection/BroadPhase.cs}, {@code BepuPhysics/CollisionDetection/BroadPhase_Queries.cs}</p>
 */
public final class BroadPhase implements AutoCloseable {

    /**
     * Pool used by the broad phase.
     */
    public final BufferPool Pool;
    private final int[] activeSubtreeRefinementStartIndex = new int[1];
    private final int[] staticSubtreeRefinementStartIndex = new int[1];
    /**
     * Collidable references contained within the {@link #ActiveTree}.
     */
    public Buffer<CollidableReference> ActiveLeaves;
    /**
     * Collidable references contained within the {@link #StaticTree}.
     */
    public Buffer<CollidableReference> StaticLeaves;
    /**
     * Tree containing wakeful bodies.
     */
    public Tree ActiveTree;
    /**
     * Tree containing sleeping bodies and statics.
     */
    public Tree StaticTree;
    public RefinementScheduler ActiveRefinementSchedule = BroadPhase::DefaultActiveRefinementScheduler;
    public RefinementScheduler StaticRefinementSchedule = BroadPhase::DefaultStaticRefinementScheduler;
    private int frameIndex;

    public BroadPhase(BufferPool pool) {
        this(pool, 4096, 8192);
    }
    public BroadPhase(BufferPool pool, int initialActiveLeafCapacity, int initialStaticLeafCapacity) {
        this.Pool = pool;
        this.ActiveTree = new Tree(pool, initialActiveLeafCapacity);
        this.StaticTree = new Tree(pool, initialStaticLeafCapacity);
        this.ActiveLeaves = pool.TakeAtLeast(CollidableReference.CODEC, initialActiveLeafCapacity);
        this.StaticLeaves = pool.TakeAtLeast(CollidableReference.CODEC, initialStaticLeafCapacity);
    }

    public static boolean RemoveAt(int index, Tree tree, Buffer<CollidableReference> leaves, CollidableReference[] movedLeafOut) {
        assert index >= 0;
        int movedLeafIndex = tree.RemoveAt(index);
        if (movedLeafIndex >= 0) {
            CollidableReference moved = leaves.get(movedLeafIndex);
            leaves.set(index, moved);
            if (movedLeafOut != null && movedLeafOut.length > 0) movedLeafOut[0] = moved;
            return true;
        }
        if (movedLeafOut != null && movedLeafOut.length > 0) movedLeafOut[0] = new CollidableReference();
        return false;
    }

    public static void DefaultRefinementScheduler(float optimizationFraction, int rootRefinementPeriod,
                                                  float rootRefinementSizeScale, float subtreeRefinementSizeScale,
                                                  int nonpriorityPeriod, int frameIndex, Tree tree,
                                                  RefinementScheduleResult out) {
        if (tree.LeafCount <= 2) {
            out.RootRefinementSize = 0;
            out.SubtreeRefinementCount = 0;
            out.SubtreeRefinementSize = 0;
            out.UsePriorityQueue = false;
            return;
        }
        boolean refineRoot = (frameIndex % rootRefinementPeriod) == 0;
        int targetOptimizedLeafCount = (int) Math.ceil(tree.LeafCount * optimizationFraction);
        float sqrtLeafCount = (float) Math.sqrt(tree.LeafCount);
        int targetRootSize = Math.max(2, (int) Math.ceil(sqrtLeafCount * rootRefinementSizeScale));
        int subtreeSize = Math.max(2, (int) Math.ceil(sqrtLeafCount * subtreeRefinementSizeScale));
        float denom = (float) (subtreeSize * Math.log(subtreeSize) / Math.log(2.0));
        float costRatio = denom > 0f ? (float) ((targetRootSize * Math.log(targetRootSize) / Math.log(2.0)) / denom) : 0f;
        int subtreeCount = Math.max(0, Math.round((float) targetOptimizedLeafCount / subtreeSize - (refineRoot ? costRatio : 0f)));
        if (!refineRoot) subtreeCount = Math.max(1, subtreeCount);

        out.RootRefinementSize = refineRoot ? targetRootSize : 0;
        out.SubtreeRefinementCount = subtreeCount;
        out.SubtreeRefinementSize = subtreeSize;
        out.UsePriorityQueue = ((frameIndex / rootRefinementPeriod) % nonpriorityPeriod) != 0;
    }

    public static void DefaultActiveRefinementScheduler(int frameIndex, Tree tree, RefinementScheduleResult out) {
        DefaultRefinementScheduler(1f / 20f, 2, 1f, 4f, 16, frameIndex, tree, out);
    }

    public static void DefaultStaticRefinementScheduler(int frameIndex, Tree tree, RefinementScheduleResult out) {
        DefaultRefinementScheduler(1f / 100f, 2, 1f, 4f, 16, frameIndex, tree, out);
    }

    private Buffer<CollidableReference> addLeaf(CollidableReference collidable, BoundingBox bounds,
                                                Tree tree, Buffer<CollidableReference> leaves, int[] outIndex) {
        int leafIndex = tree.Add(bounds, Pool);
        if (leafIndex >= leaves.Length()) {
            leaves = Pool.ResizeToAtLeast(CollidableReference.CODEC, leaves, tree.LeafCount + 1, leaves.Length());
        }
        leaves.set(leafIndex, collidable);
        outIndex[0] = leafIndex;
        return leaves;
    }

    public int AddActive(CollidableReference collidable, BoundingBox bounds) {
        int[] idx = new int[1];
        ActiveLeaves = addLeaf(collidable, bounds, ActiveTree, ActiveLeaves, idx);
        return idx[0];
    }

    public boolean RemoveActiveAt(int index, CollidableReference[] movedLeafOut) {
        return RemoveAt(index, ActiveTree, ActiveLeaves, movedLeafOut);
    }

    public int AddStatic(CollidableReference collidable, BoundingBox bounds) {
        int[] idx = new int[1];
        StaticLeaves = addLeaf(collidable, bounds, StaticTree, StaticLeaves, idx);
        return idx[0];
    }

    public boolean RemoveStaticAt(int index, CollidableReference[] movedLeafOut) {
        return RemoveAt(index, StaticTree, StaticLeaves, movedLeafOut);
    }

    public BoundingBox GetActiveBounds(int index) {
        BoundingBox box = new BoundingBox();
        ActiveTree.GetBounds(index, box.Min, box.Max);
        return box;
    }

    public void GetActiveBounds(int index, Vector3 minOut, Vector3 maxOut) {
        ActiveTree.GetBounds(index, minOut, maxOut);
    }

    public void SetActiveBounds(int index, Vector3 min, Vector3 max) {
        ActiveTree.SetLeafBounds(index, min, max);
    }

    public BoundingBox GetStaticBounds(int index) {
        BoundingBox box = new BoundingBox();
        StaticTree.GetBounds(index, box.Min, box.Max);
        return box;
    }

    public void GetStaticBounds(int index, Vector3 minOut, Vector3 maxOut) {
        StaticTree.GetBounds(index, minOut, maxOut);
    }

    public void UpdateActiveBounds(int broadPhaseIndex, Vector3 min, Vector3 max) {
        ActiveTree.UpdateBounds(broadPhaseIndex, min, max);
    }

    public void UpdateStaticBounds(int broadPhaseIndex, Vector3 min, Vector3 max) {
        StaticTree.UpdateBounds(broadPhaseIndex, min, max);
    }

    public void Update(IThreadDispatcher threadDispatcher) {
        if (frameIndex == Integer.MAX_VALUE) frameIndex = 0;
        ActiveTree.RefitAndRefine(Pool, frameIndex, 1.0f);
        StaticTree.RefitAndRefine(Pool, frameIndex, 1.0f);
        ++frameIndex;
    }

    public void Update2(IThreadDispatcher threadDispatcher) {
        Update2(threadDispatcher, false);
    }

    public void Update2(IThreadDispatcher threadDispatcher, boolean deterministic) {
        RefinementScheduleResult activeSched = new RefinementScheduleResult();
        RefinementScheduleResult staticSched = new RefinementScheduleResult();
        ActiveRefinementSchedule.schedule(frameIndex, ActiveTree, activeSched);
        StaticRefinementSchedule.schedule(frameIndex, StaticTree, staticSched);

        if (threadDispatcher != null && threadDispatcher.ThreadCount() > 1) {
            StaticTree.Refine2(staticSched.RootRefinementSize, staticSubtreeRefinementStartIndex,
                    staticSched.SubtreeRefinementCount, staticSched.SubtreeRefinementSize, Pool,
                    threadDispatcher, deterministic, staticSched.UsePriorityQueue);
            ActiveTree.Refine2(activeSched.RootRefinementSize, activeSubtreeRefinementStartIndex,
                    activeSched.SubtreeRefinementCount, activeSched.SubtreeRefinementSize, Pool,
                    threadDispatcher, deterministic, activeSched.UsePriorityQueue);
            ActiveTree.Refit2WithCacheOptimization(Pool, threadDispatcher, true);
        } else {
            StaticTree.Refine2(staticSched.RootRefinementSize, staticSubtreeRefinementStartIndex,
                    staticSched.SubtreeRefinementCount, staticSched.SubtreeRefinementSize, Pool,
                    staticSched.UsePriorityQueue);
            ActiveTree.Refine2(activeSched.RootRefinementSize, activeSubtreeRefinementStartIndex,
                    activeSched.SubtreeRefinementCount, activeSched.SubtreeRefinementSize, Pool,
                    activeSched.UsePriorityQueue);
            ActiveTree.Refit2WithCacheOptimization(Pool, true);
        }

        frameIndex = (frameIndex == Integer.MAX_VALUE) ? 0 : frameIndex + 1;
    }

    /**
     * Finds any intersections between a ray and leaf bounding boxes (Embree 4 accelerated via {@link Tree}).
     */
    public void RayCast(Vector3 origin, Vector3 direction, float maximumT, BufferPool pool,
                        RayBatchers.IBroadPhaseRayTester rayTester, int id) {
        float[] maxTBox = new float[]{maximumT};
        ActiveTree.RayCast(origin, direction, maxTBox, pool, (leafIndex, rd, maxT, p) ->
                rayTester.RayTest(ActiveLeaves.get(leafIndex), rd, maxT, p), id);
        StaticTree.RayCast(origin, direction, maxTBox, pool, (leafIndex, rd, maxT, p) ->
                rayTester.RayTest(StaticLeaves.get(leafIndex), rd, maxT, p), id);
    }

    /**
     * Finds any intersections between a swept bounding box and leaf bounding boxes.
     */
    public void Sweep(Vector3 min, Vector3 max, Vector3 direction, float maximumT, BufferPool pool,
                      IBroadPhaseSweepTester sweepTester) {
        float[] sharedMaxT = new float[]{maximumT};
        ActiveTree.Sweep(min, max, direction, sharedMaxT[0], pool, (leafIndex, maxT) -> {
            sweepTester.Test(ActiveLeaves.get(leafIndex), maxT);
            if (maxT[0] < sharedMaxT[0]) sharedMaxT[0] = maxT[0];
        });
        StaticTree.Sweep(min, max, direction, sharedMaxT[0], pool, (leafIndex, maxT) -> {
            sweepTester.Test(StaticLeaves.get(leafIndex), maxT);
            if (maxT[0] < sharedMaxT[0]) sharedMaxT[0] = maxT[0];
        });
    }

    public void Sweep(BoundingBox boundingBox, Vector3 direction, float maximumT, BufferPool pool,
                      IBroadPhaseSweepTester sweepTester) {
        Sweep(boundingBox.Min, boundingBox.Max, direction, maximumT, pool, sweepTester);
    }

    // ---- Queries (BroadPhase_Queries.cs) ----

    /**
     * Finds any overlaps between a bounding box and leaf bounding boxes.
     */
    public void GetOverlaps(Vector3 min, Vector3 max, BufferPool pool, IBreakableForEach<CollidableReference> overlapEnumerator) {
        ActiveTree.GetOverlaps(min, max, pool, leafIndex -> overlapEnumerator.LoopBody(ActiveLeaves.get(leafIndex)));
        StaticTree.GetOverlaps(min, max, pool, leafIndex -> overlapEnumerator.LoopBody(StaticLeaves.get(leafIndex)));
    }

    public void GetOverlaps(BoundingBox boundingBox, BufferPool pool, IBreakableForEach<CollidableReference> overlapEnumerator) {
        GetOverlaps(boundingBox.Min, boundingBox.Max, pool, overlapEnumerator);
    }

    public void Clear() {
        ActiveTree.Clear();
        StaticTree.Clear();
    }

    public void EnsureCapacity(int activeCapacity, int staticCapacity) {
        if (ActiveTree.Leaves.Length() < activeCapacity) ActiveTree.Resize(Pool, activeCapacity);
        if (ActiveLeaves.Length() < activeCapacity)
            ActiveLeaves = Pool.ResizeToAtLeast(CollidableReference.CODEC, ActiveLeaves, activeCapacity, ActiveTree.LeafCount);
        if (StaticTree.Leaves.Length() < staticCapacity) StaticTree.Resize(Pool, staticCapacity);
        if (StaticLeaves.Length() < staticCapacity)
            StaticLeaves = Pool.ResizeToAtLeast(CollidableReference.CODEC, StaticLeaves, staticCapacity, StaticTree.LeafCount);
    }

    public void Resize(int activeCapacity, int staticCapacity) {
        int aCap = Math.max(activeCapacity, ActiveTree.LeafCount);
        int sCap = Math.max(staticCapacity, StaticTree.LeafCount);
        ActiveTree.Resize(Pool, aCap);
        ActiveLeaves = Pool.ResizeToAtLeast(CollidableReference.CODEC, ActiveLeaves, aCap, ActiveTree.LeafCount);
        StaticTree.Resize(Pool, sCap);
        StaticLeaves = Pool.ResizeToAtLeast(CollidableReference.CODEC, StaticLeaves, sCap, StaticTree.LeafCount);
    }

    // ---- Capacity Management & Disposal ----

    public void Dispose() {
        if (ActiveLeaves.Allocated()) {
            Pool.Return(ActiveLeaves);
            ActiveLeaves = Buffer.empty(CollidableReference.CODEC);
        }
        if (StaticLeaves.Allocated()) {
            Pool.Return(StaticLeaves);
            StaticLeaves = Buffer.empty(CollidableReference.CODEC);
        }
        ActiveTree.Dispose(Pool);
        StaticTree.Dispose(Pool);
    }

    @Override
    public void close() {
        Dispose();
    }

    /**
     * Compatibility alias for {@link RayBatchers.IBroadPhaseRayTester}.
     */
    @FunctionalInterface
    public interface IBroadPhaseRayTester extends RayBatchers.IBroadPhaseRayTester {
    }

    /**
     * Defines a type that can act as a callback for broad phase sweep tests.
     */
    public interface IBroadPhaseSweepTester {
        void Test(CollidableReference collidable, float[] maximumT);
    }

    /**
     * Callback returning the size and number of refinements to execute during the broad phase.
     */
    @FunctionalInterface
    public interface RefinementScheduler {
        void schedule(int frameIndex, Tree tree, RefinementScheduleResult out);
    }

    public static final class RefinementScheduleResult {
        public int RootRefinementSize;
        public int SubtreeRefinementCount;
        public int SubtreeRefinementSize;
        public boolean UsePriorityQueue;
    }
}
