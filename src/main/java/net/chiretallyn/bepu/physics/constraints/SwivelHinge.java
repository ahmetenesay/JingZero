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
 * Constrains two bodies with a 4-DOF swivel hinge (equivalent to {@link BallSocket} + {@link AngularSwivelHinge} solved together).
 * <p>Source: {@code BepuPhysics/Constraints/SwivelHinge.cs}</p>
 */
public final class SwivelHinge implements IConstraintDescription.ITwoBodyConstraintDescription<SwivelHinge> {
    public static final int BatchTypeId = 46;
    public static final int PRESTEP_VECTORS = 14;
    public static final int DOFS = 4;

    public Vector3 LocalOffsetA = new Vector3();
    public Vector3 LocalSwivelAxisA = new Vector3(0, 1, 0);
    public Vector3 LocalOffsetB = new Vector3();
    public Vector3 LocalHingeAxisB = new Vector3(1, 0, 0);
    public SpringSettings SpringSettings = new SpringSettings();

    public SwivelHinge() {
    }

    public SwivelHinge(Vector3 localOffsetA, Vector3 localSwivelAxisA, Vector3 localOffsetB, Vector3 localHingeAxisB, SpringSettings springSettings) {
        this.LocalOffsetA = localOffsetA.copy();
        this.LocalSwivelAxisA = localSwivelAxisA.copy();
        this.LocalOffsetB = localOffsetB.copy();
        this.LocalHingeAxisB = localHingeAxisB.copy();
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return SwivelHingeTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new SwivelHingeTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalSwivelAxisA, "SwivelHinge", "LocalSwivelAxisA");
        ConstraintChecker.AssertUnitLength(LocalHingeAxisB, "SwivelHinge", "LocalHingeAxisB");
        ConstraintChecker.AssertValid(SpringSettings, "SwivelHinge");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffsetA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalSwivelAxisA);
        TypeBatch.writeLaneVector3(mem, base, 6, innerIndex, LocalOffsetB);
        TypeBatch.writeLaneVector3(mem, base, 9, innerIndex, LocalHingeAxisB);
        TypeBatch.writeLaneSpring(mem, base, 12, innerIndex, SpringSettings);
    }

    @Override
    public SwivelHinge BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new SwivelHinge(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 6, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 9, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 12, innerIndex));
    }

    public static final class SwivelHingeFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final SwivelHingeFunctions INSTANCE = new SwivelHingeFunctions();

        private static void ApplyImpulse(Vector3Wide offsetA, Vector3Wide offsetB, Vector3Wide swivelHingeJacobian,
                                         BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                         Vector4Wide csi, BodyVelocityWide velocityA, BodyVelocityWide velocityB) {
            Vector3Wide bsCSI = new Vector3Wide(csi.X, csi.Y, csi.Z);
            Vector3Wide tmp = new Vector3Wide(), bsAngA = new Vector3Wide(), shAngA = new Vector3Wide(), angImpA = new Vector3Wide();
            Vector3Wide.Scale(bsCSI, inertiaA.InverseMass, tmp);
            Vector3Wide.Add(velocityA.Linear, tmp, velocityA.Linear);

            Vector3Wide.CrossWithoutOverlap(offsetA, bsCSI, bsAngA);
            Vector3Wide.Scale(swivelHingeJacobian, csi.W, shAngA);
            Vector3Wide.Add(bsAngA, shAngA, angImpA);
            Symmetric3x3Wide.TransformWithoutOverlap(angImpA, inertiaA.InverseInertiaTensor, tmp);
            Vector3Wide.Add(velocityA.Angular, tmp, velocityA.Angular);

            Vector3Wide.Scale(bsCSI, inertiaB.InverseMass, tmp);
            Vector3Wide.Subtract(velocityB.Linear, tmp, velocityB.Linear);

            Vector3Wide bsAngB = new Vector3Wide(), angImpB = new Vector3Wide();
            Vector3Wide.CrossWithoutOverlap(bsCSI, offsetB, bsAngB);
            Vector3Wide.Subtract(bsAngB, shAngA, angImpB);
            Symmetric3x3Wide.TransformWithoutOverlap(angImpB, inertiaB.InverseInertiaTensor, tmp);
            Vector3Wide.Add(velocityB.Angular, tmp, velocityB.Angular);
        }

        private static void ComputeJacobian(Vector3Wide localOffA, Vector3Wide localSwA, Vector3Wide localOffB, Vector3Wide localHiB,
                                            QuaternionWide oriA, QuaternionWide oriB,
                                            Vector3Wide swivelAxis, Vector3Wide hingeAxis, Vector3Wide offsetA, Vector3Wide offsetB, Vector3Wide shJac) {
            Matrix3x3Wide mA = new Matrix3x3Wide(), mB = new Matrix3x3Wide();
            Matrix3x3Wide.CreateFromQuaternion(oriA, mA);
            Matrix3x3Wide.CreateFromQuaternion(oriB, mB);
            Matrix3x3Wide.TransformWithoutOverlap(localOffA, mA, offsetA);
            Matrix3x3Wide.TransformWithoutOverlap(localSwA, mA, swivelAxis);
            Matrix3x3Wide.TransformWithoutOverlap(localOffB, mB, offsetB);
            Matrix3x3Wide.TransformWithoutOverlap(localHiB, mB, hingeAxis);
            Vector3Wide.CrossWithoutOverlap(swivelAxis, hingeAxis, shJac);
            VectorMask<Float> fb = Vector3Wide.LengthSquared(shJac).lt(1e-3f);
            shJac.X = shJac.X.blend(hingeAxis.X, fb);
            shJac.Y = shJac.Y.blend(hingeAxis.Y, fb);
            shJac.Z = shJac.Z.blend(hingeAxis.Z, fb);
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide sw = new Vector3Wide(), hi = new Vector3Wide(), offA = new Vector3Wide(), offB = new Vector3Wide(), shJac = new Vector3Wide();
            ComputeJacobian(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 6), TypeBatch.readVector3Wide(prestepMem, prestepBase, 9),
                    orientationA, orientationB, sw, hi, offA, offB, shJac);
            Vector4Wide acc = new Vector4Wide(
                    TypeBatch.readFloatVector(impulseMem, impulseBase, 0), TypeBatch.readFloatVector(impulseMem, impulseBase, 1),
                    TypeBatch.readFloatVector(impulseMem, impulseBase, 2), TypeBatch.readFloatVector(impulseMem, impulseBase, 3));
            ApplyImpulse(offA, offB, shJac, inertiaA, inertiaB, acc, wsvA, wsvB);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide sw = new Vector3Wide(), hi = new Vector3Wide(), offA = new Vector3Wide(), offB = new Vector3Wide(), shJac = new Vector3Wide();
            ComputeJacobian(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), TypeBatch.readVector3Wide(prestepMem, prestepBase, 3),
                    TypeBatch.readVector3Wide(prestepMem, prestepBase, 6), TypeBatch.readVector3Wide(prestepMem, prestepBase, 9),
                    orientationA, orientationB, sw, hi, offA, offB, shJac);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 12);
            Vector4Wide acc = new Vector4Wide(
                    TypeBatch.readFloatVector(impulseMem, impulseBase, 0), TypeBatch.readFloatVector(impulseMem, impulseBase, 1),
                    TypeBatch.readFloatVector(impulseMem, impulseBase, 2), TypeBatch.readFloatVector(impulseMem, impulseBase, 3));

            Symmetric3x3Wide bsA = new Symmetric3x3Wide(), bsB = new Symmetric3x3Wide(), ul = new Symmetric3x3Wide();
            Symmetric3x3Wide.SkewSandwichWithoutOverlap(offA, inertiaA.InverseInertiaTensor, bsA);
            Symmetric3x3Wide.SkewSandwichWithoutOverlap(offB, inertiaB.InverseInertiaTensor, bsB);
            Symmetric3x3Wide.Add(bsA, bsB, ul);
            FloatVector linContrib = inertiaA.InverseMass.add(inertiaB.InverseMass);

            Symmetric4x4Wide invEff = new Symmetric4x4Wide();
            invEff.XX = ul.XX.add(linContrib);
            invEff.YX = ul.YX;
            invEff.YY = ul.YY.add(linContrib);
            invEff.ZX = ul.ZX;
            invEff.ZY = ul.ZY;
            invEff.ZZ = ul.ZZ.add(linContrib);

            Vector3Wide shInA = new Vector3Wide(), shInB = new Vector3Wide();
            Symmetric3x3Wide.TransformWithoutOverlap(shJac, inertiaA.InverseInertiaTensor, shInA);
            Symmetric3x3Wide.TransformWithoutOverlap(shJac, inertiaB.InverseInertiaTensor, shInB);
            invEff.WW = Vector3Wide.Dot(shInA, shJac).add(Vector3Wide.Dot(shInB, shJac));

            Vector3Wide odA = new Vector3Wide(), odB = new Vector3Wide();
            Vector3Wide.CrossWithoutOverlap(shInA, offA, odA);
            Vector3Wide.CrossWithoutOverlap(shInB, offB, odB);
            invEff.WX = odA.X.add(odB.X);
            invEff.WY = odA.Y.add(odB.Y);
            invEff.WZ = odA.Z.add(odB.Z);

            Symmetric4x4Wide eff = new Symmetric4x4Wide();
            Symmetric4x4Wide.InvertWithoutOverlap(invEff, eff);
            SpringSettings.SpringSettingsWide.Springiness sp = new SpringSettings.SpringSettingsWide.Springiness();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, sp);

            Vector3Wide ab = new Vector3Wide(), anchorB = new Vector3Wide(), bsErr = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            Vector3Wide.Add(ab, offB, anchorB);
            Vector3Wide.Subtract(anchorB, offA, bsErr);
            FloatVector shErr = Vector3Wide.Dot(hi, sw);

            Vector3Wide bsAngA = new Vector3Wide(), bsAngB = new Vector3Wide();
            Vector3Wide.CrossWithoutOverlap(wsvA.Angular, offA, bsAngA);
            Vector3Wide.CrossWithoutOverlap(offB, wsvB.Angular, bsAngB);

            Vector4Wide csv = new Vector4Wide(
                    bsErr.X.mul(sp.PositionErrorToVelocity).sub(bsAngA.X.add(bsAngB.X).add(wsvA.Linear.X.sub(wsvB.Linear.X))),
                    bsErr.Y.mul(sp.PositionErrorToVelocity).sub(bsAngA.Y.add(bsAngB.Y).add(wsvA.Linear.Y.sub(wsvB.Linear.Y))),
                    bsErr.Z.mul(sp.PositionErrorToVelocity).sub(bsAngA.Z.add(bsAngB.Z).add(wsvA.Linear.Z.sub(wsvB.Linear.Z))),
                    sp.PositionErrorToVelocity.mul(shErr.neg()).sub(Vector3Wide.Dot(shJac, wsvA.Angular).sub(Vector3Wide.Dot(shJac, wsvB.Angular))));

            Vector4Wide csi = new Vector4Wide();
            Symmetric4x4Wide.TransformWithoutOverlap(csv, eff, csi);
            csi.X = csi.X.mul(sp.EffectiveMassCFMScale).sub(acc.X.mul(sp.SoftnessImpulseScale));
            csi.Y = csi.Y.mul(sp.EffectiveMassCFMScale).sub(acc.Y.mul(sp.SoftnessImpulseScale));
            csi.Z = csi.Z.mul(sp.EffectiveMassCFMScale).sub(acc.Z.mul(sp.SoftnessImpulseScale));
            csi.W = csi.W.mul(sp.EffectiveMassCFMScale).sub(acc.W.mul(sp.SoftnessImpulseScale));

            acc.X = acc.X.add(csi.X);
            acc.Y = acc.Y.add(csi.Y);
            acc.Z = acc.Z.add(csi.Z);
            acc.W = acc.W.add(csi.W);
            ApplyImpulse(offA, offB, shJac, inertiaA, inertiaB, csi, wsvA, wsvB);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 0, acc.X);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 1, acc.Y);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 2, acc.Z);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 3, acc.W);
        }
    }

    public static final class SwivelHingeTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = SwivelHinge.BatchTypeId;

        public SwivelHingeTypeProcessor() {
            super(SwivelHingeFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessNoPosition.INSTANCE, IBodyAccessFilter.AccessNoPosition.INSTANCE,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
