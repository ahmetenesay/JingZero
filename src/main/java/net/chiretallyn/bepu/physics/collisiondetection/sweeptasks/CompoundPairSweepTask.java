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
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.collidables.CompoundChild;
import net.chiretallyn.bepu.physics.collidables.ICompoundShape;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.physics.collisiondetection.SweepTaskRegistry;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.ConvexCompoundTaskOverlaps;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Sweep task for two heterogeneous {@link ICompoundShape} instances.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/CompoundPairSweepTask.cs}</p>
 */
public final class CompoundPairSweepTask extends SweepTaskRegistry.SweepTask {

    public CompoundPairSweepTask(int compoundTypeIdA, int compoundTypeIdB) {
        this.ShapeTypeIndexA = compoundTypeIdA;
        this.ShapeTypeIndexB = compoundTypeIdB;
    }

    @Override
    protected boolean PreorderedTypeSweep(
            Object shapeDataA, Quaternion orientationA, BodyVelocity velocityA,
            Object shapeDataB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
            float maximumT, float minimumProgression, float convergenceThreshold, int maximumIterationCount,
            boolean flipRequired, SweepTaskRegistry.ISweepFilter filter, Shapes shapes,
            SweepTaskRegistry sweepTasks, BufferPool pool, SweepTaskRegistry.SweepResult out) {
        ICompoundShape a = (ICompoundShape) shapeDataA;
        ICompoundShape b = (ICompoundShape) shapeDataB;
        float t0 = Float.MAX_VALUE;
        float t1 = Float.MAX_VALUE;
        Vector3 hitLocation = Vector3.Zero();
        Vector3 hitNormal = Vector3.Zero();

        CompoundPairSweepOverlaps overlaps = CompoundPairSweepOverlapFinder.FindOverlaps(
                a, orientationA, velocityA, b, offsetB, orientationB, velocityB, maximumT, shapes, pool);
        SweepTaskRegistry.SweepResult cand = new SweepTaskRegistry.SweepResult();
        for (int i = 0; i < overlaps.ChildCount; ++i) {
            ConvexCompoundTaskOverlaps.ChildOverlapsCollection childOverlaps = overlaps.GetOverlapsForChild(i);
            CompoundChild childA = a.GetChild(childOverlaps.ChildIndex);
            int childTypeA = childA.ShapeIndex.Type();
            Object childShapeDataA = shapes.get(childTypeA).GetShapeObject(childA.ShapeIndex.Index());
            for (int j = 0; j < childOverlaps.Count; ++j) {
                int childIndexB = childOverlaps.Overlaps[j];
                CompoundChild childB = b.GetChild(childIndexB);
                int childTypeB = childB.ShapeIndex.Type();
                Object childShapeDataB = shapes.get(childTypeB).GetShapeObject(childB.ShapeIndex.Index());
                if (filter == null || filter.AllowTest(
                        flipRequired ? childIndexB : childOverlaps.ChildIndex,
                        flipRequired ? childOverlaps.ChildIndex : childIndexB)) {
                    SweepTaskRegistry.SweepTask task = sweepTasks.GetTask(childTypeA, childTypeB);
                    if (task != null && task.Sweep(
                            childShapeDataA, childTypeA, childA.AsPose(), orientationA, velocityA,
                            childShapeDataB, childTypeB, childB.AsPose(), offsetB, orientationB, velocityB,
                            maximumT, minimumProgression, convergenceThreshold, maximumIterationCount, cand)) {
                        if (cand.T1 < t1) {
                            t0 = cand.T0;
                            t1 = cand.T1;
                            hitLocation = cand.HitLocation;
                            hitNormal = cand.HitNormal;
                        }
                    }
                }
            }
        }
        overlaps.Dispose(pool);
        out.T0 = t0;
        out.T1 = t1;
        out.HitLocation = hitLocation;
        out.HitNormal = hitNormal;
        return t1 < Float.MAX_VALUE;
    }

    @Override
    protected boolean PreorderedTypeSweep(
            Object shapeDataA, RigidPose localPoseA, Quaternion orientationA, BodyVelocity velocityA,
            Object shapeDataB, RigidPose localPoseB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
            float maximumT, float minimumProgression, float convergenceThreshold, int maximumIterationCount,
            SweepTaskRegistry.SweepResult out) {
        throw new UnsupportedOperationException("Compounds cannot be nested; this should never be called.");
    }
}
