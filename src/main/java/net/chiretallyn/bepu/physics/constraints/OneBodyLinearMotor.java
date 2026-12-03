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
 * Constrains a point on a body to have a target linear velocity.
 * <p>Source: {@code BepuPhysics/Constraints/OneBodyLinearMotor.cs}</p>
 */
public final class OneBodyLinearMotor implements IConstraintDescription.IOneBodyConstraintDescription<OneBodyLinearMotor> {
    public static final int BatchTypeId = 45;
    public static final int PRESTEP_VECTORS = 8; // LocalOffset(3), TargetVelocity(3), Motor(2)
    public static final int DOFS = 3;

    /**
     * Offset to the attachment point in the local space of the body.
     */
    public Vector3 LocalOffset = Vector3.Zero();
    /**
     * Target velocity of the attachment point.
     */
    public Vector3 TargetVelocity = Vector3.Zero();
    /**
     * Motor control parameters.
     */
    public MotorSettings Settings = new MotorSettings();

    public OneBodyLinearMotor() {
    }

    public OneBodyLinearMotor(Vector3 localOffset, Vector3 targetVelocity, MotorSettings settings) {
        this.LocalOffset = localOffset.copy();
        this.TargetVelocity = targetVelocity.copy();
        this.Settings = settings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return OneBodyLinearMotorTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new OneBodyLinearMotorTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertValid(Settings, "OneBodyLinearMotor");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffset);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, TargetVelocity);
        TypeBatch.writeLaneMotor(mem, base, 6, innerIndex, Settings);
    }

    @Override
    public OneBodyLinearMotor BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new OneBodyLinearMotor(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneMotor(mem, base, 6, innerIndex));
    }

    public static final class OneBodyLinearMotorFunctions implements OneBodyTypeProcessor.IOneBodyConstraintFunctions {
        public static final OneBodyLinearMotorFunctions INSTANCE = new OneBodyLinearMotorFunctions();

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA) {
            Vector3Wide offset = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, offset);
            OneBodyLinearServo.OneBodyLinearServoFunctions.ApplyImpulse(offset, inertiaA, wsvA,
                    TypeBatch.readVector3Wide(impulseMem, impulseBase, 0));
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA) {
            Vector3Wide offset = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, offset);
            Vector3Wide targetVel = TypeBatch.readVector3Wide(prestepMem, prestepBase, 3);
            MotorSettings.MotorSettingsWide settings = TypeBatch.readMotorWide(prestepMem, prestepBase, 6);
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);

            MotorSettings.MotorSettingsWide.SoftnessResult soft = new MotorSettings.MotorSettingsWide.SoftnessResult();
            MotorSettings.MotorSettingsWide.ComputeSoftness(settings, dt, soft);

            Vector3Wide angCross = new Vector3Wide(), csv = new Vector3Wide();
            Vector3Wide.CrossWithoutOverlap(wsvA.Angular, offset, angCross);
            csv.X = targetVel.X.sub(angCross.X).sub(wsvA.Linear.X);
            csv.Y = targetVel.Y.sub(angCross.Y).sub(wsvA.Linear.Y);
            csv.Z = targetVel.Z.sub(angCross.Z).sub(wsvA.Linear.Z);

            Symmetric3x3Wide invEff = new Symmetric3x3Wide(), eff = new Symmetric3x3Wide();
            Symmetric3x3Wide.SkewSandwichWithoutOverlap(offset, inertiaA.InverseInertiaTensor, invEff);
            invEff.XX = invEff.XX.add(inertiaA.InverseMass);
            invEff.YY = invEff.YY.add(inertiaA.InverseMass);
            invEff.ZZ = invEff.ZZ.add(inertiaA.InverseMass);
            Symmetric3x3Wide.Invert(invEff, eff);

            Vector3Wide csi = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(csv, eff, csi);
            csi.X = csi.X.mul(soft.EffectiveMassCFMScale).sub(acc.X.mul(soft.SoftnessImpulseScale));
            csi.Y = csi.Y.mul(soft.EffectiveMassCFMScale).sub(acc.Y.mul(soft.SoftnessImpulseScale));
            csi.Z = csi.Z.mul(soft.EffectiveMassCFMScale).sub(acc.Z.mul(soft.SoftnessImpulseScale));

            ServoSettings.ServoSettingsWide.ClampImpulse(soft.MaximumImpulse, acc, csi);
            OneBodyLinearServo.OneBodyLinearServoFunctions.ApplyImpulse(offset, inertiaA, wsvA, csi);
            TypeBatch.writeVector3Wide(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class OneBodyLinearMotorTypeProcessor extends OneBodyTypeProcessor {
        public static final int BatchTypeId = OneBodyLinearMotor.BatchTypeId;

        public OneBodyLinearMotorTypeProcessor() {
            super(OneBodyLinearMotorFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessNoPosition.INSTANCE, IBodyAccessFilter.AccessNoPosition.INSTANCE);
        }
    }
}
