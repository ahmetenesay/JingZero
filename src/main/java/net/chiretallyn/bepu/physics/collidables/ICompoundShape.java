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

import net.chiretallyn.bepu.physics.BodyVelocity;
import net.chiretallyn.bepu.physics.IShapeRayHitHandler;
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.IBoundsQueryableCompound;
import net.chiretallyn.bepu.physics.trees.RayData;
import net.chiretallyn.bepu.physics.trees.RaySource;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Defines a compound shape type that has children of potentially different types.
 */
public interface ICompoundShape extends IDisposableShape, IBoundsQueryableCompound {

    /**
     * Computes the bounding box of a compound shape.
     */
    void ComputeBounds(Quaternion orientation, Shapes shapeBatches, Vector3 min, Vector3 max);

    /**
     * Submits child shapes to a bounding box batcher for vectorized bounds calculation.
     */
    void AddChildBoundsToBatcher(BoundingBoxBatcher batcher, RigidPose pose, BodyVelocity velocity, int bodyIndex);

    /**
     * Tests a ray against the compound shape.
     */
    <TRayHitHandler extends IShapeRayHitHandler> void RayTest(RigidPose pose, RayData ray, float[] maximumT, Shapes shapeBatches, BufferPool pool, TRayHitHandler hitHandler);

    /**
     * Tests multiple rays against the compound shape.
     */
    <TRayHitHandler extends IShapeRayHitHandler> void RayTest(RigidPose pose, RaySource rays, Shapes shapeBatches, BufferPool pool, TRayHitHandler hitHandler);

    /**
     * Gets the number of children in the compound shape.
     */
    int ChildCount();

    /**
     * Gets a child from the compound by index.
     */
    CompoundChild GetChild(int compoundChildIndex);
}
