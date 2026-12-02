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
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.util.ArrayList;

/**
 * Contains a set of type batches whose constraints share no body references.
 * <p>Source: {@code BepuPhysics/ConstraintBatch.cs}</p>
 */
public final class ConstraintBatch {
    /**
     * Maps a constraint type ID to its index inside {@link #TypeBatches}, or -1 if absent.
     */
    public Buffer<Integer> TypeIndexToTypeBatchIndex = new Buffer<>(UnmanagedCodec.INT);
    /**
     * Contiguous list of active type batches in this constraint batch.
     */
    public ArrayList<TypeBatch> TypeBatches;

    public ConstraintBatch(BufferPool pool, int initialTypeCountEstimate) {
        ResizeTypeMap(pool, Math.max(1, initialTypeCountEstimate));
        TypeBatches = new ArrayList<>(Math.max(1, initialTypeCountEstimate));
    }

    public ConstraintBatch(BufferPool pool) {
        this(pool, 32);
    }

    private static int GetTargetCapacity(TypeBatch typeBatch, Solver solver) {
        return Math.max(typeBatch.ConstraintCount, solver.GetMinimumCapacityForType(typeBatch.TypeId));
    }

    private void ResizeTypeMap(BufferPool pool, int newSize) {
        int oldLength = TypeIndexToTypeBatchIndex.Length();
        TypeIndexToTypeBatchIndex = pool.ResizeToAtLeast(TypeIndexToTypeBatchIndex, newSize, oldLength);
        for (int i = oldLength; i < TypeIndexToTypeBatchIndex.Length(); ++i) {
            TypeIndexToTypeBatchIndex.set(i, -1);
        }
    }

    void EnsureTypeMapSize(BufferPool pool, int targetSize) {
        if (targetSize > TypeIndexToTypeBatchIndex.Length()) {
            ResizeTypeMap(pool, targetSize);
        }
    }

    void ValidateTypeBatchMappings() {
        for (int i = 0; i < TypeIndexToTypeBatchIndex.Length(); ++i) {
            int index = TypeIndexToTypeBatchIndex.get(i);
            if (index >= 0) {
                assert index < TypeBatches.size();
                assert TypeBatches.get(index).TypeId == i;
            }
        }
        for (int i = 0; i < TypeBatches.size(); ++i) {
            assert TypeIndexToTypeBatchIndex.get(TypeBatches.get(i).TypeId) == i;
        }
    }

    /**
     * Gets a type batch in the batch matching the given type id.
     * Requires that there exists at least one constraint in the type batch.
     *
     * @param typeId Id of the TypeBatch's type to retrieve.
     * @return TypeBatch instance associated with the given type.
     */
    public TypeBatch GetTypeBatch(int typeId) {
        ValidateTypeBatchMappings();
        int typeBatchIndex = TypeIndexToTypeBatchIndex.get(typeId);
        return TypeBatches.get(typeBatchIndex);
    }

    TypeBatch CreateNewTypeBatch(int typeId, TypeProcessor typeProcessor, int initialCapacity, BufferPool pool) {
        assert typeProcessor != null : "Can't create a type batch for a nonexistent type processor. Did you forget to call Solver.Register?";
        int newIndex = TypeBatches.size();
        TypeIndexToTypeBatchIndex.set(typeId, newIndex);
        TypeBatch typeBatch = new TypeBatch();
        typeProcessor.Initialize(typeBatch, initialCapacity, pool);
        TypeBatches.add(typeBatch);
        return typeBatch;
    }

    TypeBatch GetOrCreateTypeBatch(int typeId, TypeProcessor typeProcessor, int initialCapacity, BufferPool pool) {
        if (typeId >= TypeIndexToTypeBatchIndex.Length()) {
            ResizeTypeMap(pool, typeId + 1);
            return CreateNewTypeBatch(typeId, typeProcessor, initialCapacity, pool);
        } else {
            int typeBatchIndex = TypeIndexToTypeBatchIndex.get(typeId);
            if (typeBatchIndex == -1) {
                return CreateNewTypeBatch(typeId, typeProcessor, initialCapacity, pool);
            } else {
                return TypeBatches.get(typeBatchIndex);
            }
        }
    }

