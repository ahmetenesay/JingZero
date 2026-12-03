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
import net.chiretallyn.bepu.physics.collidables.*;
import net.chiretallyn.bepu.physics.collisiondetection.SweepTaskRegistry;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.ConvexCompoundTaskOverlaps;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Sweep task for a convex shape against a heterogeneous {@link ICompoundShape} ({@link Compound} or {@link BigCompound}).
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/ConvexCompoundSweepTask.cs}</p>
 */
public final class ConvexCompoundSweepTask extends SweepTaskRegistry.SweepTask {

    public ConvexCompoundSweepTask(int convexTypeId, int compoundTypeId) {
        this.ShapeTypeIndexA = convexTypeId;
        this.ShapeTypeIndexB = compoundTypeId;
    }

    @Override
    protected boolean PreorderedTypeSweep(
            Object shapeDataA, Quaternion orientationA, BodyVelocity velocityA,
            Object shapeDataB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
            float maximumT, float minimumProgression, float convergenceThreshold, int maximumIterationCount,
            boolean flipRequired, SweepTaskRegistry.ISweepFilter filter, Shapes shapes,
            SweepTaskRegistry sweepTasks, BufferPool pool, SweepTaskRegistry.SweepResult out) {
        IConvexShape convex = (IConvexShape) shapeDataA;
        ICompoundShape compound = (ICompoundShape) shapeDataB;
        float t0 = Float.MAX_VALUE;
        float t1 = Float.MAX_VALUE;
        Vector3 hitLocation = Vector3.Zero();
        Vector3 hitNormal = Vector3.Zero();

        ConvexCompoundTaskOverlaps.ChildOverlapsCollection overlaps = ConvexCompoundSweepOverlapFinder.FindOverlaps(
                convex, orientationA, velocityA, compound, offsetB, orientationB, velocityB, maximumT, shapes, pool);
        SweepTaskRegistry.SweepResult cand = new SweepTaskRegistry.SweepResult();
        for (int i = 0; i < overlaps.Count; ++i) {
            int compoundChildIndex = overlaps.Overlaps[i];
            if (filter == null || filter.AllowTest(flipRequired ? compoundChildIndex : 0, flipRequired ? 0 : compoundChildIndex)) {
                CompoundChild child = compound.GetChild(compoundChildIndex);
                int childType = child.ShapeIndex.Type();
                Object childShapeData = shapes.get(childType).GetShapeObject(child.ShapeIndex.Index());
                SweepTaskRegistry.SweepTask task = sweepTasks.GetTask(ShapeTypeIndexA, childType);
                if (task != null && task.Sweep(
                        shapeDataA, ShapeTypeIndexA, RigidPose.Identity, orientationA, velocityA,
                        childShapeData, childType, child.AsPose(), offsetB, orientationB, velocityB,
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
