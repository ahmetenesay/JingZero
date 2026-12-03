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
 * Constrains the volume of a tetrahedron connecting the centers of four bodies to match a goal volume.
 * Scaled volume computed from {@code (ab x ac) * ad}; the volume may be negative depending on the winding of the tetrahedron.
 * <p>Source: {@code BepuPhysics/Constraints/VolumeConstraint.cs}</p>
 */
public final class VolumeConstraint implements IConstraintDescription.IFourBodyConstraintDescription<VolumeConstraint> {
    public static final int BatchTypeId = 32;
    public static final int PRESTEP_VECTORS = 3; // TargetScaledVolume(1), Spring(2)
    public static final int DOFS = 1;

    /**
     * 6 times the target volume of the tetrahedron. Computed from {@code (ab x ac) * ad}.
     */
    public float TargetScaledVolume;
    /**
     * Spring frequency and damping parameters.
     */
    public SpringSettings SpringSettings = new SpringSettings();

    public VolumeConstraint() {
    }

    public VolumeConstraint(float targetScaledVolume, SpringSettings springSettings) {
        this.TargetScaledVolume = targetScaledVolume;
        this.SpringSettings = springSettings.copy();
    }

    /**
     * Creates a new volume constraint, initializing the target volume using a set of initial positions.
     */
    public VolumeConstraint(Vector3 a, Vector3 b, Vector3 c, Vector3 d, SpringSettings springSettings) {
        this.TargetScaledVolume = Vector3.Dot(Vector3.Cross(b.subtract(a), c.subtract(a)), d.subtract(a));
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return VolumeConstraintTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new VolumeConstraintTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertValid(SpringSettings, "VolumeConstraint");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneFloat(mem, base, 0, innerIndex, TargetScaledVolume);
        TypeBatch.writeLaneSpring(mem, base, 1, innerIndex, SpringSettings);
    }

