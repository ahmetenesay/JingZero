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

import net.chiretallyn.bepu.physics.BodyVelocity;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.physics.collidables.TypedIndex;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.PairTypes;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.ArrayList;
import java.util.List;

/**
 * Streaming SIMD batcher that groups collision pairs by shape type pair and dispatches vectorized collision tasks.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionBatcher.cs}</p>
 */
public final class CollisionBatcher<TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> {

    private final CollisionTaskRegistry typeMatrix;
    public BufferPool Pool;
    public Shapes Shapes;
    public TCallbacks Callbacks;
    public float Dt;
    public CollisionBatcherContinuations.BatcherContinuations<NonconvexReduction> NonconvexReductions;
    public CollisionBatcherContinuations.BatcherContinuations<MeshReduction> MeshReductions;
    public CollisionBatcherContinuations.BatcherContinuations<CompoundMeshReduction> CompoundMeshReductions;
    private int minimumBatchIndex;
    private int maximumBatchIndex;
    private List<Object>[] batches;

    @SuppressWarnings("unchecked")
    public CollisionBatcher(BufferPool pool, Shapes shapes, CollisionTaskRegistry collisionTypeMatrix, float dt, TCallbacks callbacks) {
        this.Pool = pool;
        this.Shapes = shapes;
        this.typeMatrix = collisionTypeMatrix;
        this.Dt = dt;
        this.Callbacks = callbacks;
        int taskCount = collisionTypeMatrix.TaskCount();
        this.batches = (List<Object>[]) new List<?>[taskCount];
        this.NonconvexReductions = new CollisionBatcherContinuations.BatcherContinuations<>(NonconvexReduction::new);
        this.MeshReductions = new CollisionBatcherContinuations.BatcherContinuations<>(MeshReduction::new);
        this.CompoundMeshReductions = new CollisionBatcherContinuations.BatcherContinuations<>(CompoundMeshReduction::new);
        this.minimumBatchIndex = taskCount;
        this.maximumBatchIndex = -1;
    }

    public boolean Allocated() {
        return batches != null;
    }

    private List<Object> getOrCreateBatch(CollisionTaskRegistry.CollisionTaskReference reference) {
        List<Object> list = batches[reference.TaskIndex];
        if (list == null) {
            list = new ArrayList<>(Math.max(8, reference.BatchSize));
            batches[reference.TaskIndex] = list;
            if (minimumBatchIndex > reference.TaskIndex) minimumBatchIndex = reference.TaskIndex;
            if (maximumBatchIndex < reference.TaskIndex) maximumBatchIndex = reference.TaskIndex;
        }
        return list;
    }

    private void addInternal(CollisionTaskRegistry.CollisionTaskReference reference, int flipMask,
                             Object shapeA, Object shapeB, Vector3 offsetB,
                             Quaternion orientationA, Quaternion orientationB,
                             BodyVelocity velocityA, BodyVelocity velocityB,
                             float speculativeMargin, float maximumExpansion,
                             CollisionBatcherContinuations.PairContinuation continuation) {
        List<Object> batch = getOrCreateBatch(reference);
        switch (reference.PairType) {
            case StandardPair -> {
                PairTypes.CollisionPair p = new PairTypes.CollisionPair();
                p.A = shapeA;
                p.B = shapeB;
                p.FlipMask = flipMask;
                p.OffsetB = offsetB.copy();
                p.OrientationA = orientationA.copy();
                p.OrientationB = orientationB.copy();
                p.SpeculativeMargin = speculativeMargin;
                p.Continuation = continuation;
                batch.add(p);
            }
            case FliplessPair -> {
                PairTypes.FliplessPair p = new PairTypes.FliplessPair();
                p.A = shapeA;
                p.B = shapeB;
                p.OffsetB = offsetB.copy();
                p.OrientationA = orientationA.copy();
                p.OrientationB = orientationB.copy();
                p.SpeculativeMargin = speculativeMargin;
                p.Continuation = continuation;
                batch.add(p);
            }
            case SpherePair -> {
                PairTypes.SpherePair p = new PairTypes.SpherePair();
                p.A = (Sphere) shapeA;
                p.B = (Sphere) shapeB;
                p.OffsetB = offsetB.copy();
                p.SpeculativeMargin = speculativeMargin;
                p.Continuation = continuation;
                batch.add(p);
            }
            case SphereIncludingPair -> {
                PairTypes.SphereIncludingPair p = new PairTypes.SphereIncludingPair();
                p.A = (Sphere) shapeA;
                p.B = shapeB;
                p.FlipMask = flipMask;
                p.OffsetB = offsetB.copy();
                p.OrientationB = orientationB.copy();
                p.SpeculativeMargin = speculativeMargin;
                p.Continuation = continuation;
                batch.add(p);
            }
            case BoundsTestedPair -> {
                PairTypes.BoundsTestedPair p = new PairTypes.BoundsTestedPair();
                p.A = shapeA;
                p.B = shapeB;
                p.FlipMask = flipMask;
                p.OffsetB = offsetB.copy();
                p.OrientationA = orientationA.copy();
                p.OrientationB = orientationB.copy();
                p.RelativeLinearVelocityA = velocityA.Linear.subtract(velocityB.Linear);
                p.AngularVelocityA = velocityA.Angular.copy();
                p.AngularVelocityB = velocityB.Angular.copy();
                p.MaximumExpansion = maximumExpansion;
                p.SpeculativeMargin = speculativeMargin;
                p.Continuation = continuation;
                batch.add(p);
            }
        }
        if (batch.size() >= reference.BatchSize) {
            typeMatrix.get(reference.TaskIndex).ExecuteBatch(batch, this);
            batch.clear();
        }
    }

