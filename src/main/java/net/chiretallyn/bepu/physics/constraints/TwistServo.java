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
 * Constrains two bodies to maintain a target twist angle around body-attached axes.
 * <p>Source: {@code BepuPhysics/Constraints/TwistServo.cs}</p>
 */
public final class TwistServo implements IConstraintDescription.ITwoBodyConstraintDescription<TwistServo> {
    public static final int BatchTypeId = 26;
    public static final int PRESTEP_VECTORS = 14; // LocalBasisA(4), LocalBasisB(4), TargetAngle(1), Spring(2), Servo(3)
    public static final int DOFS = 1;

    /**
     * Local space basis attached to body A against which to measure body B's transformed axis. Expressed as a 3x3 rotation matrix, the X axis corresponds with 0 degrees,
     * the Y axis corresponds to 90 degrees, and the -Z axis is the twist axis. When viewed along the twist axis, positive change in angle causes counterclockwise rotation in right handed coordinates.
     */
    public Quaternion LocalBasisA = Quaternion.Identity();
    /**
     * Local space basis attached to body B that will be measured against body A's basis.
     * Expressed as a 3x3 rotation matrix, the transformed X axis will be measured against A's X and Y axes. The Z axis is the twist axis.
     */
    public Quaternion LocalBasisB = Quaternion.Identity();
    /**
     * Target angle between B's axis to measure and A's measurement axis.
     */
    public float TargetAngle;
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();
    /**
     * Servo control parameters.
     */
    public ServoSettings ServoSettings = new ServoSettings();

    public TwistServo() {
    }

