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
 * Constrains points on two bodies to be separated by a distance within a range.
 * <p>Source: {@code BepuPhysics/Constraints/DistanceLimit.cs}</p>
 */
public final class DistanceLimit implements IConstraintDescription.ITwoBodyConstraintDescription<DistanceLimit> {
    public static final int BatchTypeId = 34;
    public static final int PRESTEP_VECTORS = 10; // LocalOffsetA(3), LocalOffsetB(3), Min(1), Max(1), Spring(2)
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
     * Minimum distance permitted between the point on A and the point on B.
     */
    public float MinimumDistance;
    /**
     * Maximum distance permitted between the point on A and the point on B.
     */
    public float MaximumDistance;
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();

    public DistanceLimit() {
    }

    /**
     * Creates a distance limit description.
     */
    public DistanceLimit(Vector3 localOffsetA, Vector3 localOffsetB, float minimumDistance, float maximumDistance, SpringSettings springSettings) {
        this.LocalOffsetA = localOffsetA.copy();
        this.LocalOffsetB = localOffsetB.copy();
        this.MinimumDistance = minimumDistance;
        this.MaximumDistance = maximumDistance;
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return DistanceLimitTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new DistanceLimitTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        assert MinimumDistance >= 0 && MaximumDistance >= MinimumDistance : "DistanceLimit bounds invalid.";
        ConstraintChecker.AssertValid(SpringSettings, "DistanceLimit");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffsetA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalOffsetB);
        TypeBatch.writeLaneFloat(mem, base, 6, innerIndex, MinimumDistance);
        TypeBatch.writeLaneFloat(mem, base, 7, innerIndex, MaximumDistance);
        TypeBatch.writeLaneSpring(mem, base, 8, innerIndex, SpringSettings);
    }

    @Override
    public DistanceLimit BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new DistanceLimit(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 6, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 7, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 8, innerIndex));
    }

    public static final class DistanceLimitFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final DistanceLimitFunctions INSTANCE = new DistanceLimitFunctions();

        public static void ApplyImpulse(Vector3Wide linearJacobianA, Vector3Wide angularJacobianA, Vector3Wide angularJacobianB,
                                        BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                        FloatVector csi, BodyVelocityWide velocityA, BodyVelocityWide velocityB) {
            Vector3Wide impLin = new Vector3Wide(), impAngA = new Vector3Wide(), impAngB = new Vector3Wide();
            Vector3Wide.Scale(linearJacobianA, csi, impLin);
            Vector3Wide.Scale(angularJacobianA, csi, impAngA);
            Vector3Wide.Scale(angularJacobianB, csi, impAngB);
            velocityA.Linear.X = velocityA.Linear.X.add(impLin.X.mul(inertiaA.InverseMass));
            velocityA.Linear.Y = velocityA.Linear.Y.add(impLin.Y.mul(inertiaA.InverseMass));
            velocityA.Linear.Z = velocityA.Linear.Z.add(impLin.Z.mul(inertiaA.InverseMass));
            velocityB.Linear.X = velocityB.Linear.X.sub(impLin.X.mul(inertiaB.InverseMass));
            velocityB.Linear.Y = velocityB.Linear.Y.sub(impLin.Y.mul(inertiaB.InverseMass));
            velocityB.Linear.Z = velocityB.Linear.Z.sub(impLin.Z.mul(inertiaB.InverseMass));
            Vector3Wide angChgA = new Vector3Wide(), angChgB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(impAngA, inertiaA.InverseInertiaTensor, angChgA);
            Symmetric3x3Wide.TransformWithoutOverlap(impAngB, inertiaB.InverseInertiaTensor, angChgB);
            Vector3Wide.Add(velocityA.Angular, angChgA, velocityA.Angular);
            Vector3Wide.Add(velocityB.Angular, angChgB, velocityB.Angular);
        }

        public static VectorMask<Float> ComputeJacobians(Vector3Wide localOffsetA, Vector3Wide posA, QuaternionWide oriA,
                                                         Vector3Wide localOffsetB, Vector3Wide posB, QuaternionWide oriB,
                                                         FloatVector minDist, FloatVector maxDist, FloatVector[] distOut,
                                                         Vector3Wide direction, Vector3Wide angularJA, Vector3Wide angularJB) {
            Vector3Wide offsetA = new Vector3Wide(), offsetB = new Vector3Wide(), anchorOffset = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(localOffsetA, oriA, offsetA);
            QuaternionWide.TransformWithoutOverlap(localOffsetB, oriB, offsetB);
            anchorOffset.X = offsetB.X.sub(offsetA.X).add(posB.X.sub(posA.X));
            anchorOffset.Y = offsetB.Y.sub(offsetA.Y).add(posB.Y.sub(posA.Y));
            anchorOffset.Z = offsetB.Z.sub(offsetA.Z).add(posB.Z.sub(posA.Z));
            FloatVector distance = Vector3Wide.Length(anchorOffset);
            distOut[0] = distance;
            VectorMask<Float> useMin = distance.sub(minDist).abs().lt(distance.sub(maxDist).abs());
            FloatVector sign = BepuSimd.ONE_F.blend(BepuSimd.NEG_ONE_F, useMin);
            FloatVector safeDist = distance.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-9f));
            Vector3Wide.Scale(anchorOffset, sign.div(safeDist), direction);
            VectorMask<Float> needFallback = distance.lt(1e-9f);
            direction.X = direction.X.blend(BepuSimd.ONE_F, needFallback);
            direction.Y = direction.Y.blend(BepuSimd.ZERO_F, needFallback);
            direction.Z = direction.Z.blend(BepuSimd.ZERO_F, needFallback);

            Vector3Wide.CrossWithoutOverlap(offsetA, direction, angularJA);
            Vector3Wide.CrossWithoutOverlap(direction, offsetB, angularJB);
            return useMin;
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide dir = new Vector3Wide(), angJA = new Vector3Wide(), angJB = new Vector3Wide();
            ComputeJacobians(
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), positionA, orientationA,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3), positionB, orientationB,
                    TypeBatch.readFloatVector(prestepMem, prestepBase, 6),
                    TypeBatch.readFloatVector(prestepMem, prestepBase, 7),
                    new FloatVector[1], dir, angJA, angJB);
            ApplyImpulse(dir, angJA, angJB, inertiaA, inertiaB, TypeBatch.readFloatVector(impulseMem, impulseBase, 0), wsvA, wsvB);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            FloatVector minDist = TypeBatch.readFloatVector(prestepMem, prestepBase, 6);
            FloatVector maxDist = TypeBatch.readFloatVector(prestepMem, prestepBase, 7);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 8);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            Vector3Wide dir = new Vector3Wide(), angJA = new Vector3Wide(), angJB = new Vector3Wide();
            FloatVector[] distArr = new FloatVector[1];
            VectorMask<Float> useMin = ComputeJacobians(
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), positionA, orientationA,
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 3), positionB, orientationB,
                    minDist, maxDist, distArr, dir, angJA, angJB);
            FloatVector distance = distArr[0];

            FloatVector csv = Vector3Wide.Dot(wsvA.Linear, dir)
                    .sub(Vector3Wide.Dot(wsvB.Linear, dir))
                    .add(Vector3Wide.Dot(wsvA.Angular, angJA))
                    .add(Vector3Wide.Dot(wsvB.Angular, angJB));

            FloatVector angContribA = Symmetric3x3Wide.VectorSandwich(angJA, inertiaA.InverseInertiaTensor);
            FloatVector angContribB = Symmetric3x3Wide.VectorSandwich(angJB, inertiaB.InverseInertiaTensor);
            FloatVector invEff = inertiaA.InverseMass.add(inertiaB.InverseMass).add(angContribA).add(angContribB);

            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, springRes);
            FloatVector eff = springRes.EffectiveMassCFMScale.div(invEff);
            FloatVector error = distance.sub(maxDist).blend(minDist.sub(distance), useMin);
            FloatVector biasVel = InequalityHelpers.ComputeBiasVelocity(error, springRes.PositionErrorToVelocity, inverseDt);
            FloatVector csi = acc.mul(springRes.SoftnessImpulseScale).neg().sub(eff.mul(csv.sub(biasVel)));

            FloatVector[] pair = new FloatVector[]{acc, csi};
            InequalityHelpers.ClampPositive(pair);
            ApplyImpulse(dir, angJA, angJB, inertiaA, inertiaB, pair[1], wsvA, wsvB);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, pair[0]);
        }
    }

    /**
     * Handles the solve iterations of a bunch of distance limits.
     */
    public static final class DistanceLimitTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = DistanceLimit.BatchTypeId;

        public DistanceLimitTypeProcessor() {
            super(DistanceLimitFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
