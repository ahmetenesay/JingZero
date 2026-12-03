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
 * Subtask-generating collision task handling compound-compound, compound-mesh, and mesh-mesh pairs.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/CompoundPairCollisionTask.cs}</p>
 */
public final class CompoundPairCollisionTask extends CollisionTaskRegistry.CollisionTask {
    private final boolean isMeshA;
    private final boolean isMeshB;

    private CompoundPairCollisionTask(int typeA, int typeB, boolean isMeshA, boolean isMeshB) {
        this.BatchSize = 16;
        this.ShapeTypeIndexA = typeA;
        this.ShapeTypeIndexB = typeB;
        this.SubtaskGenerator = true;
        this.PairType = CollisionTaskRegistry.CollisionTaskPairType.BoundsTestedPair;
        this.isMeshA = isMeshA;
        this.isMeshB = isMeshB;
    }

    public static CompoundPairCollisionTask create(int typeA, int typeB, boolean isMeshA, boolean isMeshB) {
        return new CompoundPairCollisionTask(typeA, typeB, isMeshA, isMeshB);
    }

    @Override
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void ExecuteBatch(
            List<Object> batch, CollisionBatcher<TCallbacks> batcher) {
        CompoundPairOverlaps overlaps = isMeshA
                ? MeshPairOverlapFinder.FindLocalOverlaps(batch, batcher.Pool, batcher.Shapes, batcher.Dt)
                : CompoundPairOverlapFinder.FindLocalOverlaps(batch, batcher.Pool, batcher.Shapes, batcher.Dt);

        int[] contIdxOut = new int[1];
        RigidPose[] childPoseAOut = new RigidPose[1];
        int[] childTypeAOut = new int[1];
        Object[] childShapeAOut = new Object[1];
        RigidPose[] childPoseBOut = new RigidPose[1];
        int[] childTypeBOut = new int[1];
        Object[] childShapeBOut = new Object[1];

        for (int pairIndex = 0; pairIndex < batch.size(); ++pairIndex) {
            CompoundPairOverlaps.PairEntry entry = overlaps.Pairs()[pairIndex];
            PairTypes.BoundsTestedPair pair = (PairTypes.BoundsTestedPair) batch.get(pairIndex);
            int totalOverlaps = 0;
            for (ConvexCompoundTaskOverlaps.ChildOverlapsCollection col : entry.ChildOverlaps) {
                totalOverlaps += col.Count;
            }
            totalOverlaps = Math.min(totalOverlaps, CollisionBatcherContinuations.PairContinuation.ExclusiveMaximumChildIndex);
            if (totalOverlaps > 0) {
                NonconvexReduction ncCont = null;
                CompoundMeshReduction cmCont = null;
                CollisionBatcherContinuations.CollisionContinuationType contType;
                if (isMeshB) {
                    cmCont = CompoundMeshContinuations.INSTANCE.CreateContinuation(batcher, totalOverlaps, entry.ChildOverlaps, entry.ChildQueries, pair, contIdxOut);
                    contType = CompoundMeshContinuations.INSTANCE.CollisionContinuationType();
                } else {
                    ncCont = CompoundPairContinuations.INSTANCE.CreateContinuation(batcher, totalOverlaps, contIdxOut);
                    contType = CompoundPairContinuations.INSTANCE.CollisionContinuationType();
                }
                int continuationIndex = contIdxOut[0];
                int nextChildIdx = 0;

                outerChildLoop:
                for (ConvexCompoundTaskOverlaps.ChildOverlapsCollection col : entry.ChildOverlaps) {
                    if (col.Count == 0) continue;
                    if (isMeshA) {
                        MeshPairContinuations.INSTANCE.GetChildAData(batcher, pair, col.ChildIndex, childPoseAOut, childTypeAOut, childShapeAOut);
                    } else {
                        CompoundPairContinuations.INSTANCE.GetChildAData(batcher, pair, col.ChildIndex, childPoseAOut, childTypeAOut, childShapeAOut);
                    }
                    for (int k = 0; k < col.Count; ++k) {
                        int origB = col.Overlaps[k];
                        int childA = pair.FlipMask < 0 ? origB : col.ChildIndex;
                        int childB = pair.FlipMask < 0 ? col.ChildIndex : origB;
                        int contChildIdx = nextChildIdx++;
                        if (contChildIdx >= totalOverlaps)
                            break outerChildLoop;

                        CollisionBatcherContinuations.PairContinuation subCont = new CollisionBatcherContinuations.PairContinuation(
                                pair.Continuation.PairId(), childA, childB, contType, continuationIndex, contChildIdx);
                        if (batcher.Callbacks.AllowCollisionTesting(pair.Continuation.PairId(), childA, childB)) {
                            if (isMeshB) {
                                CompoundMeshContinuations.INSTANCE.ConfigureContinuationChild(batcher, cmCont, contChildIdx, pair,
                                        col.ChildIndex, origB, childPoseAOut[0], childPoseBOut, childTypeBOut, childShapeBOut);
                            } else {
                                CompoundPairContinuations.INSTANCE.ConfigureContinuationChild(batcher, ncCont, contChildIdx, pair,
                                        col.ChildIndex, origB, childPoseAOut[0], childPoseBOut, childTypeBOut, childShapeBOut);
                            }
                            Vector3 aToB = pair.OffsetB.add(childPoseBOut[0].Position).subtract(childPoseAOut[0].Position);
                            if (pair.FlipMask < 0) {
                                batcher.AddDirectly(childTypeBOut[0], childTypeAOut[0], childShapeBOut[0], childShapeAOut[0],
                                        aToB.negate(), childPoseBOut[0].Orientation, childPoseAOut[0].Orientation, pair.SpeculativeMargin, subCont);
                            } else {
                                batcher.AddDirectly(childTypeAOut[0], childTypeBOut[0], childShapeAOut[0], childShapeBOut[0],
                                        aToB, childPoseAOut[0].Orientation, childPoseBOut[0].Orientation, pair.SpeculativeMargin, subCont);
                            }
                        } else {
                            batcher.ProcessUntestedSubpairConvexResult(subCont);
                        }
                    }
                }
            } else {
                batcher.ProcessEmptyResult(pair.Continuation);
            }
        }
        overlaps.Dispose(batcher.Pool);
    }
}
