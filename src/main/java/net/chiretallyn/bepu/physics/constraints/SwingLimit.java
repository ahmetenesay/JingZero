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
 * Restricts axes attached to two bodies to fall within a maximum swing angle.
 * <p>Source: {@code BepuPhysics/Constraints/SwingLimit.cs}</p>
 */
public final class SwingLimit implements IConstraintDescription.ITwoBodyConstraintDescription<SwingLimit> {
    public static final int BatchTypeId = 25;
    public static final int PRESTEP_VECTORS = 9; // AxisLocalA(3), AxisLocalB(3), MinimumDot(1), Spring(2)
    public static final int DOFS = 1;

    public Vector3 AxisLocalA = new Vector3(0, 1, 0);
    public Vector3 AxisLocalB = new Vector3(0, 1, 0);
    public float MinimumDot;
    public SpringSettings SpringSettings = new SpringSettings();

    public SwingLimit() {
    }

    public SwingLimit(Vector3 axisLocalA, Vector3 axisLocalB, float maximumSwingAngle, SpringSettings springSettings) {
        this.AxisLocalA = axisLocalA.copy();
        this.AxisLocalB = axisLocalB.copy();
        this.MinimumDot = (float) Math.cos(maximumSwingAngle);
        this.SpringSettings = springSettings.copy();
    }

    public float MaximumSwingAngle() {
        return (float) Math.acos(MinimumDot);
    }

    public void setMaximumSwingAngle(float angle) {
        MinimumDot = (float) Math.cos(angle);
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return SwingLimitTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new SwingLimitTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(AxisLocalA, "SwingLimit", "AxisLocalA");
        ConstraintChecker.AssertUnitLength(AxisLocalB, "SwingLimit", "AxisLocalB");
        ConstraintChecker.AssertValid(SpringSettings, "SwingLimit");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, AxisLocalA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, AxisLocalB);
        TypeBatch.writeLaneFloat(mem, base, 6, innerIndex, MinimumDot);
        TypeBatch.writeLaneSpring(mem, base, 7, innerIndex, SpringSettings);
    }

    @Override
    public SwingLimit BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        SwingLimit d = new SwingLimit();
        d.AxisLocalA = TypeBatch.readLaneVector3(mem, base, 0, innerIndex);
        d.AxisLocalB = TypeBatch.readLaneVector3(mem, base, 3, innerIndex);
        d.MinimumDot = TypeBatch.readLaneFloat(mem, base, 6, innerIndex);
        d.SpringSettings = TypeBatch.readLaneSpring(mem, base, 7, innerIndex);
        return d;
    }

    public static final class SwingLimitFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final SwingLimitFunctions INSTANCE = new SwingLimitFunctions();

        private static void ApplyImpulse(Vector3Wide i2vA, Vector3Wide negI2vB, FloatVector csi, Vector3Wide angA, Vector3Wide angB) {
            angA.X = angA.X.add(i2vA.X.mul(csi));
            angA.Y = angA.Y.add(i2vA.Y.mul(csi));
            angA.Z = angA.Z.add(i2vA.Z.mul(csi));
            angB.X = angB.X.sub(negI2vB.X.mul(csi));
            angB.Y = angB.Y.sub(negI2vB.Y.mul(csi));
            angB.Z = angB.Z.sub(negI2vB.Z.mul(csi));
        }

        private static void ComputeJacobian(Vector3Wide axisLocalA, Vector3Wide axisLocalB, QuaternionWide oriA, QuaternionWide oriB,
                                            Vector3Wide axisA, Vector3Wide axisB, Vector3Wide jacA) {
            QuaternionWide.TransformWithoutOverlap(axisLocalA, oriA, axisA);
            QuaternionWide.TransformWithoutOverlap(axisLocalB, oriB, axisB);
            Vector3Wide.CrossWithoutOverlap(axisA, axisB, jacA);
            Vector3Wide fb = new Vector3Wide();
            Helpers.FindPerpendicular(axisA, fb);
            VectorMask<Float> useFb = Vector3Wide.Dot(jacA, jacA).lt(1e-7f);
            jacA.X = jacA.X.blend(fb.X, useFb);
            jacA.Y = jacA.Y.blend(fb.Y, useFb);
            jacA.Z = jacA.Z.blend(fb.Z, useFb);
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide aA = new Vector3Wide(), aB = new Vector3Wide(), jacA = new Vector3Wide();
            ComputeJacobian(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    orientationA, orientationB, aA, aB, jacA);
            Vector3Wide i2vA = new Vector3Wide(), negI2vB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(jacA, inertiaA.InverseInertiaTensor, i2vA);
            Symmetric3x3Wide.TransformWithoutOverlap(jacA, inertiaB.InverseInertiaTensor, negI2vB);
            ApplyImpulse(i2vA, negI2vB, TypeBatch.readFloatVector(impulseMem, impulseBase, 0), wsvA.Angular, wsvB.Angular);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide aA = new Vector3Wide(), aB = new Vector3Wide(), jacA = new Vector3Wide();
            ComputeJacobian(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    orientationA, orientationB, aA, aB, jacA);
            FloatVector minDot = TypeBatch.readFloatVector(prestepMem, prestepBase, 6);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 7);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            Vector3Wide i2vA = new Vector3Wide(), negI2vB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(jacA, inertiaA.InverseInertiaTensor, i2vA);
            Symmetric3x3Wide.TransformWithoutOverlap(jacA, inertiaB.InverseInertiaTensor, negI2vB);
            FloatVector angA = Vector3Wide.Dot(i2vA, jacA);
            FloatVector angB = Vector3Wide.Dot(negI2vB, jacA);

            SpringSettings.SpringSettingsWide.Springiness sp = new SpringSettings.SpringSettingsWide.Springiness();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, sp);
            FloatVector eff = sp.EffectiveMassCFMScale.div(angA.add(angB).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f)));

            FloatVector error = Vector3Wide.Dot(aA, aB).sub(minDot);
            FloatVector biasVel = error.mul(inverseDt).min(error.mul(sp.PositionErrorToVelocity)).neg();

            Vector3Wide diff = new Vector3Wide();
            Vector3Wide.Subtract(wsvA.Angular, wsvB.Angular, diff);
            FloatVector csv = Vector3Wide.Dot(diff, jacA);
            FloatVector csi = eff.mul(biasVel.sub(csv)).sub(acc.mul(sp.SoftnessImpulseScale));

            FloatVector[] pair = new FloatVector[]{acc, csi};
            InequalityHelpers.ClampPositive(pair);
            ApplyImpulse(i2vA, negI2vB, pair[1], wsvA.Angular, wsvB.Angular);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, pair[0]);
        }
    }

    public static final class SwingLimitTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = SwingLimit.BatchTypeId;

        public SwingLimitTypeProcessor() {
            super(SwingLimitFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE);
        }
    }
}
