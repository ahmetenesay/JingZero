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
import net.chiretallyn.bepu.physics.Helpers;
import net.chiretallyn.bepu.utilities.*;

import java.lang.foreign.MemorySegment;

/**
 * Constrains two bodies with a 5-DOF hinge (equivalent to {@link BallSocket} + {@link AngularHinge} solved simultaneously).
 * <p>Source: {@code BepuPhysics/Constraints/Hinge.cs}</p>
 */
public final class Hinge implements IConstraintDescription.ITwoBodyConstraintDescription<Hinge> {
    public static final int BatchTypeId = 47;
    public static final int PRESTEP_VECTORS = 14; // LocalOffsetA(3), LocalHingeAxisA(3), LocalOffsetB(3), LocalHingeAxisB(3), Spring(2)
    public static final int DOFS = 5;

    public Vector3 LocalOffsetA = new Vector3();
    public Vector3 LocalHingeAxisA = new Vector3(0, 1, 0);
    public Vector3 LocalOffsetB = new Vector3();
    public Vector3 LocalHingeAxisB = new Vector3(0, 1, 0);
    public SpringSettings SpringSettings = new SpringSettings();

    public Hinge() {
    }

    public Hinge(Vector3 localOffsetA, Vector3 localHingeAxisA, Vector3 localOffsetB, Vector3 localHingeAxisB, SpringSettings springSettings) {
        this.LocalOffsetA = localOffsetA.copy();
        this.LocalHingeAxisA = localHingeAxisA.copy();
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
        return HingeTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new HingeTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalHingeAxisA, "Hinge", "LocalHingeAxisA");
        ConstraintChecker.AssertUnitLength(LocalHingeAxisB, "Hinge", "LocalHingeAxisB");
        ConstraintChecker.AssertValid(SpringSettings, "Hinge");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffsetA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalHingeAxisA);
        TypeBatch.writeLaneVector3(mem, base, 6, innerIndex, LocalOffsetB);
        TypeBatch.writeLaneVector3(mem, base, 9, innerIndex, LocalHingeAxisB);
        TypeBatch.writeLaneSpring(mem, base, 12, innerIndex, SpringSettings);
    }

    @Override
    public Hinge BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new Hinge(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 6, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 9, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 12, innerIndex));
    }

    public static final class HingeFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final HingeFunctions INSTANCE = new HingeFunctions();

        private static void ApplyImpulse(Vector3Wide offsetA, Vector3Wide offsetB, Matrix2x3Wide hingeJacobian,
                                         BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                         Vector3Wide ballSocketCsi, Vector2Wide hingeCsi,
                                         BodyVelocityWide velocityA, BodyVelocityWide velocityB) {
            Vector3Wide tmp = new Vector3Wide(), bsAngA = new Vector3Wide(), hiAngA = new Vector3Wide(), angImpA = new Vector3Wide();
            Vector3Wide.Scale(ballSocketCsi, inertiaA.InverseMass, tmp);
            Vector3Wide.Add(velocityA.Linear, tmp, velocityA.Linear);

            Vector3Wide.CrossWithoutOverlap(offsetA, ballSocketCsi, bsAngA);
            Matrix2x3Wide.Transform(hingeCsi, hingeJacobian, hiAngA);
            Vector3Wide.Add(bsAngA, hiAngA, angImpA);
            Symmetric3x3Wide.TransformWithoutOverlap(angImpA, inertiaA.InverseInertiaTensor, tmp);
            Vector3Wide.Add(velocityA.Angular, tmp, velocityA.Angular);

            Vector3Wide.Scale(ballSocketCsi, inertiaB.InverseMass, tmp);
            Vector3Wide.Subtract(velocityB.Linear, tmp, velocityB.Linear);

            Vector3Wide bsAngB = new Vector3Wide(), angImpB = new Vector3Wide();
            Vector3Wide.CrossWithoutOverlap(ballSocketCsi, offsetB, bsAngB);
            Vector3Wide.Subtract(bsAngB, hiAngA, angImpB);
            Symmetric3x3Wide.TransformWithoutOverlap(angImpB, inertiaB.InverseInertiaTensor, tmp);
            Vector3Wide.Add(velocityB.Angular, tmp, velocityB.Angular);
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Matrix3x3Wide oriMatA = new Matrix3x3Wide();
            Matrix3x3Wide.CreateFromQuaternion(orientationA, oriMatA);
            Vector3Wide offsetA = new Vector3Wide(), offsetB = new Vector3Wide();
            Matrix3x3Wide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), oriMatA, offsetA);
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 6), orientationB, offsetB);
            Vector3Wide localAX = new Vector3Wide(), localAY = new Vector3Wide();
            Helpers.BuildOrthonormalBasis(TypeBatch.readVector3Wide(prestepMem, prestepBase, 3), localAX, localAY);
            Matrix2x3Wide hingeJacobian = new Matrix2x3Wide();
            Matrix3x3Wide.TransformWithoutOverlap(localAX, oriMatA, hingeJacobian.X);
            Matrix3x3Wide.TransformWithoutOverlap(localAY, oriMatA, hingeJacobian.Y);

            ApplyImpulse(offsetA, offsetB, hingeJacobian, inertiaA, inertiaB,
                    TypeBatch.readVector3Wide(impulseMem, impulseBase, 0),
                    TypeBatch.readVector2Wide(impulseMem, impulseBase, 3), wsvA, wsvB);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide localOffA = TypeBatch.readVector3Wide(prestepMem, prestepBase, 0);
            Vector3Wide localAxisA = TypeBatch.readVector3Wide(prestepMem, prestepBase, 3);
            Vector3Wide localOffB = TypeBatch.readVector3Wide(prestepMem, prestepBase, 6);
            Vector3Wide localAxisB = TypeBatch.readVector3Wide(prestepMem, prestepBase, 9);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 12);
            Vector3Wide accBS = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);
            Vector2Wide accHinge = TypeBatch.readVector2Wide(impulseMem, impulseBase, 3);

            Matrix3x3Wide oriMatA = new Matrix3x3Wide(), oriMatB = new Matrix3x3Wide();
            Matrix3x3Wide.CreateFromQuaternion(orientationA, oriMatA);
            Matrix3x3Wide.CreateFromQuaternion(orientationB, oriMatB);
            Vector3Wide offsetA = new Vector3Wide(), hingeAxisA = new Vector3Wide(), offsetB = new Vector3Wide(), hingeAxisB = new Vector3Wide();
            Matrix3x3Wide.TransformWithoutOverlap(localOffA, oriMatA, offsetA);
            Matrix3x3Wide.TransformWithoutOverlap(localAxisA, oriMatA, hingeAxisA);
            Matrix3x3Wide.TransformWithoutOverlap(localOffB, oriMatB, offsetB);
            Matrix3x3Wide.TransformWithoutOverlap(localAxisB, oriMatB, hingeAxisB);

            Vector3Wide localAX = new Vector3Wide(), localAY = new Vector3Wide();
            Helpers.BuildOrthonormalBasis(localAxisA, localAX, localAY);
            Matrix2x3Wide hingeJacobian = new Matrix2x3Wide();
            Matrix3x3Wide.TransformWithoutOverlap(localAX, oriMatA, hingeJacobian.X);
            Matrix3x3Wide.TransformWithoutOverlap(localAY, oriMatA, hingeJacobian.Y);

            Symmetric3x3Wide bsA = new Symmetric3x3Wide(), bsB = new Symmetric3x3Wide();
            Symmetric3x3Wide.SkewSandwichWithoutOverlap(offsetA, inertiaA.InverseInertiaTensor, bsA);
            Symmetric3x3Wide.SkewSandwichWithoutOverlap(offsetB, inertiaB.InverseInertiaTensor, bsB);
            Symmetric5x5Wide invEff = new Symmetric5x5Wide();
            Symmetric3x3Wide.Add(bsA, bsB, invEff.A);
            FloatVector linContrib = inertiaA.InverseMass.add(inertiaB.InverseMass);
            invEff.A.XX = invEff.A.XX.add(linContrib);
            invEff.A.YY = invEff.A.YY.add(linContrib);
            invEff.A.ZZ = invEff.A.ZZ.add(linContrib);

            Matrix2x3Wide hiInA = new Matrix2x3Wide(), hiInB = new Matrix2x3Wide();
            Symmetric3x3Wide.MultiplyWithoutOverlap(hingeJacobian, inertiaA.InverseInertiaTensor, hiInA);
            Symmetric3x3Wide.MultiplyWithoutOverlap(hingeJacobian, inertiaB.InverseInertiaTensor, hiInB);
            Symmetric2x2Wide hA = new Symmetric2x2Wide(), hB = new Symmetric2x2Wide();
            Symmetric2x2Wide.CompleteMatrixSandwich(hiInA, hingeJacobian, hA);
            Symmetric2x2Wide.CompleteMatrixSandwich(hiInB, hingeJacobian, hB);
            Symmetric2x2Wide.Add(hA, hB, invEff.D);

            Vector3Wide odAX = new Vector3Wide(), odAY = new Vector3Wide(), odBX = new Vector3Wide(), odBY = new Vector3Wide();
            Vector3Wide.CrossWithoutOverlap(hiInA.X, offsetA, odAX);
            Vector3Wide.CrossWithoutOverlap(hiInA.Y, offsetA, odAY);
            Vector3Wide.CrossWithoutOverlap(hiInB.X, offsetB, odBX);
            Vector3Wide.CrossWithoutOverlap(hiInB.Y, offsetB, odBY);
            Vector3Wide.Add(odAX, odBX, invEff.B.X);
            Vector3Wide.Add(odAY, odBY, invEff.B.Y);

            Symmetric5x5Wide eff = new Symmetric5x5Wide();
            Symmetric5x5Wide.InvertWithoutOverlap(invEff, eff);
            SpringSettings.SpringSettingsWide.Springiness sp = new SpringSettings.SpringSettingsWide.Springiness();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, sp);

            Vector3Wide ab = new Vector3Wide(), anchorB = new Vector3Wide(), bsErr = new Vector3Wide(), bsBias = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            Vector3Wide.Add(ab, offsetB, anchorB);
            Vector3Wide.Subtract(anchorB, offsetA, bsErr);
            Vector3Wide.Scale(bsErr, sp.PositionErrorToVelocity, bsBias);

            Vector2Wide errAngles = new Vector2Wide(), hiBias = new Vector2Wide();
            AngularHinge.AngularHingeFunctions.GetErrorAngles(hingeAxisA, hingeAxisB, hingeJacobian, errAngles);
            Vector2Wide.Scale(errAngles, sp.PositionErrorToVelocity.neg(), hiBias);

            Vector3Wide bsAngA = new Vector3Wide(), bsAngB = new Vector3Wide(), bsAng = new Vector3Wide(), bsLin = new Vector3Wide(), bsCSV = new Vector3Wide();
            Vector3Wide.CrossWithoutOverlap(wsvA.Angular, offsetA, bsAngA);
            Vector3Wide.CrossWithoutOverlap(offsetB, wsvB.Angular, bsAngB);
            Vector3Wide.Add(bsAngA, bsAngB, bsAng);
            Vector3Wide.Subtract(wsvA.Linear, wsvB.Linear, bsLin);
            Vector3Wide.Add(bsAng, bsLin, bsCSV);
            Vector3Wide.Subtract(bsBias, bsCSV, bsCSV);

            Vector2Wide hiCSVA = new Vector2Wide(), negHiCSVB = new Vector2Wide(), hiCSV = new Vector2Wide();
            Matrix2x3Wide.TransformByTransposeWithoutOverlap(wsvA.Angular, hingeJacobian, hiCSVA);
            Matrix2x3Wide.TransformByTransposeWithoutOverlap(wsvB.Angular, hingeJacobian, negHiCSVB);
            Vector2Wide.Subtract(hiCSVA, negHiCSVB, hiCSV);
            Vector2Wide.Subtract(hiBias, hiCSV, hiCSV);

            Vector3Wide csiBS = new Vector3Wide();
            Vector2Wide csiHinge = new Vector2Wide();
            Symmetric5x5Wide.TransformWithoutOverlap(bsCSV, hiCSV, eff, csiBS, csiHinge);
            csiBS.X = csiBS.X.mul(sp.EffectiveMassCFMScale).sub(accBS.X.mul(sp.SoftnessImpulseScale));
            csiBS.Y = csiBS.Y.mul(sp.EffectiveMassCFMScale).sub(accBS.Y.mul(sp.SoftnessImpulseScale));
            csiBS.Z = csiBS.Z.mul(sp.EffectiveMassCFMScale).sub(accBS.Z.mul(sp.SoftnessImpulseScale));
            csiHinge.X = csiHinge.X.mul(sp.EffectiveMassCFMScale).sub(accHinge.X.mul(sp.SoftnessImpulseScale));
            csiHinge.Y = csiHinge.Y.mul(sp.EffectiveMassCFMScale).sub(accHinge.Y.mul(sp.SoftnessImpulseScale));

            Vector3Wide.Add(accBS, csiBS, accBS);
            Vector2Wide.Add(accHinge, csiHinge, accHinge);
            ApplyImpulse(offsetA, offsetB, hingeJacobian, inertiaA, inertiaB, csiBS, csiHinge, wsvA, wsvB);
            TypeBatch.writeVector3Wide(impulseMem, impulseBase, 0, accBS);
            TypeBatch.writeVector2Wide(impulseMem, impulseBase, 3, accHinge);
        }
    }

    public static final class HingeTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = Hinge.BatchTypeId;

        public HingeTypeProcessor() {
            super(HingeFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessNoPosition.INSTANCE, IBodyAccessFilter.AccessNoPosition.INSTANCE,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
