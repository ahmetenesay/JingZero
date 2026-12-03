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

import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.IdPool;

import java.util.Arrays;
import java.util.function.Supplier;

/**
 * Continuation interfaces, packed pair continuation tags, and pooled continuation storage.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionBatcherContinuations.cs}</p>
 */
public final class CollisionBatcherContinuations {
    private CollisionBatcherContinuations() {
    }

    public enum CollisionContinuationType {
        Direct(0),
        NonconvexReduction(1),
        MeshReduction(2),
        CompoundMeshReduction(3);

        public final int code;

        CollisionContinuationType(int code) {
            this.code = code;
        }

        public static CollisionContinuationType fromCode(int code) {
            return switch (code) {
                case 0 -> Direct;
                case 1 -> NonconvexReduction;
                case 2 -> MeshReduction;
                case 3 -> CompoundMeshReduction;
                default -> throw new IllegalArgumentException("Unknown continuation type: " + code);
            };
        }
    }

    public interface ICollisionTestContinuation {
        void Create(int slots, BufferPool pool);

        <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void OnChildCompleted(
                PairContinuation report, ContactManifold.ConvexContactManifold manifold, CollisionBatcher<TCallbacks> batcher);

        <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void OnUntestedChildCompleted(
                PairContinuation report, CollisionBatcher<TCallbacks> batcher);

        <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> boolean TryFlush(
                int pairId, CollisionBatcher<TCallbacks> batcher);
    }

    public record PairContinuation(int PairId, int ChildA, int ChildB, int Packed) {
            public static final int ChildIndexBits = 20;
            public static final int ContinuationIndexBits = 10;
            public static final int ContinuationTypeBits = 2;
            public static final int ExclusiveMaximumChildIndex = 1 << ChildIndexBits;
            public static final int ExclusiveMaximumContinuationIndex = 1 << ContinuationIndexBits;
            public static final int ExclusiveMaximumContinuationType = 1 << ContinuationTypeBits;
            private static final int TypeShift = ChildIndexBits + ContinuationIndexBits;
            private static final int IndexShift = ChildIndexBits;
            private static final int IndexMask = (1 << ContinuationIndexBits) - 1;
            private static final int ChildIndexMask = (1 << ChildIndexBits) - 1;

            public PairContinuation(int pairId, int childA, int childB,
                                    CollisionContinuationType continuationType, int continuationIndex, int continuationChildIndex) {
                this(pairId, childA, childB, (continuationType.code << TypeShift) | (continuationIndex << IndexShift) | continuationChildIndex);
            }

            public PairContinuation(int pairId) {
                this(pairId, 0, 0, 0);
            }

            public CollisionContinuationType Type() {
                return CollisionContinuationType.fromCode((Packed >>> TypeShift) & 3);
            }

            public int Index() {
                return (Packed >>> IndexShift) & IndexMask;
            }

            public int ChildIndex() {
                return Packed & ChildIndexMask;
            }
        }

    public static final class BatcherContinuations<T extends ICollisionTestContinuation> {
        private static final int INITIAL_CAPACITY = 64;
        private final Supplier<T> factory;
        private Object[] continuations;
        private IdPool idPool;

        public BatcherContinuations(Supplier<T> factory) {
            this.factory = factory;
        }

        @SuppressWarnings("unchecked")
        public T CreateContinuation(int slotsInContinuation, BufferPool pool, int[] indexOut) {
            if (continuations == null) {
                continuations = new Object[INITIAL_CAPACITY];
                idPool = new IdPool(INITIAL_CAPACITY, pool);
            }
            int index = idPool.Take();
            if (index >= continuations.length) {
                continuations = Arrays.copyOf(continuations, Math.max(index + 1, continuations.length * 2));
            }
            T cont = (T) continuations[index];
            if (cont == null) {
                cont = factory.get();
                continuations[index] = cont;
            }
            cont.Create(slotsInContinuation, pool);
            indexOut[0] = index;
            return cont;
        }

        @SuppressWarnings("unchecked")
        public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void ContributeChildToContinuation(
                PairContinuation continuation, ContactManifold.ConvexContactManifold manifold, CollisionBatcher<TCallbacks> batcher) {
            T slot = (T) continuations[continuation.Index()];
            slot.OnChildCompleted(continuation, manifold, batcher);
            if (slot.TryFlush(continuation.PairId, batcher)) {
                idPool.Return(continuation.Index(), batcher.Pool);
            }
        }

        @SuppressWarnings("unchecked")
        public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void ContributeUntestedChildToContinuation(
                PairContinuation continuation, CollisionBatcher<TCallbacks> batcher) {
            T slot = (T) continuations[continuation.Index()];
            slot.OnUntestedChildCompleted(continuation, batcher);
            if (slot.TryFlush(continuation.PairId, batcher)) {
                idPool.Return(continuation.Index(), batcher.Pool);
            }
        }

        public void Dispose(BufferPool pool) {
            if (idPool != null) {
                idPool.Dispose(pool);
                idPool = null;
            }
            continuations = null;
        }
    }
}
