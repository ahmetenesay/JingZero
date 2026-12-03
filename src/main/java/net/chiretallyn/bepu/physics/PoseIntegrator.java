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
package net.chiretallyn.bepu.physics;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorOperators;
import net.chiretallyn.bepu.physics.collidables.BoundingBoxBatcher;
import net.chiretallyn.bepu.physics.collidables.Collidable;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.physics.collisiondetection.BroadPhase;
import net.chiretallyn.bepu.physics.constraints.IBodyAccessFilter;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.collections.IndexSet;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Handles body integration work that isn't bundled into the solver's execution.
 * Predicts bounding boxes, integrates velocity and poses for unconstrained bodies,
 * and performs final post-substepping pose integration for constrained bodies.
 * <p>Source: {@code BepuPhysics/PoseIntegrator.cs}</p>
 *
 * @param <TCallbacks> Type of user pose integrator callbacks.
 */
public class PoseIntegrator<TCallbacks extends IPoseIntegratorCallbacks> implements IPoseIntegrator {

    public final TCallbacks Callbacks;
    private final Bodies bodies;
    private final Shapes shapes;
    private final BroadPhase broadPhase;
    private final AtomicInteger availableJobCount = new AtomicInteger(0);
    private float cachedDt;
    private int jobSize;
    private int substepCount;
    private IThreadDispatcher activeThreadDispatcher;
    private IndexSet constrainedBodies;
    public PoseIntegrator(Bodies bodies, Shapes shapes, BroadPhase broadPhase, TCallbacks callbacks) {
        this.bodies = bodies;
        this.shapes = shapes;
        this.broadPhase = broadPhase;
        this.Callbacks = callbacks;
    }

    private static void UpdateSleepCandidacy(float velocityHeuristic, BodyProperties.BodyActivity activity) {
        if (velocityHeuristic > activity.SleepThreshold) {
            activity.TimestepsUnderThresholdCount = 0;
            activity.SleepCandidate = false;
        } else {
            if (activity.TimestepsUnderThresholdCount < 255) {
                ++activity.TimestepsUnderThresholdCount;
                if (activity.TimestepsUnderThresholdCount >= activity.MinimumTimestepsUnderThreshold) {
                    activity.SleepCandidate = true;
                }
            }
        }
    }

    private void PredictBoundingBoxes(int startBundleIndex, int endBundleIndex, float dt, BoundingBoxBatcher boundingBoxBatcher, int workerIndex) {
        Buffer<BodyProperties.BodyActivity> activities = bodies.ActiveSet().Activity;
        Buffer<Collidable> collidables = bodies.ActiveSet().Collidables;

        IntVector laneIndexOffsets = Helpers.FillVectorWithLaneIndices();
        FloatVector dtWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, dt);
        int bodyCount = bodies.ActiveSet().Count;
        int lanes = BepuSimd.VECTOR_WIDTH;

        Vector3Wide position = new Vector3Wide();
        QuaternionWide orientation = new QuaternionWide();
        BodyVelocityWide velocity = new BodyVelocityWide();
        BodyInertia.BodyInertiaWide inertia = new BodyInertia.BodyInertiaWide();

