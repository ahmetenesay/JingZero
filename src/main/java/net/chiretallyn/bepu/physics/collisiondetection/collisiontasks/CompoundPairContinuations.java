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
import net.chiretallyn.bepu.physics.collidables.Compound;
import net.chiretallyn.bepu.physics.collidables.CompoundChild;
import net.chiretallyn.bepu.physics.collidables.ICompoundShape;
import net.chiretallyn.bepu.physics.collisiondetection.*;

/**
 * Continuation handler for compound-vs-compound pairs producing {@link NonconvexReduction} continuations.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/CompoundPairContinuations.cs}</p>
 */
public final class CompoundPairContinuations {
    public static final CompoundPairContinuations INSTANCE = new CompoundPairContinuations();

    public CollisionBatcherContinuations.CollisionContinuationType CollisionContinuationType() {
        return CollisionBatcherContinuations.CollisionContinuationType.NonconvexReduction;
    }

    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> NonconvexReduction CreateContinuation(
            CollisionBatcher<TCallbacks> batcher, int totalChildCount, int[] continuationIndexOut) {
        return batcher.NonconvexReductions.CreateContinuation(totalChildCount, batcher.Pool, continuationIndexOut);
    }

    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void GetChildAData(
            CollisionBatcher<TCallbacks> batcher, PairTypes.BoundsTestedPair pair, int childIndexA,
            RigidPose[] childPoseAOut, int[] childTypeAOut, Object[] childShapeAOut) {
        ICompoundShape compoundA = (ICompoundShape) pair.A;
        CompoundChild cA = compoundA.GetChild(childIndexA);
        childPoseAOut[0] = Compound.GetRotatedChildPose(cA.LocalPose, pair.OrientationA);
        childTypeAOut[0] = cA.ShapeIndex.Type();
        childShapeAOut[0] = batcher.Shapes.get(cA.ShapeIndex.Type()).GetShapeObject(cA.ShapeIndex.Index());
    }

    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void ConfigureContinuationChild(
            CollisionBatcher<TCallbacks> batcher, NonconvexReduction continuation, int continuationChildIndex,
            PairTypes.BoundsTestedPair pair, int childIndexA, int childIndexB, RigidPose childPoseA,
            RigidPose[] childPoseBOut, int[] childTypeBOut, Object[] childShapeBOut) {
        ICompoundShape compoundB = (ICompoundShape) pair.B;
        CompoundChild cB = compoundB.GetChild(childIndexB);
        RigidPose poseB = Compound.GetRotatedChildPose(cB.LocalPose, pair.OrientationB);
        childPoseBOut[0] = poseB;
        childTypeBOut[0] = cB.ShapeIndex.Type();
        childShapeBOut[0] = batcher.Shapes.get(cB.ShapeIndex.Type()).GetShapeObject(cB.ShapeIndex.Index());

        NonconvexReduction.NonconvexReductionChild child = continuation.Children[continuationChildIndex];
        if (pair.FlipMask < 0) {
            child.OffsetA = poseB.Position.copy();
            child.OffsetB = childPoseA.Position.copy();
            child.ChildIndexA = childIndexB;
            child.ChildIndexB = childIndexA;
        } else {
            child.OffsetA = childPoseA.Position.copy();
            child.OffsetB = poseB.Position.copy();
            child.ChildIndexA = childIndexA;
            child.ChildIndexB = childIndexB;
        }
    }
}
