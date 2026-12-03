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
 * Sweep task for a convex shape against a homogeneous compound shape (such as {@link Mesh}).
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/ConvexHomogeneousCompoundSweepTask.cs}</p>
 */
public final class ConvexHomogeneousCompoundSweepTask extends SweepTaskRegistry.SweepTask {

    private final int childTypeId;

    public ConvexHomogeneousCompoundSweepTask(int convexTypeId, int compoundTypeId, int childTypeId) {
        this.ShapeTypeIndexA = convexTypeId;
        this.ShapeTypeIndexB = compoundTypeId;
        this.childTypeId = childTypeId;
    }

    @Override
    @SuppressWarnings("unchecked")
    protected boolean PreorderedTypeSweep(
            Object shapeDataA, Quaternion orientationA, BodyVelocity velocityA,
            Object shapeDataB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
            float maximumT, float minimumProgression, float convergenceThreshold, int maximumIterationCount,
            boolean flipRequired, SweepTaskRegistry.ISweepFilter filter, Shapes shapes,
            SweepTaskRegistry sweepTasks, BufferPool pool, SweepTaskRegistry.SweepResult out) {
        IConvexShape convex = (IConvexShape) shapeDataA;
        IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide> compound =
                (IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide>) shapeDataB;
        float t0 = Float.MAX_VALUE;
        float t1 = Float.MAX_VALUE;
        Vector3 hitLocation = Vector3.Zero();
        Vector3 hitNormal = Vector3.Zero();

        SweepTaskRegistry.SweepTask task = sweepTasks.GetTask(ShapeTypeIndexA, childTypeId);
        if (task != null) {
            ConvexCompoundTaskOverlaps.ChildOverlapsCollection overlaps = ConvexCompoundSweepOverlapFinder.FindOverlaps(
                    convex, orientationA, velocityA, compound, offsetB, orientationB, velocityB, maximumT, shapes, pool);
            SweepTaskRegistry.SweepResult cand = new SweepTaskRegistry.SweepResult();
            Triangle childShape = new Triangle();
            RigidPose childPose = new RigidPose();
            for (int i = 0; i < overlaps.Count; ++i) {
                int childIndex = overlaps.Overlaps[i];
                if (filter == null || filter.AllowTest(flipRequired ? 0 : childIndex, flipRequired ? childIndex : 0)) {
                    compound.GetPosedLocalChild(childIndex, childShape, childPose);
                    if (task.Sweep(
                            shapeDataA, ShapeTypeIndexA, RigidPose.Identity, orientationA, velocityA,
                            childShape, childTypeId, childPose, offsetB, orientationB, velocityB,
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
        throw new UnsupportedOperationException("Compounds can never be nested; this should never be called.");
    }
}
