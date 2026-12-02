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
 * Shared implementation across all two-body constraints.
 * <p>Source: {@code BepuPhysics/Constraints/TwoBodyTypeProcessor.cs}</p>
 */
public abstract class TwoBodyTypeProcessor extends TypeProcessor {

    private final ITwoBodyConstraintFunctions functions;
    private final IBodyAccessFilter warmFilterA, warmFilterB, solveFilterA, solveFilterB;
    private final int prestepVectors;
    private final int dofs;
    protected TwoBodyTypeProcessor(ITwoBodyConstraintFunctions functions, int prestepVectors, int dofs,
                                   IBodyAccessFilter warmFilterA, IBodyAccessFilter warmFilterB,
                                   IBodyAccessFilter solveFilterA, IBodyAccessFilter solveFilterB) {
        this.functions = functions;
        this.prestepVectors = prestepVectors;
        this.dofs = dofs;
        this.warmFilterA = warmFilterA;
        this.warmFilterB = warmFilterB;
        this.solveFilterA = solveFilterA;
        this.solveFilterB = solveFilterB;
    }

    @Override
    protected final int InternalBodiesPerConstraint() {
        return 2;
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

        Vector3Wide posA = new Vector3Wide(), posB = new Vector3Wide();
        QuaternionWide oriA = new QuaternionWide(), oriB = new QuaternionWide();
        BodyVelocityWide wsvA = new BodyVelocityWide(), wsvB = new BodyVelocityWide();
        BodyInertia.BodyInertiaWide inertiaA = new BodyInertia.BodyInertiaWide(), inertiaB = new BodyInertia.BodyInertiaWide();
        boolean neverInt = integrationMode instanceof IBatchIntegrationMode.BatchShouldNeverIntegrate;
        IBodyAccessFilter scatA = neverInt ? warmFilterA : IBodyAccessFilter.AccessAll.INSTANCE;
        IBodyAccessFilter scatB = neverInt ? warmFilterB : IBodyAccessFilter.AccessAll.INSTANCE;

        for (int i = startBundle; i < exclusiveEndBundle; ++i) {
            long refBase = (long) i * refStride;
            IntVector refA = TypeBatch.readIntVector(refMem, refBase, 0);
            IntVector refB = TypeBatch.readIntVector(refMem, refBase, 1);
            GatherAndIntegrate(bodies, poseIntegratorCallbacks, integrationFlags, integrationMode, warmFilterA,
                    allowPoseIntegration, 0, dt, workerIndex, i, refA, posA, oriA, wsvA, inertiaA);
            GatherAndIntegrate(bodies, poseIntegratorCallbacks, integrationFlags, integrationMode, warmFilterB,
                    allowPoseIntegration, 1, dt, workerIndex, i, refB, posB, oriB, wsvB, inertiaB);
            functions.WarmStart(posA, oriA, inertiaA, posB, oriB, inertiaB, preMem, (long) i * preStride, impMem, (long) i * impStride, wsvA, wsvB);
            bodies.ScatterVelocities(scatA, wsvA, refA);
            bodies.ScatterVelocities(scatB, wsvB, refB);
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

        Vector3Wide posA = new Vector3Wide(), posB = new Vector3Wide();
        QuaternionWide oriA = new QuaternionWide(), oriB = new QuaternionWide();
        BodyVelocityWide wsvA = new BodyVelocityWide(), wsvB = new BodyVelocityWide();
        BodyInertia.BodyInertiaWide inertiaA = new BodyInertia.BodyInertiaWide(), inertiaB = new BodyInertia.BodyInertiaWide();

        for (int i = startBundle; i < exclusiveEndBundle; ++i) {
            long refBase = (long) i * refStride;
            IntVector refA = TypeBatch.readIntVector(refMem, refBase, 0);
            IntVector refB = TypeBatch.readIntVector(refMem, refBase, 1);
            bodies.GatherState(solveFilterA, refA, true, posA, oriA, wsvA, inertiaA);
            bodies.GatherState(solveFilterB, refB, true, posB, oriB, wsvB, inertiaB);
            functions.Solve(posA, oriA, inertiaA, posB, oriB, inertiaB, dt, inverseDt, preMem, (long) i * preStride, impMem, (long) i * impStride, wsvA, wsvB);
            bodies.ScatterVelocities(solveFilterA, wsvA, refA);
            bodies.ScatterVelocities(solveFilterB, wsvB, refB);
        }
    }

    @Override
    public void IncrementallyUpdateForSubstep(TypeBatch typeBatch, Bodies bodies, float dt, float inverseDt, int startBundle, int exclusiveEndBundle) {
        MemorySegment refMem = typeBatch.BodyReferences.Memory;
        MemorySegment preMem = typeBatch.PrestepData.Memory;
        long refStride = BodyReferencesBundleByteSize();
        long preStride = PrestepBundleByteSize();
        FloatVector dtWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, dt);
        BodyVelocityWide wsvA = new BodyVelocityWide(), wsvB = new BodyVelocityWide();

        for (int i = startBundle; i < exclusiveEndBundle; ++i) {
            long refBase = (long) i * refStride;
            IntVector refA = TypeBatch.readIntVector(refMem, refBase, 0);
            IntVector refB = TypeBatch.readIntVector(refMem, refBase, 1);
            bodies.GatherVelocities(IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, refA, wsvA);
            bodies.GatherVelocities(IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, refB, wsvB);
            functions.IncrementallyUpdateForSubstep(dtWide, wsvA, wsvB, preMem, (long) i * preStride);
        }
    }

    /**
     * WarmStart, Solve, and incremental substep update kernel for a two-body constraint.
     */
    public interface ITwoBodyConstraintFunctions {
        void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                       Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                       MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                       BodyVelocityWide wsvA, BodyVelocityWide wsvB);

        void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                   Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                   float dt, float inverseDt,
                   MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                   BodyVelocityWide wsvA, BodyVelocityWide wsvB);

        default boolean RequiresIncrementalSubstepUpdates() {
            return false;
        }

        default void IncrementallyUpdateForSubstep(FloatVector dt, BodyVelocityWide wsvA, BodyVelocityWide wsvB,
                                                   MemorySegment prestepMem, long prestepBase) {
        }
    }
}
