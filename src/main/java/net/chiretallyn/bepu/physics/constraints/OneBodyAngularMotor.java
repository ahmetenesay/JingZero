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

import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.BodyVelocityWide;
import net.chiretallyn.bepu.utilities.*;

import java.lang.foreign.MemorySegment;

/**
 * Constrains the angular velocity of one body to the target.
 * <p>Source: {@code BepuPhysics/Constraints/OneBodyAngularMotor.cs}</p>
 */
public final class OneBodyAngularMotor implements IConstraintDescription.IOneBodyConstraintDescription<OneBodyAngularMotor> {
    public static final int BatchTypeId = 43;
    public static final int PRESTEP_VECTORS = 5; // TargetVelocity(3), Motor(2)
    public static final int DOFS = 3;

    /**
     * Target angular velocity.
     */
    public Vector3 TargetVelocity = Vector3.Zero();
    /**
     * Motor control parameters.
     */
    public MotorSettings Settings = new MotorSettings();

    public OneBodyAngularMotor() {
    }

    public OneBodyAngularMotor(Vector3 targetVelocity, MotorSettings settings) {
        this.TargetVelocity = targetVelocity.copy();
        this.Settings = settings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return OneBodyAngularMotorTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new OneBodyAngularMotorTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertValid(Settings, "OneBodyAngularMotor");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, TargetVelocity);
        TypeBatch.writeLaneMotor(mem, base, 3, innerIndex, Settings);
    }

    @Override
    public OneBodyAngularMotor BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new OneBodyAngularMotor(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneMotor(mem, base, 3, innerIndex));
    }

    public static final class OneBodyAngularMotorFunctions implements OneBodyTypeProcessor.IOneBodyConstraintFunctions {
        public static final OneBodyAngularMotorFunctions INSTANCE = new OneBodyAngularMotorFunctions();

        public static void ApplyImpulse(Vector3Wide angularVelocity, Symmetric3x3Wide impulseToVelocity, Vector3Wide csi) {
            Vector3Wide velChange = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(csi, impulseToVelocity, velChange);
            Vector3Wide.Add(angularVelocity, velChange, angularVelocity);
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA) {
            ApplyImpulse(wsvA.Angular, inertiaA.InverseInertiaTensor, TypeBatch.readVector3Wide(impulseMem, impulseBase, 0));
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA) {
            Vector3Wide targetVel = TypeBatch.readVector3Wide(prestepMem, prestepBase, 0);
            MotorSettings.MotorSettingsWide settings = TypeBatch.readMotorWide(prestepMem, prestepBase, 3);
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);

            MotorSettings.MotorSettingsWide.SoftnessResult soft = new MotorSettings.MotorSettingsWide.SoftnessResult();
            MotorSettings.MotorSettingsWide.ComputeSoftness(settings, dt, soft);
            Symmetric3x3Wide unsoftenedEff = new Symmetric3x3Wide();
            Symmetric3x3Wide.Invert(inertiaA.InverseInertiaTensor, unsoftenedEff);

            Vector3Wide diff = new Vector3Wide(), csi = new Vector3Wide();
            Vector3Wide.Subtract(targetVel, wsvA.Angular, diff);
            Symmetric3x3Wide.TransformWithoutOverlap(diff, unsoftenedEff, csi);
            csi.X = csi.X.mul(soft.EffectiveMassCFMScale).sub(acc.X.mul(soft.SoftnessImpulseScale));
            csi.Y = csi.Y.mul(soft.EffectiveMassCFMScale).sub(acc.Y.mul(soft.SoftnessImpulseScale));
            csi.Z = csi.Z.mul(soft.EffectiveMassCFMScale).sub(acc.Z.mul(soft.SoftnessImpulseScale));

            ServoSettings.ServoSettingsWide.ClampImpulse(soft.MaximumImpulse, acc, csi);
            ApplyImpulse(wsvA.Angular, inertiaA.InverseInertiaTensor, csi);
            TypeBatch.writeVector3Wide(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class OneBodyAngularMotorTypeProcessor extends OneBodyTypeProcessor {
        public static final int BatchTypeId = OneBodyAngularMotor.BatchTypeId;

        public OneBodyAngularMotorTypeProcessor() {
            super(OneBodyAngularMotorFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyAngularWithoutPose.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE);
        }
    }
}
