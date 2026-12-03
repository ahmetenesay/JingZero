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

import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.BodyVelocityWide;
import net.chiretallyn.bepu.utilities.*;

import java.lang.foreign.MemorySegment;

/**
 * Constrains a point on one body to a point on another body.
 * <p>Source: {@code BepuPhysics/Constraints/BallSocket.cs}</p>
 */
public final class BallSocket implements IConstraintDescription.ITwoBodyConstraintDescription<BallSocket> {
    public static final int BatchTypeId = 22;
    public static final int PRESTEP_VECTORS = 8; // LocalOffsetA(3), LocalOffsetB(3), SpringSettings(2)
    public static final int DOFS = 3;

    public Vector3 LocalOffsetA = new Vector3();
    public Vector3 LocalOffsetB = new Vector3();
    public SpringSettings SpringSettings = new SpringSettings();

    public BallSocket() {
    }

    public BallSocket(Vector3 localOffsetA, Vector3 localOffsetB, SpringSettings springSettings) {
        this.LocalOffsetA = localOffsetA.copy();
        this.LocalOffsetB = localOffsetB.copy();
        this.SpringSettings = springSettings.copy();
    }

    @Override
    public int ConstraintTypeId() {
        return BatchTypeId;
    }

    @Override
    public Class<? extends TypeProcessor> TypeProcessorType() {
        return BallSocketTypeProcessor.class;
    }

    @Override
    public TypeProcessor CreateTypeProcessor() {
        return new BallSocketTypeProcessor();
    }

    @Override
    public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        ConstraintChecker.AssertValid(SpringSettings, "BallSocket");
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        TypeBatch.writeLaneVector3(mem, base, 0, innerIndex, LocalOffsetA);
        TypeBatch.writeLaneVector3(mem, base, 3, innerIndex, LocalOffsetB);
        TypeBatch.writeLaneSpring(mem, base, 6, innerIndex, SpringSettings);
    }

    @Override
    public BallSocket BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
        long base = TypeBatch.bundleOffset(bundleIndex, PRESTEP_VECTORS);
        MemorySegment mem = batch.PrestepData.Memory;
        return new BallSocket(
                TypeBatch.readLaneVector3(mem, base, 0, innerIndex),
                TypeBatch.readLaneVector3(mem, base, 3, innerIndex),
                TypeBatch.readLaneSpring(mem, base, 6, innerIndex));
    }

    public static final class BallSocketFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        public static final BallSocketFunctions INSTANCE = new BallSocketFunctions();

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide localOffsetA = TypeBatch.readVector3Wide(prestepMem, prestepBase, 0);
            Vector3Wide localOffsetB = TypeBatch.readVector3Wide(prestepMem, prestepBase, 3);
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);
            Vector3Wide offsetA = new Vector3Wide(), offsetB = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(localOffsetA, orientationA, offsetA);
            QuaternionWide.TransformWithoutOverlap(localOffsetB, orientationB, offsetB);
            BallSocketShared.ApplyImpulse(wsvA, wsvB, offsetA, offsetB, inertiaA, inertiaB, acc);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide localOffsetA = TypeBatch.readVector3Wide(prestepMem, prestepBase, 0);
            Vector3Wide localOffsetB = TypeBatch.readVector3Wide(prestepMem, prestepBase, 3);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 6);
            Vector3Wide acc = TypeBatch.readVector3Wide(impulseMem, impulseBase, 0);

            Vector3Wide offsetA = new Vector3Wide(), offsetB = new Vector3Wide();
            QuaternionWide.TransformWithoutOverlap(localOffsetA, orientationA, offsetA);
            QuaternionWide.TransformWithoutOverlap(localOffsetB, orientationB, offsetB);

            SpringSettings.SpringSettingsWide.Springiness sp = new SpringSettings.SpringSettingsWide.Springiness();
            net.chiretallyn.bepu.physics.constraints.SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, sp);
            Symmetric3x3Wide effectiveMass = new Symmetric3x3Wide();
            BallSocketShared.ComputeEffectiveMass(inertiaA, inertiaB, offsetA, offsetB, sp.EffectiveMassCFMScale, effectiveMass);

            Vector3Wide ab = new Vector3Wide(), anchorB = new Vector3Wide(), error = new Vector3Wide(), biasVelocity = new Vector3Wide();
            Vector3Wide.Subtract(positionB, positionA, ab);
            Vector3Wide.Add(ab, offsetB, anchorB);
            Vector3Wide.Subtract(anchorB, offsetA, error);
            Vector3Wide.Scale(error, sp.PositionErrorToVelocity, biasVelocity);

            BallSocketShared.Solve(wsvA, wsvB, offsetA, offsetB, biasVelocity, effectiveMass, sp.SoftnessImpulseScale, acc, inertiaA, inertiaB);
            TypeBatch.writeVector3Wide(impulseMem, impulseBase, 0, acc);
        }
    }

    public static final class BallSocketTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = BallSocket.BatchTypeId;

        public BallSocketTypeProcessor() {
            super(BallSocketFunctions.INSTANCE, PRESTEP_VECTORS, DOFS,
                    IBodyAccessFilter.AccessNoPosition.INSTANCE, IBodyAccessFilter.AccessNoPosition.INSTANCE,
                    IBodyAccessFilter.AccessAll.INSTANCE, IBodyAccessFilter.AccessAll.INSTANCE);
        }
    }
}
