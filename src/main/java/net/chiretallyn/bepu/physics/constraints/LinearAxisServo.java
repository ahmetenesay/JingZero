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
 * Constrains points on two bodies to be on a plane defined in the local space of one of the bodies.
 * <p>Source: {@code BepuPhysics/Constraints/LinearAxisServo.cs}</p>
 */
public final class LinearAxisServo implements IConstraintDescription.ITwoBodyConstraintDescription<LinearAxisServo> {
    public static final int BatchTypeId = 38;
    public static final int PRESTEP_VECTORS = 15; // LocalOffsetA(3), LocalOffsetB(3), LocalPlaneNormal(3), TargetOffset(1), Servo(3), Spring(2)
    public static final int DOFS = 1;

    /**
     * Local offset from the center of body A to its attachment point.
     */
    public Vector3 LocalOffsetA = Vector3.Zero();
    /**
     * Local offset from the center of body B to its attachment point.
     */
    public Vector3 LocalOffsetB = Vector3.Zero();
    /**
     * Direction of the plane normal in the local space of body A.
     */
    public Vector3 LocalPlaneNormal = new Vector3(0, 1, 0);
    /**
     * Target offset from A's plane anchor to B's anchor along the plane normal.
     */
    public float TargetOffset;
    /**
     * Servo control parameters.
     */
    public ServoSettings ServoSettings = new ServoSettings();
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();

    public LinearAxisServo() {
    }

