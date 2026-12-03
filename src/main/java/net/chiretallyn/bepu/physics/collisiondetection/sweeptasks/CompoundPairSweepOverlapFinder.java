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
import net.chiretallyn.bepu.physics.collidables.CompoundChild;
import net.chiretallyn.bepu.physics.collidables.ICompoundShape;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.ConvexCompoundTaskOverlaps;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.IBoundsQueryableCompound;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Overlap finder for swept queries of a compound shape against another bounds-queryable compound or mesh.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/CompoundPairSweepOverlapFinder.cs}</p>
 */
public final class CompoundPairSweepOverlapFinder {
    private CompoundPairSweepOverlapFinder() {
    }

    /**
     * Finds all overlapping child pairs between {@code compoundA} and {@code compoundB} over the sweep interval {@code [0, maximumT]}.
     */
    public static <TCompoundA extends ICompoundShape, TCompoundB extends IBoundsQueryableCompound>
    CompoundPairSweepOverlaps FindOverlaps(
            TCompoundA compoundA, Quaternion orientationA, BodyVelocity velocityA,
            TCompoundB compoundB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
            float maximumT, Shapes shapes, BufferPool pool) {
        int childCount = compoundA.ChildCount();
        CompoundPairSweepOverlaps overlaps = new CompoundPairSweepOverlaps(pool, childCount);
        Vector3 sweep = new Vector3(), min = new Vector3(), max = new Vector3();
        for (int i = 0; i < childCount; ++i) {
            CompoundChild child = compoundA.GetChild(i);
            BoundingBoxHelpers.GetLocalBoundingBoxForSweep(
                    child.ShapeIndex, shapes, child.AsPose(), orientationA, velocityA,
                    offsetB, orientationB, velocityB, maximumT, sweep, min, max);
            ConvexCompoundTaskOverlaps.ChildOverlapsCollection childOverlaps = overlaps.GetOverlapsForChild(i);
            childOverlaps.ChildIndex = i;
            compoundB.FindLocalOverlaps(min, max, sweep, maximumT, pool, shapes, childOverlaps);
        }
        return overlaps;
    }

    /**
     * Abstraction for finding overlapping child pairs during a compound-compound sweep.
     */
    public interface ICompoundPairSweepOverlapFinder<TCompoundA extends ICompoundShape, TCompoundB extends IBoundsQueryableCompound> {
        CompoundPairSweepOverlaps FindOverlaps(
                TCompoundA compoundA, Quaternion orientationA, BodyVelocity velocityA,
                TCompoundB compoundB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
                float maximumT, Shapes shapes, BufferPool pool);
    }
}
