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
 * Constrains two bodies to maintain a relative position and orientation. All six degrees of freedom are solved simultaneously via LDLT 6x6 solve.
 * <p>Source: {@code BepuPhysics/Constraints/Weld.cs}</p>
 */
public final class Weld implements IConstraintDescription.ITwoBodyConstraintDescription<Weld> {
    public static final int BatchTypeId = 31;
    public static final int PRESTEP_VECTORS = 9; // LocalOffset(3), LocalOrientation(4), SpringSettings(2)
    public static final int DOFS = 6;

    public Vector3 LocalOffset = new Vector3();
    public Quaternion LocalOrientation = Quaternion.Identity();
    public SpringSettings SpringSettings = new SpringSettings();

    public Weld() {
    }

    public Weld(Vector3 localOffset, Quaternion localOrientation, SpringSettings springSettings) {
        this.LocalOffset = localOffset.copy();
        this.LocalOrientation = localOrientation.copy();
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return WeldTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new WeldTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertUnitLength(LocalOrientation, "Weld", "LocalOrientation");
        ConstraintChecker.AssertValid(SpringSettings, "Weld");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffset);
        TypeBatch.writeLaneQuaternion(mem, base, 3, innerIndex, LocalOrientation);
        TypeBatch.writeLaneSpring(mem, base, 7, innerIndex, SpringSettings);
    }

    @Override
    public Weld BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new Weld(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneQuaternion(mem, base, 3, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 7, innerIndex));
    }

    public static final class WeldFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final WeldFunctions INSTANCE = new WeldFunctions();

        private static void ApplyImpulse(BodyInertia.BodyInertiaWide inertiaA, BodyInertia.BodyInertiaWide inertiaB,
                                         Vector3Wide offset, Vector3Wide orientationCSI, Vector3Wide offsetCSI,
                                         BodyVelocityWide velocityA, BodyVelocityWide velocityB) {
            Vector3Wide tmp = new Vector3Wide(), offAng = new Vector3Wide(), angImpA = new Vector3Wide();
            Vector3Wide.Scale(offsetCSI, inertiaA.InverseMass, tmp);
            Vector3Wide.Add(velocityA.Linear, tmp, velocityA.Linear);

            Vector3Wide.CrossWithoutOverlap(offset, offsetCSI, offAng);
            Vector3Wide.Add(offAng, orientationCSI, angImpA);
            Symmetric3x3Wide.TransformWithoutOverlap(angImpA, inertiaA.InverseInertiaTensor, tmp);
            Vector3Wide.Add(velocityA.Angular, tmp, velocityA.Angular);

            Vector3Wide.Scale(offsetCSI, inertiaB.InverseMass, tmp);
            Vector3Wide.Subtract(velocityB.Linear, tmp, velocityB.Linear);

            Symmetric3x3Wide.TransformWithoutOverlap(orientationCSI, inertiaB.InverseInertiaTensor, tmp);
            Vector3Wide.Subtract(velocityB.Angular, tmp, velocityB.Angular);
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide offset = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(TypeBatch.readVector3Wide(prestepMem, prestepBase, 0), orientationA, offset);
            ApplyImpulse(inertiaA, inertiaB, offset,
                    TypeBatch.readVector3Wide(impulseMem, impulseBase, 0),
                    TypeBatch.readVector3Wide(impulseMem, impulseBase, 3), wsvA, wsvB);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide localOffset = TypeBatch.readVector3Wide(prestepMem, prestepBase, 0);
            QuaternionWide localOri = TypeBatch.readQuaternionWide(prestepMem, prestepBase, 3);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 7);
            Vector3Wide accOri = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);
            Vector3Wide accOff = TypeBatch.readVector3Wide(impulseMem, impulseBase, 3);

            Vector3Wide offset = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(localOffset, orientationA, offset);

            Symmetric3x3Wide jmjtA = new Symmetric3x3Wide(), jmjtD = new Symmetric3x3Wide();
            Symmetric3x3Wide.Add(inertiaA.InverseInertiaTensor, inertiaB.InverseInertiaTensor, jmjtA);
            Matrix3x3Wide xAB = new Matrix3x3Wide(), jmjtB = new Matrix3x3Wide();
            Matrix3x3Wide.CreateCrossProduct(offset, xAB);
            Symmetric3x3Wide.Multiply(inertiaA.InverseInertiaTensor, xAB, jmjtB);
            Symmetric3x3Wide.CompleteMatrixSandwichTranspose(xAB, jmjtB, jmjtD);
            FloatVector diagAdd = inertiaA.InverseMass.add(inertiaB.InverseMass);
            jmjtD.XX = jmjtD.XX.add(diagAdd);
            jmjtD.YY = jmjtD.YY.add(diagAdd);
            jmjtD.ZZ = jmjtD.ZZ.add(diagAdd);

            Vector3Wide posErr = new Vector3Wide(
                    positionB.X.sub(positionA.X).sub(offset.X),
                    positionB.Y.sub(positionA.Y).sub(offset.Y),
                    positionB.Z.sub(positionA.Z).sub(offset.Z));

            QuaternionWide targetOriB = new QuaternionWide(), conjTarget = new QuaternionWide(), rotErr = new QuaternionWide();
            QuaternionWide.ConcatenateWithoutOverlap(localOri, orientationA, targetOriB);
            QuaternionWide.Conjugate(targetOriB, conjTarget);
            QuaternionWide.ConcatenateWithoutOverlap(conjTarget, orientationB, rotErr);
            Vector3Wide rotErrAxis = new Vector3Wide();
            FloatVector rotErrLen = QuaternionWide.GetAxisAngleFromQuaternion(rotErr, rotErrAxis);

            SpringSettings.SpringSettingsWide.Springiness sp = new SpringSettings.SpringSettingsWide.Springiness();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, sp);

            FloatVector oriScale = rotErrLen.mul(sp.PositionErrorToVelocity);
            Vector3Wide oriCSV = new Vector3Wide(
                    rotErrAxis.X.mul(oriScale).sub(wsvA.Angular.X).add(wsvB.Angular.X),
                    rotErrAxis.Y.mul(oriScale).sub(wsvA.Angular.Y).add(wsvB.Angular.Y),
                    rotErrAxis.Z.mul(oriScale).sub(wsvA.Angular.Z).add(wsvB.Angular.Z));

            Vector3Wide offCSV = new Vector3Wide(
                    posErr.X.mul(sp.PositionErrorToVelocity).sub(wsvA.Linear.X).add(wsvB.Linear.X).sub(wsvA.Angular.Y.mul(offset.Z).sub(wsvA.Angular.Z.mul(offset.Y))),
                    posErr.Y.mul(sp.PositionErrorToVelocity).sub(wsvA.Linear.Y).add(wsvB.Linear.Y).sub(wsvA.Angular.Z.mul(offset.X).sub(wsvA.Angular.X.mul(offset.Z))),
                    posErr.Z.mul(sp.PositionErrorToVelocity).sub(wsvA.Linear.Z).add(wsvB.Linear.Z).sub(wsvA.Angular.X.mul(offset.Y).sub(wsvA.Angular.Y.mul(offset.X))));

            Vector3Wide oriCSI = new Vector3Wide(), offCSI = new Vector3Wide();
            Symmetric6x6Wide.LDLTSolve(oriCSV, offCSV, jmjtA, jmjtB, jmjtD, oriCSI, offCSI);

            oriCSI.X = oriCSI.X.mul(sp.EffectiveMassCFMScale).sub(accOri.X.mul(sp.SoftnessImpulseScale));
            oriCSI.Y = oriCSI.Y.mul(sp.EffectiveMassCFMScale).sub(accOri.Y.mul(sp.SoftnessImpulseScale));
            oriCSI.Z = oriCSI.Z.mul(sp.EffectiveMassCFMScale).sub(accOri.Z.mul(sp.SoftnessImpulseScale));
            accOri.X = accOri.X.add(oriCSI.X);
            accOri.Y = accOri.Y.add(oriCSI.Y);
            accOri.Z = accOri.Z.add(oriCSI.Z);

            offCSI.X = offCSI.X.mul(sp.EffectiveMassCFMScale).sub(accOff.X.mul(sp.SoftnessImpulseScale));
            offCSI.Y = offCSI.Y.mul(sp.EffectiveMassCFMScale).sub(accOff.Y.mul(sp.SoftnessImpulseScale));
            offCSI.Z = offCSI.Z.mul(sp.EffectiveMassCFMScale).sub(accOff.Z.mul(sp.SoftnessImpulseScale));
            accOff.X = accOff.X.add(offCSI.X);
            accOff.Y = accOff.Y.add(offCSI.Y);
            accOff.Z = accOff.Z.add(offCSI.Z);

            ApplyImpulse(inertiaA, inertiaB, offset, oriCSI, offCSI, wsvA, wsvB);
            TypeBatch.writeVector3Wide(impulseMem, impulseBase, 0, accOri);
            TypeBatch.writeVector3Wide(impulseMem, impulseBase, 3, accOff);
        }
    }

    public static final class WeldTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = Weld.BatchTypeId;

        public WeldTypeProcessor() {
            super(WeldFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessNoPosition.INSTANCE, IBodyAccessFilter.AccessNoPose.INSTANCE,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
