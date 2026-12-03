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
import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.BodyVelocityWide;
import net.chiretallyn.bepu.utilities.*;

import java.lang.foreign.MemorySegment;

/**
 * Constrains points on two bodies to move relative to each other along a direction.
 * <p>Source: {@code BepuPhysics/Constraints/LinearAxisMotor.cs}</p>
 */
public final class LinearAxisMotor implements IConstraintDescription.ITwoBodyConstraintDescription<LinearAxisMotor> {
    public static final int BatchTypeId = 39;
    public static final int PRESTEP_VECTORS = 12; // LocalOffsetA(3), LocalOffsetB(3), LocalPlaneNormal(3), TargetVelocity(1), Motor(2)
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
     * Target relative velocity along the world axis between A and B's anchor points.
     */
    public float TargetVelocity;
    /**
     * Motor control parameters.
     */
    public MotorSettings Settings = new MotorSettings();

    public LinearAxisMotor() {
    }

    public LinearAxisMotor(Vector3 localOffsetA, Vector3 localOffsetB, Vector3 localAxis,
                           float targetVelocity, MotorSettings settings) {
        this.LocalOffsetA = localOffsetA.copy();
        this.LocalOffsetB = localOffsetB.copy();
        this.LocalAxis = localAxis.copy();
        this.TargetVelocity = targetVelocity;
        this.Settings = settings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return LinearAxisMotorTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new LinearAxisMotorTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalAxis, "LinearAxisMotor", "LocalAxis");
        ConstraintChecker.AssertValid(Settings, "LinearAxisMotor");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffsetA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalOffsetB);
        TypeBatch.writeLaneVector3(mem, base, 6, innerIndex, LocalAxis);
        TypeBatch.writeLaneFloat(mem, base, 9, innerIndex, TargetVelocity);
        TypeBatch.writeLaneMotor(mem, base, 10, innerIndex, Settings);
    }

    @Override
    public LinearAxisMotor BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new LinearAxisMotor(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 6, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 9, innerIndex),
                TypeBatch.readLaneMotor(mem, base, 10, innerIndex));
    }

    public static final class LinearAxisMotorFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final LinearAxisMotorFunctions INSTANCE = new LinearAxisMotorFunctions();

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide ab = new Vector3Wide(), normal = new Vector3Wide(), angularJA = new Vector3Wide(), angularJB = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            LinearAxisServo.LinearAxisServoFunctions.ComputeJacobians(ab, orientationA, orientationB,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 6),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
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
            LinearAxisServo.LinearAxisServoFunctions.ComputeJacobians(ab, orientationA, orientationB,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 6),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    normal, angularJA, angularJB);

            FloatVector targetVelocity = TypeBatch.readFloatVector(prestepMem, prestepBase, 9);
            MotorSettings.MotorSettingsWide settings = TypeBatch.readMotorWide(prestepMem, prestepBase, 10);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            MotorSettings.MotorSettingsWide.SoftnessResult soft = new MotorSettings.MotorSettingsWide.SoftnessResult();
            MotorSettings.MotorSettingsWide.ComputeSoftness(settings, dt, soft);
            Vector3Wide angI2vA = new Vector3Wide(), angI2vB = new Vector3Wide();
            FloatVector effectiveMass = LinearAxisServo.LinearAxisServoFunctions.ComputeEffectiveMass(
                    angularJA, angularJB, inertiaA, inertiaB, soft.EffectiveMassCFMScale, angI2vA, angI2vB);

            Vector3Wide linDiff = new Vector3Wide();
            Vector3Wide.Subtract(wsvA.Linear, wsvB.Linear, linDiff);
            FloatVector csv = Vector3Wide.Dot(linDiff, normal)
                    .add(Vector3Wide.Dot(wsvA.Angular, angularJA))
                    .add(Vector3Wide.Dot(wsvB.Angular, angularJB));
            FloatVector csi = effectiveMass.mul(targetVelocity.neg().sub(csv)).sub(acc.mul(soft.SoftnessImpulseScale));

            FloatVector[] pair = new FloatVector[]{acc, csi};
            ServoSettings.ServoSettingsWide.ClampImpulse(soft.MaximumImpulse, pair);
            LinearAxisServo.LinearAxisServoFunctions.ApplyImpulse(normal, angI2vA, angI2vB, inertiaA, inertiaB, pair[1], wsvA, wsvB);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, pair[0]);
        }
    }

    public static final class LinearAxisMotorTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = LinearAxisMotor.BatchTypeId;

        public LinearAxisMotorTypeProcessor() {
            super(LinearAxisMotorFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
