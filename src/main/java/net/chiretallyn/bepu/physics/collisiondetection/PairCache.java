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

import net.chiretallyn.bepu.physics.ConstraintBatch;
import net.chiretallyn.bepu.physics.ConstraintHandle;
import net.chiretallyn.bepu.physics.ConstraintSet;
import net.chiretallyn.bepu.physics.Solver;
import net.chiretallyn.bepu.physics.constraints.TypeBatch;
import net.chiretallyn.bepu.utilities.IThreadDispatcher;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

/**
 * Maintains the mapping between active collidable pairs and their contact constraints/feature IDs,
 * along with sleeping set pair caches and reverse constraint-handle-to-pair mappings.
 * <p>Source: {@code BepuPhysics/CollisionDetection/PairCache.cs}, {@code BepuPhysics/CollisionDetection/PairCache_Activity.cs}</p>
 */
public final class PairCache {
    /**
     * Number of contact constraint type IDs reserved at the start of the solver type ID range [0, 18).
     */
    public static final int CollisionConstraintTypeCount = 18;
    public final OverlapMapping Mapping;
    final BufferPool pool;
    private final int minimumPendingSize;
    public CollisionPairLocation[] ConstraintHandleToPair = new CollisionPairLocation[128];
    public InactiveSetBuilder.SleepingSet[] SleepingSets;
    byte[] PairFreshness;
    WorkerPairCache[] WorkerPendingChanges;
    private int previousPendingSize;
    public PairCache(BufferPool pool, int initialSetCapacity, int minimumMappingSize, int minimumPendingSize) {
        this.pool = pool;
        this.minimumPendingSize = minimumPendingSize;
        this.Mapping = new OverlapMapping(minimumMappingSize);
        this.SleepingSets = new InactiveSetBuilder.SleepingSet[Math.max(16, initialSetCapacity)];
    }

    public void Prepare(IThreadDispatcher threadDispatcher) {
        int threadCount = threadDispatcher != null ? threadDispatcher.ThreadCount() : 1;
        int pendingSize = Math.max(minimumPendingSize, previousPendingSize);
        WorkerPendingChanges = new WorkerPairCache[threadCount];
        for (int i = 0; i < threadCount; ++i) {
            WorkerPendingChanges[i] = new WorkerPairCache(pool, pendingSize);
        }
        int count = Mapping.Count();
        if (PairFreshness == null || PairFreshness.length < count) {
            PairFreshness = new byte[Math.max(16, count)];
        } else {
            Arrays.fill(PairFreshness, 0, count, (byte) 0);
        }
    }

    public int IndexOf(CollidablePair pair) {
        return Mapping.IndexOf(pair);
    }

    public ConstraintCache GetCache(int index) {
        return Mapping.Values.get(index);
    }

    public PairCacheChangeIndex Update(int pairIndex, ConstraintCache newCache) {
        Mapping.Values.set(pairIndex, newCache);
        PairFreshness[pairIndex] = (byte) 0xFF;
        return new PairCacheChangeIndex(-1, pairIndex);
    }

    public PairCacheChangeIndex Add(int workerIndex, CollidablePair pair, ConstraintCache cache) {
        int idx = WorkerPendingChanges[workerIndex].Add(pair, cache);
        return new PairCacheChangeIndex(workerIndex, idx);
    }

    public void CompleteConstraintAdd(Solver solver, CollidablePair pair, PairCacheChangeIndex changeIndex, ConstraintHandle constraintHandle) {
        if (changeIndex.IsPending()) {
            WorkerPendingChanges[changeIndex.WorkerIndex].PendingAdds.get(changeIndex.Index).Cache.ConstraintHandle = constraintHandle;
        } else {
            Mapping.Values.get(changeIndex.Index).ConstraintHandle = constraintHandle;
        }
        EnsureConstraintToPairMappingCapacity(solver, constraintHandle.Value + 1);
        CollisionPairLocation loc = ConstraintHandleToPair[constraintHandle.Value];
        if (loc == null) {
            loc = new CollisionPairLocation();
            ConstraintHandleToPair[constraintHandle.Value] = loc;
        }
        loc.Pair = pair;
    }

