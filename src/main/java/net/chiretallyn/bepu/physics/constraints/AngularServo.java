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
 * Constrains two bodies to have a target relative rotation.
 * <p>Source: {@code BepuPhysics/Constraints/AngularServo.cs}</p>
 */
public final class AngularServo implements IConstraintDescription.ITwoBodyConstraintDescription<AngularServo> {
    public static final int BatchTypeId = 29;
    public static final int PRESTEP_VECTORS = 9; // TargetRelativeRotationLocalA(4), Spring(2), Servo(3)
    public static final int DOFS = 3;

    /**
     * The target relative rotation from body A to body B in body A's local space.
     * The constraint tries to maintain {@code OrientationB = TargetRelativeRotationLocalA * OrientationA}.
     */
    public Quaternion TargetRelativeRotationLocalA = Quaternion.Identity();
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();
    /**
     * Servo control parameters.
     */
    public ServoSettings ServoSettings = new ServoSettings();

    public AngularServo() {
    }

    public AngularServo(Quaternion targetRelativeRotationLocalA, SpringSettings springSettings, ServoSettings servoSettings) {
        this.TargetRelativeRotationLocalA = targetRelativeRotationLocalA.copy();
        this.SpringSettings = springSettings.copy();
        this.ServoSettings = servoSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return AngularServoTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new AngularServoTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(TargetRelativeRotationLocalA, "AngularServo", "TargetRelativeRotationLocalA");
        ConstraintChecker.AssertValid(ServoSettings, SpringSettings, "AngularServo");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneQuaternion(mem, base, 0, innerIndex, TargetRelativeRotationLocalA);
        TypeBatch.writeLaneSpring(mem, base, 4, innerIndex, SpringSettings);
        TypeBatch.writeLaneServo(mem, base, 6, innerIndex, ServoSettings);
    }

    @Override
    public AngularServo BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new AngularServo(
                TypeBatch.readLaneQuaternion(mem, base, 0, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 4, innerIndex),
                TypeBatch.readLaneServo(mem, base, 6, innerIndex));
    }

    public static final class AngularServoFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final AngularServoFunctions INSTANCE = new AngularServoFunctions();

        public static void ApplyImpulse(Vector3Wide angularVelocityA, Vector3Wide angularVelocityB,
                                        Symmetric3x3Wide impulseToVelocityA, Symmetric3x3Wide negatedImpulseToVelocityB,
                                        Vector3Wide csi) {
            Vector3Wide velChangeA = new Vector3Wide(), negVelChangeB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(csi, impulseToVelocityA, velChangeA);
            Vector3Wide.Add(angularVelocityA, velChangeA, angularVelocityA);
            Symmetric3x3Wide.TransformWithoutOverlap(csi, negatedImpulseToVelocityB, negVelChangeB);
            Vector3Wide.Subtract(angularVelocityB, negVelChangeB, angularVelocityB);
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);
            ApplyImpulse(wsvA.Angular, wsvB.Angular, inertiaA.InverseInertiaTensor, inertiaB.InverseInertiaTensor, acc);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            QuaternionWide targetRel = TypeBatch.readQuaternionWide(prestepMem, prestepBase, 0);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 4);
            ServoSettings.ServoSettingsWide servo = TypeBatch.readServoWide(prestepMem, prestepBase, 6);
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);

            QuaternionWide targetOriB = new QuaternionWide(), invTarget = new QuaternionWide(), errorRot = new QuaternionWide();
            QuaternionWide.ConcatenateWithoutOverlap(targetRel, orientationA, targetOriB);
            QuaternionWide.Conjugate(targetOriB, invTarget);
            QuaternionWide.ConcatenateWithoutOverlap(invTarget, orientationB, errorRot);

            Vector3Wide errorAxis = new Vector3Wide();
            FloatVector errorLength = QuaternionWide.GetAxisAngleFromQuaternion(errorRot, errorAxis);

            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, springRes);
            Symmetric3x3Wide unsoftenedInvEff = new Symmetric3x3Wide(), unsoftenedEff = new Symmetric3x3Wide();
            Symmetric3x3Wide.Add(inertiaA.InverseInertiaTensor, inertiaB.InverseInertiaTensor, unsoftenedInvEff);
            Symmetric3x3Wide.Invert(unsoftenedInvEff, unsoftenedEff);

            Vector3Wide clampedBiasVel = new Vector3Wide();
            FloatVector[] maxImp = new FloatVector[1];
            net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ComputeClampedBiasVelocity(
                    errorAxis, errorLength, springRes.PositionErrorToVelocity, servo, dt, inverseDt, clampedBiasVel, maxImp);

            Vector3Wide csv = new Vector3Wide();
            Vector3Wide.Subtract(wsvA.Angular, wsvB.Angular, csv);
            Vector3Wide.Subtract(clampedBiasVel, csv, csv);
            Vector3Wide csi = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(csv, unsoftenedEff, csi);
            Vector3Wide.Scale(csi, springRes.EffectiveMassCFMScale, csi);
            Vector3Wide softnessComp = new Vector3Wide();
            Vector3Wide.Scale(acc, springRes.SoftnessImpulseScale, softnessComp);
            Vector3Wide.Subtract(csi, softnessComp, csi);

            net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ClampImpulse(maxImp[0], acc, csi);
            ApplyImpulse(wsvA.Angular, wsvB.Angular, inertiaA.InverseInertiaTensor, inertiaB.InverseInertiaTensor, csi);
            TypeBatch.writeVector3Wide(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class AngularServoTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = AngularServo.BatchTypeId;

        public AngularServoTypeProcessor() {
            super(AngularServoFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyAngularWithoutPose.INSTANCE, IBodyAccessFilter.AccessOnlyAngularWithoutPose.INSTANCE,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE);
        }
    }
}
