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
 * Constrains points on two bodies to be separated by a goal distance.
 * <p>Source: {@code BepuPhysics/Constraints/DistanceServo.cs}</p>
 */
public final class DistanceServo implements IConstraintDescription.ITwoBodyConstraintDescription<DistanceServo> {
    public static final int BatchTypeId = 33;
    public static final int PRESTEP_VECTORS = 12; // LocalOffsetA(3), LocalOffsetB(3), TargetDistance(1), Servo(3), Spring(2)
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
     * Distance that the constraint will try to reach between the attachment points.
     */
    public float TargetDistance;
    /**
     * Servo control parameters.
     */
    public ServoSettings ServoSettings = new ServoSettings();
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();

    public DistanceServo() {
    }

    public DistanceServo(Vector3 localOffsetA, Vector3 localOffsetB, float targetDistance, SpringSettings springSettings, ServoSettings servoSettings) {
        this.LocalOffsetA = localOffsetA.copy();
        this.LocalOffsetB = localOffsetB.copy();
        this.TargetDistance = targetDistance;
        this.SpringSettings = springSettings.copy();
        this.ServoSettings = servoSettings.copy();
    }

    public DistanceServo(Vector3 localOffsetA, Vector3 localOffsetB, float targetDistance, SpringSettings springSettings) {
        this(localOffsetA, localOffsetB, targetDistance, springSettings, net.chiretallyn.bepu.physics.constraints.ServoSettings.Default());
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return DistanceServoTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new DistanceServoTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        assert TargetDistance >= 0 : "DistanceServo.TargetDistance must be nonnegative.";
        ConstraintChecker.AssertValid(ServoSettings, SpringSettings, "DistanceServo");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffsetA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalOffsetB);
        TypeBatch.writeLaneFloat(mem, base, 6, innerIndex, TargetDistance);
        TypeBatch.writeLaneServo(mem, base, 7, innerIndex, ServoSettings);
        TypeBatch.writeLaneSpring(mem, base, 10, innerIndex, SpringSettings);
    }

    @Override
    public DistanceServo BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new DistanceServo(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 6, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 10, innerIndex),
                TypeBatch.readLaneServo(mem, base, 7, innerIndex));
    }

    public static final class DistanceServoFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final DistanceServoFunctions INSTANCE = new DistanceServoFunctions();

        public static FloatVector GetDistance(QuaternionWide orientationA, Vector3Wide ab, QuaternionWide orientationB,
                                              Vector3Wide localOffsetA, Vector3Wide localOffsetB,
                                              Vector3Wide anchorOffsetA, Vector3Wide anchorOffsetB, Vector3Wide anchorOffset) {
            QuaternionWide.TransformWithoutOverlap(localOffsetA, orientationA, anchorOffsetA);
            QuaternionWide.TransformWithoutOverlap(localOffsetB, orientationB, anchorOffsetB);
            Vector3Wide anchorB = new Vector3Wide();
            Vector3Wide.Add(anchorOffsetB, ab, anchorB);
            Vector3Wide.Subtract(anchorB, anchorOffsetA, anchorOffset);
            return Vector3Wide.Length(anchorOffset);
        }

        public static void ComputeJacobian(FloatVector distance, Vector3Wide anchorOffsetA, Vector3Wide anchorOffsetB,
                                           Vector3Wide direction, Vector3Wide angularJA, Vector3Wide angularJB) {
            VectorMask<Float> needFallback = distance.lt(1e-9f);
            direction.X = direction.X.blend(BepuSimd.ONE_F, needFallback);
            direction.Y = direction.Y.blend(BepuSimd.ZERO_F, needFallback);
            direction.Z = direction.Z.blend(BepuSimd.ZERO_F, needFallback);
            Vector3Wide.CrossWithoutOverlap(anchorOffsetA, direction, angularJA);
            Vector3Wide.CrossWithoutOverlap(direction, anchorOffsetB, angularJB);
        }

        public static void ApplyImpulse(FloatVector inverseMassA, FloatVector inverseMassB,
                                        Vector3Wide direction, Vector3Wide angularImpulseToVelocityA, Vector3Wide angularImpulseToVelocityB,
                                        FloatVector csi, BodyVelocityWide velocityA, BodyVelocityWide velocityB) {
            FloatVector sA = csi.mul(inverseMassA);
            FloatVector sB = csi.mul(inverseMassB);
            velocityA.Linear.X = velocityA.Linear.X.add(direction.X.mul(sA));
            velocityA.Linear.Y = velocityA.Linear.Y.add(direction.Y.mul(sA));
            velocityA.Linear.Z = velocityA.Linear.Z.add(direction.Z.mul(sA));
            velocityB.Linear.X = velocityB.Linear.X.sub(direction.X.mul(sB));
            velocityB.Linear.Y = velocityB.Linear.Y.sub(direction.Y.mul(sB));
            velocityB.Linear.Z = velocityB.Linear.Z.sub(direction.Z.mul(sB));
            velocityA.Angular.X = velocityA.Angular.X.add(angularImpulseToVelocityA.X.mul(csi));
            velocityA.Angular.Y = velocityA.Angular.Y.add(angularImpulseToVelocityA.Y.mul(csi));
            velocityA.Angular.Z = velocityA.Angular.Z.add(angularImpulseToVelocityA.Z.mul(csi));
            velocityB.Angular.X = velocityB.Angular.X.add(angularImpulseToVelocityB.X.mul(csi));
            velocityB.Angular.Y = velocityB.Angular.Y.add(angularImpulseToVelocityB.Y.mul(csi));
            velocityB.Angular.Z = velocityB.Angular.Z.add(angularImpulseToVelocityB.Z.mul(csi));
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide ab = new Vector3Wide(), aOffA = new Vector3Wide(), aOffB = new Vector3Wide(), aOff = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            FloatVector distance = GetDistance(orientationA, ab, orientationB,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3), aOffA, aOffB, aOff);
            Vector3Wide dir = new Vector3Wide(), angJA = new Vector3Wide(), angJB = new Vector3Wide();
            Vector3Wide.Scale(aOff, BepuSimd.ONE_F.div(distance.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-9f))), dir);
            ComputeJacobian(distance, aOffA, aOffB, dir, angJA, angJB);
            Vector3Wide angI2vA = new Vector3Wide(), angI2vB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(angJA, inertiaA.InverseInertiaTensor, angI2vA);
            Symmetric3x3Wide.TransformWithoutOverlap(angJB, inertiaB.InverseInertiaTensor, angI2vB);
            ApplyImpulse(inertiaA.InverseMass, inertiaB.InverseMass, dir, angI2vA, angI2vB,
                    TypeBatch.readFloatVector(impulseMem, impulseBase, 0), wsvA, wsvB);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide ab = new Vector3Wide(), aOffA = new Vector3Wide(), aOffB = new Vector3Wide(), aOff = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            FloatVector distance = GetDistance(orientationA, ab, orientationB,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3), aOffA, aOffB, aOff);
            Vector3Wide dir = new Vector3Wide(), angJA = new Vector3Wide(), angJB = new Vector3Wide();
            Vector3Wide.Scale(aOff, BepuSimd.ONE_F.div(distance.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-9f))), dir);
            ComputeJacobian(distance, aOffA, aOffB, dir, angJA, angJB);

            FloatVector targetDist = TypeBatch.readFloatVector(prestepMem, prestepBase, 6);
            ServoSettings.ServoSettingsWide servo = TypeBatch.readServoWide(prestepMem, prestepBase, 7);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 10);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            Vector3Wide angI2vA = new Vector3Wide(), angI2vB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(angJA, inertiaA.InverseInertiaTensor, angI2vA);
            Symmetric3x3Wide.TransformWithoutOverlap(angJB, inertiaB.InverseInertiaTensor, angI2vB);
            FloatVector invEff = inertiaA.InverseMass.add(inertiaB.InverseMass)
                    .add(Vector3Wide.Dot(angJA, angI2vA)).add(Vector3Wide.Dot(angJB, angI2vB));

            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, springRes);
            FloatVector effectiveMass = springRes.EffectiveMassCFMScale.div(invEff);

            FloatVector[] maxImp = new FloatVector[1];
            FloatVector clampedBias = net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ComputeClampedBiasVelocity(
                    distance.sub(targetDist), springRes.PositionErrorToVelocity, servo, dt, inverseDt, maxImp);

            FloatVector linCSVA = Vector3Wide.Dot(wsvA.Linear, dir);
            FloatVector negCSVB = Vector3Wide.Dot(wsvB.Linear, dir);
            FloatVector angCSVA = Vector3Wide.Dot(wsvA.Angular, angJA);
            FloatVector angCSVB = Vector3Wide.Dot(wsvB.Angular, angJB);
            FloatVector csi = clampedBias.sub(linCSVA).sub(angCSVA).add(negCSVB).sub(angCSVB)
                    .mul(effectiveMass).sub(acc.mul(springRes.SoftnessImpulseScale));

            FloatVector[] pair = new FloatVector[]{acc, csi};
            net.chiretallyn.bepu.physics.constraints.ServoSettings.ServoSettingsWide.ClampImpulse(maxImp[0], pair);
            ApplyImpulse(inertiaA.InverseMass, inertiaB.InverseMass, dir, angI2vA, angI2vB, pair[1], wsvA, wsvB);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, pair[0]);
        }
    }

    /**
     * Handles the solve iterations of a bunch of distance servos.
     */
    public static final class DistanceServoTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = DistanceServo.BatchTypeId;

        public DistanceServoTypeProcessor() {
            super(DistanceServoFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
