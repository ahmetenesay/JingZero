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

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.collidables.IConvexShape;
import net.chiretallyn.bepu.physics.collidables.IShapeWide;
import net.chiretallyn.bepu.utilities.Matrix3x3Wide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Computes extreme support points in wide SIMD for convex shapes (used by GJK/MPR/DepthRefiner).
 */
public interface ISupportFinder<TShape extends IConvexShape, TShapeWide extends IShapeWide<TShape>> {

    /**
     * Gets whether the support finder is sampling a shape with a spherical margin applied after solving the core shape.
     */
    boolean HasMargin();

    /**
     * Margin associated with the shape according to this support finder.
     */
    FloatVector GetMargin(TShapeWide shape);

    /**
     * Computes extreme support points in the shape's local space.
     */
    void ComputeLocalSupport(TShapeWide shape, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support);

    /**
     * Computes extreme support points in world/rotated space given {@code orientation}.
     */
    void ComputeSupport(TShapeWide shape, Matrix3x3Wide orientation, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support);
}
