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

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.RigidPoseWide;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Defines a widely vectorized SIMD bundle representation of a shape ({@code IShapeWide<TShape>}).
 */
public interface IShapeWide<TShape extends IShape> {

    /**
     * Gets whether this type supports accessing its memory by lane offsets.
     */
    boolean AllowOffsetMemoryAccess();

    /**
     * Places the specified scalar shape into slot 0 of this wide bundle.
     */
    void WriteFirst(TShape source);

    /**
     * Places the specified scalar shape into lane {@code index} of this wide bundle.
     */
    void WriteSlot(int index, TShape source);

    /**
     * Broadcasts a scalar shape into every lane of this wide bundle.
     */
    void Broadcast(TShape shape);

    /**
     * Computes the bounds of all shapes in the bundle.
     *
     * @param orientations            Orientations of the shapes in the bundle.
     * @param countInBundle           Number of active lanes in the bundle.
     * @param maximumRadius           Single-element array receiving the wide maximum radius.
     * @param maximumAngularExpansion Single-element array receiving the wide maximum angular expansion.
     * @param min                     Output minimum bounds.
     * @param max                     Output maximum bounds.
     */
    void GetBounds(QuaternionWide orientations, int countInBundle, FloatVector[] maximumRadius, FloatVector[] maximumAngularExpansion, Vector3Wide min, Vector3Wide max);

    /**
     * Lower bound on the number of rays to execute in wide SIMD before falling back to scalar.
     */
    int MinimumWideRayCount();

    /**
     * Tests a wide ray bundle against the shape bundle.
     *
     * @param poses       Poses of the shape bundle.
     * @param rayWide     Wide ray bundle.
     * @param intersected Single-element array receiving the hit lane mask ({@code -1} = hit, {@code 0} = miss).
     * @param t           Single-element array receiving the parametric hit distances.
     * @param normal      Output wide surface normals.
     */
    void RayTest(RigidPoseWide poses, RayWide rayWide, IntVector[] intersected, FloatVector[] t, Vector3Wide normal);
}
