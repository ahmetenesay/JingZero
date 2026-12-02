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
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;
import net.chiretallyn.bepu.utilities.collections.IndexSet;

import java.lang.foreign.MemorySegment;

/**
 * Shared implementation across all four-body constraints.
 * <p>Source: {@code BepuPhysics/Constraints/FourBodyTypeProcessor.cs}</p>
 */
public abstract class FourBodyTypeProcessor extends TypeProcessor {

    private final IFourBodyConstraintFunctions functions;
    private final IBodyAccessFilter wA, wB, wC, wD, sA, sB, sC, sD;
    private final int prestepVectors;
    private final int dofs;
    protected FourBodyTypeProcessor(IFourBodyConstraintFunctions functions, int prestepVectors, int dofs,
                                    IBodyAccessFilter wA, IBodyAccessFilter wB, IBodyAccessFilter wC, IBodyAccessFilter wD,
                                    IBodyAccessFilter sA, IBodyAccessFilter sB, IBodyAccessFilter sC, IBodyAccessFilter sD) {
        this.functions = functions;
        this.prestepVectors = prestepVectors;
        this.dofs = dofs;
        this.wA = wA;
        this.wB = wB;
        this.wC = wC;
        this.wD = wD;
        this.sA = sA;
        this.sB = sB;
        this.sC = sC;
        this.sD = sD;
    }

