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
package net.chiretallyn.bepu.physics;

import net.chiretallyn.bepu.physics.collidables.CollidableReference;
import net.chiretallyn.bepu.physics.trees.RayData;
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Defines a type capable of filtering ray test candidates and handling ray hit results.
 */
public interface IRayHitHandler {

    /**
     * Checks whether a collidable identified by the acceleration structure should be tested against a ray.
     */
    boolean AllowTest(CollidableReference collidable);

    /**
     * Checks whether the child of a collidable should be tested against a ray.
     */
    boolean AllowTest(CollidableReference collidable, int childIndex);

    /**
     * Called when a ray impact has been found.
     */
    void OnRayHit(RayData ray, float[] maximumT, float t, Vector3 normal, CollidableReference collidable, int childIndex);
}
