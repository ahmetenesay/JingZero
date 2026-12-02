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

import net.chiretallyn.bepu.physics.collidables.*;
import net.chiretallyn.bepu.physics.collisiondetection.*;
import net.chiretallyn.bepu.physics.trees.RayData;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.collections.IndexSet;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Orchestrates the bookkeeping, execution, ray casts, and sweep queries of a full dynamic physics simulation.
 * <p>Uses JingZero's default 4-engine native stack: Intel oneTBB ({@link TbbThreadDispatcher} + {@code tbbmalloc}),
 * Java 25 Vector API SIMD, Intel oneMKL, and Intel Embree 4 (via {@link BroadPhase}).</p>
 * <p>Sources: {@code BepuPhysics/Simulation.cs}, {@code BepuPhysics/Simulation_Queries.cs}</p>
 */
public class Simulation implements AutoCloseable {

    private final SimulationProfiler profiler = new SimulationProfiler(13);
    /**
     * System responsible for awakening bodies within the simulation.
     */
    public IslandAwakener Awakener;
    /**
     * System responsible for putting bodies to sleep within the simulation.
     */
    public IslandSleeper Sleeper;
    /**
     * Collection of bodies in the simulation.
     */
    public Bodies Bodies;
    /**
     * Collection of statics within the simulation.
     */
    public Statics Statics;
    /**
     * Collection of shapes used by the simulation.
     */
    public Shapes Shapes;
    /**
     * Batch compressor used to compact constraints into fewer solver batches.
     */
    public BatchCompressor SolverBatchCompressor;
    /**
     * Solver used to solve constraints within the simulation.
     */
    public Solver Solver;
    /**
     * Integrator used to update velocities and poses within the simulation.
     */
    public PoseIntegrator.IPoseIntegrator PoseIntegrator;
    /**
     * Broad phase used by the simulation. Supports Intel Embree 4 accelerated ray and volume queries.
     */
    public BroadPhase BroadPhase;
    /**
     * System used to find overlapping pairs within the simulation.
     */
    public CollidableOverlapFinder BroadPhaseOverlapFinder;
    /**
     * System used to identify contacts in colliding pairs of shapes and update contact constraint data.
     */
    public NarrowPhase NarrowPhase;
    /**
     * Main memory pool used across the engine (backed by Intel oneTBB {@code tbbmalloc}).
     */
    public BufferPool BufferPool;
    /**
     * Timestepper used to update the simulation state.
     */
    public ITimestepper Timestepper;
    /**
     * Whether to use a deterministic time step when multithreading.
     */
    public boolean Deterministic;
    /**
     * Shared constraint remover used by narrow phase and sleeper.
     */
    ConstraintRemover constraintRemover;

    private Simulation() {
    }

    /**
     * Constructs a simulation supporting dynamic movement and constraints with default allocation sizes and {@link DefaultTimestepper}.
     */
    public static <TNarrowPhaseCallbacks extends INarrowPhaseCallbacks, TPoseIntegratorCallbacks extends PoseIntegrator.IPoseIntegratorCallbacks>
    Simulation Create(BufferPool bufferPool, TNarrowPhaseCallbacks narrowPhaseCallbacks,
                      TPoseIntegratorCallbacks poseIntegratorCallbacks, SolveDescription solveDescription) {
        return Create(bufferPool, narrowPhaseCallbacks, poseIntegratorCallbacks, solveDescription, null, null, null);
    }

