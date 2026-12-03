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

import net.chiretallyn.bepu.physics.Simulation;
import net.chiretallyn.bepu.physics.collidables.CollidableReference;

/**
 * Defines handlers for narrow phase events.
 * <p>Source: {@code BepuPhysics/CollisionDetection/INarrowPhaseCallbacks.cs}</p>
 */
public interface INarrowPhaseCallbacks {
    /**
     * Performs any required initialization logic after the Simulation instance has been constructed.
     *
     * @param simulation Simulation that owns these callbacks.
     */
    void Initialize(Simulation simulation);

    /**
     * Chooses whether to allow contact generation to proceed for two overlapping collidables.
     *
     * @param workerIndex       Index of the worker that identified the overlap.
     * @param a                 Reference to the first collidable in the pair.
     * @param b                 Reference to the second collidable in the pair.
     * @param speculativeMargin Single-element in/out array for the speculative margin used by the pair.
     * @return True if collision detection should proceed, false otherwise.
     */
    boolean AllowContactGeneration(int workerIndex, CollidableReference a, CollidableReference b, float[] speculativeMargin);

    /**
     * Provides a notification that a manifold has been created for a pair. Offers an opportunity to change the manifold's details.
     *
     * @param workerIndex  Index of the worker thread that created this manifold.
     * @param pair         Pair of collidables that the manifold was detected between.
     * @param manifold     Set of contacts detected between the collidables.
     * @param pairMaterial Output material properties of the manifold.
     * @return True if a constraint should be created for the manifold, false otherwise.
     */
    boolean ConfigureContactManifold(int workerIndex, CollidablePair pair, ContactManifold.IContactManifold manifold, PairMaterialProperties pairMaterial);

    /**
     * Chooses whether to allow contact generation to proceed for the children of two overlapping collidables in a compound-including pair.
     */
    boolean AllowContactGeneration(int workerIndex, CollidablePair pair, int childIndexA, int childIndexB);

    /**
     * Provides a notification that a manifold has been created between the children of two collidables in a compound-including pair.
     */
    boolean ConfigureContactManifold(int workerIndex, CollidablePair pair, int childIndexA, int childIndexB, ContactManifold.ConvexContactManifold manifold);

    /**
     * Releases any resources held by the callbacks. Called by the owning narrow phase when it is being disposed.
     */
    void Dispose();
}
