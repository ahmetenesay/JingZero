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

import net.chiretallyn.bepu.physics.constraints.TypeProcessor;
import net.chiretallyn.bepu.utilities.collections.IndexSet;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.util.ArrayList;

/**
 * Represents the constraint batch structure and all references in an island.
 * Holds everything necessary to create and gather a full sleeping island.
 * <p>Source: {@code BepuPhysics/IslandScaffold.cs}</p>
 */
final class IslandScaffold {

    public final QuickList<Integer> BodyIndices;
    public final ArrayList<IslandScaffoldConstraintBatch> Protobatches;
    public final SequentialFallbackBatch FallbackBatch;
    public IslandScaffold(QuickList<Integer> bodyIndices, QuickList<ConstraintHandle> constraintHandles, Solver solver, BufferPool pool) {
        assert bodyIndices.Count > 0 : "Cannot create islands with no bodies.";
        this.BodyIndices = new QuickList<>(UnmanagedCodec.INT, bodyIndices.Count, pool);
        bodyIndices.Span.CopyTo(0, this.BodyIndices.Span, 0, bodyIndices.Count);
        this.BodyIndices.Count = bodyIndices.Count;
        this.Protobatches = new ArrayList<>(Math.max(1, solver.ActiveSet().Batches.size()));
        this.FallbackBatch = new SequentialFallbackBatch();
        for (int i = 0; i < constraintHandles.Count; ++i) {
            AddConstraint(constraintHandles.get(i), solver, pool);
        }
    }

    private void AddConstraint(ConstraintHandle constraintHandle, Solver solver, BufferPool pool) {
        int typeId = solver.HandleToConstraint.get(constraintHandle.Value).TypeId;
        TypeProcessor typeProcessor = solver.TypeProcessors[typeId];
        int bodiesPerConstraint = typeProcessor.BodiesPerConstraint();
        int[] bodyIndices = new int[bodiesPerConstraint];
        int[] countHolder = new int[1];
        solver.EnumerateConnectedDynamicBodies(constraintHandle, idx -> bodyIndices[countHolder[0]++] = idx);
        int dynamicCount = countHolder[0];

        for (int batchIndex = 0; batchIndex < Protobatches.size(); ++batchIndex) {
            if (Protobatches.get(batchIndex).TryAdd(constraintHandle, bodyIndices, dynamicCount, typeId, batchIndex, solver, pool, FallbackBatch)) {
                return;
            }
        }
        int newBatchIndex = Protobatches.size();
        IslandScaffoldConstraintBatch newBatch = new IslandScaffoldConstraintBatch(solver, pool, newBatchIndex);
        Protobatches.add(newBatch);
        boolean added = newBatch.TryAdd(constraintHandle, bodyIndices, dynamicCount, typeId, newBatchIndex, solver, pool, FallbackBatch);
        assert added : "New batch must accept the constraint.";
    }

    void Dispose(BufferPool pool) {
        BodyIndices.Dispose(pool);
        for (int k = 0; k < Protobatches.size(); ++k) {
            Protobatches.get(k).Dispose(pool);
        }
        Protobatches.clear();
        FallbackBatch.Dispose(pool);
    }

    static final class IslandScaffoldTypeBatch {
        public final int TypeId;
        public final QuickList<Integer> Handles;

        public IslandScaffoldTypeBatch(BufferPool pool, int typeId, int initialTypeBatchSize) {
            this.TypeId = typeId;
            this.Handles = new QuickList<>(UnmanagedCodec.INT, Math.max(1, initialTypeBatchSize), pool);
        }
    }

    static final class IslandScaffoldConstraintBatch {
        public final ArrayList<IslandScaffoldTypeBatch> TypeBatches;
        public Buffer<Integer> TypeIdToIndex;
        public IndexSet ReferencedBodyIndices;

        public IslandScaffoldConstraintBatch(Solver solver, BufferPool pool, int batchIndex) {
            int typeLen = Math.max(1, solver.TypeProcessors != null ? solver.TypeProcessors.length : 1);
            this.TypeIdToIndex = pool.TakeAtLeast(UnmanagedCodec.INT, typeLen);
            for (int i = 0; i < TypeIdToIndex.Length(); ++i) {
                TypeIdToIndex.set(i, -1);
            }
            this.TypeBatches = new ArrayList<>(typeLen);
            this.ReferencedBodyIndices = batchIndex < solver.FallbackBatchThreshold()
                    ? new IndexSet(pool, Math.max(1, solver.bodies.ActiveSet().Count))
                    : null;
        }

        private IslandScaffoldTypeBatch GetOrCreateTypeBatch(int typeId, Solver solver, BufferPool pool) {
            int idMap = TypeIdToIndex.get(typeId);
            if (idMap == -1) {
                idMap = TypeBatches.size();
                TypeIdToIndex.set(typeId, idMap);
                IslandScaffoldTypeBatch tb = new IslandScaffoldTypeBatch(pool, typeId, solver.GetMinimumCapacityForType(typeId));
                TypeBatches.add(tb);
                return tb;
            }
            return TypeBatches.get(idMap);
        }

        public boolean TryAdd(ConstraintHandle constraintHandle, int[] dynamicBodyIndices, int dynamicCount,
                              int typeId, int batchIndex, Solver solver, BufferPool pool, SequentialFallbackBatch fallbackBatch) {
            if (batchIndex == solver.FallbackBatchThreshold() || ReferencedBodyIndices.CanFit(dynamicBodyIndices, dynamicCount)) {
                IslandScaffoldTypeBatch typeBatch = GetOrCreateTypeBatch(typeId, solver, pool);
                assert typeBatch.TypeId == typeId;
                typeBatch.Handles.Add(constraintHandle.Value, pool);
                if (batchIndex < solver.FallbackBatchThreshold()) {
                    for (int i = 0; i < dynamicCount; ++i) {
                        ReferencedBodyIndices.AddUnsafely(dynamicBodyIndices[i]);
                    }
                } else {
                    BodyHandle[] dynamicBodyHandles = new BodyHandle[dynamicCount];
                    for (int i = 0; i < dynamicCount; ++i) {
                        dynamicBodyHandles[i] = solver.bodies.ActiveSet().IndexToHandle.get(dynamicBodyIndices[i]);
                    }
                    fallbackBatch.AllocateForInactive(dynamicBodyHandles, dynamicCount, solver.bodies, pool);
                }
                return true;
            }
            return false;
        }

        public void Dispose(BufferPool pool) {
            for (int i = 0; i < TypeBatches.size(); ++i) {
                TypeBatches.get(i).Handles.Dispose(pool);
            }
            TypeBatches.clear();
            if (TypeIdToIndex != null && TypeIdToIndex.Allocated()) {
                pool.Return(TypeIdToIndex);
                TypeIdToIndex = new Buffer<>(UnmanagedCodec.INT);
            }
            if (ReferencedBodyIndices != null && ReferencedBodyIndices.Flags.Allocated()) {
                ReferencedBodyIndices.Dispose(pool);
            }
        }
    }
}