    /**
     * Constructs a simulation supporting dynamic movement and constraints with full configuration options.
     *
     * @param bufferPool              Buffer pool used across the engine.
     * @param narrowPhaseCallbacks    Callbacks to use in the narrow phase.
     * @param poseIntegratorCallbacks Callbacks to use in the pose integrator.
     * @param solveDescription        Describes substeps and velocity iterations per substep.
     * @param timestepper             Timestepper defining update order; if null, {@link DefaultTimestepper} is used.
     * @param initialAllocationSizes  Initial allocation sizes; if null, defaults are chosen.
     * @param shapes                  Optional existing {@link Shapes} collection; if null, a new one is created.
     * @return New {@link Simulation}.
     */
    public static <TNarrowPhaseCallbacks extends INarrowPhaseCallbacks, TPoseIntegratorCallbacks extends PoseIntegrator.IPoseIntegratorCallbacks>
    Simulation Create(BufferPool bufferPool, TNarrowPhaseCallbacks narrowPhaseCallbacks,
                      TPoseIntegratorCallbacks poseIntegratorCallbacks, SolveDescription solveDescription,
                      ITimestepper timestepper, SimulationAllocationSizes initialAllocationSizes, Shapes shapes) {
        SimulationAllocationSizes sizes = initialAllocationSizes != null ? initialAllocationSizes
                : new SimulationAllocationSizes(4096, 4096, 16, 128, 16384, 256, 8);

        Simulation simulation = new Simulation();
        simulation.BufferPool = bufferPool;
        simulation.Shapes = shapes == null ? new Shapes(bufferPool, sizes.ShapesPerType) : shapes;
        simulation.BroadPhase = new BroadPhase(bufferPool, sizes.Bodies, sizes.Bodies + sizes.Statics);
        simulation.Bodies = new Bodies(bufferPool, simulation.Shapes, simulation.BroadPhase,
                sizes.Bodies, sizes.Islands, sizes.ConstraintCountPerBodyEstimate);
        simulation.Statics = new Statics(bufferPool, simulation.Shapes, simulation.Bodies, simulation.BroadPhase, sizes.Statics);

        PoseIntegrator<TPoseIntegratorCallbacks> poseIntegrator = new PoseIntegrator<>(
                simulation.Bodies, simulation.Shapes, simulation.BroadPhase, poseIntegratorCallbacks);
        simulation.PoseIntegrator = poseIntegrator;

        simulation.Solver = new Solver.SubstepSolver<>(simulation.Bodies, simulation.BufferPool, solveDescription,
                sizes.Constraints, sizes.Islands, sizes.ConstraintsPerTypeBatch, poseIntegrator);
        simulation.constraintRemover = new ConstraintRemover(simulation.BufferPool, simulation.Bodies, simulation.Solver);
        simulation.Sleeper = new IslandSleeper(simulation.Bodies, simulation.Solver, simulation.BroadPhase, simulation.constraintRemover, simulation.BufferPool);
        simulation.Awakener = new IslandAwakener(simulation.Bodies, simulation.Statics, simulation.Solver, simulation.BroadPhase, simulation.Sleeper, bufferPool);
        simulation.Statics.awakener = simulation.Awakener;
        simulation.Solver.awakener = simulation.Awakener;
        simulation.Bodies.Initialize(simulation.Solver, simulation.Awakener, simulation.Sleeper);
        simulation.SolverBatchCompressor = new BatchCompressor(simulation.Solver, simulation.Bodies);
        simulation.Timestepper = timestepper != null ? timestepper : new DefaultTimestepper();

        NarrowPhase<TNarrowPhaseCallbacks> narrowPhase = new NarrowPhase<>(simulation,
                DefaultTypes.CreateDefaultCollisionTaskRegistry(), DefaultTypes.CreateDefaultSweepTaskRegistry(),
                narrowPhaseCallbacks, sizes.Islands + 1);
        DefaultTypes.RegisterDefaults(simulation.Solver, narrowPhase);
        simulation.NarrowPhase = narrowPhase;
        simulation.Sleeper.pairCache = narrowPhase.PairCache;
        simulation.Awakener.pairCache = narrowPhase.PairCache;
        simulation.Solver.pairCache = narrowPhase.PairCache;
        simulation.BroadPhaseOverlapFinder = new CollidableOverlapFinder(narrowPhase, simulation.BroadPhase);

        poseIntegrator.Callbacks.Initialize(simulation);
        narrowPhase.Callbacks.Initialize(simulation);

        return simulation;
    }

    /**
     * Gets the simulation profiler.
     */
    public SimulationProfiler Profiler() {
        return profiler;
    }

    /**
     * Executes the sleep stage, moving candidate islands to inactive sets.
     */
    public void Sleep(IThreadDispatcher threadDispatcher) {
        profiler.Start(Sleeper);
        Sleeper.Update(threadDispatcher, Deterministic);
        profiler.End(Sleeper);
    }

    /**
     * Predicts bounding boxes of active bodies by speculatively integrating velocity. Updates sleep candidacy.
     */
    public void PredictBoundingBoxes(float dt, IThreadDispatcher threadDispatcher) {
        profiler.Start(PoseIntegrator);
        PoseIntegrator.PredictBoundingBoxes(dt, BufferPool, threadDispatcher);
        profiler.End(PoseIntegrator);
    }

