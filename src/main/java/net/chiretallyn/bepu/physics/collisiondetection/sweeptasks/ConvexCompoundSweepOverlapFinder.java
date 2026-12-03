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
package net.chiretallyn.bepu.physics.collisiondetection.sweeptasks;

import net.chiretallyn.bepu.physics.BodyVelocity;
import net.chiretallyn.bepu.physics.BoundingBoxHelpers;
import net.chiretallyn.bepu.physics.collidables.IConvexShape;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.ConvexCompoundTaskOverlaps;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.IBoundsQueryableCompound;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Overlap finder for swept queries of a convex shape against a bounds-queryable compound or mesh.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/ConvexCompoundSweepOverlapFinder.cs}</p>
 */
public final class ConvexCompoundSweepOverlapFinder {
    private ConvexCompoundSweepOverlapFinder() {
    }

    /**
     * Finds all child indices in {@code compoundB} whose local bounding boxes overlap the swept bounds of {@code shapeA}.
     */
    public static <TShapeA extends IConvexShape, TCompoundB extends IBoundsQueryableCompound>
    ConvexCompoundTaskOverlaps.ChildOverlapsCollection FindOverlaps(
            TShapeA shapeA, Quaternion orientationA, BodyVelocity velocityA,
            TCompoundB compoundB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
            float maximumT, Shapes shapes, BufferPool pool) {
        Vector3 sweep = new Vector3(), min = new Vector3(), max = new Vector3();
        BoundingBoxHelpers.GetLocalBoundingBoxForSweep(shapeA, orientationA, velocityA,
                offsetB, orientationB, velocityB, maximumT, sweep, min, max);
        ConvexCompoundTaskOverlaps.ChildOverlapsCollection overlaps = new ConvexCompoundTaskOverlaps.ChildOverlapsCollection();
        compoundB.FindLocalOverlaps(min, max, sweep, maximumT, pool, shapes, overlaps);
        return overlaps;
    }

    /**
     * Abstraction for finding overlapping child indices during a convex-compound sweep.
     */
    public interface IConvexCompoundSweepOverlapFinder<TShapeA extends IConvexShape, TCompoundB extends IBoundsQueryableCompound> {
        ConvexCompoundTaskOverlaps.ChildOverlapsCollection FindOverlaps(
                TShapeA shapeA, Quaternion orientationA, BodyVelocity velocityA,
                TCompoundB compoundB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
                float maximumT, Shapes shapes, BufferPool pool);
    }
}
