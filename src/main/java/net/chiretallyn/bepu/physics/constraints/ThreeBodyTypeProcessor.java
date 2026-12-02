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
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.*;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;
import net.chiretallyn.bepu.utilities.collections.IndexSet;

import java.lang.foreign.MemorySegment;

/**
 * Shared implementation across all three-body constraints.
 * <p>Source: {@code BepuPhysics/Constraints/ThreeBodyTypeProcessor.cs}</p>
 */
public abstract class ThreeBodyTypeProcessor extends TypeProcessor {

    private final IThreeBodyConstraintFunctions functions;
    private final IBodyAccessFilter wA, wB, wC, sA, sB, sC;
    private final int prestepVectors;
    private final int dofs;
    protected ThreeBodyTypeProcessor(IThreeBodyConstraintFunctions functions, int prestepVectors, int dofs,
                                     IBodyAccessFilter wA, IBodyAccessFilter wB, IBodyAccessFilter wC,
                                     IBodyAccessFilter sA, IBodyAccessFilter sB, IBodyAccessFilter sC) {
        this.functions = functions;
        this.prestepVectors = prestepVectors;
        this.dofs = dofs;
        this.wA = wA;
        this.wB = wB;
        this.wC = wC;
        this.sA = sA;
        this.sB = sB;
        this.sC = sC;
    }

    @Override
    protected final int InternalBodiesPerConstraint() {
        return 3;
    }

    @Override
    protected final int InternalConstrainedDegreesOfFreedom() {
        return dofs;
    }

    @Override
    protected final int InternalPrestepVectorCount() {
        return prestepVectors;
    }

    @Override
    public final boolean RequiresIncrementalSubstepUpdates() {
        return functions.RequiresIncrementalSubstepUpdates();
    }

    @Override
    public void WarmStart(TypeBatch typeBatch, IndexSet[] integrationFlags, Bodies bodies,
                          PoseIntegrator.IPoseIntegratorCallbacks poseIntegratorCallbacks,
                          IBatchIntegrationMode integrationMode, boolean allowPoseIntegration,
                          float dt, float inverseDt, int startBundle, int exclusiveEndBundle, int workerIndex) {
        MemorySegment refMem = typeBatch.BodyReferences.Memory;
        MemorySegment preMem = typeBatch.PrestepData.Memory;
        MemorySegment impMem = typeBatch.AccumulatedImpulses.Memory;
        long refStride = BodyReferencesBundleByteSize();
        long preStride = PrestepBundleByteSize();
        long impStride = AccumulatedImpulsesBundleByteSize();

        Vector3Wide posA = new Vector3Wide(), posB = new Vector3Wide(), posC = new Vector3Wide();
        QuaternionWide oriA = new QuaternionWide(), oriB = new QuaternionWide(), oriC = new QuaternionWide();
        BodyVelocityWide wsvA = new BodyVelocityWide(), wsvB = new BodyVelocityWide(), wsvC = new BodyVelocityWide();
        BodyInertia.BodyInertiaWide inA = new BodyInertia.BodyInertiaWide(), inB = new BodyInertia.BodyInertiaWide(), inC = new BodyInertia.BodyInertiaWide();
        boolean neverInt = integrationMode instanceof IBatchIntegrationMode.BatchShouldNeverIntegrate;

        for (int i = startBundle; i < exclusiveEndBundle; ++i) {
            long refBase = (long) i * refStride;
            IntVector refA = TypeBatch.readIntVector(refMem, refBase, 0);
            IntVector refB = TypeBatch.readIntVector(refMem, refBase, 1);
            IntVector refC = TypeBatch.readIntVector(refMem, refBase, 2);
            GatherAndIntegrate(bodies, poseIntegratorCallbacks, integrationFlags, integrationMode, wA, allowPoseIntegration, 0, dt, workerIndex, i, refA, posA, oriA, wsvA, inA);
            GatherAndIntegrate(bodies, poseIntegratorCallbacks, integrationFlags, integrationMode, wB, allowPoseIntegration, 1, dt, workerIndex, i, refB, posB, oriB, wsvB, inB);
            GatherAndIntegrate(bodies, poseIntegratorCallbacks, integrationFlags, integrationMode, wC, allowPoseIntegration, 2, dt, workerIndex, i, refC, posC, oriC, wsvC, inC);
            functions.WarmStart(posA, oriA, inA, posB, oriB, inB, posC, oriC, inC, preMem, (long) i * preStride, impMem, (long) i * impStride, wsvA, wsvB, wsvC);
            bodies.ScatterVelocities(neverInt ? wA : IBodyAccessFilter.AccessAll.INSTANCE, wsvA, refA);
            bodies.ScatterVelocities(neverInt ? wB : IBodyAccessFilter.AccessAll.INSTANCE, wsvB, refB);
            bodies.ScatterVelocities(neverInt ? wC : IBodyAccessFilter.AccessAll.INSTANCE, wsvC, refC);
        }
    }