    /**
     * Updates the broad phase, finds overlapping pairs, and executes the narrow phase to update contact constraints.
     */
    public void CollisionDetection(float dt, IThreadDispatcher threadDispatcher) {
        profiler.Start(BroadPhase);
        BroadPhase.Update2(threadDispatcher);
        profiler.End(BroadPhase);

        profiler.Start(BroadPhaseOverlapFinder);
        BroadPhaseOverlapFinder.DispatchOverlaps(dt, threadDispatcher);
        profiler.End(BroadPhaseOverlapFinder);

        profiler.Start(NarrowPhase);
        NarrowPhase.Flush(threadDispatcher);
        profiler.End(NarrowPhase);
    }

    /**
     * Solves all active constraints with substepping and performs post-substepping pose integration.
     */
    public void Solve(float dt, IThreadDispatcher threadDispatcher) {
        profiler.Start(Solver);
        IndexSet constrainedBodySet = Solver.PrepareConstraintIntegrationResponsibilities(threadDispatcher);
        Solver.Solve(dt, threadDispatcher);
        profiler.End(Solver);

        profiler.Start(PoseIntegrator);
        PoseIntegrator.IntegrateAfterSubstepping(constrainedBodySet, dt, Solver.SubstepCount(), threadDispatcher);
        profiler.End(PoseIntegrator);

        Solver.DisposeConstraintIntegrationResponsibilities();
    }

    /**
     * Incrementally compresses constraint batches to reduce synchronization overhead.
     */
    public void IncrementallyOptimizeDataStructures(IThreadDispatcher threadDispatcher) {
        profiler.Start(SolverBatchCompressor);
        SolverBatchCompressor.Compress(BufferPool, threadDispatcher, threadDispatcher != null && Deterministic);
        profiler.End(SolverBatchCompressor);
    }

    /**
     * Performs one timestep of the given length using the default Intel oneTBB thread dispatcher
     * (when enabled in {@link BepuEngineDefaults#USE_TBB_DEFAULT_DISPATCHER}).
     *
     * @param dt Duration of the time step (must be positive).
     */
    public void Timestep(float dt) {
        IThreadDispatcher defaultDispatcher = BepuEngineDefaults.USE_TBB_DEFAULT_DISPATCHER
                ? TbbThreadDispatcher.getDefault() : null;
        Timestep(dt, defaultDispatcher);
    }

    /**
     * Performs one timestep of the given length.
     *
     * @param dt               Duration of the time step (must be positive).
     * @param threadDispatcher Thread dispatcher to use for execution, or {@code null} for single-threaded execution.
     */
    public void Timestep(float dt, IThreadDispatcher threadDispatcher) {
        if (dt <= 0.0f) {
            throw new IllegalArgumentException("Timestep duration must be positive.");
        }
        profiler.Clear();
        profiler.Start(this);
        Timestepper.Timestep(this, dt, threadDispatcher);
        profiler.End(this);
    }

    // =========================================================================
    // Queries (ported from Simulation_Queries.cs)
    // =========================================================================

    /**
     * Looks up the pose and shape of a collidable reference (static or body).
     */
    public void GetPoseAndShape(CollidableReference reference, RigidPose[] poseOut, TypedIndex[] shapeOut) {
        if (reference.Mobility() == CollidableReference.CollidableMobility.Static) {
            int index = Statics.HandleToIndex.get(reference.StaticHandle().Value);
            Statics.Static collidable = Statics.get(index);
            poseOut[0] = collidable.Pose;
            shapeOut[0] = collidable.Shape;
        } else {
            Bodies.BodyMemoryLocation loc = Bodies.HandleToLocation.get(reference.BodyHandle().Value);
            BodySet set = Bodies.Sets[loc.SetIndex];
            poseOut[0] = set.DynamicsState.get(loc.Index).Motion.Pose;
            shapeOut[0] = set.Collidables.get(loc.Index).Shape;
        }
    }