    public LinearAxisServo(Vector3 localOffsetA, Vector3 localOffsetB, Vector3 localPlaneNormal,
                           float targetOffset, ServoSettings servoSettings, SpringSettings springSettings) {
        this.LocalOffsetA = localOffsetA.copy();
        this.LocalOffsetB = localOffsetB.copy();
        this.LocalPlaneNormal = localPlaneNormal.copy();
        this.TargetOffset = targetOffset;
        this.ServoSettings = servoSettings.copy();
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return LinearAxisServoTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new LinearAxisServoTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalPlaneNormal, "LinearAxisServo", "LocalPlaneNormal");
        ConstraintChecker.AssertValid(ServoSettings, SpringSettings, "LinearAxisServo");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffsetA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalOffsetB);
        TypeBatch.writeLaneVector3(mem, base, 6, innerIndex, LocalPlaneNormal);
        TypeBatch.writeLaneFloat(mem, base, 9, innerIndex, TargetOffset);
        TypeBatch.writeLaneServo(mem, base, 10, innerIndex, ServoSettings);
        TypeBatch.writeLaneSpring(mem, base, 13, innerIndex, SpringSettings);
    }

    @Override
    public LinearAxisServo BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new LinearAxisServo(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 6, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 9, innerIndex),
                TypeBatch.readLaneServo(mem, base, 10, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 13, innerIndex));
    }

    public static final class LinearAxisServoFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final LinearAxisServoFunctions INSTANCE = new LinearAxisServoFunctions();

        public static void ApplyImpulse(Vector3Wide linearJA, Vector3Wide angularImpulseToVelocityA,
                                        Vector3Wide angularImpulseToVelocityB,
                                        BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                        FloatVector csi, BodyVelocityWide velocityA, BodyVelocityWide velocityB) {
            FloatVector scaleA = csi.mul(inertiaA.InverseMass);
            FloatVector scaleB = csi.mul(inertiaB.InverseMass);
            velocityA.Linear.X = velocityA.Linear.X.add(linearJA.X.mul(scaleA));
            velocityA.Linear.Y = velocityA.Linear.Y.add(linearJA.Y.mul(scaleA));
            velocityA.Linear.Z = velocityA.Linear.Z.add(linearJA.Z.mul(scaleA));
            velocityB.Linear.X = velocityB.Linear.X.sub(linearJA.X.mul(scaleB));
            velocityB.Linear.Y = velocityB.Linear.Y.sub(linearJA.Y.mul(scaleB));
            velocityB.Linear.Z = velocityB.Linear.Z.sub(linearJA.Z.mul(scaleB));
            velocityA.Angular.X = velocityA.Angular.X.add(angularImpulseToVelocityA.X.mul(csi));
            velocityA.Angular.Y = velocityA.Angular.Y.add(angularImpulseToVelocityA.Y.mul(csi));
            velocityA.Angular.Z = velocityA.Angular.Z.add(angularImpulseToVelocityA.Z.mul(csi));
            velocityB.Angular.X = velocityB.Angular.X.add(angularImpulseToVelocityB.X.mul(csi));
            velocityB.Angular.Y = velocityB.Angular.Y.add(angularImpulseToVelocityB.Y.mul(csi));
            velocityB.Angular.Z = velocityB.Angular.Z.add(angularImpulseToVelocityB.Z.mul(csi));
        }

        public static FloatVector ComputeJacobians(Vector3Wide ab, QuaternionWide orientationA, QuaternionWide orientationB,
                                                   Vector3Wide localPlaneNormalA, Vector3Wide localOffsetA, Vector3Wide localOffsetB,
                                                   Vector3Wide normal, Vector3Wide angularJA, Vector3Wide angularJB) {
            Matrix3x3Wide oriMatA = new Matrix3x3Wide();
            Matrix3x3Wide.CreateFromQuaternion(orientationA, oriMatA);
            Matrix3x3Wide.TransformWithoutOverlap(localPlaneNormalA, oriMatA, normal);
            Vector3Wide anchorA = new Vector3Wide(), offsetB = new Vector3Wide();
            Matrix3x3Wide.TransformWithoutOverlap(localOffsetA, oriMatA, anchorA);
            QuaternionWide.TransformWithoutOverlap(localOffsetB, orientationB, offsetB);
            Vector3Wide anchorB = new Vector3Wide(), anchorDiff = new Vector3Wide();
            Vector3Wide.Add(ab, offsetB, anchorB);
            Vector3Wide.Subtract(anchorB, anchorA, anchorDiff);
            FloatVector planeNormalDot = Vector3Wide.Dot(anchorDiff, normal);
            Vector3Wide offsetToPlane = new Vector3Wide();
            offsetToPlane.X = anchorB.X.sub(planeNormalDot.mul(normal.X));
            offsetToPlane.Y = anchorB.Y.sub(planeNormalDot.mul(normal.Y));
            offsetToPlane.Z = anchorB.Z.sub(planeNormalDot.mul(normal.Z));
            Vector3Wide.CrossWithoutOverlap(offsetToPlane, normal, angularJA);
            Vector3Wide.CrossWithoutOverlap(normal, offsetB, angularJB);
            return planeNormalDot;
        }

        public static FloatVector ComputeEffectiveMass(Vector3Wide angularJA, Vector3Wide angularJB,
                                                       BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                                       FloatVector effectiveMassCFMScale,
                                                       Vector3Wide angularImpulseToVelocityA, Vector3Wide angularImpulseToVelocityB) {
            Symmetric3x3Wide.TransformWithoutOverlap(angularJA, inertiaA.InverseInertiaTensor, angularImpulseToVelocityA);
            Symmetric3x3Wide.TransformWithoutOverlap(angularJB, inertiaB.InverseInertiaTensor, angularImpulseToVelocityB);
            FloatVector angContribA = Vector3Wide.Dot(angularJA, angularImpulseToVelocityA);
            FloatVector angContribB = Vector3Wide.Dot(angularJB, angularImpulseToVelocityB);
            return effectiveMassCFMScale.div(inertiaA.InverseMass.add(inertiaB.InverseMass).add(angContribA).add(angContribB));
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide ab = new Vector3Wide(), normal = new Vector3Wide(), angularJA = new Vector3Wide(), angularJB = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            ComputeJacobians(ab, orientationA, orientationB,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 6),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    normal, angularJA, angularJB);
            Vector3Wide angI2vA = new Vector3Wide(), angI2vB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(angularJA, inertiaA.InverseInertiaTensor, angI2vA);
            Symmetric3x3Wide.TransformWithoutOverlap(angularJB, inertiaB.InverseInertiaTensor, angI2vB);
            ApplyImpulse(normal, angI2vA, angI2vB, inertiaA, inertiaB,
                    TypeBatch.readFloatVector(impulseMem, impulseBase, 0), wsvA, wsvB);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide ab = new Vector3Wide(), normal = new Vector3Wide(), angularJA = new Vector3Wide(), angularJB = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            FloatVector planeNormalDot = ComputeJacobians(ab, orientationA, orientationB,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 6),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    normal, angularJA, angularJB);

            FloatVector targetOffset = TypeBatch.readFloatVector(prestepMem, prestepBase, 9);
            ServoSettings.ServoSettingsWide servo = TypeBatch.readServoWide(prestepMem, prestepBase, 10);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 13);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, springRes);
            Vector3Wide angI2vA = new Vector3Wide(), angI2vB = new Vector3Wide();
            FloatVector effectiveMass = ComputeEffectiveMass(angularJA, angularJB, inertiaA, inertiaB,
                    springRes.EffectiveMassCFMScale, angI2vA, angI2vB);

            FloatVector[] maxImp = new FloatVector[1];
            FloatVector biasVel = net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ComputeClampedBiasVelocity(
                    planeNormalDot.sub(targetOffset), springRes.PositionErrorToVelocity, servo, dt, inverseDt, maxImp);

            Vector3Wide linDiff = new Vector3Wide();
            Vector3Wide.Subtract(wsvA.Linear, wsvB.Linear, linDiff);
            FloatVector csv = Vector3Wide.Dot(linDiff, normal)
                    .add(Vector3Wide.Dot(wsvA.Angular, angularJA))
                    .add(Vector3Wide.Dot(wsvB.Angular, angularJB));
            FloatVector csi = effectiveMass.mul(biasVel.sub(csv)).sub(acc.mul(springRes.SoftnessImpulseScale));

            FloatVector[] pair = new FloatVector[]{acc, csi};
            net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ClampImpulse(maxImp[0], pair);
            ApplyImpulse(normal, angI2vA, angI2vB, inertiaA, inertiaB, pair[1], wsvA, wsvB);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, pair[0]);
        }

        public interface IJacobianModifier {
            void Modify(Vector3Wide anchorA, Vector3Wide anchorB, Vector3Wide normal);
        }

        public static final class NoChangeModifier implements IJacobianModifier {
            public static final NoChangeModifier INSTANCE = new NoChangeModifier();

            @Override
            public void Modify(Vector3Wide anchorA, Vector3Wide anchorB, Vector3Wide normal) {
            }
        }
    }

    public static final class LinearAxisServoTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = LinearAxisServo.BatchTypeId;

        public LinearAxisServoTypeProcessor() {
            super(LinearAxisServoFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
