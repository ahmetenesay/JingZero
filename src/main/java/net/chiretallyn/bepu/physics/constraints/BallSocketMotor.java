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
 * Controls the relative linear velocity from the center of body A to an attachment point on body B.
 * <p>Source: {@code BepuPhysics/Constraints/BallSocketMotor.cs}</p>
 */
public final class BallSocketMotor implements IConstraintDescription.ITwoBodyConstraintDescription<BallSocketMotor> {
    public static final int BatchTypeId = 52;
    public static final int PRESTEP_VECTORS = 8; // LocalOffsetB(3), TargetVelocityLocalA(3), MotorSettings(2)
    public static final int DOFS = 3;

    public Vector3 LocalOffsetB = new Vector3();
    public Vector3 TargetVelocityLocalA = new Vector3();
    public MotorSettings Settings = new MotorSettings();

    public BallSocketMotor() {
    }

    public BallSocketMotor(Vector3 localOffsetB, Vector3 targetVelocityLocalA, MotorSettings settings) {
        this.LocalOffsetB = localOffsetB.copy();
        this.TargetVelocityLocalA = targetVelocityLocalA.copy();
        this.Settings = settings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return BallSocketMotorTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new BallSocketMotorTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertValid(Settings, "BallSocketMotor");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffsetB);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, TargetVelocityLocalA);
        TypeBatch.writeLaneMotor(mem, base, 6, innerIndex, Settings);
    }

    @Override
    public BallSocketMotor BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new BallSocketMotor(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneMotor(mem, base, 6, innerIndex));
    }

    public static final class BallSocketMotorFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final BallSocketMotorFunctions INSTANCE = new BallSocketMotorFunctions();

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide localOffsetB = TypeBatch.readVector3Wide(prestepMem, prestepBase, 0);
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);
            Vector3Wide targetOffsetB = new Vector3Wide(), offsetA = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(localOffsetB, orientationB, targetOffsetB);
            Vector3Wide.Subtract(positionB, positionA, offsetA);
            Vector3Wide.Add(offsetA, targetOffsetB, offsetA);
            BallSocketShared.ApplyImpulse(wsvA, wsvB, offsetA, targetOffsetB, inertiaA, inertiaB, acc);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide localOffsetB = TypeBatch.readVector3Wide(prestepMem, prestepBase, 0);
            Vector3Wide targetVelLocalA = TypeBatch.readVector3Wide(prestepMem, prestepBase, 3);
            MotorSettings.MotorSettingsWide settings = TypeBatch.readMotorWide(prestepMem, prestepBase, 6);
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);

            Vector3Wide targetOffsetB = new Vector3Wide(), offsetA = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(localOffsetB, orientationB, targetOffsetB);
            Vector3Wide.Subtract(positionB, positionA, offsetA);
            Vector3Wide.Add(offsetA, targetOffsetB, offsetA);

            MotorSettings.MotorSettingsWide.SoftnessResult sr = new MotorSettings.MotorSettingsWide.SoftnessResult();
            MotorSettings.MotorSettingsWide.ComputeSoftness(settings, dt, sr);
            Symmetric3x3Wide effectiveMass = new Symmetric3x3Wide();
            BallSocketShared.ComputeEffectiveMass(inertiaA, inertiaB, offsetA, targetOffsetB, sr.EffectiveMassCFMScale, effectiveMass);

            Vector3Wide biasVelocity = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(targetVelLocalA, orientationA, biasVelocity);
            Vector3Wide.Negate(biasVelocity, biasVelocity);

            BallSocketShared.Solve(wsvA, wsvB, offsetA, targetOffsetB, biasVelocity, effectiveMass, sr.SoftnessImpulseScale, sr.MaximumImpulse, acc, inertiaA, inertiaB);
            TypeBatch.writeVector3Wide(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class BallSocketMotorTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = BallSocketMotor.BatchTypeId;

        public BallSocketMotorTypeProcessor() {
            super(BallSocketMotorFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessNoOrientation.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
