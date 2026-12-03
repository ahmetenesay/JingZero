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

import net.chiretallyn.bepu.physics.IShapeRayHitHandler;
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.IBoundsQueryableCompound;
import net.chiretallyn.bepu.physics.trees.RayData;
import net.chiretallyn.bepu.physics.trees.RaySource;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Defines a compound shape type that has children of only one type (e.g. {@link Mesh}).
 */
public interface IHomogeneousCompoundShape<TChildShape extends IConvexShape, TChildShapeWide extends IShapeWide<TChildShape>>
        extends IDisposableShape, IBoundsQueryableCompound {

    /**
     * Computes the bounding box of a homogeneous compound shape.
     */
    void ComputeBounds(Quaternion orientation, Vector3 min, Vector3 max);

    /**
     * Tests a single ray against the shape.
     */
    <TRayHitHandler extends IShapeRayHitHandler> void RayTest(RigidPose pose, RayData ray, float[] maximumT, BufferPool pool, TRayHitHandler hitHandler);

    /**
     * Tests a batch of rays against the shape.
     */
    <TRayHitHandler extends IShapeRayHitHandler> void RayTest(RigidPose pose, RaySource rays, BufferPool pool, TRayHitHandler hitHandler);

    /**
     * Gets the number of children in the compound shape.
     */
    int ChildCount();

    /**
     * Gets a child shape as it appears in the compound's local space.
     */
    void GetLocalChild(int childIndex, TChildShape childData);

    /**
     * Convenience overload returning a new local child shape instance.
     */
    default TChildShape GetLocalChild(int childIndex) {
        throw new UnsupportedOperationException("GetLocalChild(int) not overridden");
    }

    /**
     * Gets a child shape centered at its own local origin and its pose in compound local space.
     */
    void GetPosedLocalChild(int childIndex, TChildShape childData, RigidPose childPose);

    /**
     * Writes a child shape into slot 0 of {@code childData}.
     */
    void GetLocalChild(int childIndex, TChildShapeWide childData);

    /**
     * Writes a child shape into slot {@code slotIndex} of {@code childData}.
     */
    default void GetLocalChild(int childIndex, int slotIndex, TChildShapeWide childData) {
        GetLocalChild(childIndex, childData);
    }
}
