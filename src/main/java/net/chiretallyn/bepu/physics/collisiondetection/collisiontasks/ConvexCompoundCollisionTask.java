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
package net.chiretallyn.bepu.physics.collisiondetection.collisiontasks;

import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.collisiondetection.*;
import net.chiretallyn.bepu.utilities.Vector3;

import java.util.List;

/**
 * Subtask-generating collision task handling convex-vs-compound and convex-vs-mesh pairs.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/ConvexCompoundCollisionTask.cs}</p>
 */
public final class ConvexCompoundCollisionTask extends CollisionTaskRegistry.CollisionTask {
    private final boolean isHomogeneousMesh;

    private ConvexCompoundCollisionTask(int convexTypeId, int compoundTypeId, boolean isHomogeneousMesh) {
        this.BatchSize = 16;
        this.ShapeTypeIndexA = convexTypeId;
        this.ShapeTypeIndexB = compoundTypeId;
        this.SubtaskGenerator = true;
        this.PairType = CollisionTaskRegistry.CollisionTaskPairType.BoundsTestedPair;
        this.isHomogeneousMesh = isHomogeneousMesh;
    }

    public static ConvexCompoundCollisionTask create(int convexTypeId, int compoundTypeId, boolean isHomogeneousMesh) {
        return new ConvexCompoundCollisionTask(convexTypeId, compoundTypeId, isHomogeneousMesh);
    }

    @Override
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void ExecuteBatch(
            List<Object> batch, CollisionBatcher<TCallbacks> batcher) {
        ConvexCompoundTaskOverlaps overlaps = ConvexCompoundOverlapFinder.FindLocalOverlaps(batch, batcher.Pool, batcher.Shapes, batcher.Dt);
        int[] contIdxOut = new int[1];
        RigidPose[] childPoseBOut = new RigidPose[1];
        int[] childTypeBOut = new int[1];
        Object[] childShapeBOut = new Object[1];

        for (int i = 0; i < batch.size(); ++i) {
            ConvexCompoundTaskOverlaps.ChildOverlapsCollection pairOverlaps = overlaps.GetOverlapsForPair(i);
            OverlapQueryForPair pairQuery = overlaps.GetQueryForPair(i);
            PairTypes.BoundsTestedPair pair = (PairTypes.BoundsTestedPair) batch.get(i);
            int overlapCount = Math.min(pairOverlaps.Count, CollisionBatcherContinuations.PairContinuation.ExclusiveMaximumChildIndex - 1);
            if (overlapCount > 0) {
                NonconvexReduction ncCont = null;
                MeshReduction meshCont = null;
                CollisionBatcherContinuations.CollisionContinuationType contType;
                if (isHomogeneousMesh) {
                    meshCont = ConvexMeshContinuations.INSTANCE.CreateContinuation(batcher, overlapCount, pair, pairQuery, contIdxOut);
                    contType = ConvexMeshContinuations.INSTANCE.CollisionContinuationType();
                } else {
                    ncCont = ConvexCompoundContinuations.INSTANCE.CreateContinuation(batcher, overlapCount, pair, pairQuery, contIdxOut);
                    contType = ConvexCompoundContinuations.INSTANCE.CollisionContinuationType();
                }
                int continuationIndex = contIdxOut[0];
                for (int j = 0; j < overlapCount; ++j) {
                    int childIndex = pairOverlaps.Overlaps[j];
                    int childA = pair.FlipMask < 0 ? childIndex : 0;
                    int childB = pair.FlipMask < 0 ? 0 : childIndex;
                    CollisionBatcherContinuations.PairContinuation subCont = new CollisionBatcherContinuations.PairContinuation(
                            pair.Continuation.PairId(), childA, childB, contType, continuationIndex, j);
                    if (batcher.Callbacks.AllowCollisionTesting(pair.Continuation.PairId(), childA, childB)) {
                        if (isHomogeneousMesh) {
                            ConvexMeshContinuations.INSTANCE.ConfigureContinuationChild(batcher, meshCont, j, pair, ShapeTypeIndexA, childIndex,
                                    childPoseBOut, childTypeBOut, childShapeBOut);
                        } else {
                            ConvexCompoundContinuations.INSTANCE.ConfigureContinuationChild(batcher, ncCont, j, pair, ShapeTypeIndexA, childIndex,
                                    childPoseBOut, childTypeBOut, childShapeBOut);
                        }
                        Vector3 convexToChild = childPoseBOut[0].Position.add(pair.OffsetB);
                        if (pair.FlipMask < 0) {
                            batcher.AddDirectly(childTypeBOut[0], ShapeTypeIndexA, childShapeBOut[0], pair.A,
                                    convexToChild.negate(), childPoseBOut[0].Orientation, pair.OrientationA, pair.SpeculativeMargin, subCont);
                        } else {
                            batcher.AddDirectly(ShapeTypeIndexA, childTypeBOut[0], pair.A, childShapeBOut[0],
                                    convexToChild, pair.OrientationA, childPoseBOut[0].Orientation, pair.SpeculativeMargin, subCont);
                        }
                    } else {
                        batcher.ProcessUntestedSubpairConvexResult(subCont);
                    }
                }
            } else {
                batcher.ProcessEmptyResult(pair.Continuation);
            }
        }
        overlaps.Dispose(batcher.Pool);
    }
}