    @Override
    public VolumeConstraint BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new VolumeConstraint(
                TypeBatch.readLaneFloat(mem, base, 0, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 1, innerIndex));
    }

    public static final class VolumeConstraintFunctions implements FourBodyTypeProcessor.IFourBodyConstraintFunctions {
        public static final VolumeConstraintFunctions INSTANCE = new VolumeConstraintFunctions();

        private static void ApplyImpulse(FloatVector invMassA, FloatVector invMassB, FloatVector invMassC, FloatVector invMassD,
                                         Vector3Wide negJA, Vector3Wide jB, Vector3Wide jC, Vector3Wide jD, FloatVector impulse,
                                         BodyVelocityWide velA, BodyVelocityWide velB, BodyVelocityWide velC, BodyVelocityWide velD) {
            FloatVector sA = invMassA.mul(impulse), sB = invMassB.mul(impulse), sC = invMassC.mul(impulse), sD = invMassD.mul(impulse);
            velA.Linear.X = velA.Linear.X.sub(negJA.X.mul(sA));
            velA.Linear.Y = velA.Linear.Y.sub(negJA.Y.mul(sA));
            velA.Linear.Z = velA.Linear.Z.sub(negJA.Z.mul(sA));
            velB.Linear.X = velB.Linear.X.add(jB.X.mul(sB));
            velB.Linear.Y = velB.Linear.Y.add(jB.Y.mul(sB));
            velB.Linear.Z = velB.Linear.Z.add(jB.Z.mul(sB));
            velC.Linear.X = velC.Linear.X.add(jC.X.mul(sC));
            velC.Linear.Y = velC.Linear.Y.add(jC.Y.mul(sC));
            velC.Linear.Z = velC.Linear.Z.add(jC.Z.mul(sC));
            velD.Linear.X = velD.Linear.X.add(jD.X.mul(sD));
            velD.Linear.Y = velD.Linear.Y.add(jD.Y.mul(sD));
            velD.Linear.Z = velD.Linear.Z.add(jD.Z.mul(sD));
        }

        private static void ComputeJacobian(Vector3Wide posA, Vector3Wide posB, Vector3Wide posC, Vector3Wide posD,
                                            Vector3Wide ad, Vector3Wide negJA, Vector3Wide jB, Vector3Wide jC, Vector3Wide jD,
                                            FloatVector[] scalarsOut) {
            // scalarsOut: [0]=cA, [1]=cB, [2]=cC, [3]=cD, [4]=invJacLen
            Vector3Wide ab = new Vector3Wide(), ac = new Vector3Wide();
            Vector3Wide.Subtract(posB, posA, ab);
            Vector3Wide.Subtract(posC, posA, ac);
            Vector3Wide.Subtract(posD, posA, ad);
            Vector3Wide.CrossWithoutOverlap(ac, ad, jB);
            Vector3Wide.CrossWithoutOverlap(ad, ab, jC);
            Vector3Wide.CrossWithoutOverlap(ab, ac, jD);
            Vector3Wide.Add(jB, jC, negJA);
            Vector3Wide.Add(jD, negJA, negJA);

            FloatVector cA = Vector3Wide.Dot(negJA, negJA);
            FloatVector cB = Vector3Wide.Dot(jB, jB);
            FloatVector cC = Vector3Wide.Dot(jC, jC);
            FloatVector cD = Vector3Wide.Dot(jD, jD);
            FloatVector jacLenSq = cA.add(cB).add(cC).add(cD).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-14f));
            FloatVector invJacLen = BepuSimd.ONE_F.div(jacLenSq.sqrt());

            scalarsOut[0] = cA;
            scalarsOut[1] = cB;
            scalarsOut[2] = cC;
            scalarsOut[3] = cD;
            scalarsOut[4] = invJacLen;
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              Vector3Wide positionC, QuaternionWide orientationC, BodyInertia.BodyInertiaWide inertiaC,
                              Vector3Wide positionD, QuaternionWide orientationD, BodyInertia.BodyInertiaWide inertiaD,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB, BodyVelocityWide wsvC, BodyVelocityWide wsvD) {
            Vector3Wide ad = new Vector3Wide(), negJA = new Vector3Wide(), jB = new Vector3Wide(), jC = new Vector3Wide(), jD = new Vector3Wide();
            FloatVector[] scalars = new FloatVector[5];
            ComputeJacobian(positionA, positionB, positionC, positionD, ad, negJA, jB, jC, jD, scalars);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);
            ApplyImpulse(inertiaA.InverseMass, inertiaB.InverseMass, inertiaC.InverseMass, inertiaD.InverseMass,
                    negJA, jB, jC, jD, scalars[4].mul(acc), wsvA, wsvB, wsvC, wsvD);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          Vector3Wide positionC, QuaternionWide orientationC, BodyInertia.BodyInertiaWide inertiaC,
                          Vector3Wide positionD, QuaternionWide orientationD, BodyInertia.BodyInertiaWide inertiaD,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB, BodyVelocityWide wsvC, BodyVelocityWide wsvD) {
            Vector3Wide ad = new Vector3Wide(), negJA = new Vector3Wide(), jB = new Vector3Wide(), jC = new Vector3Wide(), jD = new Vector3Wide();
            FloatVector[] scalars = new FloatVector[5];
            ComputeJacobian(positionA, positionB, positionC, positionD, ad, negJA, jB, jC, jD, scalars);
            FloatVector cA = scalars[0], cB = scalars[1], cC = scalars[2], cD = scalars[3], invJacLen = scalars[4];
            FloatVector invJacLenSq = invJacLen.mul(invJacLen);

            FloatVector invEff = invJacLenSq.mul(
                            cA.mul(inertiaA.InverseMass).add(cB.mul(inertiaB.InverseMass))
                                    .add(cC.mul(inertiaC.InverseMass)).add(cD.mul(inertiaD.InverseMass)))
                    .max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-14f));

            FloatVector targetScaledVol = TypeBatch.readFloatVector(prestepMem, prestepBase, 0);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 1);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            SpringSettings.SpringSettingsWide.SpringinessResult springRes = new SpringSettings.SpringSettingsWide.SpringinessResult();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, springRes);

            FloatVector eff = springRes.EffectiveMassCFMScale.div(invEff);
            FloatVector volume = Vector3Wide.Dot(jD, ad);
            FloatVector biasVel = targetScaledVol.sub(volume).mul(invJacLen).mul(springRes.PositionErrorToVelocity);

            FloatVector negVelA = Vector3Wide.Dot(negJA, wsvA.Linear);
            FloatVector velB = Vector3Wide.Dot(jB, wsvB.Linear);
            FloatVector velC = Vector3Wide.Dot(jC, wsvC.Linear);
            FloatVector velD = Vector3Wide.Dot(jD, wsvD.Linear);
            FloatVector csv = invJacLen.mul(velB.add(velC).add(velD).sub(negVelA));
            FloatVector csi = biasVel.sub(csv).mul(eff).sub(acc.mul(springRes.SoftnessImpulseScale));
            acc = acc.add(csi);

            ApplyImpulse(inertiaA.InverseMass, inertiaB.InverseMass, inertiaC.InverseMass, inertiaD.InverseMass,
                    negJA, jB, jC, jD, invJacLen.mul(csi), wsvA, wsvB, wsvC, wsvD);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, acc);
        }
    }

    /**
     * Handles the solve iterations of a bunch of volume constraints.
     */
    public static final class VolumeConstraintTypeProcessor extends FourBodyTypeProcessor {
        public static final int BatchTypeId = VolumeConstraint.BatchTypeId;

        public VolumeConstraintTypeProcessor() {
            super(VolumeConstraintFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyLinear.INSTANCE, IBodyAccessFilter.AccessOnlyLinear.INSTANCE,
                    IBodyAccessFilter.AccessOnlyLinear.INSTANCE, IBodyAccessFilter.AccessOnlyLinear.INSTANCE,
                    IBodyAccessFilter.AccessOnlyLinear.INSTANCE, IBodyAccessFilter.AccessOnlyLinear.INSTANCE,
                    IBodyAccessFilter.AccessOnlyLinear.INSTANCE, IBodyAccessFilter.AccessOnlyLinear.INSTANCE);
        }
    }
}
