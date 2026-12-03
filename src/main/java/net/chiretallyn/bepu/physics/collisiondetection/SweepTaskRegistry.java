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

import net.chiretallyn.bepu.physics.BodyVelocity;
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.Arrays;

/**
 * Registry of sweep tasks used for continuous collision detection and swept queries.
 * <p>Source: {@code BepuPhysics/CollisionDetection/SweepTaskRegistry.cs}</p>
 */
public final class SweepTaskRegistry {

    SweepTask[] tasks;
    private int[][] topLevelMatrix;
    private int count;

    public SweepTaskRegistry() {
        this(9);
    }
    public SweepTaskRegistry(int initialShapeCount) {
        resizeMatrix(initialShapeCount);
    }

    public SweepTask get(int taskIndex) {
        return tasks[taskIndex];
    }

    private void resizeMatrix(int newSize) {
        int oldSize = topLevelMatrix != null ? topLevelMatrix.length : 0;
        topLevelMatrix = topLevelMatrix == null ? new int[newSize][] : Arrays.copyOf(topLevelMatrix, newSize);
        for (int i = 0; i < newSize; ++i) {
            if (topLevelMatrix[i] == null) {
                topLevelMatrix[i] = new int[newSize];
                Arrays.fill(topLevelMatrix[i], -1);
            } else {
                topLevelMatrix[i] = Arrays.copyOf(topLevelMatrix[i], newSize);
                Arrays.fill(topLevelMatrix[i], oldSize, newSize, -1);
            }
        }
    }

    public int Register(SweepTask task) {
        int index = count;
        int newCount = count + 1;
        if (tasks == null || newCount > tasks.length) {
            tasks = tasks == null ? new SweepTask[newCount] : Arrays.copyOf(tasks, newCount);
        }
        tasks[index] = task;
        count = newCount;

        int a = task.ShapeTypeIndexA;
        int b = task.ShapeTypeIndexB;
        int highest = Math.max(a, b);
        if (highest >= topLevelMatrix.length) {
            resizeMatrix(highest + 1);
        }
        topLevelMatrix[a][b] = index;
        topLevelMatrix[b][a] = index;
        return index;
    }

    public SweepTask GetTask(int topLevelTypeA, int topLevelTypeB) {
        if (topLevelTypeA < 0 || topLevelTypeB < 0 || topLevelTypeA >= topLevelMatrix.length || topLevelTypeB >= topLevelMatrix[topLevelTypeA].length) {
            return null;
        }
        int taskIndex = topLevelMatrix[topLevelTypeA][topLevelTypeB];
        return taskIndex < 0 ? null : tasks[taskIndex];
    }

    public interface ISweepFilter {
        boolean AllowTest(int childA, int childB);
    }

    public static final class SweepResult {
        public float T0;
        public float T1;
        public Vector3 HitLocation = Vector3.Zero();
        public Vector3 HitNormal = Vector3.Zero();
    }

    public static abstract class SweepTask {
        public int ShapeTypeIndexA = -1;
        public int ShapeTypeIndexB = -1;

        protected abstract boolean PreorderedTypeSweep(
                Object shapeDataA, RigidPose localPoseA, Quaternion orientationA, BodyVelocity velocityA,
                Object shapeDataB, RigidPose localPoseB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
                float maximumT, float minimumProgression, float convergenceThreshold, int maximumIterationCount,
                SweepResult out);

        public boolean Sweep(
                Object shapeDataA, int shapeTypeA, RigidPose localPoseA, Quaternion orientationA, BodyVelocity velocityA,
                Object shapeDataB, int shapeTypeB, RigidPose localPoseB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
                float maximumT, float minimumProgression, float convergenceThreshold, int maximumIterationCount,
                SweepResult out) {
            if (shapeTypeA == ShapeTypeIndexA) {
                return PreorderedTypeSweep(shapeDataA, localPoseA, orientationA, velocityA,
                        shapeDataB, localPoseB, offsetB, orientationB, velocityB,
                        maximumT, minimumProgression, convergenceThreshold, maximumIterationCount, out);
            } else {
                boolean intersected = PreorderedTypeSweep(shapeDataB, localPoseB, orientationB, velocityB,
                        shapeDataA, localPoseA, offsetB.negate(), orientationA, velocityA,
                        maximumT, minimumProgression, convergenceThreshold, maximumIterationCount, out);
                out.HitNormal = out.HitNormal.negate();
                out.HitLocation = out.HitLocation.add(offsetB);
                return intersected;
            }
        }

        protected abstract boolean PreorderedTypeSweep(
                Object shapeDataA, Quaternion orientationA, BodyVelocity velocityA,
                Object shapeDataB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
                float maximumT, float minimumProgression, float convergenceThreshold, int maximumIterationCount,
                boolean flipRequired, ISweepFilter filter, Shapes shapes, SweepTaskRegistry sweepTasks,
                BufferPool pool, SweepResult out);

        public boolean Sweep(
                Object shapeDataA, int shapeTypeA, Quaternion orientationA, BodyVelocity velocityA,
                Object shapeDataB, int shapeTypeB, Vector3 offsetB, Quaternion orientationB, BodyVelocity velocityB,
                float maximumT, float minimumProgression, float convergenceThreshold, int maximumIterationCount,
                ISweepFilter filter, Shapes shapes, SweepTaskRegistry sweepTasks, BufferPool pool, SweepResult out) {
            boolean flipRequired = (shapeTypeB == ShapeTypeIndexA && shapeTypeA != ShapeTypeIndexA);
            if (flipRequired) {
                boolean hit = PreorderedTypeSweep(shapeDataB, orientationB, velocityB,
                        shapeDataA, offsetB.negate(), orientationA, velocityA,
                        maximumT, minimumProgression, convergenceThreshold, maximumIterationCount,
                        true, filter, shapes, sweepTasks, pool, out);
                out.HitNormal = out.HitNormal.negate();
                out.HitLocation = out.HitLocation.add(offsetB);
                return hit;
            } else {
                return PreorderedTypeSweep(shapeDataA, orientationA, velocityA,
                        shapeDataB, offsetB, orientationB, velocityB,
                        maximumT, minimumProgression, convergenceThreshold, maximumIterationCount,
                        false, filter, shapes, sweepTasks, pool, out);
            }
        }
    }
}