    @Override
    public void Solve(TypeBatch typeBatch, Bodies bodies, float dt, float inverseDt, int startBundle, int exclusiveEndBundle) {
        MemorySegment refMem = typeBatch.BodyReferences.Memory;
        MemorySegment preMem = typeBatch.PrestepData.Memory;
        MemorySegment impMem = typeBatch.AccumulatedImpulses.Memory;
        long refStride = BodyReferencesBundleByteSize();
        long preStride = PrestepBundleByteSize();
        long impStride = AccumulatedImpulsesBundleByteSize();

        Vector3Wide posA = new Vector3Wide(), posB = new Vector3Wide(), posC = new Vector3Wide();
        QuaternionWide oriA = new QuaternionWide(), oriB = new QuaternionWide(), oriC = new QuaternionWide();
        BodyVelocityWide wsvA = new BodyVelocityWide(), wsvB = new BodyVelocityWide(), wsvC = new BodyVelocityWide();
        BodyInertia.BodyInertiaWide inA = new BodyInertia.BodyInertiaWide(), inB = new BodyInertia.BodyInertiaWide(), inC = new BodyInertia.BodyInertiaWide();

        for (int i = startBundle; i < exclusiveEndBundle; ++i) {
            long refBase = (long) i * refStride;
            IntVector refA = TypeBatch.readIntVector(refMem, refBase, 0);
            IntVector refB = TypeBatch.readIntVector(refMem, refBase, 1);
            IntVector refC = TypeBatch.readIntVector(refMem, refBase, 2);
            bodies.GatherState(sA, refA, true, posA, oriA, wsvA, inA);
            bodies.GatherState(sB, refB, true, posB, oriB, wsvB, inB);
            bodies.GatherState(sC, refC, true, posC, oriC, wsvC, inC);
            functions.Solve(posA, oriA, inA, posB, oriB, inB, posC, oriC, inC, dt, inverseDt, preMem, (long) i * preStride, impMem, (long) i * impStride, wsvA, wsvB, wsvC);
            bodies.ScatterVelocities(sA, wsvA, refA);
            bodies.ScatterVelocities(sB, wsvB, refB);
            bodies.ScatterVelocities(sC, wsvC, refC);
        }
    }

    public interface IThreeBodyConstraintFunctions {
        void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                       Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                       Vector3Wide positionC, QuaternionWide orientationC, BodyInertia.BodyInertiaWide inertiaC,
                       MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                       BodyVelocityWide wsvA, BodyVelocityWide wsvB, BodyVelocityWide wsvC);

        void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                   Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                   Vector3Wide positionC, QuaternionWide orientationC, BodyInertia.BodyInertiaWide inertiaC,
                   float dt, float inverseDt,
                   MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                   BodyVelocityWide wsvA, BodyVelocityWide wsvB, BodyVelocityWide wsvC);

        default boolean RequiresIncrementalSubstepUpdates() {
            return false;
        }

        default void IncrementallyUpdateForSubstep(FloatVector dt, BodyVelocityWide wsvA, BodyVelocityWide wsvB, BodyVelocityWide wsvC,
                                                   MemorySegment prestepMem, long prestepBase) {
        }
    }
}
