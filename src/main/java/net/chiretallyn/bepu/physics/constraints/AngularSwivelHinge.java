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
 * Constrains two bodies with the angular component of a swivel hinge that allows rotation around two perpendicular axes.
 * <p>Source: {@code BepuPhysics/Constraints/AngularSwivelHinge.cs}</p>
 */
public final class AngularSwivelHinge implements IConstraintDescription.ITwoBodyConstraintDescription<AngularSwivelHinge> {
    public static final int BatchTypeId = 24;
    public static final int PRESTEP_VECTORS = 8;
    public static final int DOFS = 1;

    public Vector3 LocalSwivelAxisA = new Vector3(0, 1, 0);
    public Vector3 LocalHingeAxisB = new Vector3(1, 0, 0);
    public SpringSettings SpringSettings = new SpringSettings();

    public AngularSwivelHinge() {
    }

    public AngularSwivelHinge(Vector3 localSwivelAxisA, Vector3 localHingeAxisB, SpringSettings springSettings) {
        this.LocalSwivelAxisA = localSwivelAxisA.copy();
        this.LocalHingeAxisB = localHingeAxisB.copy();
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return AngularSwivelHingeTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new AngularSwivelHingeTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalSwivelAxisA, "AngularSwivelHinge", "LocalSwivelAxisA");
        ConstraintChecker.AssertUnitLength(LocalHingeAxisB, "AngularSwivelHinge", "LocalHingeAxisB");
        ConstraintChecker.AssertValid(SpringSettings, "AngularSwivelHinge");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalSwivelAxisA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalHingeAxisB);
        TypeBatch.writeLaneSpring(mem, base, 6, innerIndex, SpringSettings);
    }

    @Override
    public AngularSwivelHinge BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new AngularSwivelHinge(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 6, innerIndex));
    }

    public static final class AngularSwivelHingeFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final AngularSwivelHingeFunctions INSTANCE = new AngularSwivelHingeFunctions();

        private static void ApplyImpulse(Vector3Wide i2vA, Vector3Wide negI2vB, FloatVector csi, Vector3Wide angA, Vector3Wide angB) {
            angA.X = angA.X.add(i2vA.X.mul(csi));
            angA.Y = angA.Y.add(i2vA.Y.mul(csi));
            angA.Z = angA.Z.add(i2vA.Z.mul(csi));
            angB.X = angB.X.sub(negI2vB.X.mul(csi));
            angB.Y = angB.Y.sub(negI2vB.Y.mul(csi));
            angB.Z = angB.Z.sub(negI2vB.Z.mul(csi));
        }

        private static void ComputeJacobian(Vector3Wide localSwivelA, Vector3Wide localHingeB, QuaternionWide oriA, QuaternionWide oriB,
                                            Vector3Wide swivelAxis, Vector3Wide hingeAxis, Vector3Wide jacobianA) {
            QuaternionWide.TransformWithoutOverlap(localSwivelA, oriA, swivelAxis);
            QuaternionWide.TransformWithoutOverlap(localHingeB, oriB, hingeAxis);
            Vector3Wide.CrossWithoutOverlap(swivelAxis, hingeAxis, jacobianA);
            Vector3Wide fallback = new Vector3Wide();
            Helpers.FindPerpendicular(swivelAxis, fallback);
            FloatVector lenSq = Vector3Wide.Dot(jacobianA, jacobianA);
            VectorMask<Float> useFb = lenSq.lt(1e-3f);
            jacobianA.X = jacobianA.X.blend(fallback.X, useFb);
            jacobianA.Y = jacobianA.Y.blend(fallback.Y, useFb);
            jacobianA.Z = jacobianA.Z.blend(fallback.Z, useFb);
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide sw = new Vector3Wide(), hi = new Vector3Wide(), jacA = new Vector3Wide();
            ComputeJacobian(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    orientationA, orientationB, sw, hi, jacA);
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
            Vector3Wide sw = new Vector3Wide(), hi = new Vector3Wide(), jacA = new Vector3Wide();
            ComputeJacobian(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    orientationA, orientationB, sw, hi, jacA);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 6);
            FloatVector acc = TypeBatch.readFloatVector(impulseMem, impulseBase, 0);

            Vector3Wide i2vA = new Vector3Wide(), negI2vB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(jacA, inertiaA.InverseInertiaTensor, i2vA);
            Symmetric3x3Wide.TransformWithoutOverlap(jacA, inertiaB.InverseInertiaTensor, negI2vB);
            FloatVector angA = Vector3Wide.Dot(i2vA, jacA);
            FloatVector angB = Vector3Wide.Dot(negI2vB, jacA);

            SpringSettings.SpringSettingsWide.Springiness sp = new SpringSettings.SpringSettingsWide.Springiness();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, sp);
            FloatVector denom = angA.add(angB).max(FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f));
            FloatVector eff = sp.EffectiveMassCFMScale.div(denom);

            FloatVector error = Vector3Wide.Dot(hi, sw);
            FloatVector biasVel = sp.PositionErrorToVelocity.mul(error).neg();

            Vector3Wide diff = new Vector3Wide();
            Vector3Wide.Subtract(wsvA.Angular, wsvB.Angular, diff);
            FloatVector csv = Vector3Wide.Dot(diff, jacA);
            FloatVector csi = eff.mul(biasVel.sub(csv)).sub(acc.mul(sp.SoftnessImpulseScale));
            acc = acc.add(csi);
            ApplyImpulse(i2vA, negI2vB, csi, wsvA.Angular, wsvB.Angular);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class AngularSwivelHingeTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = AngularSwivelHinge.BatchTypeId;

        public AngularSwivelHingeTypeProcessor() {
            super(AngularSwivelHingeFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE,
                    IBodyAccessFilter.AccessOnlyAngular.INSTANCE, IBodyAccessFilter.AccessOnlyAngular.INSTANCE);
        }
    }
}