    public void AddDirectly(int shapeTypeA, int shapeTypeB, Object shapeA, Object shapeB,
                            Vector3 offsetB, Quaternion orientationA, Quaternion orientationB,
                            BodyVelocity velocityA, BodyVelocity velocityB,
                            float speculativeMargin, float maximumExpansion,
                            CollisionBatcherContinuations.PairContinuation continuation) {
        CollisionTaskRegistry.CollisionTaskReference ref = typeMatrix.GetTaskReference(shapeTypeA, shapeTypeB);
        if (ref.TaskIndex < 0) {
            Callbacks.OnPairCompleted(continuation.PairId(), new ContactManifold.ConvexContactManifold());
            return;
        }
        if (shapeTypeA != ref.ExpectedFirstTypeId) {
            addInternal(ref, -1, shapeB, shapeA, offsetB.negate(), orientationB, orientationA,
                    velocityB, velocityA, speculativeMargin, maximumExpansion, continuation);
        } else {
            addInternal(ref, 0, shapeA, shapeB, offsetB, orientationA, orientationB,
                    velocityA, velocityB, speculativeMargin, maximumExpansion, continuation);
        }
    }

    public void AddDirectly(int shapeTypeA, int shapeTypeB, Object shapeA, Object shapeB,
                            Vector3 offsetB, Quaternion orientationA, Quaternion orientationB,
                            float speculativeMargin, CollisionBatcherContinuations.PairContinuation continuation) {
        AddDirectly(shapeTypeA, shapeTypeB, shapeA, shapeB, offsetB, orientationA, orientationB,
                new BodyVelocity(), new BodyVelocity(), speculativeMargin, 0.0f, continuation);
    }

    public void Add(TypedIndex shapeIndexA, TypedIndex shapeIndexB,
                    Vector3 offsetB, Quaternion orientationA, Quaternion orientationB,
                    BodyVelocity velocityA, BodyVelocity velocityB,
                    float speculativeMargin, float maximumExpansion,
                    CollisionBatcherContinuations.PairContinuation continuation) {
        int typeA = shapeIndexA.Type();
        int typeB = shapeIndexB.Type();
        Object shapeA = Shapes.get(typeA).GetShapeObject(shapeIndexA.Index());
        Object shapeB = Shapes.get(typeB).GetShapeObject(shapeIndexB.Index());
        AddDirectly(typeA, typeB, shapeA, shapeB, offsetB, orientationA, orientationB,
                velocityA, velocityB, speculativeMargin, maximumExpansion, continuation);
    }

    public void Add(TypedIndex shapeIndexA, TypedIndex shapeIndexB,
                    Vector3 offsetB, Quaternion orientationA, Quaternion orientationB,
                    float speculativeMargin, CollisionBatcherContinuations.PairContinuation continuation) {
        Add(shapeIndexA, shapeIndexB, offsetB, orientationA, orientationB,
                new BodyVelocity(), new BodyVelocity(), speculativeMargin, 0.0f, continuation);
    }

    /**
     * Forces any remaining partial batches to execute and disposes the batcher.
     */
    public void Flush() {
        if (batches == null) return;
        for (int i = minimumBatchIndex; i <= maximumBatchIndex; ++i) {
            List<Object> batch = batches[i];
            if (batch != null && !batch.isEmpty()) {
                typeMatrix.get(i).ExecuteBatch(batch, this);
                batch.clear();
            }
        }
        batches = null;
        NonconvexReductions.Dispose(Pool);
        MeshReductions.Dispose(Pool);
        CompoundMeshReductions.Dispose(Pool);
    }

    public void ProcessConvexResult(ContactManifold.ConvexContactManifold manifold,
                                    CollisionBatcherContinuations.PairContinuation continuation) {
        if (continuation.Type() == CollisionBatcherContinuations.CollisionContinuationType.Direct) {
            Callbacks.OnPairCompleted(continuation.PairId(), manifold);
        } else {
            Callbacks.OnChildPairCompleted(continuation.PairId(), continuation.ChildA(), continuation.ChildB(), manifold);
            switch (continuation.Type()) {
                case NonconvexReduction ->
                        NonconvexReductions.ContributeChildToContinuation(continuation, manifold, this);
                case MeshReduction -> MeshReductions.ContributeChildToContinuation(continuation, manifold, this);
                case CompoundMeshReduction ->
                        CompoundMeshReductions.ContributeChildToContinuation(continuation, manifold, this);
                default -> {
                }
            }
        }
    }

    public void ProcessEmptyResult(CollisionBatcherContinuations.PairContinuation continuation) {
        ProcessConvexResult(new ContactManifold.ConvexContactManifold(), continuation);
    }

    public void ProcessUntestedSubpairConvexResult(CollisionBatcherContinuations.PairContinuation continuation) {
        switch (continuation.Type()) {
            case NonconvexReduction -> NonconvexReductions.ContributeUntestedChildToContinuation(continuation, this);
            case MeshReduction -> MeshReductions.ContributeUntestedChildToContinuation(continuation, this);
            case CompoundMeshReduction ->
                    CompoundMeshReductions.ContributeUntestedChildToContinuation(continuation, this);
            default -> {
            }
        }
    }
}
