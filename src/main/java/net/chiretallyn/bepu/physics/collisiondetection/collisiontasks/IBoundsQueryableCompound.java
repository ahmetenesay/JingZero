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

import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.utilities.IForEachRef.IBreakableForEach;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Defines a compound or mesh shape whose children can be queried by local-space bounding boxes or sweeps.
 */
public interface IBoundsQueryableCompound {

    /**
     * Finds local overlaps for a batch of pairs.
     */
    <TOverlaps extends ICollisionTaskOverlaps<TSubpairOverlaps>, TSubpairOverlaps extends ICollisionTaskSubpairOverlaps>
    void FindLocalOverlaps(OverlapQueryForPair[] pairs, int pairCount, BufferPool pool, Shapes shapes, TOverlaps overlaps);

    /**
     * Finds local overlaps for a swept AABB.
     */
    <TOverlaps extends ICollisionTaskSubpairOverlaps>
    void FindLocalOverlaps(Vector3 min, Vector3 max, Vector3 sweep, float maximumT, BufferPool pool, Shapes shapes, TOverlaps overlaps);

    /**
     * Finds the indices of all children whose local-space bounding boxes overlap the given local-space AABB.
     */
    <TEnumerator extends IBreakableForEach<Integer>>
    void FindLocalOverlaps(Vector3 min, Vector3 max, BufferPool pool, Shapes shapes, TEnumerator enumerator);
}
