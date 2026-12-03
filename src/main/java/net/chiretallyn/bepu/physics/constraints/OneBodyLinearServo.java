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
 * Constrains a point on a body to a target location.
 * <p>Source: {@code BepuPhysics/Constraints/OneBodyLinearServo.cs}</p>
 */
public final class OneBodyLinearServo implements IConstraintDescription.IOneBodyConstraintDescription<OneBodyLinearServo> {
    public static final int BatchTypeId = 44;
    public static final int PRESTEP_VECTORS = 11; // LocalOffset(3), Target(3), Spring(2), Servo(3)
    public static final int DOFS = 3;

    /**
     * Offset to the attachment point in the local space of the body.
     */
    public Vector3 LocalOffset = Vector3.Zero();
    /**
     * Target position.
     */
    public Vector3 Target = Vector3.Zero();
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();
    /**
     * Servo control parameters.
     */
    public ServoSettings ServoSettings = new ServoSettings();

    public OneBodyLinearServo() {
    }

    public OneBodyLinearServo(Vector3 localOffset, Vector3 target, SpringSettings springSettings, ServoSettings servoSettings) {
        this.LocalOffset = localOffset.copy();
        this.Target = target.copy();
        this.SpringSettings = springSettings.copy();
        this.ServoSettings = servoSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return OneBodyLinearServoTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new OneBodyLinearServoTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertValid(ServoSettings, SpringSettings, "OneBodyLinearServo");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffset);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, Target);
        TypeBatch.writeLaneSpring(mem, base, 6, innerIndex, SpringSettings);
        TypeBatch.writeLaneServo(mem, base, 8, innerIndex, ServoSettings);
    }

    @Override
    public OneBodyLinearServo BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new OneBodyLinearServo(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 6, innerIndex),
                TypeBatch.readLaneServo(mem, base, 8, innerIndex));
    }

    public static final class OneBodyLinearServoFunctions implements OneBodyTypeProcessor.IOneBodyConstraintFunctions {
        public static final OneBodyLinearServoFunctions INSTANCE = new OneBodyLinearServoFunctions();

        public static void ComputeTransforms(Vector3Wide localOffset, QuaternionWide orientation, FloatVector effectiveMassCFMScale,
                                             BodyInertia.BodyInertiaWide inertia, Vector3Wide offset, Symmetric3x3Wide effectiveMass) {
            QuaternionWide.TransformWithoutOverlap(localOffset, orientation, offset);
            Symmetric3x3Wide invEff = new Symmetric3x3Wide();
            Symmetric3x3Wide.SkewSandwichWithoutOverlap(offset, inertia.InverseInertiaTensor, invEff);
            invEff.XX = invEff.XX.add(inertia.InverseMass);
            invEff.YY = invEff.YY.add(inertia.InverseMass);
            invEff.ZZ = invEff.ZZ.add(inertia.InverseMass);
            Symmetric3x3Wide.Invert(invEff, effectiveMass);
            Symmetric3x3Wide.Scale(effectiveMass, effectiveMassCFMScale, effectiveMass);
        }

        public static void ApplyImpulse(Vector3Wide offset, BodyInertia.BodyInertiaWide inertia,
                                        BodyVelocityWide velocityA, Vector3Wide csi) {
            Vector3Wide wsi = new Vector3Wide(), change = new Vector3Wide();
            Vector3Wide.CrossWithoutOverlap(offset, csi, wsi);
            Symmetric3x3Wide.TransformWithoutOverlap(wsi, inertia.InverseInertiaTensor, change);
            Vector3Wide.Add(velocityA.Angular, change, velocityA.Angular);
            Vector3Wide.Scale(csi, inertia.InverseMass, change);
            Vector3Wide.Add(velocityA.Linear, change, velocityA.Linear);
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA) {
            Vector3Wide offset = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, offset);
            ApplyImpulse(offset, inertiaA, wsvA, TypeBatch.readVector3Wide(impulseMem, impulseBase, 0));
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA) {
            Vector3Wide offset = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, offset);
            Vector3Wide target = TypeBatch.readVector3Wide(prestepMem, prestepBase, 3);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 6);
            ServoSettings.ServoSettingsWide servo = TypeBatch.readServoWide(prestepMem, prestepBase, 8);
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);

            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, springRes);

            Vector3Wide worldGrab = new Vector3Wide(), error = new Vector3Wide(), biasVel = new Vector3Wide();
            Vector3Wide.Add(offset, positionA, worldGrab);
            Vector3Wide.Subtract(target, worldGrab, error);
            FloatVector[] maxImp = new FloatVector[1];
            net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ComputeClampedBiasVelocity(error, springRes.PositionErrorToVelocity, servo, dt, inverseDt, biasVel, maxImp);

            Vector3Wide angCross = new Vector3Wide(), csv = new Vector3Wide();
            Vector3Wide.CrossWithoutOverlap(wsvA.Angular, offset, angCross);
            csv.X = biasVel.X.sub(angCross.X).sub(wsvA.Linear.X);
            csv.Y = biasVel.Y.sub(angCross.Y).sub(wsvA.Linear.Y);
            csv.Z = biasVel.Z.sub(angCross.Z).sub(wsvA.Linear.Z);

            Symmetric3x3Wide invEff = new Symmetric3x3Wide(), eff = new Symmetric3x3Wide();
            Symmetric3x3Wide.SkewSandwichWithoutOverlap(offset, inertiaA.InverseInertiaTensor, invEff);
            invEff.XX = invEff.XX.add(inertiaA.InverseMass);
            invEff.YY = invEff.YY.add(inertiaA.InverseMass);
            invEff.ZZ = invEff.ZZ.add(inertiaA.InverseMass);
            Symmetric3x3Wide.Invert(invEff, eff);

            Vector3Wide csi = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(csv, eff, csi);
            csi.X = csi.X.mul(springRes.EffectiveMassCFMScale).sub(acc.X.mul(springRes.SoftnessImpulseScale));
            csi.Y = csi.Y.mul(springRes.EffectiveMassCFMScale).sub(acc.Y.mul(springRes.SoftnessImpulseScale));
            csi.Z = csi.Z.mul(springRes.EffectiveMassCFMScale).sub(acc.Z.mul(springRes.SoftnessImpulseScale));

            net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ClampImpulse(maxImp[0], acc, csi);
            ApplyImpulse(offset, inertiaA, wsvA, csi);
            TypeBatch.writeVector3Wide(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class OneBodyLinearServoTypeProcessor extends OneBodyTypeProcessor {
        public static final int BatchTypeId = OneBodyLinearServo.BatchTypeId;

        public OneBodyLinearServoTypeProcessor() {
            super(OneBodyLinearServoFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