    /**
     * Intersects a ray against the simulation (accelerated via Intel Embree 4 in {@link BroadPhase}).
     */
    public void RayCast(Vector3 origin, Vector3 direction, float maximumT, BufferPool pool, IRayHitHandler hitHandler, int id) {
        RigidPose[] poseOut = new RigidPose[1];
        TypedIndex[] shapeOut = new TypedIndex[1];
        BroadPhase.IBroadPhaseRayTester dispatcher = (collidable, rayData, maxTBox, testPool) -> {
            if (hitHandler.AllowTest(collidable)) {
                GetPoseAndShape(collidable, poseOut, shapeOut);
                IShapeRayHitHandler shapeHandler = new IShapeRayHitHandler() {
                    @Override
                    public boolean AllowTest(int childIndex) {
                        return hitHandler.AllowTest(collidable, childIndex);
                    }

                    @Override
                    public void OnRayHit(RayData ray, float[] maximumTBox, float t, Vector3 normal, int childIndex) {
                        hitHandler.OnRayHit(ray, maximumTBox, t, normal, collidable, childIndex);
                    }
                };
                Shapes.get(shapeOut[0].Type()).RayTest(shapeOut[0].Index(), poseOut[0], rayData, maxTBox, testPool, shapeHandler);
            }
        };
        BroadPhase.RayCast(origin, direction, maximumT, pool, dispatcher, id);
    }

    public void RayCast(Vector3 origin, Vector3 direction, float maximumT, IRayHitHandler hitHandler) {
        RayCast(origin, direction, maximumT, BufferPool, hitHandler, 0);
    }

    /**
     * Sweeps a convex shape against the simulation with explicit convergence parameters.
     */
    public <TShape extends IConvexShape> void Sweep(TShape shape, RigidPose pose, BodyVelocity velocity, float maximumT,
                                                    BufferPool pool, ISweepHitHandler hitHandler,
                                                    float minimumProgression, float convergenceThreshold, int maximumIterationCount) {
        float[] expansion = new float[2];
        shape.ComputeAngularExpansionData(expansion);
        Vector3 min = new Vector3();
        Vector3 max = new Vector3();
        shape.ComputeBounds(pose.Orientation, min, max);
        float angExp = BoundingBoxHelpers.GetAngularBoundsExpansion(velocity.Angular.Length(), maximumT, expansion[0], expansion[1]);
        min.X = min.X - angExp + pose.Position.X;
        min.Y = min.Y - angExp + pose.Position.Y;
        min.Z = min.Z - angExp + pose.Position.Z;
        max.X = max.X + angExp + pose.Position.X;
        max.Y = max.Y + angExp + pose.Position.Y;
        max.Z = max.Z + angExp + pose.Position.Z;

        RigidPose[] targetPoseOut = new RigidPose[1];
        TypedIndex[] targetShapeOut = new TypedIndex[1];
        int shapeType = shape.TypeId();

        BroadPhase.IBroadPhaseSweepTester dispatcher = (reference, maximumTBox) -> {
            if (!hitHandler.AllowTest(reference)) return;
            GetPoseAndShape(reference, targetPoseOut, targetShapeOut);
            SweepTaskRegistry.SweepTask task = NarrowPhase.SweepTaskRegistry.GetTask(shapeType, targetShapeOut[0].Type());
            if (task != null) {
                Object targetShapeObj = Shapes.get(targetShapeOut[0].Type()).GetShapeObject(targetShapeOut[0].Index());
                SweepTaskRegistry.ISweepFilter filter = (childA, childB) -> hitHandler.AllowTest(reference, childB);
                SweepTaskRegistry.SweepResult result = new SweepTaskRegistry.SweepResult();
                Vector3 offsetB = Vector3.subtract(targetPoseOut[0].Position, pose.Position);
                if (task.Sweep(shape, shapeType, pose.Orientation, velocity,
                        targetShapeObj, targetShapeOut[0].Type(), offsetB, targetPoseOut[0].Orientation, new BodyVelocity(),
                        maximumTBox[0], minimumProgression, convergenceThreshold, maximumIterationCount,
                        filter, Shapes, NarrowPhase.SweepTaskRegistry, pool, result)) {
                    if (result.T1 > 0.0f) {
                        Vector3 hitLoc = Vector3.add(result.HitLocation, pose.Position);
                        hitHandler.OnHit(maximumTBox, result.T1, hitLoc, result.HitNormal, reference);
                    } else {
                        hitHandler.OnHitAtZeroT(maximumTBox, reference);
                    }
                }
            }
        };
        BroadPhase.Sweep(min, max, velocity.Linear, maximumT, pool, dispatcher);
    }

