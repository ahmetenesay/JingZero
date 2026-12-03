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
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Continuation handler for convex-vs-compound pairs producing {@link NonconvexReduction} continuations.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/ConvexCompoundContinuations.cs}</p>
 */
public final class ConvexCompoundContinuations {
    public static final ConvexCompoundContinuations INSTANCE = new ConvexCompoundContinuations();

    public CollisionBatcherContinuations.CollisionContinuationType CollisionContinuationType() {
        return CollisionBatcherContinuations.CollisionContinuationType.NonconvexReduction;
    }

    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> NonconvexReduction CreateContinuation(
            CollisionBatcher<TCallbacks> batcher, int childCount, PairTypes.BoundsTestedPair pair,
            OverlapQueryForPair queryForPair, int[] continuationIndexOut) {
        return batcher.NonconvexReductions.CreateContinuation(childCount, batcher.Pool, continuationIndexOut);
    }

    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void ConfigureContinuationChild(
            CollisionBatcher<TCallbacks> batcher, NonconvexReduction continuation, int continuationChildIndex,
            PairTypes.BoundsTestedPair pair, int shapeTypeA, int childIndex,
            RigidPose[] childPoseBOut, int[] childTypeBOut, Object[] childShapeDataBOut) {
        ICompoundShape compound = (ICompoundShape) pair.B;
        CompoundChild compoundChild = compound.GetChild(childIndex);
        RigidPose childPoseB = Compound.GetRotatedChildPose(compoundChild.LocalPose, pair.OrientationB);
        childPoseBOut[0] = childPoseB;
        childTypeBOut[0] = compoundChild.ShapeIndex.Type();
        childShapeDataBOut[0] = batcher.Shapes.get(compoundChild.ShapeIndex.Type()).GetShapeObject(compoundChild.ShapeIndex.Index());

        NonconvexReduction.NonconvexReductionChild child = continuation.Children[continuationChildIndex];
        if (pair.FlipMask < 0) {
            child.OffsetA = childPoseB.Position.copy();
            child.OffsetB = Vector3.Zero();
            child.ChildIndexA = childIndex;
            child.ChildIndexB = 0;
        } else {
            child.OffsetA = Vector3.Zero();
            child.OffsetB = childPoseB.Position.copy();
            child.ChildIndexA = 0;
            child.ChildIndexB = childIndex;
        }
    }
}
