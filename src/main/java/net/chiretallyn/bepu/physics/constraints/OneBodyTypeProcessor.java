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
 * Shared implementation across all one-body constraints.
 * <p>Source: {@code BepuPhysics/Constraints/OneBodyTypeProcessor.cs}</p>
 */
public abstract class OneBodyTypeProcessor extends TypeProcessor {

    private final IOneBodyConstraintFunctions functions;
    private final IBodyAccessFilter warmStartFilterA;
    private final IBodyAccessFilter solveFilterA;
    private final int prestepVectors;
    private final int dofs;
    protected OneBodyTypeProcessor(IOneBodyConstraintFunctions functions, int prestepVectors, int dofs,
                                   IBodyAccessFilter warmStartFilterA, IBodyAccessFilter solveFilterA) {
        this.functions = functions;
        this.prestepVectors = prestepVectors;
        this.dofs = dofs;
        this.warmStartFilterA = warmStartFilterA;
        this.solveFilterA = solveFilterA;
    }

    @Override
    protected final int InternalBodiesPerConstraint() {
        return 1;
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

        Vector3Wide posA = new Vector3Wide();
        QuaternionWide oriA = new QuaternionWide();
        BodyVelocityWide wsvA = new BodyVelocityWide();
        BodyInertia.BodyInertiaWide inertiaA = new BodyInertia.BodyInertiaWide();
        IBodyAccessFilter scatterFilter = (integrationMode instanceof IBatchIntegrationMode.BatchShouldNeverIntegrate)
                ? warmStartFilterA : IBodyAccessFilter.AccessAll.INSTANCE;

        for (int i = startBundle; i < exclusiveEndBundle; ++i) {
            IntVector refA = TypeBatch.readIntVector(refMem, (long) i * refStride, 0);
            GatherAndIntegrate(bodies, poseIntegratorCallbacks, integrationFlags, integrationMode, warmStartFilterA,
                    allowPoseIntegration, 0, dt, workerIndex, i, refA, posA, oriA, wsvA, inertiaA);
            functions.WarmStart(posA, oriA, inertiaA, preMem, (long) i * preStride, impMem, (long) i * impStride, wsvA);
            bodies.ScatterVelocities(scatterFilter, wsvA, refA);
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

        Vector3Wide posA = new Vector3Wide();
        QuaternionWide oriA = new QuaternionWide();
        BodyVelocityWide wsvA = new BodyVelocityWide();
        BodyInertia.BodyInertiaWide inertiaA = new BodyInertia.BodyInertiaWide();

        for (int i = startBundle; i < exclusiveEndBundle; ++i) {
            IntVector refA = TypeBatch.readIntVector(refMem, (long) i * refStride, 0);
            bodies.GatherState(solveFilterA, refA, true, posA, oriA, wsvA, inertiaA);
            functions.Solve(posA, oriA, inertiaA, dt, inverseDt, preMem, (long) i * preStride, impMem, (long) i * impStride, wsvA);
            bodies.ScatterVelocities(solveFilterA, wsvA, refA);
        }
    }

    @Override
    public void IncrementallyUpdateForSubstep(TypeBatch typeBatch, Bodies bodies, float dt, float inverseDt, int startBundle, int exclusiveEndBundle) {
        MemorySegment refMem = typeBatch.BodyReferences.Memory;
        MemorySegment preMem = typeBatch.PrestepData.Memory;
        long refStride = BodyReferencesBundleByteSize();
        long preStride = PrestepBundleByteSize();
        FloatVector dtWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, dt);
        BodyVelocityWide wsvA = new BodyVelocityWide();

        for (int i = startBundle; i < exclusiveEndBundle; ++i) {
            IntVector refA = TypeBatch.readIntVector(refMem, (long) i * refStride, 0);
            bodies.GatherVelocities(IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, refA, wsvA);
            functions.IncrementallyUpdateForSubstep(dtWide, wsvA, preMem, (long) i * preStride);
        }
    }

    /**
     * WarmStart, Solve, and incremental substep update kernel for a one-body constraint.
     */
    public interface IOneBodyConstraintFunctions {
        void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                       MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                       BodyVelocityWide wsvA);

        void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                   float dt, float inverseDt,
                   MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                   BodyVelocityWide wsvA);

        default boolean RequiresIncrementalSubstepUpdates() {
            return false;
        }

        default void IncrementallyUpdateForSubstep(FloatVector dt, BodyVelocityWide velocity,
                                                   MemorySegment prestepMem, long prestepBase) {
        }
    }
}
