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
package net.chiretallyn.bepu.physics.constraints;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.BodyVelocityWide;
import net.chiretallyn.bepu.utilities.*;

import java.lang.foreign.MemorySegment;

/**
 * Constrains points on two bodies to a range of offsets from each other along a direction anchored to body A.
 * <p>Source: {@code BepuPhysics/Constraints/LinearAxisLimit.cs}</p>
 */
public final class LinearAxisLimit implements IConstraintDescription.ITwoBodyConstraintDescription<LinearAxisLimit> {
    public static final int BatchTypeId = 40;
    public static final int PRESTEP_VECTORS = 13; // LocalOffsetA(3), LocalOffsetB(3), LocalPlaneNormal(3), Min(1), Max(1), Spring(2)
    public static final int DOFS = 1;

    /**
     * Local offset from the center of body A to its attachment point.
     */
    public Vector3 LocalOffsetA = Vector3.Zero();
    /**
     * Local offset from the center of body B to its attachment point.
     */
    public Vector3 LocalOffsetB = Vector3.Zero();
    /**
     * Direction of the motorized axis in the local space of body A.
     */
    public Vector3 LocalAxis = new Vector3(0, 1, 0);
    /**
     * Minimum offset along the world axis between A and B's anchor points.
     */
    public float MinimumOffset;
    /**
     * Maximum offset along the world axis between A and B's anchor points.
     */
    public float MaximumOffset;
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();

    public LinearAxisLimit() {
    }

