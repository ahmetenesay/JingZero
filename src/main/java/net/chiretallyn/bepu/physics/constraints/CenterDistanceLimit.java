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
 * Constrains the center of two bodies to be separated by a distance within a range.
 * <p>Source: {@code BepuPhysics/Constraints/CenterDistanceLimit.cs}</p>
 */
public final class CenterDistanceLimit implements IConstraintDescription.ITwoBodyConstraintDescription<CenterDistanceLimit> {
    public static final int BatchTypeId = 55;
    public static final int PRESTEP_VECTORS = 4; // MinDistance(1), MaxDistance(1), Spring(2)
    public static final int DOFS = 1;

    /**
     * Minimum distance between the body centers.
     */
    public float MinimumDistance;
    /**
     * Maximum distance between the body centers.
     */
    public float MaximumDistance;
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();

    public CenterDistanceLimit() {
    }

    public CenterDistanceLimit(float minimumDistance, float maximumDistance, SpringSettings springSettings) {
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
        return CenterDistanceLimitTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new CenterDistanceLimitTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        assert MinimumDistance >= 0 && MaximumDistance >= 0 : "CenterDistanceLimit distances must be nonnegative.";
        ConstraintChecker.AssertValid(SpringSettings, "CenterDistanceLimit");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneFloat(mem, base, 0, innerIndex, MinimumDistance);
        TypeBatch.writeLaneFloat(mem, base, 1, innerIndex, MaximumDistance);
        TypeBatch.writeLaneSpring(mem, base, 2, innerIndex, SpringSettings);
    }

    @Override
    public CenterDistanceLimit BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new CenterDistanceLimit(
                TypeBatch.readLaneFloat(mem, base, 0, innerIndex),
                TypeBatch.readLaneFloat(mem, base, 1, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 2, innerIndex));
    }

    public static final class CenterDistanceLimitFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final CenterDistanceLimitFunctions INSTANCE = new CenterDistanceLimitFunctions();

        private static VectorMask<Float> ComputeJacobian(FloatVector minDist, FloatVector maxDist,
                                                         Vector3Wide posA, Vector3Wide posB,
                                                         Vector3Wide jacA, FloatVector[] distOut) {
            Vector3Wide ab = new Vector3Wide();
            Vector3Wide.Subtract(posB, posA, ab);
            FloatVector dist = Vector3Wide.Length(ab);
            distOut[0] = dist;
            FloatVector invDist = BepuSimd.ONE_F.div(dist.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-5f)));
            VectorMask<Float> fallback = dist.lt(1e-5f);
            Vector3Wide.Scale(ab, invDist, jacA);
            jacA.X = jacA.X.blend(BepuSimd.ONE_F, fallback);
            jacA.Y = jacA.Y.blend(BepuSimd.ZERO_F, fallback);
            jacA.Z = jacA.Z.blend(BepuSimd.ZERO_F, fallback);

            VectorMask<Float> useMin = dist.sub(minDist).abs().lt(dist.sub(maxDist).abs());
            jacA.X = jacA.X.blend(jacA.X.neg(), useMin);
            jacA.Y = jacA.Y.blend(jacA.Y.neg(), useMin);
            jacA.Z = jacA.Z.blend(jacA.Z.neg(), useMin);
            return useMin;
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide jacA = new Vector3Wide();
            FloatVector[] dist = new FloatVector[1];
            ComputeJacobian(TypeBatch.readFloatVector(prestepMem, prestepBase, 0),
                    TypeBatch.readFloatVector(prestepMem, prestepBase, 1), positionA, positionB, jacA, dist);
            CenterDistanceConstraint.CenterDistanceConstraintFunctions.ApplyImpulse(
                    jacA, inertiaA.InverseMass, inertiaB.InverseMass,
                    TypeBatch.readFloatVector(impulseMem, impulseBase, 0), wsvA, wsvB);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            FloatVector minDist = TypeBatch.readFloatVector(prestepMem, prestepBase, 0);
            FloatVector maxDist = TypeBatch.readFloatVector(prestepMem, prestepBase, 1);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 2);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            Vector3Wide jacA = new Vector3Wide();
            FloatVector[] distArr = new FloatVector[1];
            VectorMask<Float> useMin = ComputeJacobian(minDist, maxDist, positionA, positionB, jacA, distArr);
            FloatVector distance = distArr[0];

            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, springRes);
            FloatVector effectiveMass = springRes.EffectiveMassCFMScale.div(inertiaA.InverseMass.add(inertiaB.InverseMass));

            FloatVector error = distance.sub(maxDist).blend(minDist.sub(distance), useMin);
            FloatVector biasVel = InequalityHelpers.ComputeBiasVelocity(error, springRes.PositionErrorToVelocity, inverseDt);
            FloatVector csv = Vector3Wide.Dot(wsvA.Linear, jacA).sub(Vector3Wide.Dot(wsvB.Linear, jacA));
            FloatVector csi = acc.mul(springRes.SoftnessImpulseScale).neg().sub(effectiveMass.mul(csv.sub(biasVel)));

            FloatVector[] pair = new FloatVector[]{acc, csi};
            InequalityHelpers.ClampPositive(pair);
            CenterDistanceConstraint.CenterDistanceConstraintFunctions.ApplyImpulse(
                    jacA, inertiaA.InverseMass, inertiaB.InverseMass, pair[1], wsvA, wsvB);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, pair[0]);
        }
    }

    /**
     * Handles the solve iterations of a bunch of center distance limits.
     */
    public static final class CenterDistanceLimitTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = CenterDistanceLimit.BatchTypeId;

        public CenterDistanceLimitTypeProcessor() {
            super(CenterDistanceLimitFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyLinear.INSTANCE, IBodyAccessFilter.AccessOnlyLinear.INSTANCE,
                    IBodyAccessFilter.AccessOnlyLinear.INSTANCE, IBodyAccessFilter.AccessOnlyLinear.INSTANCE);
        }
    }
}