        for (int bundleIndex = startBundleIndex; bundleIndex < endBundleIndex; ++bundleIndex) {
            int bundleStartBodyIndex = bundleIndex * lanes;
            int countInBundle = Math.min(bodyCount - bundleStartBodyIndex, lanes);

            IntVector laneIndices = IntVector.broadcast(BepuSimd.INT_SPECIES, bundleStartBodyIndex).add(laneIndexOffsets);
            IntVector countMask = BundleIndexing.CreateMaskForCountInBundle(countInBundle);
            IntVector gatherIndices = laneIndices.or(countMask.not());
            bodies.GatherState(IBodyAccessFilter.AccessAll.INSTANCE, gatherIndices, false, position, orientation, velocity, inertia);

            IntVector integrationMask;
            if (Callbacks.IntegrateVelocityForKinematics()) {
                integrationMask = countMask;
            } else {
                integrationMask = countMask.and(Bodies.IsKinematic(inertia).not());
            }
            IntVector maskedLaneIndices = laneIndices.or(integrationMask.not());
            FloatVector sleepEnergy = Vector3Wide.LengthSquared(velocity.Linear).add(Vector3Wide.LengthSquared(velocity.Angular));

            if (integrationMask.compare(VectorOperators.LT, 0).anyTrue()) {
                Callbacks.IntegrateVelocity(maskedLaneIndices, position, orientation, inertia, integrationMask, workerIndex, dtWide, velocity);
            }

            for (int i = 0; i < countInBundle; ++i) {
                int bodyIndex = i + bundleStartBodyIndex;
                BodyProperties.BodyActivity act = activities.get(bodyIndex);
                UpdateSleepCandidacy(sleepEnergy.lane(i), act);
                activities.set(bodyIndex, act);

                RigidPose bodyPose = new RigidPose(
                        new Vector3(position.X.lane(i), position.Y.lane(i), position.Z.lane(i)),
                        new Quaternion(orientation.X.lane(i), orientation.Y.lane(i), orientation.Z.lane(i), orientation.W.lane(i)));
                BodyVelocity bodyVelocity = new BodyVelocity(
                        new Vector3(velocity.Linear.X.lane(i), velocity.Linear.Y.lane(i), velocity.Linear.Z.lane(i)),
                        new Vector3(velocity.Angular.X.lane(i), velocity.Angular.Y.lane(i), velocity.Angular.Z.lane(i)));

                boundingBoxBatcher.Add(bodyIndex, bodyPose, bodyVelocity, collidables.get(bodyIndex));
            }
        }
    }

    private boolean TryGetJob(int maximumJobInterval, int[] rangeOut) {
        int jobIndex = availableJobCount.decrementAndGet();
        if (jobIndex < 0) {
            return false;
        }
        int start = jobIndex * jobSize;
        int end = Math.min(start + jobSize, maximumJobInterval);
        rangeOut[0] = start;
        rangeOut[1] = end;
        return start < end;
    }

    private void PredictBoundingBoxesWorker(int workerIndex) {
        BoundingBoxBatcher boundingBoxUpdater = new BoundingBoxBatcher(bodies, shapes, broadPhase, activeThreadDispatcher.WorkerPools().get(workerIndex), cachedDt);
        int bundleCount = BundleIndexing.GetBundleCount(bodies.ActiveSet().Count);
        int[] range = new int[2];
        while (TryGetJob(bundleCount, range)) {
            PredictBoundingBoxes(range[0], range[1], cachedDt, boundingBoxUpdater, workerIndex);
        }
        boundingBoxUpdater.Flush();
    }

    private void PrepareForMultithreadedExecution(int loopIterationCount, float dt, int workerCount, int substepCount) {
        this.cachedDt = dt;
        this.substepCount = substepCount;
        final int jobsPerWorker = 2;
        int targetJobCount = Math.max(1, workerCount * jobsPerWorker);
        jobSize = Math.max(1, loopIterationCount / targetJobCount);
        int jobs = (loopIterationCount + jobSize - 1) / jobSize;
        availableJobCount.set(jobs);
    }

    @Override
    public void PredictBoundingBoxes(float dt, BufferPool pool, IThreadDispatcher threadDispatcher) {
        Callbacks.PrepareForIntegration(dt);
        int bundleCount = BundleIndexing.GetBundleCount(bodies.ActiveSet().Count);
        if (bundleCount == 0) return;

        if (threadDispatcher != null && threadDispatcher.ThreadCount() > 1 && bundleCount > 1) {
            PrepareForMultithreadedExecution(bundleCount, dt, threadDispatcher.ThreadCount(), 1);
            this.activeThreadDispatcher = threadDispatcher;
            threadDispatcher.DispatchWorkers(this::PredictBoundingBoxesWorker, availableJobCount.get());
            this.activeThreadDispatcher = null;
        } else {
            BoundingBoxBatcher boundingBoxUpdater = new BoundingBoxBatcher(bodies, shapes, broadPhase, pool, dt);
            PredictBoundingBoxes(0, bundleCount, dt, boundingBoxUpdater, 0);
            boundingBoxUpdater.Flush();
        }
    }

    /**
     * Integrates the velocities of kinematic bodies as a prepass to the first substep during solving.
     */
    void IntegrateKinematicVelocities(Buffer<Integer> bodyHandles, int count, int bundleStartIndex, int bundleEndIndex, float substepDt, int workerIndex) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        FloatVector bundleDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, substepDt);
        int[] bodyIndicesArr = new int[lanes];
        Buffer<Bodies.BodyMemoryLocation> handleToLocation = bodies.HandleToLocation;
        BodyInertia.BodyInertiaWide zeroInertia = new BodyInertia.BodyInertiaWide();
        Vector3Wide position = new Vector3Wide();
        QuaternionWide orientation = new QuaternionWide();
        BodyVelocityWide velocity = new BodyVelocityWide();

        for (int bundleIndex = bundleStartIndex; bundleIndex < bundleEndIndex; ++bundleIndex) {
            int bundleBaseIndex = bundleIndex * lanes;
            int countInBundle = Math.min(count - bundleBaseIndex, lanes);
            for (int i = 0; i < countInBundle; ++i) {
                bodyIndicesArr[i] = handleToLocation.get(bodyHandles.get(bundleBaseIndex + i)).Index;
            }
            for (int i = countInBundle; i < lanes; ++i) {
                bodyIndicesArr[i] = -1;
            }

            IntVector existingMask = BundleIndexing.CreateMaskForCountInBundle(countInBundle);
            IntVector bodyIndicesVector = IntVector.fromArray(BepuSimd.INT_SPECIES, bodyIndicesArr, 0);
            bodies.GatherState(IBodyAccessFilter.AccessNoInertia.INSTANCE, bodyIndicesVector, false, position, orientation, velocity, null);
            Callbacks.IntegrateVelocity(bodyIndicesVector, position, orientation, zeroInertia, existingMask, workerIndex, bundleDt, velocity);
            bodies.ScatterVelocitiesIncludingKinematics(IBodyAccessFilter.AccessAll.INSTANCE, velocity, bodyIndicesVector);
        }
    }

    /**
     * Integrates the poses then velocities of kinematic bodies as a prepass to the second or later substeps during solving.
     */
    void IntegrateKinematicPosesAndVelocities(Buffer<Integer> bodyHandles, int count, int bundleStartIndex, int bundleEndIndex, float substepDt, int workerIndex) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        FloatVector bundleDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, substepDt);
        FloatVector halfDt = bundleDt.mul(0.5f);
        int[] bodyIndicesArr = new int[lanes];
        Buffer<Bodies.BodyMemoryLocation> handleToLocation = bodies.HandleToLocation;
        BodyInertia.BodyInertiaWide zeroInertia = new BodyInertia.BodyInertiaWide();
        Vector3Wide position = new Vector3Wide();
        QuaternionWide orientation = new QuaternionWide();
        BodyVelocityWide velocity = new BodyVelocityWide();

        for (int bundleIndex = bundleStartIndex; bundleIndex < bundleEndIndex; ++bundleIndex) {
            int bundleBaseIndex = bundleIndex * lanes;
            int countInBundle = Math.min(count - bundleBaseIndex, lanes);
            for (int i = 0; i < countInBundle; ++i) {
                bodyIndicesArr[i] = handleToLocation.get(bodyHandles.get(bundleBaseIndex + i)).Index;
            }
            for (int i = countInBundle; i < lanes; ++i) {
                bodyIndicesArr[i] = -1;
            }

            IntVector existingMask = BundleIndexing.CreateMaskForCountInBundle(countInBundle);
            IntVector bodyIndicesVector = IntVector.fromArray(BepuSimd.INT_SPECIES, bodyIndicesArr, 0);
            bodies.GatherState(IBodyAccessFilter.AccessNoInertia.INSTANCE, bodyIndicesVector, false, position, orientation, velocity, null);

            position.X = position.X.add(velocity.Linear.X.mul(bundleDt));
            position.Y = position.Y.add(velocity.Linear.Y.mul(bundleDt));
            position.Z = position.Z.add(velocity.Linear.Z.mul(bundleDt));
            PoseIntegration.Integrate(orientation, velocity.Angular, halfDt, orientation);
            bodies.ScatterPose(position, orientation, bodyIndicesVector, existingMask);

            if (Callbacks.IntegrateVelocityForKinematics()) {
                Callbacks.IntegrateVelocity(bodyIndicesVector, position, orientation, zeroInertia, existingMask, workerIndex, bundleDt, velocity);
                bodies.ScatterVelocitiesIncludingKinematics(IBodyAccessFilter.AccessAll.INSTANCE, velocity, bodyIndicesVector);
            }
        }
    }

    private void IntegrateBundlesAfterSubstepping(IndexSet mergedConstrainedBodyHandles, int bundleStartIndex, int bundleEndIndex,
                                                  float dt, float substepDt, int substepCount, int workerIndex) {
        int bodyCount = bodies.ActiveSet().Count;
        int lanes = BepuSimd.VECTOR_WIDTH;
        FloatVector bundleDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, dt);
        FloatVector bundleSubstepDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, substepDt);

        int[] unconstrainedMaskArr = new int[lanes];
        int[] bodyIndicesArr = new int[lanes];
        Buffer<BodyHandle> indexToHandle = bodies.ActiveSet().IndexToHandle;
        boolean hasConstrained = mergedConstrainedBodyHandles != null && mergedConstrainedBodyHandles.Flags.Allocated();

        Vector3Wide position = new Vector3Wide();
        QuaternionWide orientation = new QuaternionWide();
        BodyVelocityWide velocity = new BodyVelocityWide();
        BodyInertia.BodyInertiaWide localInertia = new BodyInertia.BodyInertiaWide();
        Symmetric3x3Wide worldInertia = new Symmetric3x3Wide();

        for (int i = bundleStartIndex; i < bundleEndIndex; ++i) {
            int bundleBaseIndex = i * lanes;
            int countInBundle = Math.min(bodyCount - bundleBaseIndex, lanes);
            boolean anyBodyInBundleIsUnconstrained = false;
            for (int innerIndex = 0; innerIndex < countInBundle; ++innerIndex) {
                int bodyIndex = bundleBaseIndex + innerIndex;
                bodyIndicesArr[innerIndex] = bodyIndex;
                int bodyHandle = indexToHandle.get(bodyIndex).Value;
                if (hasConstrained && mergedConstrainedBodyHandles.Contains(bodyHandle)) {
                    unconstrainedMaskArr[innerIndex] = 0;
                } else {
                    unconstrainedMaskArr[innerIndex] = -1;
                    anyBodyInBundleIsUnconstrained = true;
                }
            }
            for (int innerIndex = countInBundle; innerIndex < lanes; ++innerIndex) {
                bodyIndicesArr[innerIndex] = -1;
                unconstrainedMaskArr[innerIndex] = 0;
            }

            IntVector unconstrainedMask = IntVector.fromArray(BepuSimd.INT_SPECIES, unconstrainedMaskArr, 0);
            IntVector bodyIndices = IntVector.fromArray(BepuSimd.INT_SPECIES, bodyIndicesArr, 0);

            FloatVector bundleEffectiveDt;
            if (Callbacks.AllowSubstepsForUnconstrainedBodies()) {
                bundleEffectiveDt = bundleSubstepDt;
            } else {
                bundleEffectiveDt = bundleSubstepDt.blend(bundleDt, unconstrainedMask.compare(VectorOperators.LT, 0).cast(BepuSimd.FLOAT_SPECIES));
            }
            FloatVector halfDt = bundleEffectiveDt.mul(0.5f);
            bodies.GatherState(IBodyAccessFilter.AccessAll.INSTANCE, bodyIndices, false, position, orientation, velocity, localInertia);

            IntVector unconstrainedVelocityIntegrationMask;
            boolean anyBodyInBundleNeedsVelocityIntegration;
            if (Callbacks.IntegrateVelocityForKinematics()) {
                unconstrainedVelocityIntegrationMask = unconstrainedMask;
                anyBodyInBundleNeedsVelocityIntegration = anyBodyInBundleIsUnconstrained;
            } else {
                IntVector isKinematic = Bodies.IsKinematic(localInertia);
                unconstrainedVelocityIntegrationMask = unconstrainedMask.and(isKinematic.not());
                anyBodyInBundleNeedsVelocityIntegration = unconstrainedVelocityIntegrationMask.compare(VectorOperators.LT, 0).anyTrue();
            }
            IntVector velocityMaskedBodyIndices = bodyIndices.or(unconstrainedVelocityIntegrationMask.not());
            IntVector countMask = BundleIndexing.CreateMaskForCountInBundle(countInBundle);

            if (anyBodyInBundleIsUnconstrained) {
                int integrationStepCount = Callbacks.AllowSubstepsForUnconstrainedBodies() ? substepCount : 1;
                for (int stepIndex = 0; stepIndex < integrationStepCount; ++stepIndex) {
                    BodyVelocityWide previousVelocity = velocity.copy();

                    if (anyBodyInBundleNeedsVelocityIntegration) {
                        Callbacks.IntegrateVelocity(velocityMaskedBodyIndices, position, orientation, localInertia, unconstrainedVelocityIntegrationMask, workerIndex, bundleEffectiveDt, velocity);
                        Vector3Wide.ConditionalSelect(unconstrainedVelocityIntegrationMask, velocity.Linear, previousVelocity.Linear, velocity.Linear);
                        Vector3Wide.ConditionalSelect(unconstrainedVelocityIntegrationMask, velocity.Angular, previousVelocity.Angular, velocity.Angular);
                    }

                    position.X = position.X.add(velocity.Linear.X.mul(bundleEffectiveDt));
                    position.Y = position.Y.add(velocity.Linear.Y.mul(bundleEffectiveDt));
                    position.Z = position.Z.add(velocity.Linear.Z.mul(bundleEffectiveDt));

                    AngularIntegrationMode mode = Callbacks.AngularIntegrationMode();
                    if (mode == AngularIntegrationMode.ConserveMomentum) {
                        QuaternionWide previousOrientation = orientation.copy();
                        PoseIntegration.Integrate(orientation, velocity.Angular, halfDt, orientation);
                        PoseIntegration.RotateInverseInertia(localInertia.InverseInertiaTensor, orientation, worldInertia);
                        PoseIntegration.IntegrateAngularVelocityConserveMomentum(previousOrientation, localInertia.InverseInertiaTensor, worldInertia, velocity.Angular);
                    } else if (mode == AngularIntegrationMode.ConserveMomentumWithGyroscopicTorque) {
                        PoseIntegration.Integrate(orientation, velocity.Angular, halfDt, orientation);
                        PoseIntegration.IntegrateAngularVelocityConserveMomentumWithGyroscopicTorque(orientation, localInertia.InverseInertiaTensor, velocity.Angular, bundleEffectiveDt);
                    } else {
                        PoseIntegration.Integrate(orientation, velocity.Angular, halfDt, orientation);
                    }

                    IntVector integratePoseMask = countMask;
                    if (Callbacks.AllowSubstepsForUnconstrainedBodies() && stepIndex > 0) {
                        integratePoseMask = integratePoseMask.and(unconstrainedMask);
                    }
                    bodies.ScatterPose(position, orientation, bodyIndices, integratePoseMask);
                    if (anyBodyInBundleNeedsVelocityIntegration) {
                        bodies.ScatterVelocitiesIncludingKinematics(IBodyAccessFilter.AccessAll.INSTANCE, velocity, velocityMaskedBodyIndices);
                    }
                }
            } else {
                PoseIntegration.Integrate(orientation, velocity.Angular, halfDt, orientation);
                position.X = position.X.add(velocity.Linear.X.mul(bundleEffectiveDt));
                position.Y = position.Y.add(velocity.Linear.Y.mul(bundleEffectiveDt));
                position.Z = position.Z.add(velocity.Linear.Z.mul(bundleEffectiveDt));
                bodies.ScatterPose(position, orientation, bodyIndices, countMask);
            }
        }
    }

    private void IntegrateAfterSubsteppingWorker(int workerIndex) {
        int bundleCount = BundleIndexing.GetBundleCount(bodies.ActiveSet().Count);
        float substepDt = cachedDt / substepCount;
        int[] range = new int[2];
        while (TryGetJob(bundleCount, range)) {
            IntegrateBundlesAfterSubstepping(constrainedBodies, range[0], range[1], cachedDt, substepDt, substepCount, workerIndex);
        }
    }

    private void IntegrateBundlesLinearAndVelocityOnly(IndexSet mergedConstrainedBodyHandles, int bundleStartIndex, int bundleEndIndex,
                                                       float dt, float substepDt, int workerIndex, float[] outHalfDts) {
        int bodyCount = bodies.ActiveSet().Count;
        int lanes = BepuSimd.VECTOR_WIDTH;
        FloatVector bundleDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, dt);
        FloatVector bundleSubstepDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, substepDt);

        int[] unconstrainedMaskArr = new int[lanes];
        int[] bodyIndicesArr = new int[lanes];
        Buffer<BodyHandle> indexToHandle = bodies.ActiveSet().IndexToHandle;
        boolean hasConstrained = mergedConstrainedBodyHandles != null && mergedConstrainedBodyHandles.Flags.Allocated();

        Vector3Wide position = new Vector3Wide();
        QuaternionWide orientation = new QuaternionWide();
        BodyVelocityWide velocity = new BodyVelocityWide();
        BodyInertia.BodyInertiaWide localInertia = new BodyInertia.BodyInertiaWide();

        for (int i = bundleStartIndex; i < bundleEndIndex; ++i) {
            int bundleBaseIndex = i * lanes;
            int countInBundle = Math.min(bodyCount - bundleBaseIndex, lanes);
            boolean anyBodyInBundleIsUnconstrained = false;
            for (int innerIndex = 0; innerIndex < countInBundle; ++innerIndex) {
                int bodyIndex = bundleBaseIndex + innerIndex;
                bodyIndicesArr[innerIndex] = bodyIndex;
                int bodyHandle = indexToHandle.get(bodyIndex).Value;
                if (hasConstrained && mergedConstrainedBodyHandles.Contains(bodyHandle)) {
                    unconstrainedMaskArr[innerIndex] = 0;
                    outHalfDts[bodyIndex] = 0.5f * substepDt;
                } else {
                    unconstrainedMaskArr[innerIndex] = -1;
                    anyBodyInBundleIsUnconstrained = true;
                    outHalfDts[bodyIndex] = 0.5f * dt;
                }
            }
            for (int innerIndex = countInBundle; innerIndex < lanes; ++innerIndex) {
                bodyIndicesArr[innerIndex] = -1;
                unconstrainedMaskArr[innerIndex] = 0;
            }

            IntVector unconstrainedMask = IntVector.fromArray(BepuSimd.INT_SPECIES, unconstrainedMaskArr, 0);
            IntVector bodyIndices = IntVector.fromArray(BepuSimd.INT_SPECIES, bodyIndicesArr, 0);
            FloatVector bundleEffectiveDt = bundleSubstepDt.blend(bundleDt, unconstrainedMask.compare(VectorOperators.LT, 0).cast(BepuSimd.FLOAT_SPECIES));
            bodies.GatherState(IBodyAccessFilter.AccessAll.INSTANCE, bodyIndices, false, position, orientation, velocity, localInertia);

            IntVector countMask = BundleIndexing.CreateMaskForCountInBundle(countInBundle);
            if (anyBodyInBundleIsUnconstrained) {
                IntVector unconstrainedVelocityIntegrationMask;
                boolean anyBodyInBundleNeedsVelocityIntegration;
                if (Callbacks.IntegrateVelocityForKinematics()) {
                    unconstrainedVelocityIntegrationMask = unconstrainedMask;
                    anyBodyInBundleNeedsVelocityIntegration = true;
                } else {
                    IntVector isKinematic = Bodies.IsKinematic(localInertia);
                    unconstrainedVelocityIntegrationMask = unconstrainedMask.and(isKinematic.not());
                    anyBodyInBundleNeedsVelocityIntegration = unconstrainedVelocityIntegrationMask.compare(VectorOperators.LT, 0).anyTrue();
                }
                if (anyBodyInBundleNeedsVelocityIntegration) {
                    BodyVelocityWide previousVelocity = velocity.copy();
                    IntVector velocityMaskedBodyIndices = bodyIndices.or(unconstrainedVelocityIntegrationMask.not());
                    Callbacks.IntegrateVelocity(velocityMaskedBodyIndices, position, orientation, localInertia, unconstrainedVelocityIntegrationMask, workerIndex, bundleEffectiveDt, velocity);
                    Vector3Wide.ConditionalSelect(unconstrainedVelocityIntegrationMask, velocity.Linear, previousVelocity.Linear, velocity.Linear);
                    Vector3Wide.ConditionalSelect(unconstrainedVelocityIntegrationMask, velocity.Angular, previousVelocity.Angular, velocity.Angular);
                    bodies.ScatterVelocitiesIncludingKinematics(IBodyAccessFilter.AccessAll.INSTANCE, velocity, velocityMaskedBodyIndices);
                }
            }

            position.X = position.X.add(velocity.Linear.X.mul(bundleEffectiveDt));
            position.Y = position.Y.add(velocity.Linear.Y.mul(bundleEffectiveDt));
            position.Z = position.Z.add(velocity.Linear.Z.mul(bundleEffectiveDt));
            bodies.ScatterPose(position, orientation, bodyIndices, countMask);
        }
    }

    private void IntegrateAllOrientationsWithMkl(int bodyCount, float[] halfDts) {
        Buffer<BodyProperties.BodyDynamics> dynamics = bodies.ActiveSet().DynamicsState;
        float[] qx = new float[bodyCount], qy = new float[bodyCount], qz = new float[bodyCount], qw = new float[bodyCount];
        float[] wx = new float[bodyCount], wy = new float[bodyCount], wz = new float[bodyCount];
        for (int i = 0; i < bodyCount; ++i) {
            BodyProperties.BodyDynamics d = dynamics.get(i);
            qx[i] = d.Motion.Pose.Orientation.X;
            qy[i] = d.Motion.Pose.Orientation.Y;
            qz[i] = d.Motion.Pose.Orientation.Z;
            qw[i] = d.Motion.Pose.Orientation.W;
            wx[i] = d.Motion.Velocity.Angular.X;
            wy[i] = d.Motion.Velocity.Angular.Y;
            wz[i] = d.Motion.Velocity.Angular.Z;
        }
        BepuMklAccelerator.integrateOrientationsBatch(qx, qy, qz, qw, wx, wy, wz, halfDts, bodyCount);
        for (int i = 0; i < bodyCount; ++i) {
            BodyProperties.BodyDynamics d = dynamics.get(i);
            d.Motion.Pose.Orientation.set(qx[i], qy[i], qz[i], qw[i]);
            dynamics.set(i, d);
        }
    }

    @Override
    public void IntegrateAfterSubstepping(IndexSet constrainedBodies, float dt, int substepCount, IThreadDispatcher threadDispatcher) {
        float substepDt = dt / substepCount;
        float velocityIntegrationTimestep = Callbacks.AllowSubstepsForUnconstrainedBodies() ? substepDt : dt;
        Callbacks.PrepareForIntegration(velocityIntegrationTimestep);
        int bodyCount = bodies.ActiveSet().Count;
        int bundleCount = BundleIndexing.GetBundleCount(bodyCount);
        if (bundleCount == 0) return;

        // Default Intel oneMKL VML batch orientation integration path (vsInvSqrt + single-pass vsSinCos)
        if (bodyCount >= BepuMklAccelerator.BATCH_THRESHOLD
                && Callbacks.AngularIntegrationMode() == AngularIntegrationMode.Nonconserving
                && !Callbacks.AllowSubstepsForUnconstrainedBodies()
                && BepuMklAccelerator.isActive()) {
            float[] halfDts = new float[bodyCount];
            if (threadDispatcher != null && threadDispatcher.ThreadCount() > 1 && bundleCount > 1) {
                PrepareForMultithreadedExecution(bundleCount, dt, threadDispatcher.ThreadCount(), substepCount);
                this.constrainedBodies = constrainedBodies;
                this.activeThreadDispatcher = threadDispatcher;
                threadDispatcher.DispatchWorkers(workerIndex -> {
                    int[] range = new int[2];
                    while (TryGetJob(bundleCount, range)) {
                        IntegrateBundlesLinearAndVelocityOnly(this.constrainedBodies, range[0], range[1], dt, substepDt, workerIndex, halfDts);
                    }
                }, availableJobCount.get());
                this.activeThreadDispatcher = null;
                this.constrainedBodies = null;
            } else {
                IntegrateBundlesLinearAndVelocityOnly(constrainedBodies, 0, bundleCount, dt, substepDt, 0, halfDts);
            }
            IntegrateAllOrientationsWithMkl(bodyCount, halfDts);
            return;
        }

        if (threadDispatcher != null && threadDispatcher.ThreadCount() > 1 && bundleCount > 1) {
            PrepareForMultithreadedExecution(bundleCount, dt, threadDispatcher.ThreadCount(), substepCount);
            this.constrainedBodies = constrainedBodies;
            this.activeThreadDispatcher = threadDispatcher;
            threadDispatcher.DispatchWorkers(this::IntegrateAfterSubsteppingWorker, availableJobCount.get());
            this.activeThreadDispatcher = null;
            this.constrainedBodies = null;
        } else {
            IntegrateBundlesAfterSubstepping(constrainedBodies, 0, bundleCount, dt, substepDt, substepCount, 0);
        }
    }
}