    public void FlushMappingChanges() {
        if (WorkerPendingChanges == null) return;
        for (WorkerPairCache cache : WorkerPendingChanges) {
            for (int j = cache.PendingRemoves.size() - 1; j >= 0; --j) {
                Mapping.FastRemove(cache.PendingRemoves.get(j));
            }
            for (int j = 0; j < cache.PendingAdds.size(); ++j) {
                WorkerPairCache.PendingAdd pa = cache.PendingAdds.get(j);
                Mapping.Add(pa.Pair, pa.Cache);
            }
        }
    }

    public void Postflush() {
        if (WorkerPendingChanges == null) return;
        int largest = 0;
        for (WorkerPairCache cache : WorkerPendingChanges) {
            largest = Math.max(largest, Math.max(cache.PendingAdds.size(), cache.PendingRemoves.size()));
            cache.Dispose(pool);
        }
        previousPendingSize = largest;
        WorkerPendingChanges = null;
    }

    public void EnsureConstraintToPairMappingCapacity(Solver solver, int targetCapacity) {
        int needed = Math.max(solver.HandlePool.HighestPossiblyClaimedId() + 1, targetCapacity);
        if (ConstraintHandleToPair.length < needed) {
            ConstraintHandleToPair = Arrays.copyOf(ConstraintHandleToPair, Math.max(needed, ConstraintHandleToPair.length * 2));
        }
    }

    public void ResizeConstraintToPairMappingCapacity(Solver solver, int targetCapacity) {
        int needed = Math.max(solver.HandlePool.HighestPossiblyClaimedId() + 1, targetCapacity);
        if (ConstraintHandleToPair.length != needed) {
            ConstraintHandleToPair = Arrays.copyOf(ConstraintHandleToPair, needed);
        }
    }

    public void ResizeSetsCapacity(int setsCapacity, int potentiallyAllocatedCount) {
        if (SleepingSets == null) {
            SleepingSets = new InactiveSetBuilder.SleepingSet[Math.max(16, setsCapacity)];
        } else if (SleepingSets.length != setsCapacity) {
            SleepingSets = Arrays.copyOf(SleepingSets, Math.max(setsCapacity, potentiallyAllocatedCount));
        }
    }

    public void SleepTypeBatchPairs(InactiveSetBuilder builder, int setIndex, Solver solver) {
        ConstraintSet constraintSet = solver.Sets[setIndex];
        if (constraintSet != null && constraintSet.Allocated()) {
            for (int bi = 0; bi < constraintSet.Batches.size(); ++bi) {
                ConstraintBatch batch = constraintSet.Batches.get(bi);
                for (int tbi = 0; tbi < batch.TypeBatches.size(); ++tbi) {
                    TypeBatch typeBatch = batch.TypeBatches.get(tbi);
                    if (NarrowPhase.IsContactConstraintType(typeBatch.TypeId)) {
                        for (int ci = 0; ci < typeBatch.ConstraintCount; ++ci) {
                            ConstraintHandle handle = typeBatch.IndexToHandle.get(ci);
                            CollisionPairLocation pairLoc = ConstraintHandleToPair[handle.Value];
                            if (pairLoc != null && pairLoc.Pair != null) {
                                int elemIdx = Mapping.IndexOf(pairLoc.Pair);
                                if (elemIdx >= 0) {
                                    ConstraintCache cache = Mapping.Values.get(elemIdx);
                                    pairLoc.InactiveSetIndex = setIndex;
                                    pairLoc.InactivePairIndex = builder.Add(pool, pairLoc.Pair, cache);
                                    Mapping.FastRemove(pairLoc.Pair);
                                }
                            }
                        }
                    }
                }
            }
        }
        if (setIndex >= SleepingSets.length) {
            ResizeSetsCapacity(setIndex + 1, SleepingSets.length);
        }
        SleepingSets[setIndex] = builder.FinalizeSet(pool);
    }

    public void AwakenSet(int setIndex) {
        if (setIndex < SleepingSets.length && SleepingSets[setIndex] != null && SleepingSets[setIndex].Allocated()) {
            for (InactiveSetBuilder.SleepingPair sp : SleepingSets[setIndex].Pairs) {
                Mapping.Add(sp.Pair, sp.Cache);
            }
        }
    }

    public void RemoveReferenceIfContactConstraint(ConstraintHandle handle, int typeId) {
        if (NarrowPhase.IsContactConstraintType(typeId)) {
            if (handle.Value >= 0 && handle.Value < ConstraintHandleToPair.length) {
                CollisionPairLocation loc = ConstraintHandleToPair[handle.Value];
                if (loc != null && loc.Pair != null) {
                    Mapping.FastRemove(loc.Pair);
                }
            }
        }
    }