    /**
     * Removes the type batch from this constraint batch if its constraint count has dropped to zero.
     */
    public void RemoveTypeBatchIfEmpty(TypeBatch typeBatch, int typeBatchIndexToRemove, BufferPool pool) {
        if (typeBatch.ConstraintCount == 0) {
            int constraintTypeId = typeBatch.TypeId;
            TypeIndexToTypeBatchIndex.set(constraintTypeId, -1);
            typeBatch.Dispose(pool);
            int lastIndex = TypeBatches.size() - 1;
            if (typeBatchIndexToRemove < lastIndex) {
                TypeBatch moved = TypeBatches.remove(lastIndex);
                TypeBatches.set(typeBatchIndexToRemove, moved);
                TypeIndexToTypeBatchIndex.set(moved.TypeId, typeBatchIndexToRemove);
            } else {
                TypeBatches.remove(lastIndex);
            }
        }
        ValidateTypeBatchMappings();
    }

    /**
     * Removes dynamic body handles associated with a constraint from the batch's referenced handle set.
     */
    public void RemoveBodyHandlesFromBatchForConstraint(int constraintTypeId, int indexInTypeBatch, int batchIndex, Solver solver) {
        assert batchIndex <= solver.FallbackBatchThreshold() : "This should only be used for non-fallback batches.";
        IndexSet indexSet = solver.batchReferencedHandles.get(batchIndex);
        int typeBatchIndex = TypeIndexToTypeBatchIndex.get(constraintTypeId);
        solver.EnumerateConnectedRawBodyReferences(TypeBatches.get(typeBatchIndex), indexInTypeBatch, encodedBodyIndex -> {
            if (Bodies.IsEncodedDynamicReference(encodedBodyIndex)) {
                indexSet.Remove(solver.bodies.ActiveSet().IndexToHandle.get(encodedBodyIndex & Bodies.BodyReferenceMask).Value);
            }
        });
    }

    /**
     * Removes a constraint from its type batch and frees the type batch if it becomes empty.
     */
    public void Remove(int constraintTypeId, int indexInTypeBatch, boolean isFallback, Solver solver) {
        int typeBatchIndex = TypeIndexToTypeBatchIndex.get(constraintTypeId);
        assert typeBatchIndex >= 0 : "Type index must actually exist within this batch.";
        TypeBatch typeBatch = TypeBatches.get(typeBatchIndex);
        assert typeBatch.ConstraintCount > indexInTypeBatch;
        TypeProcessor typeProcessor = solver.TypeProcessors[constraintTypeId];
        typeProcessor.Remove(typeBatch, indexInTypeBatch, solver.HandleToConstraint, isFallback);
        RemoveTypeBatchIfEmpty(typeBatch, typeBatchIndex, solver.pool);
    }

    /**
     * Clears all type batches in this constraint batch.
     */
    public void Clear(BufferPool pool) {
        for (int typeBatchIndex = 0; typeBatchIndex < TypeBatches.size(); ++typeBatchIndex) {
            TypeBatches.get(typeBatchIndex).Dispose(pool);
        }
        for (int typeId = 0; typeId < TypeIndexToTypeBatchIndex.Length(); ++typeId) {
            TypeIndexToTypeBatchIndex.set(typeId, -1);
        }
        TypeBatches.clear();
    }

    /**
     * Ensures that all type batches within this constraint batch meet or exceed the size requirements defined by the solver.
     */
    public void EnsureTypeBatchCapacities(Solver solver) {
        for (int i = 0; i < TypeBatches.size(); ++i) {
            TypeBatch typeBatch = TypeBatches.get(i);
            int targetCapacity = GetTargetCapacity(typeBatch, solver);
            if (targetCapacity > typeBatch.IndexToHandle.Length()) {
                solver.TypeProcessors[typeBatch.TypeId].Resize(typeBatch, targetCapacity, solver.pool);
            }
        }
    }

    /**
     * Applies the solver-defined minimum capacities to existing type batches.
     */
    public void ResizeTypeBatchCapacities(Solver solver) {
        for (int i = 0; i < TypeBatches.size(); ++i) {
            TypeBatch typeBatch = TypeBatches.get(i);
            solver.TypeProcessors[typeBatch.TypeId].Resize(typeBatch, GetTargetCapacity(typeBatch, solver), solver.pool);
        }
    }

    /**
     * Releases all memory used by the batch.
     */
    public void Dispose(BufferPool pool) {
        if (TypeBatches != null) {
            for (int i = 0; i < TypeBatches.size(); ++i) {
                TypeBatches.get(i).Dispose(pool);
            }
            TypeBatches.clear();
        }
        if (TypeIndexToTypeBatchIndex.Allocated()) {
            pool.Return(TypeIndexToTypeBatchIndex);
            TypeIndexToTypeBatchIndex = new Buffer<>(UnmanagedCodec.INT);
        }
    }
}
