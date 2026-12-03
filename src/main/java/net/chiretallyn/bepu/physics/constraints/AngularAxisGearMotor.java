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
 * Constrains body B's angular velocity around an axis anchored to body A to equal body A's velocity around that axis with a scaling factor applied.
 * <p>Source: {@code BepuPhysics/Constraints/AngularAxisGearMotor.cs}</p>
 */
public final class AngularAxisGearMotor implements IConstraintDescription.ITwoBodyConstraintDescription<AngularAxisGearMotor> {
    public static final int BatchTypeId = 54;
    public static final int PRESTEP_VECTORS = 6; // LocalAxisA(3), VelocityScale(1), Motor(2)
    public static final int DOFS = 1;

    /**
     * Axis of rotation in body A's local space.
     */
    public Vector3 LocalAxisA = new Vector3(0, 1, 0);
    /**
     * <p>Scale to apply to body A's velocity around the axis to get body B's target velocity.</p>
     * <p>In other words, a VelocityScale of 2 means that body A could have a velocity of 3 while body B has a velocity of 6.</p>
     */
    public float VelocityScale = 1.0f;
    /**
     * Motor control parameters.
     */
    public MotorSettings Settings = new MotorSettings();

    public AngularAxisGearMotor() {
    }

    public AngularAxisGearMotor(Vector3 localAxisA, float velocityScale, MotorSettings settings) {
        this.LocalAxisA = localAxisA.copy();
        this.VelocityScale = velocityScale;
        this.Settings = settings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return AngularAxisGearMotorTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new AngularAxisGearMotorTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalAxisA, "AngularAxisGearMotor", "LocalAxisA");
        ConstraintChecker.AssertValid(Settings, "AngularAxisGearMotor");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalAxisA);
        TypeBatch.writeLaneFloat(mem, base, 3, innerIndex, VelocityScale);
        TypeBatch.writeLaneMotor(mem, base, 4, innerIndex, Settings);
    }

    @Override
    public AngularAxisGearMotor BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new AngularAxisGearMotor(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 3, innerIndex),
                TypeBatch.readLaneMotor(mem, base, 4, innerIndex));
    }

    public static final class AngularAxisGearMotorFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final AngularAxisGearMotorFunctions INSTANCE = new AngularAxisGearMotorFunctions();

        public static void ApplyImpulse(Vector3Wide impulseToVelocityA, Vector3Wide negatedImpulseToVelocityB,
                                        FloatVector csi, Vector3Wide angularVelocityA, Vector3Wide angularVelocityB) {
            angularVelocityA.X = angularVelocityA.X.add(impulseToVelocityA.X.mul(csi));
            angularVelocityA.Y = angularVelocityA.Y.add(impulseToVelocityA.Y.mul(csi));
            angularVelocityA.Z = angularVelocityA.Z.add(impulseToVelocityA.Z.mul(csi));
            angularVelocityB.X = angularVelocityB.X.sub(negatedImpulseToVelocityB.X.mul(csi));
            angularVelocityB.Y = angularVelocityB.Y.sub(negatedImpulseToVelocityB.Y.mul(csi));
            angularVelocityB.Z = angularVelocityB.Z.sub(negatedImpulseToVelocityB.Z.mul(csi));
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide axis = new Vector3Wide(), jA = new Vector3Wide(), i2vA = new Vector3Wide(), negI2vB = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, axis);
            Vector3Wide.Scale(axis, TypeBatch.readFloatVector(prestepMem, prestepBase, 3), jA);
            Symmetric3x3Wide.TransformWithoutOverlap(jA, inertiaA.InverseInertiaTensor, i2vA);
            Symmetric3x3Wide.TransformWithoutOverlap(axis, inertiaB.InverseInertiaTensor, negI2vB);
            ApplyImpulse(i2vA, negI2vB, TypeBatch.readFloatVector(impulseMem, impulseBase, 0), wsvA.Angular, wsvB.Angular);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide axis = new Vector3Wide(), jA = new Vector3Wide(), i2vA = new Vector3Wide(), negI2vB = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, axis);
            Vector3Wide.Scale(axis, TypeBatch.readFloatVector(prestepMem, prestepBase, 3), jA);
            Symmetric3x3Wide.TransformWithoutOverlap(jA, inertiaA.InverseInertiaTensor, i2vA);
            FloatVector contribA = Vector3Wide.Dot(jA, i2vA);
            Symmetric3x3Wide.TransformWithoutOverlap(axis, inertiaB.InverseInertiaTensor, negI2vB);
            FloatVector contribB = Vector3Wide.Dot(axis, negI2vB);

            MotorSettings.MotorSettingsWide settings = TypeBatch.readMotorWide(prestepMem, prestepBase, 4);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            MotorSettings.MotorSettingsWide.SoftnessResult soft = new MotorSettings.MotorSettingsWide.SoftnessResult();
            MotorSettings.MotorSettingsWide.ComputeSoftness(settings, dt, soft);
            FloatVector effectiveMass = soft.EffectiveMassCFMScale.div(contribA.add(contribB));

            FloatVector unscaledCSVA = Vector3Wide.Dot(wsvA.Angular, jA);
            FloatVector negatedCSVB = Vector3Wide.Dot(wsvB.Angular, axis);
            FloatVector csi = negatedCSVB.sub(unscaledCSVA).mul(effectiveMass).sub(acc.mul(soft.SoftnessImpulseScale));
            FloatVector[] pair = new FloatVector[]{acc, csi};
            ServoSettings.ServoSettingsWide.ClampImpulse(soft.MaximumImpulse, pair);
            // Apply incremental impulse csi (pair[1]) rather than full accumulated impulse
            ApplyImpulse(i2vA, negI2vB, pair[1], wsvA.Angular, wsvB.Angular);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, pair[0]);
        }
    }

    public static final class AngularAxisGearMotorTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = AngularAxisGearMotor.BatchTypeId;

        public AngularAxisGearMotorTypeProcessor() {
            super(AngularAxisGearMotorFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngularWithoutPose.INSTANCE,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngularWithoutPose.INSTANCE);
        }
    }
}
