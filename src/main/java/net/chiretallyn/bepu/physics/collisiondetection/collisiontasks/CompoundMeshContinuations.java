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
import net.chiretallyn.bepu.physics.collidables.*;
import net.chiretallyn.bepu.physics.collisiondetection.*;
import net.chiretallyn.bepu.utilities.BoundingBox;
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Continuation handler for compound-vs-mesh pairs producing {@link CompoundMeshReduction} continuations.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/CompoundMeshContinuations.cs}</p>
 */
public final class CompoundMeshContinuations {
    public static final CompoundMeshContinuations INSTANCE = new CompoundMeshContinuations();

    public CollisionBatcherContinuations.CollisionContinuationType CollisionContinuationType() {
        return CollisionBatcherContinuations.CollisionContinuationType.CompoundMeshReduction;
    }

    @SuppressWarnings("unchecked")
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> CompoundMeshReduction CreateContinuation(
            CollisionBatcher<TCallbacks> batcher, int totalChildCount,
            ConvexCompoundTaskOverlaps.ChildOverlapsCollection[] pairOverlaps,
            OverlapQueryForPair[] pairQueries, PairTypes.BoundsTestedPair pair, int[] continuationIndexOut) {
        CompoundMeshReduction cont = batcher.CompoundMeshReductions.CreateContinuation(totalChildCount, batcher.Pool, continuationIndexOut);
        cont.RegionCount = pairOverlaps.length;
        cont.RegionStarts = new int[pairOverlaps.length];
        cont.RegionCounts = new int[pairOverlaps.length];
        cont.QueryBounds = new BoundingBox[pairOverlaps.length];
        cont.Triangles = new Triangle[totalChildCount];
        int running = 0;
        for (int i = 0; i < pairOverlaps.length; ++i) {
            cont.RegionStarts[i] = running;
            cont.RegionCounts[i] = pairOverlaps[i].Count;
            cont.QueryBounds[i] = new BoundingBox(pairQueries[i].Min, pairQueries[i].Max);
            running += pairOverlaps[i].Count;
        }
        cont.MeshOrientation = pair.OrientationB.copy();
        cont.RequiresFlip = pair.FlipMask == 0;
        cont.Mesh = (IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide>) pair.B;
        return cont;
    }

    @SuppressWarnings("unchecked")
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void ConfigureContinuationChild(
            CollisionBatcher<TCallbacks> batcher, CompoundMeshReduction continuation, int continuationChildIndex,
            PairTypes.BoundsTestedPair pair, int childIndexA, int childIndexB, RigidPose childPoseA,
            RigidPose[] childPoseBOut, int[] childTypeBOut, Object[] childShapeBOut) {
        IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide> mesh =
                (IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide>) pair.B;
        Triangle tri = mesh.GetLocalChild(childIndexB);
        continuation.Triangles[continuationChildIndex] = tri;
        childPoseBOut[0] = new RigidPose(Vector3.Zero(), pair.OrientationB);
        childTypeBOut[0] = Triangle.Id;
        childShapeBOut[0] = tri;

        NonconvexReduction.NonconvexReductionChild child = continuation.Inner.Children[continuationChildIndex];
        if (pair.FlipMask < 0) {
            child.OffsetA = Vector3.Zero();
            child.OffsetB = childPoseA.Position.copy();
            child.ChildIndexA = childIndexB;
            child.ChildIndexB = childIndexA;
        } else {
            child.OffsetA = childPoseA.Position.copy();
            child.OffsetB = Vector3.Zero();
            child.ChildIndexA = childIndexA;
            child.ChildIndexB = childIndexB;
        }
    }
}
