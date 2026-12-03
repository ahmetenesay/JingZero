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
import net.chiretallyn.bepu.physics.Helpers;
import net.chiretallyn.bepu.utilities.*;

import java.lang.foreign.MemorySegment;

/**
 * Constrains a point on body B to be on a line attached to body A.
 * <p>Source: {@code BepuPhysics/Constraints/PointOnLineServo.cs}</p>
 */
public final class PointOnLineServo implements IConstraintDescription.ITwoBodyConstraintDescription<PointOnLineServo> {
    public static final int BatchTypeId = 37;
    public static final int PRESTEP_VECTORS = 14; // LocalOffsetA(3), LocalOffsetB(3), LocalDirection(3), Servo(3), Spring(2)
    public static final int DOFS = 2;

    /**
     * Local offset from the center of body A to its attachment point.
     */
    public Vector3 LocalOffsetA = Vector3.Zero();
    /**
     * Local offset from the center of body B to its attachment point.
     */
    public Vector3 LocalOffsetB = Vector3.Zero();
    /**
     * Direction of the line in the local space of body A.
     */
    public Vector3 LocalDirection = new Vector3(0, 1, 0);
    /**
     * Servo control parameters.
     */
    public ServoSettings ServoSettings = new ServoSettings();
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();

    public PointOnLineServo() {
    }