    public LinearAxisLimit(Vector3 localOffsetA, Vector3 localOffsetB, Vector3 localAxis,
                           float minimumOffset, float maximumOffset, SpringSettings springSettings) {
        this.LocalOffsetA = localOffsetA.copy();
        this.LocalOffsetB = localOffsetB.copy();
        this.LocalAxis = localAxis.copy();
        this.MinimumOffset = minimumOffset;
        this.MaximumOffset = maximumOffset;
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return LinearAxisLimitTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new LinearAxisLimitTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        assert MaximumOffset >= MinimumOffset : "LinearAxisLimit.MaximumOffset must be >= MinimumOffset.";
        ConstraintChecker.AssertUnitLength(LocalAxis, "LinearAxisLimit", "LocalAxis");
        ConstraintChecker.AssertValid(SpringSettings, "LinearAxisLimit");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffsetA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalOffsetB);
        TypeBatch.writeLaneVector3(mem, base, 6, innerIndex, LocalAxis);
        TypeBatch.writeLaneFloat(mem, base, 9, innerIndex, MinimumOffset);
        TypeBatch.writeLaneFloat(mem, base, 10, innerIndex, MaximumOffset);
        TypeBatch.writeLaneSpring(mem, base, 11, innerIndex, SpringSettings);
    }

    @Override
    public LinearAxisLimit BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new LinearAxisLimit(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 6, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 9, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 10, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 11, innerIndex));
    }

    public static final class LinearAxisLimitFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final LinearAxisLimitFunctions INSTANCE = new LinearAxisLimitFunctions();

        private static FloatVector ComputeJacobians(Vector3Wide ab, QuaternionWide oriA, QuaternionWide oriB,
                                                    Vector3Wide localPlaneNormal, Vector3Wide localOffsetA, Vector3Wide localOffsetB,
                                                    FloatVector minOffset, FloatVector maxOffset,
                                                    Vector3Wide normal, Vector3Wide angularJA, Vector3Wide angularJB) {
            Matrix3x3Wide oriMatA = new Matrix3x3Wide();
            Matrix3x3Wide.CreateFromQuaternion(oriA, oriMatA);
            Matrix3x3Wide.TransformWithoutOverlap(localPlaneNormal, oriMatA, normal);
            Vector3Wide anchorA = new Vector3Wide(), offsetB = new Vector3Wide();
            Matrix3x3Wide.TransformWithoutOverlap(localOffsetA, oriMatA, anchorA);
            QuaternionWide.TransformWithoutOverlap(localOffsetB, oriB, offsetB);
            Vector3Wide anchorB = new Vector3Wide(), anchorDiff = new Vector3Wide();
            Vector3Wide.Add(ab, offsetB, anchorB);
            Vector3Wide.Subtract(anchorB, anchorA, anchorDiff);
            FloatVector planeNormalDot = Vector3Wide.Dot(anchorDiff, normal);

            FloatVector minError = minOffset.sub(planeNormalDot);
            FloatVector maxError = planeNormalDot.sub(maxOffset);
            VectorMask<Float> useMin = minError.abs().lt(maxError.abs());
            FloatVector error = maxError.blend(minError, useMin);
            normal.X = normal.X.blend(normal.X.neg(), useMin);
            normal.Y = normal.Y.blend(normal.Y.neg(), useMin);
            normal.Z = normal.Z.blend(normal.Z.neg(), useMin);

            Vector3Wide offsetToPlane = new Vector3Wide();
            offsetToPlane.X = anchorB.X.sub(planeNormalDot.mul(normal.X));
            offsetToPlane.Y = anchorB.Y.sub(planeNormalDot.mul(normal.Y));
            offsetToPlane.Z = anchorB.Z.sub(planeNormalDot.mul(normal.Z));
            Vector3Wide.CrossWithoutOverlap(offsetToPlane, normal, angularJA);
            Vector3Wide.CrossWithoutOverlap(normal, offsetB, angularJB);
            return error;
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide ab = new Vector3Wide(), normal = new Vector3Wide(), angularJA = new Vector3Wide(), angularJB = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            ComputeJacobians(ab, orientationA, orientationB,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 6),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    TypeBatch.readFloatVector(prestepMem, prestepBase, 9),
                    TypeBatch.readFloatVector(prestepMem, prestepBase, 10),
                    normal, angularJA, angularJB);
            Vector3Wide angI2vA = new Vector3Wide(), angI2vB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(angularJA, inertiaA.InverseInertiaTensor, angI2vA);
            Symmetric3x3Wide.TransformWithoutOverlap(angularJB, inertiaB.InverseInertiaTensor, angI2vB);
            LinearAxisServo.LinearAxisServoFunctions.ApplyImpulse(normal, angI2vA, angI2vB, inertiaA, inertiaB,
                    TypeBatch.readFloatVector(impulseMem, impulseBase, 0), wsvA, wsvB);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide ab = new Vector3Wide(), normal = new Vector3Wide(), angularJA = new Vector3Wide(), angularJB = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            FloatVector error = ComputeJacobians(ab, orientationA, orientationB,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 6),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    TypeBatch.readFloatVector(prestepMem, prestepBase, 9),
                    TypeBatch.readFloatVector(prestepMem, prestepBase, 10),
                    normal, angularJA, angularJB);

            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 11);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, springRes);
            Vector3Wide angI2vA = new Vector3Wide(), angI2vB = new Vector3Wide();
            FloatVector effectiveMass = LinearAxisServo.LinearAxisServoFunctions.ComputeEffectiveMass(
                    angularJA, angularJB, inertiaA, inertiaB, springRes.EffectiveMassCFMScale, angI2vA, angI2vB);

            FloatVector biasVelocity = InequalityHelpers.ComputeBiasVelocity(error, springRes.PositionErrorToVelocity, inverseDt);

            Vector3Wide linDiff = new Vector3Wide();
            Vector3Wide.Subtract(wsvA.Linear, wsvB.Linear, linDiff);
            FloatVector csv = Vector3Wide.Dot(linDiff, normal)
                    .add(Vector3Wide.Dot(wsvA.Angular, angularJA))
                    .add(Vector3Wide.Dot(wsvB.Angular, angularJB));
            FloatVector csi = effectiveMass.mul(biasVelocity.sub(csv)).sub(acc.mul(springRes.SoftnessImpulseScale));

            FloatVector[] pair = new FloatVector[]{acc, csi};
            InequalityHelpers.ClampPositive(pair);
            LinearAxisServo.LinearAxisServoFunctions.ApplyImpulse(normal, angI2vA, angI2vB, inertiaA, inertiaB, pair[1], wsvA, wsvB);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, pair[0]);
        }
    }

    public static final class LinearAxisLimitTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = LinearAxisLimit.BatchTypeId;

        public LinearAxisLimitTypeProcessor() {
            super(LinearAxisLimitFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
