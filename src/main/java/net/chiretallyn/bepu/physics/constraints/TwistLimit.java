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
 * Constrains two bodies' rotations around attached twist axes to a range of permitted twist angles.
 * <p>Source: {@code BepuPhysics/Constraints/TwistLimit.cs}</p>
 */
public final class TwistLimit implements IConstraintDescription.ITwoBodyConstraintDescription<TwistLimit> {
    public static final int BatchTypeId = 27;
    public static final int PRESTEP_VECTORS = 12; // LocalBasisA(4), LocalBasisB(4), MinAngle(1), MaxAngle(1), Spring(2)
    public static final int DOFS = 1;

    public Quaternion LocalBasisA = Quaternion.Identity();
    public Quaternion LocalBasisB = Quaternion.Identity();
    public float MinimumAngle;
    public float MaximumAngle;
    public SpringSettings SpringSettings = new SpringSettings();

    public TwistLimit() {
    }

    public TwistLimit(Quaternion localBasisA, Quaternion localBasisB, float minimumAngle, float maximumAngle, SpringSettings springSettings) {
        this.LocalBasisA = localBasisA.copy();
        this.LocalBasisB = localBasisB.copy();
        this.MinimumAngle = minimumAngle;
        this.MaximumAngle = maximumAngle;
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return TwistLimitTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new TwistLimitTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalBasisA, "TwistLimit", "LocalBasisA");
        ConstraintChecker.AssertUnitLength(LocalBasisB, "TwistLimit", "LocalBasisB");
        ConstraintChecker.AssertValid(SpringSettings, "TwistLimit");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneQuaternion(mem, base, 0, innerIndex, LocalBasisA);
        TypeBatch.writeLaneQuaternion(mem, base, 4, innerIndex, LocalBasisB);
        TypeBatch.writeLaneFloat(mem, base, 8, innerIndex, MinimumAngle);
        TypeBatch.writeLaneFloat(mem, base, 9, innerIndex, MaximumAngle);
        TypeBatch.writeLaneSpring(mem, base, 10, innerIndex, SpringSettings);
    }

    @Override
    public TwistLimit BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new TwistLimit(
                TypeBatch.readLaneQuaternion(mem, base, 0, innerIndex),
                TypeBatch.readLaneQuaternion(mem, base, 4, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 8, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 9, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 10, innerIndex));
    }

    public static final class TwistLimitFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final TwistLimitFunctions INSTANCE = new TwistLimitFunctions();

        private static FloatVector ComputeJacobian(QuaternionWide oriA, QuaternionWide oriB,
                                                   QuaternionWide localBasisA, QuaternionWide localBasisB,
                                                   FloatVector minAngle, FloatVector maxAngle, Vector3Wide jacA) {
            Vector3Wide basisBX = new Vector3Wide(), basisBZ = new Vector3Wide();
            Matrix3x3Wide basisA = new Matrix3x3Wide();
            TwistServo.TwistServoFunctions.ComputeJacobian(oriA, oriB, localBasisA, localBasisB, basisBX, basisBZ, basisA, jacA);
            FloatVector angle = TwistServo.TwistServoFunctions.ComputeCurrentAngle(basisBX, basisBZ, basisA);
            FloatVector minError = MathHelper.GetSignedAngleDifference(minAngle, angle);
            FloatVector maxError = MathHelper.GetSignedAngleDifference(maxAngle, angle);
            VectorMask<Float> useMin = minError.abs().lt(maxError.abs());
            FloatVector error = maxError.blend(minError.neg(), useMin);
            jacA.X = jacA.X.blend(jacA.X.neg(), useMin);
            jacA.Y = jacA.Y.blend(jacA.Y.neg(), useMin);
            jacA.Z = jacA.Z.blend(jacA.Z.neg(), useMin);
            return error;
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide jacA = new Vector3Wide();
            ComputeJacobian(orientationA, orientationB,
                    TypeBatch.readQuaternionWide(prestepMem, prestepBase, 0),
                    TypeBatch.readQuaternionWide(prestepMem, prestepBase, 4),
                    TypeBatch.readFloatVector(prestepMem, prestepBase, 8),
                    TypeBatch.readFloatVector(prestepMem, prestepBase, 9), jacA);
            Vector3Wide i2vA = new Vector3Wide(), negI2vB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(jacA, inertiaA.InverseInertiaTensor, i2vA);
            Symmetric3x3Wide.TransformWithoutOverlap(jacA, inertiaB.InverseInertiaTensor, negI2vB);
            TwistServo.TwistServoFunctions.ApplyImpulse(wsvA.Angular, wsvB.Angular, i2vA, negI2vB, TypeBatch.readFloatVector(impulseMem, impulseBase, 0));
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide jacA = new Vector3Wide();
            FloatVector error = ComputeJacobian(orientationA, orientationB,
                    TypeBatch.readQuaternionWide(prestepMem, prestepBase, 0),
                    TypeBatch.readQuaternionWide(prestepMem, prestepBase, 4),
                    TypeBatch.readFloatVector(prestepMem, prestepBase, 8),
                    TypeBatch.readFloatVector(prestepMem, prestepBase, 9), jacA);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 10);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            Vector3Wide i2vA = new Vector3Wide(), negI2vB = new Vector3Wide(), v2iA = new Vector3Wide();
            FloatVector[] scalars = new FloatVector[3]; // [0]=posErrToVel, [1]=softnessImpScale, [2]=effectiveMass
            TwistServo.TwistServoFunctions.ComputeEffectiveMass(dt, spring, inertiaA.InverseInertiaTensor, inertiaB.InverseInertiaTensor,
                    jacA, i2vA, negI2vB, v2iA, scalars);

            FloatVector biasVel = error.mul(scalars[0]).blend(error.mul(inverseDt), error.lt(BepuSimd.ZERO_F));
            FloatVector biasImp = biasVel.mul(scalars[2]);

            Vector3Wide netVel = new Vector3Wide();
            Vector3Wide.Subtract(wsvA.Angular, wsvB.Angular, netVel);
            FloatVector csiVel = Vector3Wide.Dot(netVel, v2iA);
            FloatVector csi = biasImp.sub(acc.mul(scalars[1])).sub(csiVel);

            FloatVector[] pair = new FloatVector[]{acc, csi};
            InequalityHelpers.ClampPositive(pair);
            TwistServo.TwistServoFunctions.ApplyImpulse(wsvA.Angular, wsvB.Angular, i2vA, negI2vB, pair[1]);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, pair[0]);
        }
    }

    public static final class TwistLimitTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = TwistLimit.BatchTypeId;

        public TwistLimitTypeProcessor() {
            super(TwistLimitFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE);
        }
    }
}