    public PointOnLineServo(Vector3 localOffsetA, Vector3 localOffsetB, Vector3 localDirection,
                            ServoSettings servoSettings, SpringSettings springSettings) {
        this.LocalOffsetA = localOffsetA.copy();
        this.LocalOffsetB = localOffsetB.copy();
        this.LocalDirection = localDirection.copy();
        this.ServoSettings = servoSettings.copy();
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return PointOnLineServoTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new PointOnLineServoTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalDirection, "PointOnLineServo", "LocalDirection");
        ConstraintChecker.AssertValid(ServoSettings, SpringSettings, "PointOnLineServo");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffsetA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalOffsetB);
        TypeBatch.writeLaneVector3(mem, base, 6, innerIndex, LocalDirection);
        TypeBatch.writeLaneServo(mem, base, 9, innerIndex, ServoSettings);
        TypeBatch.writeLaneSpring(mem, base, 12, innerIndex, SpringSettings);
    }

    @Override
    public PointOnLineServo BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new PointOnLineServo(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 6, innerIndex),
                TypeBatch.readLaneServo(mem, base, 9, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 12, innerIndex));
    }

    public static final class PointOnLineServoFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final PointOnLineServoFunctions INSTANCE = new PointOnLineServoFunctions();

        public static void ApplyImpulse(BodyVelocityWide velocityA, BodyVelocityWide velocityB,
                                        Matrix2x3Wide linearJacobian, Matrix2x3Wide angularJacobianA, Matrix2x3Wide angularJacobianB,
                                        BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                        Vector2Wide csi) {
            Vector3Wide linImpA = new Vector3Wide(), angImpA = new Vector3Wide(), angImpB = new Vector3Wide();
            Matrix2x3Wide.Transform(csi, linearJacobian, linImpA);
            Matrix2x3Wide.Transform(csi, angularJacobianA, angImpA);
            Matrix2x3Wide.Transform(csi, angularJacobianB, angImpB);
            Vector3Wide angChgA = new Vector3Wide(), angChgB = new Vector3Wide(), linChgA = new Vector3Wide(), negLinChgB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(angImpA, inertiaA.InverseInertiaTensor, angChgA);
            Symmetric3x3Wide.TransformWithoutOverlap(angImpB, inertiaB.InverseInertiaTensor, angChgB);
            Vector3Wide.Scale(linImpA, inertiaA.InverseMass, linChgA);
            Vector3Wide.Scale(linImpA, inertiaB.InverseMass, negLinChgB);
            Vector3Wide.Add(linChgA, velocityA.Linear, velocityA.Linear);
            Vector3Wide.Add(angChgA, velocityA.Angular, velocityA.Angular);
            Vector3Wide.Subtract(velocityB.Linear, negLinChgB, velocityB.Linear);
            Vector3Wide.Add(angChgB, velocityB.Angular, velocityB.Angular);
        }

        public static void ComputeJacobians(Vector3Wide ab, QuaternionWide orientationA, QuaternionWide orientationB,
                                            Vector3Wide localDirection, Vector3Wide localOffsetA, Vector3Wide localOffsetB,
                                            Vector3Wide anchorOffset, Matrix2x3Wide linearJacobian,
                                            Matrix2x3Wide angularJA, Matrix2x3Wide angularJB) {
            Vector3Wide localTangentX = new Vector3Wide(), localTangentY = new Vector3Wide();
            Helpers.BuildOrthonormalBasis(localDirection, localTangentX, localTangentY);
            Matrix3x3Wide oriMatA = new Matrix3x3Wide();
            Matrix3x3Wide.CreateFromQuaternion(orientationA, oriMatA);
            Vector3Wide anchorA = new Vector3Wide(), offsetB = new Vector3Wide(), direction = new Vector3Wide();
            Matrix3x3Wide.TransformWithoutOverlap(localOffsetA, oriMatA, anchorA);
            QuaternionWide.TransformWithoutOverlap(localOffsetB, orientationB, offsetB);
            Matrix3x3Wide.TransformWithoutOverlap(localDirection, oriMatA, direction);
            Vector3Wide anchorB = new Vector3Wide();
            Vector3Wide.Add(offsetB, ab, anchorB);
            Vector3Wide.Subtract(anchorB, anchorA, anchorOffset);
            FloatVector d = Vector3Wide.Dot(anchorOffset, direction);
            Vector3Wide lineProj = new Vector3Wide(), offsetA = new Vector3Wide();
            Vector3Wide.Scale(direction, d, lineProj);
            Vector3Wide.Add(lineProj, anchorA, offsetA);

            Matrix3x3Wide.TransformWithoutOverlap(localTangentX, oriMatA, linearJacobian.X);
            Matrix3x3Wide.TransformWithoutOverlap(localTangentY, oriMatA, linearJacobian.Y);

            Vector3Wide.CrossWithoutOverlap(offsetA, linearJacobian.X, angularJA.X);
            Vector3Wide.CrossWithoutOverlap(offsetA, linearJacobian.Y, angularJA.Y);
            Vector3Wide.CrossWithoutOverlap(linearJacobian.X, offsetB, angularJB.X);
            Vector3Wide.CrossWithoutOverlap(linearJacobian.Y, offsetB, angularJB.Y);
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide ab = new Vector3Wide(), anchorOffset = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            Matrix2x3Wide linJ = new Matrix2x3Wide(), angJA = new Matrix2x3Wide(), angJB = new Matrix2x3Wide();
            ComputeJacobians(ab, orientationA, orientationB,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 6),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    anchorOffset, linJ, angJA, angJB);
            ApplyImpulse(wsvA, wsvB, linJ, angJA, angJB, inertiaA, inertiaB,
                    TypeBatch.readVector2Wide(impulseMem, impulseBase, 0));
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide ab = new Vector3Wide(), anchorOffset = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            Matrix2x3Wide linJ = new Matrix2x3Wide(), angJA = new Matrix2x3Wide(), angJB = new Matrix2x3Wide();
            ComputeJacobians(ab, orientationA, orientationB,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 6),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    anchorOffset, linJ, angJA, angJB);

            ServoSettings.ServoSettingsWide servo = TypeBatch.readServoWide(prestepMem, prestepBase, 9);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 12);
            Vector2Wide acc = TypeBatch.readVector2Wide(impulseMem, impulseBase, 0);

            Symmetric2x2Wide linContrib = new Symmetric2x2Wide(), angContribA = new Symmetric2x2Wide(), angContribB = new Symmetric2x2Wide();
            Symmetric2x2Wide invEff = new Symmetric2x2Wide(), eff = new Symmetric2x2Wide();
            Symmetric2x2Wide.SandwichScale(linJ, inertiaA.InverseMass.add(inertiaB.InverseMass), linContrib);
            Symmetric3x3Wide.MatrixSandwich(angJA, inertiaA.InverseInertiaTensor, angContribA);
            Symmetric3x3Wide.MatrixSandwich(angJB, inertiaB.InverseInertiaTensor, angContribB);
            Symmetric2x2Wide.Add(angContribA, angContribB, invEff);
            Symmetric2x2Wide.Add(invEff, linContrib, invEff);
            Symmetric2x2Wide.InvertWithoutOverlap(invEff, eff);

            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, springRes);
            Symmetric2x2Wide.Scale(eff, springRes.EffectiveMassCFMScale, eff);

            Vector2Wide linCSVA = new Vector2Wide(), negLinCSVB = new Vector2Wide(), angCSVA = new Vector2Wide(), angCSVB = new Vector2Wide();
            Matrix2x3Wide.TransformByTransposeWithoutOverlap(wsvA.Linear, linJ, linCSVA);
            Matrix2x3Wide.TransformByTransposeWithoutOverlap(wsvB.Linear, linJ, negLinCSVB);
            Matrix2x3Wide.TransformByTransposeWithoutOverlap(wsvA.Angular, angJA, angCSVA);
            Matrix2x3Wide.TransformByTransposeWithoutOverlap(wsvB.Angular, angJB, angCSVB);
            Vector2Wide linCSV = new Vector2Wide(), angCSV = new Vector2Wide(), csv = new Vector2Wide();
            Vector2Wide.Subtract(linCSVA, negLinCSVB, linCSV);
            Vector2Wide.Add(angCSVA, angCSVB, angCSV);
            Vector2Wide.Add(linCSV, angCSV, csv);

            Vector2Wide error = new Vector2Wide();
            error.X = Vector3Wide.Dot(anchorOffset, linJ.X);
            error.Y = Vector3Wide.Dot(anchorOffset, linJ.Y);
            Vector2Wide biasVel = new Vector2Wide();
            FloatVector[] maxImp = new FloatVector[1];
            net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ComputeClampedBiasVelocity(error, springRes.PositionErrorToVelocity, servo, dt, inverseDt, biasVel, maxImp);
            Vector2Wide.Subtract(biasVel, csv, csv);
            Vector2Wide csi = new Vector2Wide(), softComp = new Vector2Wide();
            Symmetric2x2Wide.TransformWithoutOverlap(csv, eff, csi);
            Vector2Wide.Scale(acc, springRes.SoftnessImpulseScale, softComp);
            Vector2Wide.Subtract(csi, softComp, csi);

            net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ClampImpulse(maxImp[0], acc, csi);
            ApplyImpulse(wsvA, wsvB, linJ, angJA, angJB, inertiaA, inertiaB, csi);
            TypeBatch.writeVector2Wide(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class PointOnLineServoTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = PointOnLineServo.BatchTypeId;

        public PointOnLineServoTypeProcessor() {
            super(PointOnLineServoFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