    public void Clear() {
        Mapping.Clear();
        if (SleepingSets != null) {
            for (int i = 0; i < SleepingSets.length; ++i) {
                if (SleepingSets[i] != null && SleepingSets[i].Allocated()) {
                    SleepingSets[i].Dispose(pool);
                    SleepingSets[i] = null;
                }
            }
        }
    }

    public void Dispose() {
        Clear();
    }

    public static final class PairCacheChangeIndex {
        public int WorkerIndex;
        public int Index;

        public PairCacheChangeIndex(int workerIndex, int index) {
            this.WorkerIndex = workerIndex;
            this.Index = index;
        }

        public boolean IsPending() {
            return WorkerIndex >= 0;
        }
    }

    /**
     * Stores information about a contact constraint from the previous timestep.
     */
    public static final class ConstraintCache {
        public ConstraintHandle ConstraintHandle = new ConstraintHandle(-1);
        public int FeatureId0;
        public int FeatureId1;
        public int FeatureId2;
        public int FeatureId3;

        public int getFeatureId(int index) {
            return switch (index) {
                case 0 -> FeatureId0;
                case 1 -> FeatureId1;
                case 2 -> FeatureId2;
                case 3 -> FeatureId3;
                default -> throw new IndexOutOfBoundsException(index);
            };
        }

        public void setFeatureId(int index, int value) {
            switch (index) {
                case 0 -> FeatureId0 = value;
                case 1 -> FeatureId1 = value;
                case 2 -> FeatureId2 = value;
                case 3 -> FeatureId3 = value;
                default -> throw new IndexOutOfBoundsException(index);
            }
        }

        public ConstraintCache copy() {
            ConstraintCache c = new ConstraintCache();
            c.ConstraintHandle = ConstraintHandle;
            c.FeatureId0 = FeatureId0;
            c.FeatureId1 = FeatureId1;
            c.FeatureId2 = FeatureId2;
            c.FeatureId3 = FeatureId3;
            return c;
        }
    }

    public static final class CollisionPairLocation {
        public CollidablePair Pair;
        public int InactiveSetIndex;
        public int InactivePairIndex;
    }

    /**
     * Dense indexed dictionary mapping {@link CollidablePair} to {@link ConstraintCache} so freshness checks can scan linearly.
     */
    public static final class OverlapMapping {
        public final List<CollidablePair> Keys;
        public final List<ConstraintCache> Values;
        private final HashMap<CollidablePair, Integer> indexMap;

        public OverlapMapping(int initialCapacity) {
            int cap = Math.max(16, initialCapacity);
            this.Keys = new ArrayList<>(cap);
            this.Values = new ArrayList<>(cap);
            this.indexMap = new HashMap<>(cap * 2);
        }

        public int Count() {
            return Keys.size();
        }

        public int IndexOf(CollidablePair pair) {
            Integer idx = indexMap.get(pair);
            return idx == null ? -1 : idx;
        }

        public boolean Add(CollidablePair pair, ConstraintCache cache) {
            if (indexMap.containsKey(pair)) return false;
            int idx = Keys.size();
            Keys.add(pair);
            Values.add(cache);
            indexMap.put(pair, idx);
            return true;
        }

        public boolean FastRemove(CollidablePair pair) {
            Integer idxObj = indexMap.remove(pair);
            if (idxObj == null) return false;
            int idx = idxObj;
            int last = Keys.size() - 1;
            if (idx < last) {
                CollidablePair movedKey = Keys.get(last);
                ConstraintCache movedVal = Values.get(last);
                Keys.set(idx, movedKey);
                Values.set(idx, movedVal);
                indexMap.put(movedKey, idx);
            }
            Keys.remove(last);
            Values.remove(last);
            return true;
        }

        public void EnsureCapacity(int targetCapacity, BufferPool pool) {
            if (Keys instanceof ArrayList<CollidablePair> al) al.ensureCapacity(targetCapacity);
            if (Values instanceof ArrayList<ConstraintCache> al) al.ensureCapacity(targetCapacity);
        }

        public void Clear() {
            Keys.clear();
            Values.clear();
            indexMap.clear();
        }
    }
}
