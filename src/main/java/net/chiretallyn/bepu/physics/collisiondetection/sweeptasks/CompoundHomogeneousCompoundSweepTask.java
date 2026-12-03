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
 * Sweep task for a heterogeneous {@link ICompoundShape} against a homogeneous compound shape (such as {@link Mesh}).
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTasks/CompoundHomogeneousCompoundSweepTask.cs}</p>
 */
public final class CompoundHomogeneousCompoundSweepTask extends SweepTaskRegistry.SweepTask {

    private final int childTypeIdB;

    public CompoundHomogeneousCompoundSweepTask(int compoundTypeIdA, int compoundTypeIdB, int childTypeIdB) {
        this.ShapeTypeIndexA = compoundTypeIdA;
        this.ShapeTypeIndexB = compoundTypeIdB;
        this.childTypeIdB = childTypeIdB;
    }

    @Override
    @SuppressWarnings("unchecked")
    protected boolean PreorderedTypeSweep(
            Object shapeDataA, Quaternion orientationA, BodyVelocity velocityA,
            Object shapeDataB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
            float maximumT, float minimumProgression, float convergenceThreshold, int maximumIterationCount,
            boolean flipRequired, SweepTaskRegistry.ISweepFilter filter, Shapes shapes,
            SweepTaskRegistry sweepTasks, BufferPool pool, SweepTaskRegistry.SweepResult out) {
        ICompoundShape compoundA = (ICompoundShape) shapeDataA;
        IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide> compoundB =
                (IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide>) shapeDataB;
        float t0 = Float.MAX_VALUE;
        float t1 = Float.MAX_VALUE;
        Vector3 hitLocation = Vector3.Zero();
        Vector3 hitNormal = Vector3.Zero();

        CompoundPairSweepOverlaps overlaps = CompoundPairSweepOverlapFinder.FindOverlaps(
                compoundA, orientationA, velocityA, compoundB, offsetB, orientationB, velocityB, maximumT, shapes, pool);
        SweepTaskRegistry.SweepResult cand = new SweepTaskRegistry.SweepResult();
        Triangle childB = new Triangle();
        RigidPose childPoseB = new RigidPose();
        for (int i = 0; i < overlaps.ChildCount; ++i) {
            ConvexCompoundTaskOverlaps.ChildOverlapsCollection childOverlaps = overlaps.GetOverlapsForChild(i);
            CompoundChild compoundChild = compoundA.GetChild(childOverlaps.ChildIndex);
            int compoundChildType = compoundChild.ShapeIndex.Type();
            SweepTaskRegistry.SweepTask task = sweepTasks.GetTask(compoundChildType, childTypeIdB);
            if (task == null) continue;
            Object compoundChildShapeData = shapes.get(compoundChildType).GetShapeObject(compoundChild.ShapeIndex.Index());
            for (int j = 0; j < childOverlaps.Count; ++j) {
                int triangleIndex = childOverlaps.Overlaps[j];
                if (filter == null || filter.AllowTest(
                        flipRequired ? triangleIndex : childOverlaps.ChildIndex,
                        flipRequired ? childOverlaps.ChildIndex : triangleIndex)) {
                    compoundB.GetPosedLocalChild(triangleIndex, childB, childPoseB);
                    if (task.Sweep(
                            compoundChildShapeData, compoundChildType, compoundChild.AsPose(), orientationA, velocityA,
                            childB, childTypeIdB, childPoseB, offsetB, orientationB, velocityB,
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
        throw new UnsupportedOperationException("Compounds and meshes can never be nested; this should never be called.");
    }
}
