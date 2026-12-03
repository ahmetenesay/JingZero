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
 * Constrains the area of a triangle connecting the centers of three bodies to match a goal area.
 * Scaled area computed from {@code ||ab x ac||}.
 * <p>Source: {@code BepuPhysics/Constraints/AreaConstraint.cs}</p>
 */
public final class AreaConstraint implements IConstraintDescription.IThreeBodyConstraintDescription<AreaConstraint> {
    public static final int BatchTypeId = 36;
    public static final int PRESTEP_VECTORS = 3; // TargetScaledArea(1), Spring(2)
    public static final int DOFS = 1;

    /**
     * 2 times the target area of the triangle. Computed from {@code ||ab x ac||}.
     */
    public float TargetScaledArea;
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();

    public AreaConstraint() {
    }

    public AreaConstraint(float targetScaledArea, SpringSettings springSettings) {
        this.TargetScaledArea = targetScaledArea;
        this.SpringSettings = springSettings.copy();
    }

    /**
     * Creates a new area constraint, initializing the target area using a set of initial positions.
     */
    public AreaConstraint(Vector3 a, Vector3 b, Vector3 c, SpringSettings springSettings) {
        this.TargetScaledArea = Vector3.Cross(b.subtract(a), c.subtract(a)).Length();
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return AreaConstraintTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new AreaConstraintTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        assert TargetScaledArea >= 0 : "AreaConstraint.TargetScaledArea must be nonnegative.";
        ConstraintChecker.AssertValid(SpringSettings, "AreaConstraint");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneFloat(mem, base, 0, innerIndex, TargetScaledArea);
        TypeBatch.writeLaneSpring(mem, base, 1, innerIndex, SpringSettings);
    }