    /**
     * Sweeps a convex shape against the simulation with automatic convergence parameters.
     */
    public <TShape extends IConvexShape> void Sweep(TShape shape, RigidPose pose, BodyVelocity velocity, float maximumT,
                                                    BufferPool pool, ISweepHitHandler hitHandler) {
        float[] expansion = new float[2];
        shape.ComputeAngularExpansionData(expansion);
        float maxRadius = expansion[0];
        float maxAngExp = expansion[1];
        float minRadius = maxRadius - maxAngExp;
        float sizeEstimate = Math.max(minRadius, maxRadius * 0.25f);
        float minProgDist = 0.1f * sizeEstimate;
        float convDist = 1e-5f * sizeEstimate;
        float tangentVel = Math.min(velocity.Angular.Length() * maxRadius, maxAngExp / Math.max(1e-6f, maximumT));
        float totalVel = velocity.Linear.Length() + tangentVel;
        float invVel = totalVel > 1e-12f ? (1.0f / totalVel) : 0.0f;
        Sweep(shape, pose, velocity, maximumT, pool, hitHandler, minProgDist * invVel, convDist * invVel, 25);
    }

    /**
     * Clears the simulation of every object.
     */
    public void Clear() {
        Solver.Clear();
        Bodies.Clear();
        Statics.Clear();
        Shapes.Clear();
        BroadPhase.Clear();
        NarrowPhase.Clear();
        Sleeper.Clear();
    }

    public void EnsureCapacity(SimulationAllocationSizes allocationTarget) {
        Solver.EnsureSolverCapacities(allocationTarget.Bodies, allocationTarget.Constraints);
        Solver.setMinimumCapacityPerTypeBatch(Math.max(allocationTarget.ConstraintsPerTypeBatch, Solver.MinimumCapacityPerTypeBatch()));
        Solver.EnsureTypeBatchCapacities();
        NarrowPhase.PairCache.EnsureConstraintToPairMappingCapacity(Solver, allocationTarget.Constraints);
        Bodies.EnsureCapacity(allocationTarget.Bodies);
        Bodies.MinimumConstraintCapacityPerBody = allocationTarget.ConstraintCountPerBodyEstimate;
        Bodies.EnsureConstraintListCapacities();
        Sleeper.EnsureSetsCapacity(allocationTarget.Islands + 1);
        Statics.EnsureCapacity(allocationTarget.Statics);
        Shapes.EnsureBatchCapacities(allocationTarget.ShapesPerType);
        BroadPhase.EnsureCapacity(allocationTarget.Bodies, allocationTarget.Bodies + allocationTarget.Statics);
    }

    public void Resize(SimulationAllocationSizes allocationTarget) {
        Solver.ResizeSolverCapacities(allocationTarget.Bodies, allocationTarget.Constraints);
        Solver.setMinimumCapacityPerTypeBatch(allocationTarget.ConstraintsPerTypeBatch);
        Solver.ResizeTypeBatchCapacities();
        NarrowPhase.PairCache.ResizeConstraintToPairMappingCapacity(Solver, allocationTarget.Constraints);
        Bodies.Resize(allocationTarget.Bodies);
        Bodies.MinimumConstraintCapacityPerBody = allocationTarget.ConstraintCountPerBodyEstimate;
        Bodies.ResizeConstraintListCapacities();
        Sleeper.ResizeSetsCapacity(allocationTarget.Islands + 1);
        Statics.Resize(allocationTarget.Statics);
        Shapes.ResizeBatches(allocationTarget.ShapesPerType);
        BroadPhase.Resize(allocationTarget.Bodies, allocationTarget.Bodies + allocationTarget.Statics);
    }

    /**
     * Clears the simulation and returns all pooled off-heap memory to the buffer pool.
     */
    public void Dispose() {
        Clear();
        Sleeper.Dispose();
        Solver.Dispose();
        BroadPhase.Dispose();
        NarrowPhase.Dispose();
        Bodies.Dispose();
        Statics.Dispose();
        Shapes.Dispose();
    }

    @Override
    public void close() {
        Dispose();
    }
}
