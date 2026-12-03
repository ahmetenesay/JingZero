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
import net.chiretallyn.bepu.physics.Helpers;
import net.chiretallyn.bepu.utilities.*;

import java.lang.foreign.MemorySegment;

/**
 * Angular component of a hinge. Constrains the angular degrees of freedom of two bodies so they can only rotate around the hinge axis.
 * <p>Source: {@code BepuPhysics/Constraints/AngularHinge.cs}</p>
 */
public final class AngularHinge implements IConstraintDescription.ITwoBodyConstraintDescription<AngularHinge> {
    public static final int BatchTypeId = 23;
    public static final int PRESTEP_VECTORS = 8; // LocalHingeAxisA(3), LocalHingeAxisB(3), Spring(2)
    public static final int DOFS = 2;

    public Vector3 LocalHingeAxisA = new Vector3(0, 1, 0);
    public Vector3 LocalHingeAxisB = new Vector3(0, 1, 0);
    public SpringSettings SpringSettings = new SpringSettings();

    public AngularHinge() {
    }

    public AngularHinge(Vector3 localHingeAxisA, Vector3 localHingeAxisB, SpringSettings springSettings) {
        this.LocalHingeAxisA = localHingeAxisA.copy();
        this.LocalHingeAxisB = localHingeAxisB.copy();
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return AngularHingeTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new AngularHingeTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalHingeAxisA, "AngularHinge", "LocalHingeAxisA");
        ConstraintChecker.AssertUnitLength(LocalHingeAxisB, "AngularHinge", "LocalHingeAxisB");
        ConstraintChecker.AssertValid(SpringSettings, "AngularHinge");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalHingeAxisA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalHingeAxisB);
        TypeBatch.writeLaneSpring(mem, base, 6, innerIndex, SpringSettings);
    }

    @Override
    public AngularHinge BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new AngularHinge(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 6, innerIndex));
    }

    public static final class AngularHingeFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final AngularHingeFunctions INSTANCE = new AngularHingeFunctions();

        public static void GetErrorAngles(Vector3Wide hingeAxisA, Vector3Wide hingeAxisB, Matrix2x3Wide jacobianA, Vector2Wide errorAngles) {
            FloatVector hDotX = Vector3Wide.Dot(hingeAxisB, jacobianA.X);
            FloatVector hDotY = Vector3Wide.Dot(hingeAxisB, jacobianA.Y);
            Vector3Wide toRemoveX = new Vector3Wide(), toRemoveY = new Vector3Wide();
            Vector3Wide.Scale(jacobianA.X, hDotX, toRemoveX);
            Vector3Wide.Scale(jacobianA.Y, hDotY, toRemoveY);
            Vector3Wide onPlaneX = new Vector3Wide(), onPlaneY = new Vector3Wide();
            Vector3Wide.Subtract(hingeAxisB, toRemoveX, onPlaneX);
            Vector3Wide.Subtract(hingeAxisB, toRemoveY, onPlaneY);

            FloatVector xLen = Vector3Wide.Length(onPlaneX);
            FloatVector yLen = Vector3Wide.Length(onPlaneY);
            FloatVector eps = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-7f);
            Vector3Wide.Scale(onPlaneX, BepuSimd.ONE_F.div(xLen.max(eps)), onPlaneX);
            Vector3Wide.Scale(onPlaneY, BepuSimd.ONE_F.div(yLen.max(eps)), onPlaneY);

            VectorMask<Float> fbX = xLen.lt(eps);
            VectorMask<Float> fbY = yLen.lt(eps);
            onPlaneX.X = onPlaneX.X.blend(hingeAxisA.X, fbX);
            onPlaneX.Y = onPlaneX.Y.blend(hingeAxisA.Y, fbX);
            onPlaneX.Z = onPlaneX.Z.blend(hingeAxisA.Z, fbX);
            onPlaneY.X = onPlaneY.X.blend(hingeAxisA.X, fbY);
            onPlaneY.Y = onPlaneY.Y.blend(hingeAxisA.Y, fbY);
            onPlaneY.Z = onPlaneY.Z.blend(hingeAxisA.Z, fbY);

            FloatVector hbxha = Vector3Wide.Dot(onPlaneX, hingeAxisA);
            FloatVector hbyha = Vector3Wide.Dot(onPlaneY, hingeAxisA);
            FloatVector ax = MathHelper.Acos(hbxha);
            FloatVector ay = MathHelper.Acos(hbyha);
            FloatVector hbxay = Vector3Wide.Dot(onPlaneX, jacobianA.Y);
            FloatVector hbyax = Vector3Wide.Dot(onPlaneY, jacobianA.X);
            errorAngles.X = ax.neg().blend(ax, hbxay.lt(BepuSimd.ZERO_F));
            errorAngles.Y = ay.blend(ay.neg(), hbyax.lt(BepuSimd.ZERO_F));
        }

        private static void ApplyImpulse(Matrix2x3Wide impulseToVelocityA, Matrix2x3Wide negatedImpulseToVelocityB,
                                         Vector2Wide csi, Vector3Wide angularVelocityA, Vector3Wide angularVelocityB) {
            Vector3Wide change = new Vector3Wide();
            Matrix2x3Wide.Transform(csi, impulseToVelocityA, change);
            Vector3Wide.Add(angularVelocityA, change, angularVelocityA);
            Matrix2x3Wide.Transform(csi, negatedImpulseToVelocityB, change);
            Vector3Wide.Subtract(angularVelocityB, change, angularVelocityB);
        }

        private static void ComputeJacobians(Vector3Wide localHingeAxisA, QuaternionWide orientationA,
                                             Vector3Wide hingeAxisA, Matrix2x3Wide jacobianA) {
            Vector3Wide localAX = new Vector3Wide(), localAY = new Vector3Wide();
            Helpers.BuildOrthonormalBasis(localHingeAxisA, localAX, localAY);
            Matrix3x3Wide oriMat = new Matrix3x3Wide();
            Matrix3x3Wide.CreateFromQuaternion(orientationA, oriMat);
            Matrix3x3Wide.TransformWithoutOverlap(localHingeAxisA, oriMat, hingeAxisA);
            Matrix3x3Wide.TransformWithoutOverlap(localAX, oriMat, jacobianA.X);
            Matrix3x3Wide.TransformWithoutOverlap(localAY, oriMat, jacobianA.Y);
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide hingeAxisA = new Vector3Wide();
            Matrix2x3Wide jacobianA = new Matrix2x3Wide();
            ComputeJacobians(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, hingeAxisA, jacobianA);
            Matrix2x3Wide i2vA = new Matrix2x3Wide(), negI2vB = new Matrix2x3Wide();
            Symmetric3x3Wide.MultiplyWithoutOverlap(jacobianA, inertiaA.InverseInertiaTensor, i2vA);
            Symmetric3x3Wide.MultiplyWithoutOverlap(jacobianA, inertiaB.InverseInertiaTensor, negI2vB);
            ApplyImpulse(i2vA, negI2vB, TypeBatch.readVector2Wide(impulseMem, impulseBase, 0), wsvA.Angular, wsvB.Angular);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide hingeAxisA = new Vector3Wide(), hingeAxisB = new Vector3Wide();
            Matrix2x3Wide jacobianA = new Matrix2x3Wide();
            ComputeJacobians(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, hingeAxisA, jacobianA);
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 3), orientationB, hingeAxisB);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 6);
            Vector2Wide acc = TypeBatch.readVector2Wide(impulseMem, impulseBase, 0);

            Matrix2x3Wide i2vA = new Matrix2x3Wide(), negI2vB = new Matrix2x3Wide();
            Symmetric3x3Wide.MultiplyWithoutOverlap(jacobianA, inertiaA.InverseInertiaTensor, i2vA);
            Symmetric3x3Wide.MultiplyWithoutOverlap(jacobianA, inertiaB.InverseInertiaTensor, negI2vB);
            Symmetric2x2Wide angA = new Symmetric2x2Wide(), angB = new Symmetric2x2Wide(), invEff = new Symmetric2x2Wide(), eff = new Symmetric2x2Wide();
            Symmetric2x2Wide.CompleteMatrixSandwich(i2vA, jacobianA, angA);
            Symmetric2x2Wide.CompleteMatrixSandwich(negI2vB, jacobianA, angB);
            Symmetric2x2Wide.Add(angA, angB, invEff);
            Symmetric2x2Wide.InvertWithoutOverlap(invEff, eff);

            SpringSettings.SpringSettingsWide.Springiness sp = new SpringSettings.SpringSettingsWide.Springiness();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, sp);
            Vector2Wide errorAngle = new Vector2Wide(), biasVel = new Vector2Wide(), biasImp = new Vector2Wide();
            GetErrorAngles(hingeAxisA, hingeAxisB, jacobianA, errorAngle);
            Vector2Wide.Scale(errorAngle, sp.PositionErrorToVelocity.neg(), biasVel);
            Symmetric2x2Wide.TransformWithoutOverlap(biasVel, eff, biasImp);

            Vector3Wide diff = new Vector3Wide();
            Vector3Wide.Subtract(wsvA.Angular, wsvB.Angular, diff);
            Vector2Wide csv = new Vector2Wide(), csi = new Vector2Wide(), soft = new Vector2Wide();
            Matrix2x3Wide.TransformByTransposeWithoutOverlap(diff, jacobianA, csv);
            Symmetric2x2Wide.TransformWithoutOverlap(csv, eff, csi);
            Vector2Wide.Scale(csi, sp.EffectiveMassCFMScale, csi);
            Vector2Wide.Scale(biasImp, sp.EffectiveMassCFMScale, biasImp);
            Vector2Wide.Scale(acc, sp.SoftnessImpulseScale, soft);
            Vector2Wide.Add(soft, csi, csi);
            Vector2Wide.Subtract(biasImp, csi, csi);

            Vector2Wide.Add(acc, csi, acc);
            ApplyImpulse(i2vA, negI2vB, csi, wsvA.Angular, wsvB.Angular);
            TypeBatch.writeVector2Wide(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class AngularHingeTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = AngularHinge.BatchTypeId;

        public AngularHingeTypeProcessor() {
            super(AngularHingeFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngularWithoutPose.INSTANCE,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE);
        }
    }
}
