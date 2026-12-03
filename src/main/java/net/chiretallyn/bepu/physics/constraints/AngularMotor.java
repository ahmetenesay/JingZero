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
 * Constrains the relative angular velocity between two bodies to a target.
 * <p>Source: {@code BepuPhysics/Constraints/AngularMotor.cs}</p>
 */
public final class AngularMotor implements IConstraintDescription.ITwoBodyConstraintDescription<AngularMotor> {
    public static final int BatchTypeId = 30;
    public static final int PRESTEP_VECTORS = 5; // TargetVelocityLocalA(3), Motor(2)
    public static final int DOFS = 3;

    /**
     * Target relative angular velocity between A and B, stored in A's local space.
     * Target world space angular velocity of B is {@code AngularVelocityA + TargetVelocityLocalA * OrientationA}.
     */
    public Vector3 TargetVelocityLocalA = Vector3.Zero();
    /**
     * Motor control parameters.
     */
    public MotorSettings Settings = new MotorSettings();

    public AngularMotor() {
    }

    public AngularMotor(Vector3 targetVelocityLocalA, MotorSettings settings) {
        this.TargetVelocityLocalA = targetVelocityLocalA.copy();
        this.Settings = settings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return AngularMotorTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new AngularMotorTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertValid(Settings, "AngularMotor");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, TargetVelocityLocalA);
        TypeBatch.writeLaneMotor(mem, base, 3, innerIndex, Settings);
    }

    @Override
    public AngularMotor BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new AngularMotor(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneMotor(mem, base, 3, innerIndex));
    }

    public static final class AngularMotorFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final AngularMotorFunctions INSTANCE = new AngularMotorFunctions();

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);
            AngularServo.AngularServoFunctions.ApplyImpulse(wsvA.Angular, wsvB.Angular,
                    inertiaA.InverseInertiaTensor, inertiaB.InverseInertiaTensor, acc);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide targetLocalA = TypeBatch.readVector3Wide(prestepMem, prestepBase, 0);
            MotorSettings.MotorSettingsWide settings = TypeBatch.readMotorWide(prestepMem, prestepBase, 3);
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);

            MotorSettings.MotorSettingsWide.SoftnessResult soft = new MotorSettings.MotorSettingsWide.SoftnessResult();
            MotorSettings.MotorSettingsWide.ComputeSoftness(settings, dt, soft);

            Symmetric3x3Wide unsoftenedInvEff = new Symmetric3x3Wide();
            Symmetric3x3Wide unsoftenedEff = new Symmetric3x3Wide();
            Symmetric3x3Wide.Add(inertiaA.InverseInertiaTensor, inertiaB.InverseInertiaTensor, unsoftenedInvEff);
            Symmetric3x3Wide.Invert(unsoftenedInvEff, unsoftenedEff);

            Vector3Wide biasVel = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(targetLocalA, orientationA, biasVel);

            Vector3Wide csv = new Vector3Wide();
            Vector3Wide.Subtract(wsvA.Angular, wsvB.Angular, csv);
            Vector3Wide.Subtract(biasVel, csv, csv);
            Vector3Wide csi = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(csv, unsoftenedEff, csi);
            Vector3Wide.Scale(csi, soft.EffectiveMassCFMScale, csi);
            Vector3Wide softnessComp = new Vector3Wide();
            Vector3Wide.Scale(acc, soft.SoftnessImpulseScale, softnessComp);
            Vector3Wide.Subtract(csi, softnessComp, csi);

            ServoSettings.ServoSettingsWide.ClampImpulse(soft.MaximumImpulse, acc, csi);
            AngularServo.AngularServoFunctions.ApplyImpulse(wsvA.Angular, wsvB.Angular,
                    inertiaA.InverseInertiaTensor, inertiaB.InverseInertiaTensor, csi);
            TypeBatch.writeVector3Wide(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class AngularMotorTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = AngularMotor.BatchTypeId;

        public AngularMotorTypeProcessor() {
            super(AngularMotorFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyAngularWithoutPose.INSTANCE, IBodyAccessFilter.AccessOnlyAngularWithoutPose.INSTANCE,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngularWithoutPose.INSTANCE);
        }
    }
}
