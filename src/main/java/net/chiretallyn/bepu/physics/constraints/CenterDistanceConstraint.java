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
 * Constrains the center of two bodies to be separated by a goal distance.
 * <p>Source: {@code BepuPhysics/Constraints/CenterDistanceConstraint.cs}</p>
 */
public final class CenterDistanceConstraint implements IConstraintDescription.ITwoBodyConstraintDescription<CenterDistanceConstraint> {
    public static final int BatchTypeId = 35;
    public static final int PRESTEP_VECTORS = 3; // TargetDistance(1), Spring(2)
    public static final int DOFS = 1;

    /**
     * Target distance between the body centers.
     */
    public float TargetDistance;
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();

    public CenterDistanceConstraint() {
    }

    public CenterDistanceConstraint(float targetDistance, SpringSettings springSettings) {
        this.TargetDistance = targetDistance;
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return CenterDistanceTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new CenterDistanceTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        assert TargetDistance >= 0 : "CenterDistanceConstraint.TargetDistance must be nonnegative.";
        ConstraintChecker.AssertValid(SpringSettings, "CenterDistanceConstraint");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneFloat(mem, base, 0, innerIndex, TargetDistance);
        TypeBatch.writeLaneSpring(mem, base, 1, innerIndex, SpringSettings);
    }

    @Override
    public CenterDistanceConstraint BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new CenterDistanceConstraint(
                TypeBatch.readLaneFloat(mem, base, 0, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 1, innerIndex));
    }

    public static final class CenterDistanceConstraintFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final CenterDistanceConstraintFunctions INSTANCE = new CenterDistanceConstraintFunctions();

        public static void ApplyImpulse(Vector3Wide jacobianA, FloatVector inverseMassA, FloatVector inverseMassB,
                                        FloatVector impulse, BodyVelocityWide a, BodyVelocityWide b) {
            FloatVector sA = impulse.mul(inverseMassA);
            FloatVector sB = impulse.mul(inverseMassB);
            a.Linear.X = a.Linear.X.add(jacobianA.X.mul(sA));
            a.Linear.Y = a.Linear.Y.add(jacobianA.Y.mul(sA));
            a.Linear.Z = a.Linear.Z.add(jacobianA.Z.mul(sA));
            b.Linear.X = b.Linear.X.sub(jacobianA.X.mul(sB));
            b.Linear.Y = b.Linear.Y.sub(jacobianA.Y.mul(sB));
            b.Linear.Z = b.Linear.Z.sub(jacobianA.Z.mul(sB));
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide ab = new Vector3Wide(), jacA = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            FloatVector lenSq = Vector3Wide.LengthSquared(ab);
            FloatVector invDist = BepuSimd.ONE_F.div(lenSq.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f)).sqrt());
            VectorMask<Float> fallback = lenSq.lt(1e-10f);
            Vector3Wide.Scale(ab, invDist, jacA);
            jacA.X = jacA.X.blend(BepuSimd.ONE_F, fallback);
            jacA.Y = jacA.Y.blend(BepuSimd.ZERO_F, fallback);
            jacA.Z = jacA.Z.blend(BepuSimd.ZERO_F, fallback);
            ApplyImpulse(jacA, inertiaA.InverseMass, inertiaB.InverseMass,
                    TypeBatch.readFloatVector(impulseMem, impulseBase, 0), wsvA, wsvB);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide ab = new Vector3Wide(), jacA = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            FloatVector distance = Vector3Wide.Length(ab);
            FloatVector invDist = BepuSimd.ONE_F.div(distance.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-5f)));
            VectorMask<Float> fallback = distance.lt(1e-5f);
            Vector3Wide.Scale(ab, invDist, jacA);
            jacA.X = jacA.X.blend(BepuSimd.ONE_F, fallback);
            jacA.Y = jacA.Y.blend(BepuSimd.ZERO_F, fallback);
            jacA.Z = jacA.Z.blend(BepuSimd.ZERO_F, fallback);

            FloatVector targetDistance = TypeBatch.readFloatVector(prestepMem, prestepBase, 0);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 1);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, springRes);
            FloatVector effectiveMass = springRes.EffectiveMassCFMScale.div(inertiaA.InverseMass.add(inertiaB.InverseMass));
            FloatVector biasVel = distance.sub(targetDistance).mul(springRes.PositionErrorToVelocity);

            FloatVector linCSVA = Vector3Wide.Dot(wsvA.Linear, jacA);
            FloatVector negCSVB = Vector3Wide.Dot(wsvB.Linear, jacA);
            FloatVector csi = biasVel.sub(linCSVA.sub(negCSVB)).mul(effectiveMass).sub(acc.mul(springRes.SoftnessImpulseScale));
            acc = acc.add(csi);
            ApplyImpulse(jacA, inertiaA.InverseMass, inertiaB.InverseMass, csi, wsvA, wsvB);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, acc);
        }
    }

    /**
     * Handles the solve iterations of a bunch of center distance constraints.
     */
    public static final class CenterDistanceTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = CenterDistanceConstraint.BatchTypeId;

        public CenterDistanceTypeProcessor() {
            super(CenterDistanceConstraintFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyLinear.INSTANCE, IBodyAccessFilter.AccessOnlyLinear.INSTANCE,
                    IBodyAccessFilter.AccessOnlyLinear.INSTANCE, IBodyAccessFilter.AccessOnlyLinear.INSTANCE);
        }
    }
}
