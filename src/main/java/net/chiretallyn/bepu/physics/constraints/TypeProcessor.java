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
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.collections.HashHelper;
import net.chiretallyn.bepu.utilities.collections.IndexSet;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;

/**
 * Superclass of constraint type batch processors. Responsible for interpreting raw off-heap AOSOA {@link TypeBatch}
 * buffers for allocation, removal, transfer, sleeping/waking, body-integration, warm start, and solve iterations.
 * <p>Source: {@code BepuPhysics/Constraints/TypeProcessor.cs}</p>
 */
public abstract class TypeProcessor {

    protected int typeId;
    protected int bodiesPerConstraint;
    protected int constrainedDegreesOfFreedom;
    protected int prestepVectorCount;

    protected static void copyLane(MemorySegment src, long srcBundleBase, int srcInner,
                                   MemorySegment dst, long dstBundleBase, int dstInner, int vectorCount) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        for (int i = 0; i < vectorCount; ++i) {
            long vecOff = (long) i * lanes * 4L;
            int raw = src.get(ValueLayout.JAVA_INT_UNALIGNED, srcBundleBase + vecOff + (long) srcInner * 4L);
            dst.set(ValueLayout.JAVA_INT_UNALIGNED, dstBundleBase + vecOff + (long) dstInner * 4L, raw);
        }
    }

    public static BundleIntegrationMode BundleShouldIntegrate(int bundleIndex, IndexSet integrationFlags, IntVector[] maskOut) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        int constraintStartIndex = bundleIndex * lanes;
        int flagBundleIndex = constraintStartIndex >> 6;
        int flagInnerIndex = constraintStartIndex & 63;
        long flagMask = (1L << lanes) - 1L;
        long scalarMask = (integrationFlags.Flags.get(flagBundleIndex) >>> flagInnerIndex) & flagMask;
        if (scalarMask == flagMask) {
            maskOut[0] = BepuSimd.ALL_BITS_I;
            return BundleIntegrationMode.All;
        } else if (scalarMask != 0L) {
            int[] arr = new int[lanes];
            for (int i = 0; i < lanes; ++i) {
                arr[i] = ((scalarMask & (1L << i)) != 0L) ? -1 : 0;
            }
            maskOut[0] = IntVector.fromArray(BepuSimd.INT_SPECIES, arr, 0);
            return BundleIntegrationMode.Partial;
        }
        maskOut[0] = BepuSimd.ZERO_I;
        return BundleIntegrationMode.None;
    }

    private static IntVector decodeBodyIndices(IntVector encodedBodyIndices, IntVector integrationMask) {
        return encodedBodyIndices.and(Bodies.BodyReferenceMask).or(integrationMask.not());
    }

    private static IntVector dynamicMask(IntVector encodedBodyIndices) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        int[] arr = new int[lanes];
        for (int i = 0; i < lanes; ++i) {
            arr[i] = Bodies.IsEncodedDynamicReference(encodedBodyIndices.lane(i)) ? -1 : 0;
        }
        return IntVector.fromArray(BepuSimd.INT_SPECIES, arr, 0);
    }

    public static void IntegratePoseAndVelocity(PoseIntegrator.IPoseIntegratorCallbacks callbacks, IntVector bodyIndices,
                                                BodyInertia.BodyInertiaWide localInertia, float dt, IntVector integrationMask,
                                                Vector3Wide position, QuaternionWide orientation, BodyVelocityWide velocity,
                                                int workerIndex, BodyInertia.BodyInertiaWide outWorldInertia) {
        FloatVector dtWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, dt);
        Vector3Wide newPos = new Vector3Wide();
        newPos.X = position.X.add(velocity.Linear.X.mul(dtWide));
        newPos.Y = position.Y.add(velocity.Linear.Y.mul(dtWide));
        newPos.Z = position.Z.add(velocity.Linear.Z.mul(dtWide));
        Vector3Wide.ConditionalSelect(integrationMask, newPos, position, position);

        outWorldInertia.InverseMass = localInertia.InverseMass;
        BodyVelocityWide prevVel = velocity.copy();
        QuaternionWide newOri = new QuaternionWide();
        PoseIntegrator.AngularIntegrationMode mode = callbacks.AngularIntegrationMode();

        if (mode == PoseIntegrator.AngularIntegrationMode.ConserveMomentum) {
            QuaternionWide prevOri = orientation.copy();
            PoseIntegration.Integrate(orientation, velocity.Angular, dtWide.mul(0.5f), newOri);
            QuaternionWide.ConditionalSelect(integrationMask, newOri, orientation, orientation);
            PoseIntegration.RotateInverseInertia(localInertia.InverseInertiaTensor, orientation, outWorldInertia.InverseInertiaTensor);
            PoseIntegration.IntegrateAngularVelocityConserveMomentum(prevOri, localInertia.InverseInertiaTensor, outWorldInertia.InverseInertiaTensor, velocity.Angular);
        } else if (mode == PoseIntegrator.AngularIntegrationMode.ConserveMomentumWithGyroscopicTorque) {
            PoseIntegration.Integrate(orientation, velocity.Angular, dtWide.mul(0.5f), newOri);
            QuaternionWide.ConditionalSelect(integrationMask, newOri, orientation, orientation);
            PoseIntegration.RotateInverseInertia(localInertia.InverseInertiaTensor, orientation, outWorldInertia.InverseInertiaTensor);
            PoseIntegration.IntegrateAngularVelocityConserveMomentumWithGyroscopicTorque(orientation, localInertia.InverseInertiaTensor, velocity.Angular, dtWide);
        } else {
            PoseIntegration.Integrate(orientation, velocity.Angular, dtWide.mul(0.5f), newOri);
            QuaternionWide.ConditionalSelect(integrationMask, newOri, orientation, orientation);
            PoseIntegration.RotateInverseInertia(localInertia.InverseInertiaTensor, orientation, outWorldInertia.InverseInertiaTensor);
        }

        callbacks.IntegrateVelocity(bodyIndices, position, orientation, localInertia, integrationMask, workerIndex, dtWide, velocity);
        Vector3Wide.ConditionalSelect(integrationMask, velocity.Linear, prevVel.Linear, velocity.Linear);
        Vector3Wide.ConditionalSelect(integrationMask, velocity.Angular, prevVel.Angular, velocity.Angular);
    }

    public static void IntegrateVelocity(PoseIntegrator.IPoseIntegratorCallbacks callbacks, IntVector bodyIndices,
                                         BodyInertia.BodyInertiaWide localInertia, float dt, IntVector integrationMask,
                                         Vector3Wide position, QuaternionWide orientation, BodyVelocityWide velocity,
                                         int workerIndex, BodyInertia.BodyInertiaWide outWorldInertia) {
        outWorldInertia.InverseMass = localInertia.InverseMass;
        PoseIntegration.RotateInverseInertia(localInertia.InverseInertiaTensor, orientation, outWorldInertia.InverseInertiaTensor);

        PoseIntegrator.AngularIntegrationMode mode = callbacks.AngularIntegrationMode();
        if (mode == PoseIntegrator.AngularIntegrationMode.ConserveMomentum) {
            QuaternionWide prevOri = new QuaternionWide();
            PoseIntegration.Integrate(orientation, velocity.Angular, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, dt * -0.5f), prevOri);
            PoseIntegration.IntegrateAngularVelocityConserveMomentum(prevOri, localInertia.InverseInertiaTensor, outWorldInertia.InverseInertiaTensor, velocity.Angular);
        } else if (mode == PoseIntegrator.AngularIntegrationMode.ConserveMomentumWithGyroscopicTorque) {
            PoseIntegration.IntegrateAngularVelocityConserveMomentumWithGyroscopicTorque(orientation, localInertia.InverseInertiaTensor, velocity.Angular, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, dt));
        }

        BodyVelocityWide prevVel = velocity.copy();
        callbacks.IntegrateVelocity(bodyIndices, position, orientation, localInertia, integrationMask, workerIndex, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, dt), velocity);
        Vector3Wide.ConditionalSelect(integrationMask, velocity.Linear, prevVel.Linear, velocity.Linear);
        Vector3Wide.ConditionalSelect(integrationMask, velocity.Angular, prevVel.Angular, velocity.Angular);
    }

    public static void GatherAndIntegrate(Bodies bodies, PoseIntegrator.IPoseIntegratorCallbacks callbacks,
                                          IndexSet[] integrationFlags, IBatchIntegrationMode batchMode,
                                          IBodyAccessFilter accessFilter, boolean allowPoseIntegration,
                                          int bodyIndexInConstraint, float dt, int workerIndex, int bundleIndex,
                                          IntVector encodedBodyIndices, Vector3Wide position, QuaternionWide orientation,
                                          BodyVelocityWide velocity, BodyInertia.BodyInertiaWide inertia) {
        if (batchMode instanceof IBatchIntegrationMode.BatchShouldNeverIntegrate) {
            bodies.GatherState(accessFilter, encodedBodyIndices, true, position, orientation, velocity, inertia);
            return;
        }

        if (batchMode instanceof IBatchIntegrationMode.BatchShouldAlwaysIntegrate) {
            IntVector mask = dynamicMask(encodedBodyIndices);
            BodyInertia.BodyInertiaWide localInertia = new BodyInertia.BodyInertiaWide();
            bodies.GatherState(IBodyAccessFilter.AccessAll.INSTANCE, encodedBodyIndices, false, position, orientation, velocity, localInertia);
            IntVector decoded = decodeBodyIndices(encodedBodyIndices, mask);
            if (allowPoseIntegration) {
                IntegratePoseAndVelocity(callbacks, decoded, localInertia, dt, mask, position, orientation, velocity, workerIndex, inertia);
                bodies.ScatterPose(position, orientation, encodedBodyIndices, mask);
            } else {
                IntegrateVelocity(callbacks, decoded, localInertia, dt, mask, position, orientation, velocity, workerIndex, inertia);
            }
            bodies.ScatterInertia(inertia, encodedBodyIndices, mask);
            return;
        }

        // Conditional integration
        IntVector[] maskOut = new IntVector[1];
        BundleIntegrationMode mode = BundleShouldIntegrate(bundleIndex, integrationFlags[bodyIndexInConstraint], maskOut);
        if (mode == BundleIntegrationMode.None) {
            bodies.GatherState(IBodyAccessFilter.AccessAll.INSTANCE, encodedBodyIndices, true, position, orientation, velocity, inertia);
            return;
        }
        IntVector mask = maskOut[0].and(dynamicMask(encodedBodyIndices));
        BodyInertia.BodyInertiaWide localInertia = new BodyInertia.BodyInertiaWide();
        bodies.GatherState(IBodyAccessFilter.AccessAll.INSTANCE, encodedBodyIndices, false, position, orientation, velocity, localInertia);
        IntVector decoded = decodeBodyIndices(encodedBodyIndices, mask);
        if (allowPoseIntegration) {
            IntegratePoseAndVelocity(callbacks, decoded, localInertia, dt, mask, position, orientation, velocity, workerIndex, inertia);
            bodies.ScatterPose(position, orientation, encodedBodyIndices, mask);
        } else {
            IntegrateVelocity(callbacks, decoded, localInertia, dt, mask, position, orientation, velocity, workerIndex, inertia);
        }
        bodies.ScatterInertia(inertia, encodedBodyIndices, mask);
    }

    public int TypeId() {
        return typeId;
    }

    public int BodiesPerConstraint() {
        return bodiesPerConstraint;
    }

    public int ConstrainedDegreesOfFreedom() {
        return constrainedDegreesOfFreedom;
    }

    public int PrestepVectorCount() {
        return prestepVectorCount;
    }

    protected abstract int InternalBodiesPerConstraint();

    protected abstract int InternalConstrainedDegreesOfFreedom();

    protected abstract int InternalPrestepVectorCount();

    public void Initialize(int typeId) {
        this.typeId = typeId;
        this.bodiesPerConstraint = InternalBodiesPerConstraint();
        this.constrainedDegreesOfFreedom = InternalConstrainedDegreesOfFreedom();
        this.prestepVectorCount = InternalPrestepVectorCount();
    }

    public int BodyReferencesBundleByteSize() {
        return bodiesPerConstraint * BepuSimd.VECTOR_WIDTH * 4;
    }

    public int PrestepBundleByteSize() {
        return prestepVectorCount * BepuSimd.VECTOR_WIDTH * 4;
    }

    public int AccumulatedImpulsesBundleByteSize() {
        return constrainedDegreesOfFreedom * BepuSimd.VECTOR_WIDTH * 4;
    }

    public void Initialize(TypeBatch typeBatch, int initialCapacity, BufferPool pool) {
        typeBatch.TypeId = typeId;
        typeBatch.ConstraintCount = 0;
        InternalResize(typeBatch, pool, Math.max(1, initialCapacity));
    }

    public void Resize(TypeBatch typeBatch, int newCapacity, BufferPool pool) {
        int cap = Math.max(1, Math.max(newCapacity, typeBatch.ConstraintCount));
        InternalResize(typeBatch, pool, cap);
    }

    protected void InternalResize(TypeBatch typeBatch, BufferPool pool, int targetConstraintCapacity) {
        int handleCap = BufferPool.GetCapacityForCount(ConstraintHandle.CODEC, targetConstraintCapacity);
        int bundleCap = BundleIndexing.GetBundleCount(handleCap);
        int copyConstraints = Math.min(typeBatch.ConstraintCount, handleCap);
        int copyBundles = BundleIndexing.GetBundleCount(copyConstraints);

        typeBatch.IndexToHandle = pool.ResizeToAtLeast(typeBatch.IndexToHandle, handleCap, copyConstraints);
        typeBatch.BodyReferences = pool.ResizeToAtLeast(typeBatch.BodyReferences, bundleCap * BodyReferencesBundleByteSize(), copyBundles * BodyReferencesBundleByteSize());
        typeBatch.PrestepData = pool.ResizeToAtLeast(typeBatch.PrestepData, bundleCap * PrestepBundleByteSize(), copyBundles * PrestepBundleByteSize());
        typeBatch.AccumulatedImpulses = pool.ResizeToAtLeast(typeBatch.AccumulatedImpulses, bundleCap * AccumulatedImpulsesBundleByteSize(), copyBundles * AccumulatedImpulsesBundleByteSize());
    }

    private void setBodyReferencesLane(TypeBatch typeBatch, int bundleIndex, int innerIndex, int[] bodyIndices) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        long bundleBase = (long) bundleIndex * BodyReferencesBundleByteSize();
        MemorySegment mem = typeBatch.BodyReferences.Memory;
        for (int i = 0; i < bodiesPerConstraint; ++i) {
            mem.set(ValueLayout.JAVA_INT_UNALIGNED, bundleBase + ((long) i * lanes + innerIndex) * 4L, bodyIndices[i]);
        }
    }

    private void addBodyReferencesLane(TypeBatch typeBatch, int bundleIndex, int innerIndex, int[] bodyIndices) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        long bundleBase = (long) bundleIndex * BodyReferencesBundleByteSize();
        MemorySegment mem = typeBatch.BodyReferences.Memory;
        if (innerIndex == 0) {
            IntVector negOne = IntVector.broadcast(BepuSimd.INT_SPECIES, -1);
            for (int i = 0; i < bodiesPerConstraint; ++i) {
                negOne.intoMemorySegment(mem, bundleBase + (long) i * lanes * 4L, ByteOrder.nativeOrder());
            }
        }
        setBodyReferencesLane(typeBatch, bundleIndex, innerIndex, bodyIndices);
    }

    private void removeBodyReferencesLane(TypeBatch typeBatch, int bundleIndex, int innerIndex) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        long bundleBase = (long) bundleIndex * BodyReferencesBundleByteSize();
        MemorySegment mem = typeBatch.BodyReferences.Memory;
        for (int i = 0; i < bodiesPerConstraint; ++i) {
            mem.set(ValueLayout.JAVA_INT_UNALIGNED, bundleBase + ((long) i * lanes + innerIndex) * 4L, -1);
        }
    }

    protected void clearAccumulatedImpulseLane(TypeBatch typeBatch, int bundleIndex, int innerIndex) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        long bundleBase = (long) bundleIndex * AccumulatedImpulsesBundleByteSize();
        MemorySegment mem = typeBatch.AccumulatedImpulses.Memory;
        for (int i = 0; i < constrainedDegreesOfFreedom; ++i) {
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, bundleBase + ((long) i * lanes + innerIndex) * 4L, 0.0f);
        }
    }

    /**
     * Allocates a slot in a non-fallback type batch.
     */
    public int AllocateInTypeBatch(TypeBatch typeBatch, ConstraintHandle handle, int[] encodedBodyIndices, BufferPool pool) {
        assert typeBatch.BodyReferences.Allocated();
        if (typeBatch.ConstraintCount == typeBatch.IndexToHandle.Length()) {
            InternalResize(typeBatch, pool, Math.max(1, typeBatch.ConstraintCount * 2));
        }
        int index = typeBatch.ConstraintCount++;
        typeBatch.IndexToHandle.set(index, handle);
        int bundleIndex = BundleIndexing.GetBundleIndex(index);
        int innerIndex = BundleIndexing.GetInnerIndex(index);
        addBodyReferencesLane(typeBatch, bundleIndex, innerIndex, encodedBodyIndices);
        clearAccumulatedImpulseLane(typeBatch, bundleIndex, innerIndex);
        return index;
    }

    private boolean probeBundleForFallback(TypeBatch typeBatch, int[] strippedBodies, int[] encodedBodyIndices,
                                           int bundleIndex, int[] targetOut) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        long bundleBase = (long) bundleIndex * BodyReferencesBundleByteSize();
        MemorySegment mem = typeBatch.BodyReferences.Memory;
        int firstEmptyLane = -1;

        for (int lane = 0; lane < lanes; ++lane) {
            int firstRef = mem.get(ValueLayout.JAVA_INT_UNALIGNED, bundleBase + (long) lane * 4L);
            if (firstRef < 0) {
                if (firstEmptyLane == -1) firstEmptyLane = lane;
                continue;
            }
            for (int b = 0; b < bodiesPerConstraint; ++b) {
                int existing = mem.get(ValueLayout.JAVA_INT_UNALIGNED, bundleBase + ((long) b * lanes + lane) * 4L);
                if (!Bodies.IsEncodedDynamicReference(existing)) continue;
                for (int k = 0; k < bodiesPerConstraint; ++k) {
                    if (Bodies.IsEncodedDynamicReference(encodedBodyIndices[k]) && existing == strippedBodies[k]) {
                        return false;
                    }
                }
            }
        }
        if (firstEmptyLane >= 0) {
            setBodyReferencesLane(typeBatch, bundleIndex, firstEmptyLane, encodedBodyIndices);
            targetOut[0] = bundleIndex;
            targetOut[1] = firstEmptyLane;
            return true;
        }
        return false;
    }

    /**
     * Allocates a slot in a fallback type batch ensuring no dynamic body appears twice in the same SIMD bundle.
     */
    public int AllocateInTypeBatchForFallback(TypeBatch typeBatch, ConstraintHandle handle, int[] encodedBodyIndices, BufferPool pool) {
        assert typeBatch.BodyReferences.Allocated();
        if (typeBatch.ConstraintCount == typeBatch.IndexToHandle.Length()) {
            InternalResize(typeBatch, pool, Math.max(1, typeBatch.ConstraintCount * 2));
        }
        int[] stripped = new int[bodiesPerConstraint];
        for (int i = 0; i < bodiesPerConstraint; ++i) {
            stripped[i] = encodedBodyIndices[i] & Bodies.BodyReferenceMask;
        }
        int bundleCount = typeBatch.BundleCount();
        int[] target = new int[]{-1, -1};
        final int probeLocationCount = 16;

        if (bundleCount <= probeLocationCount + 1) {
            for (int bi = 0; bi < bundleCount; ++bi) {
                if (probeBundleForFallback(typeBatch, stripped, encodedBodyIndices, bi, target)) break;
            }
        } else {
            int lastBundle = bundleCount - 1;
            if (!probeBundleForFallback(typeBatch, stripped, encodedBodyIndices, lastBundle, target)) {
                int nextProbe = (HashHelper.Rehash(handle.Value) & 0x7FFF_FFFF) % lastBundle;
                int jump = bundleCount / probeLocationCount;
                int rem = lastBundle - jump * probeLocationCount;
                for (int p = 0; p < probeLocationCount; ++p) {
                    if (probeBundleForFallback(typeBatch, stripped, encodedBodyIndices, nextProbe, target)) break;
                    nextProbe += jump + (p < rem ? 1 : 0);
                    if (nextProbe >= bundleCount) nextProbe -= bundleCount;
                }
            }
        }

        int lanes = BepuSimd.VECTOR_WIDTH;
        if (target[0] == -1) {
            int oldCount = typeBatch.ConstraintCount;
            int indexInTypeBatch = bundleCount * lanes;
            int newCount = indexInTypeBatch + 1;
            if (newCount >= typeBatch.IndexToHandle.Length()) {
                InternalResize(typeBatch, pool, Math.max(newCount * 2, 16));
            }
            typeBatch.ConstraintCount = newCount;
            typeBatch.IndexToHandle.set(indexInTypeBatch, handle);
            addBodyReferencesLane(typeBatch, bundleCount, 0, encodedBodyIndices);
            clearAccumulatedImpulseLane(typeBatch, bundleCount, 0);
            for (int i = oldCount; i < indexInTypeBatch; ++i) {
                typeBatch.IndexToHandle.set(i, new ConstraintHandle(-1));
            }
            return indexInTypeBatch;
        } else {
            int targetBundle = target[0];
            int targetInner = target[1];
            clearAccumulatedImpulseLane(typeBatch, targetBundle, targetInner);
            int indexInTypeBatch = targetBundle * lanes + targetInner;
            typeBatch.ConstraintCount = Math.max(indexInTypeBatch + 1, typeBatch.ConstraintCount);
            typeBatch.IndexToHandle.set(indexInTypeBatch, handle);
            return indexInTypeBatch;
        }
    }

    /**
     * Removes a constraint from the type batch.
     */
    public void Remove(TypeBatch typeBatch, int index, Buffer<ConstraintLocation> handlesToConstraints, boolean isFallback) {
        assert index >= 0 && index < typeBatch.ConstraintCount;
        int bundleIndex = BundleIndexing.GetBundleIndex(index);
        int innerIndex = BundleIndexing.GetInnerIndex(index);

        if (isFallback) {
            removeBodyReferencesLane(typeBatch, bundleIndex, innerIndex);
            typeBatch.IndexToHandle.set(index, new ConstraintHandle(-1));
            while (typeBatch.ConstraintCount > 0 && typeBatch.IndexToHandle.get(typeBatch.ConstraintCount - 1).Value < 0) {
                --typeBatch.ConstraintCount;
            }
            return;
        }

        int lastIndex = --typeBatch.ConstraintCount;
        int lastBundle = BundleIndexing.GetBundleIndex(lastIndex);
        int lastInner = BundleIndexing.GetInnerIndex(lastIndex);

        if (index < lastIndex) {
            ConstraintHandle movedHandle = typeBatch.IndexToHandle.get(lastIndex);
            copyLane(typeBatch.BodyReferences.Memory, (long) lastBundle * BodyReferencesBundleByteSize(), lastInner,
                    typeBatch.BodyReferences.Memory, (long) bundleIndex * BodyReferencesBundleByteSize(), innerIndex, bodiesPerConstraint);
            copyLane(typeBatch.PrestepData.Memory, (long) lastBundle * PrestepBundleByteSize(), lastInner,
                    typeBatch.PrestepData.Memory, (long) bundleIndex * PrestepBundleByteSize(), innerIndex, prestepVectorCount);
            copyLane(typeBatch.AccumulatedImpulses.Memory, (long) lastBundle * AccumulatedImpulsesBundleByteSize(), lastInner,
                    typeBatch.AccumulatedImpulses.Memory, (long) bundleIndex * AccumulatedImpulsesBundleByteSize(), innerIndex, constrainedDegreesOfFreedom);
            typeBatch.IndexToHandle.set(index, movedHandle);
            ConstraintLocation loc = handlesToConstraints.get(movedHandle.Value);
            loc.IndexInTypeBatch = index;
            handlesToConstraints.set(movedHandle.Value, loc);
        }
        removeBodyReferencesLane(typeBatch, lastBundle, lastInner);
    }

    /**
     * Transfers a constraint from one batch's type batch into another batch.
     */
    public void TransferConstraint(TypeBatch sourceTypeBatch, int sourceBatchIndex, int indexInTypeBatch,
                                   Solver solver, Bodies bodies, int targetBatchIndex) {
        BodyHandle[] dynHandles = new BodyHandle[bodiesPerConstraint];
        int[] encoded = new int[bodiesPerConstraint];
        int[] counts = new int[2];
        solver.EnumerateConnectedRawBodyReferences(sourceTypeBatch, indexInTypeBatch, raw -> {
            if (Bodies.IsEncodedDynamicReference(raw)) {
                dynHandles[counts[0]++] = bodies.ActiveSet().IndexToHandle.get(raw);
            }
            encoded[counts[1]++] = raw;
        });
        TransferConstraint(sourceTypeBatch, sourceBatchIndex, indexInTypeBatch, solver, bodies, targetBatchIndex,
                dynHandles, counts[0], encoded, counts[1]);
    }

    public void TransferConstraint(TypeBatch sourceTypeBatch, int sourceBatchIndex, int indexInTypeBatch,
                                   Solver solver, Bodies bodies, int targetBatchIndex,
                                   BodyHandle[] dynamicBodyHandles, int dynamicCount,
                                   int[] encodedBodyIndices, int encodedCount) {
        ConstraintHandle handle = sourceTypeBatch.IndexToHandle.get(indexInTypeBatch);
        ConstraintReference targetRef = solver.AllocateInBatch(targetBatchIndex, handle, dynamicBodyHandles, dynamicCount,
                encodedBodyIndices, encodedCount, typeId);

        int srcBundle = BundleIndexing.GetBundleIndex(indexInTypeBatch);
        int srcInner = BundleIndexing.GetInnerIndex(indexInTypeBatch);
        int dstBundle = BundleIndexing.GetBundleIndex(targetRef.IndexInTypeBatch());
        int dstInner = BundleIndexing.GetInnerIndex(targetRef.IndexInTypeBatch());

        copyLane(sourceTypeBatch.PrestepData.Memory, (long) srcBundle * PrestepBundleByteSize(), srcInner,
                targetRef.TypeBatch().PrestepData.Memory, (long) dstBundle * PrestepBundleByteSize(), dstInner, prestepVectorCount);
        copyLane(sourceTypeBatch.AccumulatedImpulses.Memory, (long) srcBundle * AccumulatedImpulsesBundleByteSize(), srcInner,
                targetRef.TypeBatch().AccumulatedImpulses.Memory, (long) dstBundle * AccumulatedImpulsesBundleByteSize(), dstInner, constrainedDegreesOfFreedom);

        ConstraintLocation loc = solver.HandleToConstraint.get(handle.Value);
        loc.BatchIndex = targetBatchIndex;
        loc.IndexInTypeBatch = targetRef.IndexInTypeBatch();
        solver.HandleToConstraint.set(handle.Value, loc);

        solver.RemoveFromBatch(sourceBatchIndex, typeId, indexInTypeBatch);
    }

    public void EnumerateAccumulatedImpulses(TypeBatch typeBatch, int indexInTypeBatch, HandyEnumerators.IFloatForEach enumerator) {
        int bundleIndex = BundleIndexing.GetBundleIndex(indexInTypeBatch);
        int innerIndex = BundleIndexing.GetInnerIndex(indexInTypeBatch);
        long base = (long) bundleIndex * AccumulatedImpulsesBundleByteSize();
        for (int i = 0; i < constrainedDegreesOfFreedom; ++i) {
            enumerator.LoopBody(TypeBatch.readLaneFloat(typeBatch.AccumulatedImpulses.Memory, base, i, innerIndex));
        }
    }

    public void ScaleAccumulatedImpulses(TypeBatch typeBatch, float scale) {
        FloatVector s = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, scale);
        int totalVectors = typeBatch.BundleCount() * constrainedDegreesOfFreedom;
        MemorySegment mem = typeBatch.AccumulatedImpulses.Memory;
        long vecBytes = TypeBatch.vectorByteSize();
        for (int i = 0; i < totalVectors; ++i) {
            long off = (long) i * vecBytes;
            FloatVector v = FloatVector.fromMemorySegment(BepuSimd.FLOAT_SPECIES, mem, off, ByteOrder.nativeOrder());
            v.mul(s).intoMemorySegment(mem, off, ByteOrder.nativeOrder());
        }
    }

    // =========================================================================
    // Substep Embedded Integration Helpers
    // =========================================================================

    public boolean UpdateForBodyMemoryMove(TypeBatch typeBatch, int indexInTypeBatch, int bodyIndexInConstraint, int newBodyLocation) {
        int bundleIndex = BundleIndexing.GetBundleIndex(indexInTypeBatch);
        int innerIndex = BundleIndexing.GetInnerIndex(indexInTypeBatch);
        int lanes = BepuSimd.VECTOR_WIDTH;
        long off = (long) bundleIndex * BodyReferencesBundleByteSize() + ((long) bodyIndexInConstraint * lanes + innerIndex) * 4L;
        int current = typeBatch.BodyReferences.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, off);
        boolean isKinematic = Bodies.IsEncodedKinematicReference(current);
        typeBatch.BodyReferences.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, off, newBodyLocation | (current & Bodies.KinematicMask));
        return isKinematic;
    }

    public void GatherActiveConstraints(Bodies bodies, Solver solver, QuickList<Integer> sourceHandles, int startIndex, int endIndex, TypeBatch targetTypeBatch) {
        ConstraintSet activeConstraintSet = solver.ActiveSet();
        BodySet activeBodySet = bodies.ActiveSet();
        int lanes = BepuSimd.VECTOR_WIDTH;
        for (int i = startIndex; i < endIndex; ++i) {
            ConstraintHandle sourceHandle = new ConstraintHandle(sourceHandles.get(i));
            targetTypeBatch.IndexToHandle.set(i, sourceHandle);
            ConstraintLocation loc = solver.HandleToConstraint.get(sourceHandle.Value);
            TypeBatch srcTb = activeConstraintSet.Batches.get(loc.BatchIndex).GetTypeBatch(loc.TypeId);
            int srcBundle = BundleIndexing.GetBundleIndex(loc.IndexInTypeBatch);
            int srcInner = BundleIndexing.GetInnerIndex(loc.IndexInTypeBatch);
            int dstBundle = BundleIndexing.GetBundleIndex(i);
            int dstInner = BundleIndexing.GetInnerIndex(i);

            copyLane(srcTb.PrestepData.Memory, (long) srcBundle * PrestepBundleByteSize(), srcInner,
                    targetTypeBatch.PrestepData.Memory, (long) dstBundle * PrestepBundleByteSize(), dstInner, prestepVectorCount);
            copyLane(srcTb.AccumulatedImpulses.Memory, (long) srcBundle * AccumulatedImpulsesBundleByteSize(), srcInner,
                    targetTypeBatch.AccumulatedImpulses.Memory, (long) dstBundle * AccumulatedImpulsesBundleByteSize(), dstInner, constrainedDegreesOfFreedom);

            long srcRefBase = (long) srcBundle * BodyReferencesBundleByteSize();
            long dstRefBase = (long) dstBundle * BodyReferencesBundleByteSize();
            for (int j = 0; j < bodiesPerConstraint; ++j) {
                int encodedBodyIndex = srcTb.BodyReferences.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, srcRefBase + ((long) j * lanes + srcInner) * 4L);
                int handleVal = activeBodySet.IndexToHandle.get(encodedBodyIndex & Bodies.BodyReferenceMask).Value | (encodedBodyIndex & Bodies.KinematicMask);
                targetTypeBatch.BodyReferences.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, dstRefBase + ((long) j * lanes + dstInner) * 4L, handleVal);
            }
        }
    }

    public void AddSleepingToActiveForFallback(int sourceSet, int sourceTypeBatchIndex, int targetTypeBatchIndex, Bodies bodies, Solver solver) {
        int batchIndex = solver.FallbackBatchThreshold();
        TypeBatch srcTb = solver.Sets[sourceSet].Batches.get(batchIndex).TypeBatches.get(sourceTypeBatchIndex);
        TypeBatch dstTb = solver.ActiveSet().Batches.get(batchIndex).TypeBatches.get(targetTypeBatchIndex);
        int lanes = BepuSimd.VECTOR_WIDTH;
        int[] bodyIndices = new int[bodiesPerConstraint];

        for (int srcIdx = 0; srcIdx < srcTb.ConstraintCount; ++srcIdx) {
            int srcBundle = BundleIndexing.GetBundleIndex(srcIdx);
            int srcInner = BundleIndexing.GetInnerIndex(srcIdx);
            long srcRefBase = (long) srcBundle * BodyReferencesBundleByteSize();
            for (int b = 0; b < bodiesPerConstraint; ++b) {
                int encodedHandle = srcTb.BodyReferences.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, srcRefBase + ((long) b * lanes + srcInner) * 4L);
                int handleVal = encodedHandle & Bodies.BodyReferenceMask;
                bodyIndices[b] = bodies.HandleToLocation.get(handleVal).Index | (encodedHandle & Bodies.KinematicMask);
            }
            ConstraintHandle handle = srcTb.IndexToHandle.get(srcIdx);
            int targetIndex = AllocateInTypeBatchForFallback(dstTb, handle, bodyIndices, solver.pool);
            int dstBundle = BundleIndexing.GetBundleIndex(targetIndex);
            int dstInner = BundleIndexing.GetInnerIndex(targetIndex);

            copyLane(srcTb.PrestepData.Memory, (long) srcBundle * PrestepBundleByteSize(), srcInner,
                    dstTb.PrestepData.Memory, (long) dstBundle * PrestepBundleByteSize(), dstInner, prestepVectorCount);
            copyLane(srcTb.AccumulatedImpulses.Memory, (long) srcBundle * AccumulatedImpulsesBundleByteSize(), srcInner,
                    dstTb.AccumulatedImpulses.Memory, (long) dstBundle * AccumulatedImpulsesBundleByteSize(), dstInner, constrainedDegreesOfFreedom);

            ConstraintLocation loc = solver.HandleToConstraint.get(handle.Value);
            loc.SetIndex = 0;
            loc.BatchIndex = batchIndex;
            loc.IndexInTypeBatch = targetIndex;
            solver.HandleToConstraint.set(handle.Value, loc);
        }
    }

    public void CopySleepingToActive(int sourceSet, int batchIndex, int sourceTypeBatchIndex, int targetTypeBatchIndex,
                                     int sourceStart, int targetStart, int count, Bodies bodies, Solver solver) {
        TypeBatch srcTb = solver.Sets[sourceSet].Batches.get(batchIndex).TypeBatches.get(sourceTypeBatchIndex);
        TypeBatch dstTb = solver.ActiveSet().Batches.get(batchIndex).TypeBatches.get(targetTypeBatchIndex);
        int lanes = BepuSimd.VECTOR_WIDTH;

        for (int i = 0; i < count; ++i) {
            int srcIdx = sourceStart + i;
            int dstIdx = targetStart + i;
            int srcBundle = BundleIndexing.GetBundleIndex(srcIdx);
            int srcInner = BundleIndexing.GetInnerIndex(srcIdx);
            int dstBundle = BundleIndexing.GetBundleIndex(dstIdx);
            int dstInner = BundleIndexing.GetInnerIndex(dstIdx);

            copyLane(srcTb.PrestepData.Memory, (long) srcBundle * PrestepBundleByteSize(), srcInner,
                    dstTb.PrestepData.Memory, (long) dstBundle * PrestepBundleByteSize(), dstInner, prestepVectorCount);
            copyLane(srcTb.AccumulatedImpulses.Memory, (long) srcBundle * AccumulatedImpulsesBundleByteSize(), srcInner,
                    dstTb.AccumulatedImpulses.Memory, (long) dstBundle * AccumulatedImpulsesBundleByteSize(), dstInner, constrainedDegreesOfFreedom);

            long srcRefBase = (long) srcBundle * BodyReferencesBundleByteSize();
            long dstRefBase = (long) dstBundle * BodyReferencesBundleByteSize();
            for (int b = 0; b < bodiesPerConstraint; ++b) {
                int encodedHandle = srcTb.BodyReferences.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, srcRefBase + ((long) b * lanes + srcInner) * 4L);
                int idx = bodies.HandleToLocation.get(encodedHandle & Bodies.BodyReferenceMask).Index | (encodedHandle & Bodies.KinematicMask);
                dstTb.BodyReferences.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, dstRefBase + ((long) b * lanes + dstInner) * 4L, idx);
            }

            ConstraintHandle handle = srcTb.IndexToHandle.get(srcIdx);
            ConstraintLocation loc = solver.HandleToConstraint.get(handle.Value);
            loc.SetIndex = 0;
            loc.BatchIndex = batchIndex;
            loc.IndexInTypeBatch = dstIdx;
            solver.HandleToConstraint.set(handle.Value, loc);
            dstTb.IndexToHandle.set(dstIdx, handle);
        }
    }

    public void AddWakingBodyHandlesToBatchReferences(TypeBatch typeBatch, IndexSet targetBatchReferencedHandles) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        for (int i = 0; i < typeBatch.ConstraintCount; ++i) {
            int bundle = BundleIndexing.GetBundleIndex(i);
            int inner = BundleIndexing.GetInnerIndex(i);
            long base = (long) bundle * BodyReferencesBundleByteSize();
            for (int b = 0; b < bodiesPerConstraint; ++b) {
                int encoded = typeBatch.BodyReferences.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, base + ((long) b * lanes + inner) * 4L);
                if (Bodies.IsEncodedDynamicReference(encoded)) {
                    targetBatchReferencedHandles.SetUnsafely(encoded);
                }
            }
        }
    }

    public abstract void WarmStart(TypeBatch typeBatch, IndexSet[] integrationFlags, Bodies bodies,
                                   PoseIntegrator.IPoseIntegratorCallbacks poseIntegratorCallbacks,
                                   IBatchIntegrationMode integrationMode, boolean allowPoseIntegration,
                                   float dt, float inverseDt, int startBundle, int exclusiveEndBundle, int workerIndex);

    public abstract void Solve(TypeBatch typeBatch, Bodies bodies, float dt, float inverseDt, int startBundle, int exclusiveEndBundle);

    public abstract boolean RequiresIncrementalSubstepUpdates();

    public void IncrementallyUpdateForSubstep(TypeBatch typeBatch, Bodies bodies, float dt, float inverseDt, int startBundle, int end) {
        // Default no-op for constraints that don't require incremental substep updates.
    }

    public enum BundleIntegrationMode {
        None,
        Partial,
        All
    }
}
