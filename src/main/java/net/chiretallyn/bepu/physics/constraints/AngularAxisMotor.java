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
 * Constrains the relative angular velocity of two bodies around a local axis attached to body A to a target velocity.
 * <p>Source: {@code BepuPhysics/Constraints/AngularAxisMotor.cs}</p>
 */
public final class AngularAxisMotor implements IConstraintDescription.ITwoBodyConstraintDescription<AngularAxisMotor> {
    public static final int BatchTypeId = 41;
    public static final int PRESTEP_VECTORS = 6; // LocalAxisA(3), TargetVelocity(1), Motor(2)
    public static final int DOFS = 1;

    /**
     * Axis of rotation in body A's local space.
     */
    public Vector3 LocalAxisA = new Vector3(0, 1, 0);
    /**
     * Target relative angular velocity around the axis.
     */
    public float TargetVelocity;
    /**
     * Motor control parameters.
     */
    public MotorSettings Settings = new MotorSettings();

    public AngularAxisMotor() {
    }

    public AngularAxisMotor(Vector3 localAxisA, float targetVelocity, MotorSettings settings) {
        this.LocalAxisA = localAxisA.copy();
        this.TargetVelocity = targetVelocity;
        this.Settings = settings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return AngularAxisMotorTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new AngularAxisMotorTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalAxisA, "AngularAxisMotor", "LocalAxisA");
        ConstraintChecker.AssertValid(Settings, "AngularAxisMotor");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalAxisA);
        TypeBatch.writeLaneFloat(mem, base, 3, innerIndex, TargetVelocity);
        TypeBatch.writeLaneMotor(mem, base, 4, innerIndex, Settings);
    }

    @Override
    public AngularAxisMotor BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new AngularAxisMotor(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 3, innerIndex),
                TypeBatch.readLaneMotor(mem, base, 4, innerIndex));
    }

    public static final class AngularAxisMotorFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final AngularAxisMotorFunctions INSTANCE = new AngularAxisMotorFunctions();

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
            Vector3Wide axis = new Vector3Wide(), jIA = new Vector3Wide(), jIB = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, axis);
            Symmetric3x3Wide.TransformWithoutOverlap(axis, inertiaA.InverseInertiaTensor, jIA);
            Symmetric3x3Wide.TransformWithoutOverlap(axis, inertiaB.InverseInertiaTensor, jIB);
            ApplyImpulse(jIA, jIB, TypeBatch.readFloatVector(impulseMem, impulseBase, 0), wsvA.Angular, wsvB.Angular);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide jA = new Vector3Wide(), jIA = new Vector3Wide(), jIB = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, jA);
            Symmetric3x3Wide.TransformWithoutOverlap(jA, inertiaA.InverseInertiaTensor, jIA);
            FloatVector contribA = Vector3Wide.Dot(jA, jIA);
            Symmetric3x3Wide.TransformWithoutOverlap(jA, inertiaB.InverseInertiaTensor, jIB);
            FloatVector contribB = Vector3Wide.Dot(jA, jIB);

            FloatVector targetVel = TypeBatch.readFloatVector(prestepMem, prestepBase, 3);
            MotorSettings.MotorSettingsWide settings = TypeBatch.readMotorWide(prestepMem, prestepBase, 4);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            MotorSettings.MotorSettingsWide.SoftnessResult soft = new MotorSettings.MotorSettingsWide.SoftnessResult();
            MotorSettings.MotorSettingsWide.ComputeSoftness(settings, dt, soft);

            FloatVector csi = targetVel.add(Vector3Wide.Dot(wsvB.Angular, jA)).sub(Vector3Wide.Dot(wsvA.Angular, jA))
                    .mul(soft.EffectiveMassCFMScale).div(contribA.add(contribB))
                    .sub(acc.mul(soft.SoftnessImpulseScale));
            FloatVector[] pair = new FloatVector[]{acc, csi};
            ServoSettings.ServoSettingsWide.ClampImpulse(soft.MaximumImpulse, pair);
            ApplyImpulse(jIA, jIB, pair[1], wsvA.Angular, wsvB.Angular);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, pair[0]);
        }
    }

    public static final class AngularAxisMotorTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = AngularAxisMotor.BatchTypeId;

        public AngularAxisMotorTypeProcessor() {
            super(AngularAxisMotorFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngularWithoutPose.INSTANCE,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE);
        }
    }
}
