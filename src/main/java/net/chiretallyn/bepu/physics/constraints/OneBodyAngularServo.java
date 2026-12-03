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
 * Constrains a single body to a target orientation.
 * <p>Source: {@code BepuPhysics/Constraints/OneBodyAngularServo.cs}</p>
 */
public final class OneBodyAngularServo implements IConstraintDescription.IOneBodyConstraintDescription<OneBodyAngularServo> {
    public static final int BatchTypeId = 42;
    public static final int PRESTEP_VECTORS = 9; // TargetOrientation(4), Spring(2), Servo(3)
    public static final int DOFS = 3;

    /**
     * Target orientation of the constraint.
     */
    public Quaternion TargetOrientation = Quaternion.Identity();
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();
    /**
     * Servo control parameters.
     */
    public ServoSettings ServoSettings = new ServoSettings();

    public OneBodyAngularServo() {
    }

    public OneBodyAngularServo(Quaternion targetOrientation, SpringSettings springSettings, ServoSettings servoSettings) {
        this.TargetOrientation = targetOrientation.copy();
        this.SpringSettings = springSettings.copy();
        this.ServoSettings = servoSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return OneBodyAngularServoTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new OneBodyAngularServoTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(TargetOrientation, "OneBodyAngularServo", "TargetOrientation");
        ConstraintChecker.AssertValid(ServoSettings, SpringSettings, "OneBodyAngularServo");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneQuaternion(mem, base, 0, innerIndex, TargetOrientation);
        TypeBatch.writeLaneSpring(mem, base, 4, innerIndex, SpringSettings);
        TypeBatch.writeLaneServo(mem, base, 6, innerIndex, ServoSettings);
    }

    @Override
    public OneBodyAngularServo BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new OneBodyAngularServo(
                TypeBatch.readLaneQuaternion(mem, base, 0, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 4, innerIndex),
                TypeBatch.readLaneServo(mem, base, 6, innerIndex));
    }

    public static final class OneBodyAngularServoFunctions implements OneBodyTypeProcessor.IOneBodyConstraintFunctions {
        public static final OneBodyAngularServoFunctions INSTANCE = new OneBodyAngularServoFunctions();

        public static void ApplyImpulse(Symmetric3x3Wide inverseInertia, Vector3Wide csi, Vector3Wide angularVelocity) {
            Vector3Wide velChange = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(csi, inverseInertia, velChange);
            Vector3Wide.Add(angularVelocity, velChange, angularVelocity);
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA) {
            ApplyImpulse(inertiaA.InverseInertiaTensor, TypeBatch.readVector3Wide(impulseMem, impulseBase, 0), wsvA.Angular);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA) {
            QuaternionWide targetOri = TypeBatch.readQuaternionWide(prestepMem, prestepBase, 0);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 4);
            ServoSettings.ServoSettingsWide servo = TypeBatch.readServoWide(prestepMem, prestepBase, 6);
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);

            QuaternionWide invOri = new QuaternionWide(), errorRot = new QuaternionWide();
            QuaternionWide.Conjugate(orientationA, invOri);
            QuaternionWide.ConcatenateWithoutOverlap(invOri, targetOri, errorRot);
            Vector3Wide errorAxis = new Vector3Wide();
            FloatVector errorLength = QuaternionWide.GetAxisAngleFromQuaternion(errorRot, errorAxis);

            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, springRes);
            Symmetric3x3Wide eff = new Symmetric3x3Wide();
            Symmetric3x3Wide.Invert(inertiaA.InverseInertiaTensor, eff);

            Vector3Wide clampedBiasVel = new Vector3Wide();
            FloatVector[] maxImp = new FloatVector[1];
            net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ComputeClampedBiasVelocity(
                    errorAxis, errorLength, springRes.PositionErrorToVelocity, servo, dt, inverseDt, clampedBiasVel, maxImp);

            Vector3Wide csv = new Vector3Wide(), csi = new Vector3Wide();
            Vector3Wide.Subtract(clampedBiasVel, wsvA.Angular, csv);
            Symmetric3x3Wide.TransformWithoutOverlap(csv, eff, csi);
            csi.X = csi.X.mul(springRes.EffectiveMassCFMScale).sub(acc.X.mul(springRes.SoftnessImpulseScale));
            csi.Y = csi.Y.mul(springRes.EffectiveMassCFMScale).sub(acc.Y.mul(springRes.SoftnessImpulseScale));
            csi.Z = csi.Z.mul(springRes.EffectiveMassCFMScale).sub(acc.Z.mul(springRes.SoftnessImpulseScale));

            net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ClampImpulse(maxImp[0], acc, csi);
            ApplyImpulse(inertiaA.InverseInertiaTensor, csi, wsvA.Angular);
            TypeBatch.writeVector3Wide(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class OneBodyAngularServoTypeProcessor extends OneBodyTypeProcessor {
        public static final int BatchTypeId = OneBodyAngularServo.BatchTypeId;

        public OneBodyAngularServoTypeProcessor() {
            super(OneBodyAngularServoFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE);
        }
    }
}
