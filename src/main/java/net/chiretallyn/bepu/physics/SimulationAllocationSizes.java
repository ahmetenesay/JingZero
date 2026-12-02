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

/**
 * The common set of allocation sizes for a simulation.
 * <p>Source: {@code BepuPhysics/SimulationAllocationSizes.cs}</p>
 */
public final class SimulationAllocationSizes {
    /**
     * The number of bodies to allocate space for.
     */
    public int Bodies;
    /**
     * The number of statics to allocate space for.
     */
    public int Statics;
    /**
     * The number of inactive islands to allocate space for.
     */
    public int Islands;
    /**
     * Minimum number of shapes to allocate space for in each shape type batch.
     * Unused if a {@link net.chiretallyn.bepu.physics.collidables.Shapes} instance was directly provided to the {@link Simulation} constructor.
     */
    public int ShapesPerType;
    /**
     * The number of constraints to allocate bookkeeping space for. This does not affect actual type batch allocation sizes, only the solver-level constraint handle storage.
     */
    public int Constraints;
    /**
     * The minimum number of constraints to allocate space for in each individual type batch.
     * New type batches will be given enough memory for this number of constraints, and any compaction will not reduce the allocations below it.
     * The number of constraints can vary greatly across types - there are usually far more contacts than ragdoll constraints.
     * Per type estimates can be assigned within the Solver.TypeBatchAllocation if necessary. This value acts as a lower bound for all types.
     */
    public int ConstraintsPerTypeBatch;
    /**
     * The minimum number of constraints to allocate space for in each body's constraint list.
     * New bodies will be given enough memory for this number of constraints, and any compaction will not reduce the allocations below it.
     */
    public int ConstraintCountPerBodyEstimate;

    /**
     * Constructs an empty allocation sizes description.
     */
    public SimulationAllocationSizes() {
    }

    /**
     * Constructs a description of simulation allocations.
     *
     * @param bodies                         The number of bodies to allocate space for.
     * @param statics                        The number of statics to allocate space for.
     * @param islands                        The number of inactive islands to allocate space for.
     * @param shapesPerType                  Minimum number of shapes to allocate space for in each shape type batch.
     * @param constraints                    The number of constraints to allocate bookkeeping space for.
     * @param constraintsPerTypeBatch        The minimum number of constraints to allocate space for in each individual type batch.
     * @param constraintCountPerBodyEstimate The minimum number of constraints to allocate space for in each body's constraint list.
     */
    public SimulationAllocationSizes(int bodies, int statics, int islands, int shapesPerType, int constraints, int constraintsPerTypeBatch, int constraintCountPerBodyEstimate) {
        this.Bodies = bodies;
        this.Statics = statics;
        this.Islands = islands;
        this.ShapesPerType = shapesPerType;
        this.Constraints = constraints;
        this.ConstraintsPerTypeBatch = constraintsPerTypeBatch;
        this.ConstraintCountPerBodyEstimate = constraintCountPerBodyEstimate;
    }
}
