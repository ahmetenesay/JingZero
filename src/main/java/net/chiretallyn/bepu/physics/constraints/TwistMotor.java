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
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.BodyVelocityWide;
import net.chiretallyn.bepu.utilities.*;

import java.lang.foreign.MemorySegment;

/**
 * Constrains the twist velocity between two bodies to a target.
 * <p>Source: {@code BepuPhysics/Constraints/TwistMotor.cs}</p>
 */
public final class TwistMotor implements IConstraintDescription.ITwoBodyConstraintDescription<TwistMotor> {
    public static final int BatchTypeId = 28;
    public static final int PRESTEP_VECTORS = 9; // LocalAxisA(3), LocalAxisB(3), TargetVelocity(1), Motor(2)
    public static final int DOFS = 1;

    /**
     * Local twist axis attached to body A.
     */
    public Vector3 LocalAxisA = new Vector3(0, 0, 1);
    /**
     * Local twist axis attached to body B.
     */
    public Vector3 LocalAxisB = new Vector3(0, 0, 1);
    /**
     * Goal relative twist velocity around the body axes.
     */
    public float TargetVelocity;
    /**
     * Motor control parameters.
     */
    public MotorSettings Settings = new MotorSettings();

    public TwistMotor() {
    }

    public TwistMotor(Vector3 localAxisA, Vector3 localAxisB, float targetVelocity, MotorSettings settings) {
        this.LocalAxisA = localAxisA.copy();
        this.LocalAxisB = localAxisB.copy();
        this.TargetVelocity = targetVelocity;
        this.Settings = settings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return TwistMotorTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new TwistMotorTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalAxisA, "TwistMotor", "LocalAxisA");
        ConstraintChecker.AssertUnitLength(LocalAxisB, "TwistMotor", "LocalAxisB");
        ConstraintChecker.AssertValid(Settings, "TwistMotor");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalAxisA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalAxisB);
        TypeBatch.writeLaneFloat(mem, base, 6, innerIndex, TargetVelocity);
        TypeBatch.writeLaneMotor(mem, base, 7, innerIndex, Settings);
    }

    @Override
    public TwistMotor BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new TwistMotor(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 6, innerIndex),
                TypeBatch.readLaneMotor(mem, base, 7, innerIndex));
    }

    public static final class TwistMotorFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final TwistMotorFunctions INSTANCE = new TwistMotorFunctions();

        public static void ComputeJacobian(QuaternionWide orientationA, QuaternionWide orientationB,
                                           Vector3Wide localAxisA, Vector3Wide localAxisB, Vector3Wide jacobianA) {
            Vector3Wide axisA = new Vector3Wide(), axisB = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(localAxisA, orientationA, axisA);
            QuaternionWide.TransformWithoutOverlap(localAxisB, orientationB, axisB);
            Vector3Wide.Add(axisA, axisB, jacobianA);
            FloatVector length = Vector3Wide.Length(jacobianA);
            FloatVector safeLen = length.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
            Vector3Wide.Scale(jacobianA, BepuSimd.ONE_F.div(safeLen), jacobianA);
            VectorMask<Float> fallback = length.lt(1e-10f);
            jacobianA.X = jacobianA.X.blend(axisA.X, fallback);
            jacobianA.Y = jacobianA.Y.blend(axisA.Y, fallback);
            jacobianA.Z = jacobianA.Z.blend(axisA.Z, fallback);
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide jacobianA = new Vector3Wide();
            ComputeJacobian(orientationA, orientationB,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3), jacobianA);
            Vector3Wide i2vA = new Vector3Wide(), negI2vB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(jacobianA, inertiaA.InverseInertiaTensor, i2vA);
            Symmetric3x3Wide.TransformWithoutOverlap(jacobianA, inertiaB.InverseInertiaTensor, negI2vB);
            TwistServo.TwistServoFunctions.ApplyImpulse(wsvA.Angular, wsvB.Angular, i2vA, negI2vB,
                    TypeBatch.readFloatVector(impulseMem, impulseBase, 0));
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide jacobianA = new Vector3Wide();
            ComputeJacobian(orientationA, orientationB,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3), jacobianA);

            FloatVector targetVelocity = TypeBatch.readFloatVector(prestepMem, prestepBase, 6);
            MotorSettings.MotorSettingsWide settings = TypeBatch.readMotorWide(prestepMem, prestepBase, 7);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            Vector3Wide i2vA = new Vector3Wide(), negI2vB = new Vector3Wide();
            FloatVector unsoftenedInvEffMass = TwistServo.TwistServoFunctions.ComputeEffectiveMassContributions(
                    inertiaA.InverseInertiaTensor, inertiaB.InverseInertiaTensor, jacobianA, i2vA, negI2vB);

            MotorSettings.MotorSettingsWide.SoftnessResult soft = new MotorSettings.MotorSettingsWide.SoftnessResult();
            MotorSettings.MotorSettingsWide.ComputeSoftness(settings, dt, soft);
            FloatVector effectiveMass = soft.EffectiveMassCFMScale.div(unsoftenedInvEffMass);
            Vector3Wide v2iA = new Vector3Wide();
            Vector3Wide.Scale(jacobianA, effectiveMass, v2iA);

            FloatVector biasImpulse = targetVelocity.mul(effectiveMass);
            Vector3Wide netVel = new Vector3Wide();
            Vector3Wide.Subtract(wsvA.Angular, wsvB.Angular, netVel);
            FloatVector csiVel = Vector3Wide.Dot(netVel, v2iA);
            FloatVector csi = biasImpulse.sub(acc.mul(soft.SoftnessImpulseScale)).sub(csiVel);

            FloatVector prev = acc;
            acc = prev.add(csi).min(soft.MaximumImpulse).max(soft.MaximumImpulse.neg());
            csi = acc.sub(prev);

            TwistServo.TwistServoFunctions.ApplyImpulse(wsvA.Angular, wsvB.Angular, i2vA, negI2vB, csi);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class TwistMotorTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = TwistMotor.BatchTypeId;

        public TwistMotorTypeProcessor() {
            super(TwistMotorFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE);
        }
    }
}
