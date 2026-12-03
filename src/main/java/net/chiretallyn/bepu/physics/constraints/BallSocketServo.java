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
 * Constrains a point on one body to a point on another body with speed and force limits.
 * <p>Source: {@code BepuPhysics/Constraints/BallSocketServo.cs}</p>
 */
public final class BallSocketServo implements IConstraintDescription.ITwoBodyConstraintDescription<BallSocketServo> {
    public static final int BatchTypeId = 53;
    public static final int PRESTEP_VECTORS = 11; // LocalOffsetA(3), LocalOffsetB(3), Spring(2), Servo(3)
    public static final int DOFS = 3;

    public Vector3 LocalOffsetA = new Vector3();
    public Vector3 LocalOffsetB = new Vector3();
    public SpringSettings SpringSettings = new SpringSettings();
    public ServoSettings ServoSettings = new ServoSettings();

    public BallSocketServo() {
    }

    public BallSocketServo(Vector3 localOffsetA, Vector3 localOffsetB, SpringSettings springSettings, ServoSettings servoSettings) {
        this.LocalOffsetA = localOffsetA.copy();
        this.LocalOffsetB = localOffsetB.copy();
        this.SpringSettings = springSettings.copy();
        this.ServoSettings = servoSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return BallSocketServoTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new BallSocketServoTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertValid(ServoSettings, SpringSettings, "BallSocketServo");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffsetA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalOffsetB);
        TypeBatch.writeLaneSpring(mem, base, 6, innerIndex, SpringSettings);
        TypeBatch.writeLaneServo(mem, base, 8, innerIndex, ServoSettings);
    }

    @Override
    public BallSocketServo BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new BallSocketServo(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 6, innerIndex),
                TypeBatch.readLaneServo(mem, base, 8, innerIndex));
    }

    public static final class BallSocketServoFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final BallSocketServoFunctions INSTANCE = new BallSocketServoFunctions();

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide offsetA = new Vector3Wide(), offsetB = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, offsetA);
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 3), orientationB, offsetB);
            BallSocketShared.ApplyImpulse(wsvA, wsvB, offsetA, offsetB, inertiaA, inertiaB, TypeBatch.readVector3Wide(impulseMem, impulseBase, 0));
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide offsetA = new Vector3Wide(), offsetB = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, offsetA);
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 3), orientationB, offsetB);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 6);
            ServoSettings.ServoSettingsWide servo = TypeBatch.readServoWide(prestepMem, prestepBase, 8);
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);

            SpringSettings.SpringSettingsWide.Springiness sp = new SpringSettings.SpringSettingsWide.Springiness();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, sp);
            Symmetric3x3Wide effectiveMass = new Symmetric3x3Wide();
            BallSocketShared.ComputeEffectiveMass(inertiaA, inertiaB, offsetA, offsetB, sp.EffectiveMassCFMScale, effectiveMass);

            Vector3Wide ab = new Vector3Wide(), anchorB = new Vector3Wide(), error = new Vector3Wide(), biasVelocity = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            Vector3Wide.Add(ab, offsetB, anchorB);
            Vector3Wide.Subtract(anchorB, offsetA, error);
            FloatVector[] maxImpulse = new FloatVector[1];
            net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ComputeClampedBiasVelocity(error, sp.PositionErrorToVelocity, servo, dt, inverseDt, biasVelocity, maxImpulse);

            BallSocketShared.Solve(wsvA, wsvB, offsetA, offsetB, biasVelocity, effectiveMass, sp.SoftnessImpulseScale, maxImpulse[0], acc, inertiaA, inertiaB);
            TypeBatch.writeVector3Wide(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class BallSocketServoTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = BallSocketServo.BatchTypeId;

        public BallSocketServoTypeProcessor() {
            super(BallSocketServoFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessNoPosition.INSTANCE, IBodyAccessFilter.AccessNoPosition.INSTANCE,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