    @Override
    protected final int InternalBodiesPerConstraint() {
        return 4;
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

        Vector3Wide posA = new Vector3Wide(), posB = new Vector3Wide(), posC = new Vector3Wide(), posD = new Vector3Wide();
        QuaternionWide oriA = new QuaternionWide(), oriB = new QuaternionWide(), oriC = new QuaternionWide(), oriD = new QuaternionWide();
        BodyVelocityWide wsvA = new BodyVelocityWide(), wsvB = new BodyVelocityWide(), wsvC = new BodyVelocityWide(), wsvD = new BodyVelocityWide();
        BodyInertia.BodyInertiaWide inA = new BodyInertia.BodyInertiaWide(), inB = new BodyInertia.BodyInertiaWide(),
                inC = new BodyInertia.BodyInertiaWide(), inD = new BodyInertia.BodyInertiaWide();
        boolean neverInt = integrationMode instanceof IBatchIntegrationMode.BatchShouldNeverIntegrate;

        for (int i = startBundle; i < exclusiveEndBundle; ++i) {
            long refBase = (long) i * refStride;
            IntVector refA = TypeBatch.readIntVector(refMem, refBase, 0);
            IntVector refB = TypeBatch.readIntVector(refMem, refBase, 1);
            IntVector refC = TypeBatch.readIntVector(refMem, refBase, 2);
            IntVector refD = TypeBatch.readIntVector(refMem, refBase, 3);
            GatherAndIntegrate(bodies, poseIntegratorCallbacks, integrationFlags, integrationMode, wA, allowPoseIntegration, 0, dt, workerIndex, i, refA, posA, oriA, wsvA, inA);
            GatherAndIntegrate(bodies, poseIntegratorCallbacks, integrationFlags, integrationMode, wB, allowPoseIntegration, 1, dt, workerIndex, i, refB, posB, oriB, wsvB, inB);
            GatherAndIntegrate(bodies, poseIntegratorCallbacks, integrationFlags, integrationMode, wC, allowPoseIntegration, 2, dt, workerIndex, i, refC, posC, oriC, wsvC, inC);
            GatherAndIntegrate(bodies, poseIntegratorCallbacks, integrationFlags, integrationMode, wD, allowPoseIntegration, 3, dt, workerIndex, i, refD, posD, oriD, wsvD, inD);
            functions.WarmStart(posA, oriA, inA, posB, oriB, inB, posC, oriC, inC, posD, oriD, inD, preMem, (long) i * preStride, impMem, (long) i * impStride, wsvA, wsvB, wsvC, wsvD);
            bodies.ScatterVelocities(neverInt ? wA : IBodyAccessFilter.AccessAll.INSTANCE, wsvA, refA);
            bodies.ScatterVelocities(neverInt ? wB : IBodyAccessFilter.AccessAll.INSTANCE, wsvB, refB);
            bodies.ScatterVelocities(neverInt ? wC : IBodyAccessFilter.AccessAll.INSTANCE, wsvC, refC);
            bodies.ScatterVelocities(neverInt ? wD : IBodyAccessFilter.AccessAll.INSTANCE, wsvD, refD);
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

        Vector3Wide posA = new Vector3Wide(), posB = new Vector3Wide(), posC = new Vector3Wide(), posD = new Vector3Wide();
        QuaternionWide oriA = new QuaternionWide(), oriB = new QuaternionWide(), oriC = new QuaternionWide(), oriD = new QuaternionWide();
        BodyVelocityWide wsvA = new BodyVelocityWide(), wsvB = new BodyVelocityWide(), wsvC = new BodyVelocityWide(), wsvD = new BodyVelocityWide();
        BodyInertia.BodyInertiaWide inA = new BodyInertia.BodyInertiaWide(), inB = new BodyInertia.BodyInertiaWide(),
                inC = new BodyInertia.BodyInertiaWide(), inD = new BodyInertia.BodyInertiaWide();

        for (int i = startBundle; i < exclusiveEndBundle; ++i) {
            long refBase = (long) i * refStride;
            IntVector refA = TypeBatch.readIntVector(refMem, refBase, 0);
            IntVector refB = TypeBatch.readIntVector(refMem, refBase, 1);
            IntVector refC = TypeBatch.readIntVector(refMem, refBase, 2);
            IntVector refD = TypeBatch.readIntVector(refMem, refBase, 3);
            bodies.GatherState(sA, refA, true, posA, oriA, wsvA, inA);
            bodies.GatherState(sB, refB, true, posB, oriB, wsvB, inB);
            bodies.GatherState(sC, refC, true, posC, oriC, wsvC, inC);
            bodies.GatherState(sD, refD, true, posD, oriD, wsvD, inD);
            functions.Solve(posA, oriA, inA, posB, oriB, inB, posC, oriC, inC, posD, oriD, inD, dt, inverseDt, preMem, (long) i * preStride, impMem, (long) i * impStride, wsvA, wsvB, wsvC, wsvD);
            bodies.ScatterVelocities(sA, wsvA, refA);
            bodies.ScatterVelocities(sB, wsvB, refB);
            bodies.ScatterVelocities(sC, wsvC, refC);
            bodies.ScatterVelocities(sD, wsvD, refD);
        }
    }

    public interface IFourBodyConstraintFunctions {
        void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                       Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                       Vector3Wide positionC, QuaternionWide orientationC, BodyInertia.BodyInertiaWide inertiaC,
                       Vector3Wide positionD, QuaternionWide orientationD, BodyInertia.BodyInertiaWide inertiaD,
                       MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                       BodyVelocityWide wsvA, BodyVelocityWide wsvB, BodyVelocityWide wsvC, BodyVelocityWide wsvD);

        void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                   Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                   Vector3Wide positionC, QuaternionWide orientationC, BodyInertia.BodyInertiaWide inertiaC,
                   Vector3Wide positionD, QuaternionWide orientationD, BodyInertia.BodyInertiaWide inertiaD,
                   float dt, float inverseDt,
                   MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                   BodyVelocityWide wsvA, BodyVelocityWide wsvB, BodyVelocityWide wsvC, BodyVelocityWide wsvD);

        default boolean RequiresIncrementalSubstepUpdates() {
            return false;
        }

        default void IncrementallyUpdateForSubstep(FloatVector dt, BodyVelocityWide wsvA, BodyVelocityWide wsvB,
                                                   BodyVelocityWide wsvC, BodyVelocityWide wsvD,
                                                   MemorySegment prestepMem, long prestepBase) {
        }
    }
}
