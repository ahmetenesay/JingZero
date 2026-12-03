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
package net.chiretallyn.bepu.physics.collidables;

import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Defines functions available on all convex shapes. Convex shapes have no hollowed out regions;
 * any line passing through a convex shape will never enter and exit more than once.
 */
public interface IConvexShape extends IShape {

    /**
     * Computes the bounding box of a shape given an orientation.
     *
     * @param orientation Orientation of the shape to use when computing the bounding box.
     * @param min         Output minimum corner of the bounding box.
     * @param max         Output maximum corner of the bounding box.
     */
    void ComputeBounds(Quaternion orientation, Vector3 min, Vector3 max);

    /**
     * Computes information about how the bounding box should be expanded in response to angular velocity.
     *
     * @param maximumRadius           Single-element float array receiving the maximum radius.
     * @param maximumAngularExpansion Single-element float array receiving the maximum angular expansion.
     */
    void ComputeAngularExpansionData(float[] maximumRadius, float[] maximumAngularExpansion);

    /**
     * Convenience overload writing {@code [maximumRadius, maximumAngularExpansion]} into a 2-element array.
     */
    default void ComputeAngularExpansionData(float[] radiusAndExpansionOut) {
        float[] r = new float[1];
        float[] e = new float[1];
        ComputeAngularExpansionData(r, e);
        radiusAndExpansionOut[0] = r[0];
        radiusAndExpansionOut[1] = e[0];
    }

    /**
     * Computes the inertia for a body given a mass.
     *
     * @param mass Mass to use to compute the body's inertia.
     * @return Inertia for the body (inverse mass and inverse inertia tensor).
     */
    BodyInertia ComputeInertia(float mass);

    /**
     * Tests a ray against the shape.
     *
     * @param pose      Pose of the shape during the ray test.
     * @param origin    Origin of the ray to test against the shape.
     * @param direction Direction of the ray to test against the shape.
     * @param t         Single-element float array receiving the hit distance along direction.
     * @param normal    Output vector receiving the surface normal at the impact location.
     * @return True if the ray intersected the shape, false otherwise.
     */
    boolean RayTest(RigidPose pose, Vector3 origin, Vector3 direction, float[] t, Vector3 normal);
}
