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

import net.chiretallyn.bepu.physics.trees.RayData;
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Callback interface for handling ray hits against individual shapes (and their children).
 */
public interface IShapeRayHitHandler {

    /**
     * Checks whether the child of a collidable should be tested against a ray.
     */
    boolean AllowTest(int childIndex);

    /**
     * Called when a ray impact has been found.
     *
     * @param ray        Information about the ray associated with this hit.
     * @param maximumT   Single-element float array holding the mutable maximum parametric ray distance.
     * @param t          Distance along the ray to the impact in units of ray direction length.
     * @param normal     Surface normal at the hit location.
     * @param childIndex Index of the hit child (0 for convex shapes).
     */
    void OnRayHit(RayData ray, float[] maximumT, float t, Vector3 normal, int childIndex);
}
