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
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Continuation handler for mesh-vs-mesh pairs producing {@link CompoundMeshReduction} continuations.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/MeshPairContinuations.cs}</p>
 */
public final class MeshPairContinuations {
    public static final MeshPairContinuations INSTANCE = new MeshPairContinuations();

    @SuppressWarnings("unchecked")
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void GetChildAData(
            CollisionBatcher<TCallbacks> batcher, PairTypes.BoundsTestedPair pair, int childIndexA,
            RigidPose[] childPoseAOut, int[] childTypeAOut, Object[] childShapeAOut) {
        IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide> meshA =
                (IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide>) pair.A;
        childPoseAOut[0] = new RigidPose(Vector3.Zero(), pair.OrientationA);
        childTypeAOut[0] = Triangle.Id;
        childShapeAOut[0] = meshA.GetLocalChild(childIndexA);
    }
}