    public TwistServo(Quaternion localBasisA, Quaternion localBasisB, float targetAngle,
                      SpringSettings springSettings, ServoSettings servoSettings) {
        this.LocalBasisA = localBasisA.copy();
        this.LocalBasisB = localBasisB.copy();
        this.TargetAngle = targetAngle;
        this.SpringSettings = springSettings.copy();
        this.ServoSettings = servoSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return TwistServoTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new TwistServoTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalBasisA, "TwistServo", "LocalBasisA");
        ConstraintChecker.AssertUnitLength(LocalBasisB, "TwistServo", "LocalBasisB");
        ConstraintChecker.AssertValid(ServoSettings, SpringSettings, "TwistServo");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneQuaternion(mem, base, 0, innerIndex, LocalBasisA);
        TypeBatch.writeLaneQuaternion(mem, base, 4, innerIndex, LocalBasisB);
        TypeBatch.writeLaneFloat(mem, base, 8, innerIndex, TargetAngle);
        TypeBatch.writeLaneSpring(mem, base, 9, innerIndex, SpringSettings);
        TypeBatch.writeLaneServo(mem, base, 11, innerIndex, ServoSettings);
    }

    @Override
    public TwistServo BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new TwistServo(
                TypeBatch.readLaneQuaternion(mem, base, 0, innerIndex),
                TypeBatch.readLaneQuaternion(mem, base, 4, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 8, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 9, innerIndex),
                TypeBatch.readLaneServo(mem, base, 11, innerIndex));
    }

    public static final class TwistServoFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final TwistServoFunctions INSTANCE = new TwistServoFunctions();

        public static void ComputeJacobian(QuaternionWide orientationA, QuaternionWide orientationB,
                                           QuaternionWide localBasisA, QuaternionWide localBasisB,
                                           Vector3Wide basisBX, Vector3Wide basisBZ,
                                           Matrix3x3Wide basisA, Vector3Wide jacobianA) {
            QuaternionWide basisQuaternionA = new QuaternionWide();
            QuaternionWide basisQuaternionB = new QuaternionWide();
            QuaternionWide.ConcatenateWithoutOverlap(localBasisA, orientationA, basisQuaternionA);
            QuaternionWide.ConcatenateWithoutOverlap(localBasisB, orientationB, basisQuaternionB);

            QuaternionWide.TransformUnitXZ(basisQuaternionB, basisBX, basisBZ);
            Matrix3x3Wide.CreateFromQuaternion(basisQuaternionA, basisA);
            Vector3Wide.Add(basisA.Z, basisBZ, jacobianA);
            FloatVector length = Vector3Wide.Length(jacobianA);
            FloatVector safeLen = length.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
            Vector3Wide.Scale(jacobianA, BepuSimd.ONE_F.div(safeLen), jacobianA);
            VectorMask<Float> fallback = length.lt(1e-10f);
            jacobianA.X = jacobianA.X.blend(basisA.Z.X, fallback);
            jacobianA.Y = jacobianA.Y.blend(basisA.Z.Y, fallback);
            jacobianA.Z = jacobianA.Z.blend(basisA.Z.Z, fallback);
        }

        public static void ComputeJacobian(QuaternionWide orientationA, QuaternionWide orientationB,
                                           QuaternionWide localBasisA, QuaternionWide localBasisB,
                                           Vector3Wide jacobianA) {
            QuaternionWide basisQuaternionA = new QuaternionWide();
            QuaternionWide basisQuaternionB = new QuaternionWide();
            QuaternionWide.ConcatenateWithoutOverlap(localBasisA, orientationA, basisQuaternionA);
            QuaternionWide.ConcatenateWithoutOverlap(localBasisB, orientationB, basisQuaternionB);

            Vector3Wide basisAZ = new Vector3Wide();
            Vector3Wide basisBZ = new Vector3Wide();
            QuaternionWide.TransformUnitZ(basisQuaternionA, basisAZ);
            QuaternionWide.TransformUnitZ(basisQuaternionB, basisBZ);
            Vector3Wide.Add(basisAZ, basisBZ, jacobianA);
            FloatVector length = Vector3Wide.Length(jacobianA);
            FloatVector safeLen = length.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
            Vector3Wide.Scale(jacobianA, BepuSimd.ONE_F.div(safeLen), jacobianA);
            VectorMask<Float> fallback = length.lt(1e-10f);
            jacobianA.X = jacobianA.X.blend(basisAZ.X, fallback);
            jacobianA.Y = jacobianA.Y.blend(basisAZ.Y, fallback);
            jacobianA.Z = jacobianA.Z.blend(basisAZ.Z, fallback);
        }

        public static FloatVector ComputeCurrentAngle(Vector3Wide basisBX, Vector3Wide basisBZ, Matrix3x3Wide basisA) {
            QuaternionWide aligningRotation = new QuaternionWide();
            QuaternionWide.GetQuaternionBetweenNormalizedVectors(basisBZ, basisA.Z, aligningRotation);
            Vector3Wide alignedBasisBX = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(basisBX, aligningRotation, alignedBasisBX);
            FloatVector x = Vector3Wide.Dot(alignedBasisBX, basisA.X);
            FloatVector y = Vector3Wide.Dot(alignedBasisBX, basisA.Y);
            FloatVector absAngle = MathHelper.Acos(x);
            return absAngle.blend(absAngle.neg(), y.lt(BepuSimd.ZERO_F));
        }

        public static FloatVector ComputeEffectiveMassContributions(
                Symmetric3x3Wide inverseInertiaA, Symmetric3x3Wide inverseInertiaB, Vector3Wide jacobianA,
                Vector3Wide impulseToVelocityA, Vector3Wide negatedImpulseToVelocityB) {
            Symmetric3x3Wide.TransformWithoutOverlap(jacobianA, inverseInertiaA, impulseToVelocityA);
            Symmetric3x3Wide.TransformWithoutOverlap(jacobianA, inverseInertiaB, negatedImpulseToVelocityB);
            FloatVector angularA = Vector3Wide.Dot(impulseToVelocityA, jacobianA);
            FloatVector angularB = Vector3Wide.Dot(negatedImpulseToVelocityB, jacobianA);
            return angularA.add(angularB);
        }

        /**
         * Computes effective mass terms; {@code scalarsOut} receives
         * {@code [0]=positionErrorToVelocity, [1]=softnessImpulseScale, [2]=effectiveMass}.
         */
        public static void ComputeEffectiveMass(float dt, SpringSettings.SpringSettingsWide springSettings,
                                                Symmetric3x3Wide inverseInertiaA, Symmetric3x3Wide inverseInertiaB,
                                                Vector3Wide jacobianA, Vector3Wide impulseToVelocityA,
                                                Vector3Wide negatedImpulseToVelocityB, Vector3Wide velocityToImpulseA,
                                                FloatVector[] scalarsOut) {
            FloatVector unsoftenedInvEffMass = ComputeEffectiveMassContributions(
                    inverseInertiaA, inverseInertiaB, jacobianA, impulseToVelocityA, negatedImpulseToVelocityB);
            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(springSettings, dt, springRes);
            FloatVector effectiveMass = springRes.EffectiveMassCFMScale.div(unsoftenedInvEffMass);
            Vector3Wide.Scale(jacobianA, effectiveMass, velocityToImpulseA);
            scalarsOut[0] = springRes.PositionErrorToVelocity;
            scalarsOut[1] = springRes.SoftnessImpulseScale;
            scalarsOut[2] = effectiveMass;
        }

        public static void ApplyImpulse(Vector3Wide angularVelocityA, Vector3Wide angularVelocityB,
                                        Vector3Wide impulseToVelocityA, Vector3Wide negatedImpulseToVelocityB,
                                        FloatVector csi) {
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
            Vector3Wide jacobianA = new Vector3Wide();
            ComputeJacobian(orientationA, orientationB,
                    TypeBatch.readQuaternionWide(prestepMem, prestepBase, 0),
                    TypeBatch.readQuaternionWide(prestepMem, prestepBase, 4),
                    jacobianA);
            Vector3Wide i2vA = new Vector3Wide(), negI2vB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(jacobianA, inertiaA.InverseInertiaTensor, i2vA);
            Symmetric3x3Wide.TransformWithoutOverlap(jacobianA, inertiaB.InverseInertiaTensor, negI2vB);
            ApplyImpulse(wsvA.Angular, wsvB.Angular, i2vA, negI2vB, TypeBatch.readFloatVector(impulseMem, impulseBase, 0));
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide basisBX = new Vector3Wide(), basisBZ = new Vector3Wide(), jacobianA = new Vector3Wide();
            Matrix3x3Wide basisA = new Matrix3x3Wide();
            ComputeJacobian(orientationA, orientationB,
                    TypeBatch.readQuaternionWide(prestepMem, prestepBase, 0),
                    TypeBatch.readQuaternionWide(prestepMem, prestepBase, 4),
                    basisBX, basisBZ, basisA, jacobianA);

            FloatVector targetAngle = TypeBatch.readFloatVector(prestepMem, prestepBase, 8);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 9);
            ServoSettings.ServoSettingsWide servo = TypeBatch.readServoWide(prestepMem, prestepBase, 11);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            Vector3Wide i2vA = new Vector3Wide(), negI2vB = new Vector3Wide(), v2iA = new Vector3Wide();
            FloatVector[] scalars = new FloatVector[3];
            ComputeEffectiveMass(dt, spring, inertiaA.InverseInertiaTensor, inertiaB.InverseInertiaTensor,
                    jacobianA, i2vA, negI2vB, v2iA, scalars);

            FloatVector angle = ComputeCurrentAngle(basisBX, basisBZ, basisA);
            FloatVector error = MathHelper.GetSignedAngleDifference(targetAngle, angle);

            FloatVector[] maxImp = new FloatVector[1];
            FloatVector clampedBiasVel = net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ComputeClampedBiasVelocity(
                    error, scalars[0], servo, dt, inverseDt, maxImp);
            FloatVector biasImpulse = clampedBiasVel.mul(scalars[2]);

            Vector3Wide netVel = new Vector3Wide();
            Vector3Wide.Subtract(wsvA.Angular, wsvB.Angular, netVel);
            FloatVector csiVel = Vector3Wide.Dot(netVel, v2iA);
            FloatVector csi = biasImpulse.sub(acc.mul(scalars[1])).sub(csiVel);

            FloatVector prev = acc;
            acc = prev.add(csi).max(maxImp[0].neg()).min(maxImp[0]);
            csi = acc.sub(prev);

            ApplyImpulse(wsvA.Angular, wsvB.Angular, i2vA, negI2vB, csi);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class TwistServoTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = TwistServo.BatchTypeId;

        public TwistServoTypeProcessor() {
            super(TwistServoFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE);
        }
    }
}