    @Override
    public AreaConstraint BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new AreaConstraint(
                TypeBatch.readLaneFloat(mem, base, 0, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 1, innerIndex));
    }

    public static final class AreaConstraintFunctions implements ThreeBodyTypeProcessor.IThreeBodyConstraintFunctions {
        public static final AreaConstraintFunctions INSTANCE = new AreaConstraintFunctions();

        private static void ApplyImpulse(FloatVector invMassA, FloatVector invMassB, FloatVector invMassC,
                                         Vector3Wide negJA, Vector3Wide jB, Vector3Wide jC, FloatVector impulse,
                                         BodyVelocityWide velA, BodyVelocityWide velB, BodyVelocityWide velC) {
            FloatVector sA = invMassA.mul(impulse), sB = invMassB.mul(impulse), sC = invMassC.mul(impulse);
            velA.Linear.X = velA.Linear.X.sub(negJA.X.mul(sA));
            velA.Linear.Y = velA.Linear.Y.sub(negJA.Y.mul(sA));
            velA.Linear.Z = velA.Linear.Z.sub(negJA.Z.mul(sA));
            velB.Linear.X = velB.Linear.X.add(jB.X.mul(sB));
            velB.Linear.Y = velB.Linear.Y.add(jB.Y.mul(sB));
            velB.Linear.Z = velB.Linear.Z.add(jB.Z.mul(sB));
            velC.Linear.X = velC.Linear.X.add(jC.X.mul(sC));
            velC.Linear.Y = velC.Linear.Y.add(jC.Y.mul(sC));
            velC.Linear.Z = velC.Linear.Z.add(jC.Z.mul(sC));
        }

        private static void ComputeJacobian(Vector3Wide posA, Vector3Wide posB, Vector3Wide posC,
                                            Vector3Wide negJA, Vector3Wide jB, Vector3Wide jC,
                                            FloatVector[] scalarsOut) {
            // scalarsOut: [0]=normalLength, [1]=contribA, [2]=contribB, [3]=contribC, [4]=invJacLen
            Vector3Wide ab = new Vector3Wide(), ac = new Vector3Wide(), abxac = new Vector3Wide(), normal = new Vector3Wide();
            Vector3Wide.Subtract(posB, posA, ab);
            Vector3Wide.Subtract(posC, posA, ac);
            Vector3Wide.CrossWithoutOverlap(ab, ac, abxac);
            FloatVector normalLength = Vector3Wide.Length(abxac);
            FloatVector safeLen = normalLength.max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-10f));
            FloatVector invNormalLen = BepuSimd.ZERO_F.blend(BepuSimd.ONE_F.div(safeLen), normalLength.compare(jdk.incubator.vector.VectorOperators.GT, 1e-10f));
            Vector3Wide.Scale(abxac, invNormalLen, normal);

            Vector3Wide.CrossWithoutOverlap(ac, normal, jB);
            Vector3Wide.CrossWithoutOverlap(normal, ab, jC);
            Vector3Wide.Add(jB, jC, negJA);

            FloatVector cA = Vector3Wide.Dot(negJA, negJA);
            FloatVector cB = Vector3Wide.Dot(jB, jB);
            FloatVector cC = Vector3Wide.Dot(jC, jC);
            FloatVector jacLenSq = cA.add(cB).add(cC).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-14f));
            FloatVector invJacLen = BepuSimd.ONE_F.div(jacLenSq.sqrt());

            scalarsOut[0] = normalLength;
            scalarsOut[1] = cA;
            scalarsOut[2] = cB;
            scalarsOut[3] = cC;
            scalarsOut[4] = invJacLen;
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              Vector3Wide positionC, QuaternionWide orientationC, BodyInertia.BodyInertiaWide inertiaC,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB, BodyVelocityWide wsvC) {
            Vector3Wide negJA = new Vector3Wide(), jB = new Vector3Wide(), jC = new Vector3Wide();
            FloatVector[] scalars = new FloatVector[5];
            ComputeJacobian(positionA, positionB, positionC, negJA, jB, jC, scalars);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);
            ApplyImpulse(inertiaA.InverseMass, inertiaB.InverseMass, inertiaC.InverseMass,
                    negJA, jB, jC, scalars[4].mul(acc), wsvA, wsvB, wsvC);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          Vector3Wide positionC, QuaternionWide orientationC, BodyInertia.BodyInertiaWide inertiaC,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB, BodyVelocityWide wsvC) {
            Vector3Wide negJA = new Vector3Wide(), jB = new Vector3Wide(), jC = new Vector3Wide();
            FloatVector[] scalars = new FloatVector[5];
            ComputeJacobian(positionA, positionB, positionC, negJA, jB, jC, scalars);
            FloatVector normalLength = scalars[0], cA = scalars[1], cB = scalars[2], cC = scalars[3], invJacLen = scalars[4];
            FloatVector invJacLenSq = invJacLen.mul(invJacLen);

            FloatVector invEff = invJacLenSq.mul(cA.mul(inertiaA.InverseMass).add(cB.mul(inertiaB.InverseMass)).add(cC.mul(inertiaC.InverseMass)))
                    .max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-14f));

            FloatVector targetScaledArea = TypeBatch.readFloatVector(prestepMem, prestepBase, 0);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 1);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, springRes);

            FloatVector eff = springRes.EffectiveMassCFMScale.div(invEff);
            FloatVector biasVel = targetScaledArea.sub(normalLength).mul(invJacLen).mul(springRes.PositionErrorToVelocity);

            FloatVector negVelA = Vector3Wide.Dot(negJA, wsvA.Linear);
            FloatVector velB = Vector3Wide.Dot(jB, wsvB.Linear);
            FloatVector velC = Vector3Wide.Dot(jC, wsvC.Linear);
            FloatVector csv = invJacLen.mul(velB.add(velC).sub(negVelA));
            FloatVector csi = biasVel.sub(csv).mul(eff).sub(acc.mul(springRes.SoftnessImpulseScale));
            acc = acc.add(csi);

            ApplyImpulse(inertiaA.InverseMass, inertiaB.InverseMass, inertiaC.InverseMass,
                    negJA, jB, jC, invJacLen.mul(csi), wsvA, wsvB, wsvC);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, acc);
        }
    }

    /**
     * Handles the solve iterations of a bunch of area constraints.
     */
    public static final class AreaConstraintTypeProcessor extends ThreeBodyTypeProcessor {
        public static final int BatchTypeId = AreaConstraint.BatchTypeId;

        public AreaConstraintTypeProcessor() {
            super(AreaConstraintFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyLinear.INSTANCE, IBodyAccessFilter.AccessOnlyLinear.INSTANCE, IBodyAccessFilter.AccessOnlyLinear.INSTANCE,
                    IBodyAccessFilter.AccessOnlyLinear.INSTANCE, IBodyAccessFilter.AccessOnlyLinear.INSTANCE, IBodyAccessFilter.AccessOnlyLinear.INSTANCE);
        }
    }
}
