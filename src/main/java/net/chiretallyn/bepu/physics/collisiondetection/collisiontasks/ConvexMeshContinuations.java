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
import net.chiretallyn.bepu.physics.collidables.IHomogeneousCompoundShape;
import net.chiretallyn.bepu.physics.collidables.Triangle;
import net.chiretallyn.bepu.physics.collisiondetection.*;
import net.chiretallyn.bepu.utilities.BoundingBox;
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Continuation handler for convex-vs-mesh pairs producing {@link MeshReduction} continuations.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/ConvexMeshContinuations.cs}</p>
 */
public final class ConvexMeshContinuations {
    public static final ConvexMeshContinuations INSTANCE = new ConvexMeshContinuations();

    public CollisionBatcherContinuations.CollisionContinuationType CollisionContinuationType() {
        return CollisionBatcherContinuations.CollisionContinuationType.MeshReduction;
    }

    @SuppressWarnings("unchecked")
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> MeshReduction CreateContinuation(
            CollisionBatcher<TCallbacks> batcher, int childCount, PairTypes.BoundsTestedPair pair,
            OverlapQueryForPair queryForPair, int[] continuationIndexOut) {
        MeshReduction cont = batcher.MeshReductions.CreateContinuation(childCount, batcher.Pool, continuationIndexOut);
        cont.Triangles = new Triangle[childCount];
        cont.MeshOrientation = pair.OrientationB.copy();
        cont.QueryBounds = new BoundingBox(queryForPair.Min, queryForPair.Max);
        cont.RequiresFlip = pair.FlipMask == 0;
        cont.Mesh = (IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide>) pair.B;
        return cont;
    }

    @SuppressWarnings("unchecked")
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void ConfigureContinuationChild(
            CollisionBatcher<TCallbacks> batcher, MeshReduction continuation, int continuationChildIndex,
            PairTypes.BoundsTestedPair pair, int shapeTypeA, int childIndex,
            RigidPose[] childPoseBOut, int[] childTypeBOut, Object[] childShapeDataBOut) {
        IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide> mesh =
                (IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide>) pair.B;
        Triangle tri = mesh.GetLocalChild(childIndex);
        continuation.Triangles[continuationChildIndex] = tri;
        childPoseBOut[0] = new RigidPose(Vector3.Zero(), pair.OrientationB);
        childTypeBOut[0] = Triangle.Id;
        childShapeDataBOut[0] = tri;

        NonconvexReduction.NonconvexReductionChild child = continuation.Inner.Children[continuationChildIndex];
        child.OffsetA = Vector3.Zero();
        child.OffsetB = Vector3.Zero();
        if (pair.FlipMask < 0) {
            child.ChildIndexA = childIndex;
            child.ChildIndexB = 0;
        } else {
            child.ChildIndexA = 0;
            child.ChildIndexB = childIndex;
        }
    }
}
