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

import net.chiretallyn.bepu.utilities.memory.Buffer;

import java.util.Arrays;

/**
 * Describes how the solver should schedule substeps and velocity iterations.
 * <p>Source: {@code BepuPhysics/SolveDescription.cs}</p>
 */
public final class SolveDescription {

    /**
     * Default number of synchronized constraint batches to use before falling back to an alternative solving method.
     */
    public static final int DefaultFallbackBatchThreshold = 64;
    /**
     * Number of velocity iterations to use in the solver if there is no {@link #VelocityIterationScheduler} or if it returns a non-positive value for a substep.
     */
    public int VelocityIterationCount;
    /**
     * Number of substeps to execute each time the solver runs.
     */
    public int SubstepCount;
    /**
     * Number of synchronized constraint batches to use before using a fallback approach.
     */
    public int FallbackBatchThreshold;
    /**
     * Callback executed to determine how many velocity iterations should be used for a given substep.
     * If null, or if it returns a non-positive value, the {@link #VelocityIterationCount} will be used instead.
     */
    public SubstepVelocityIterationScheduler VelocityIterationScheduler;

    /**
     * Creates a solve description with the given number of velocity iterations and a single substep, with a fallback threshold of {@link #DefaultFallbackBatchThreshold}.
     *
     * @param velocityIterationCount Number of velocity iterations per substep.
     */
    public SolveDescription(int velocityIterationCount) {
        this(velocityIterationCount, 1, DefaultFallbackBatchThreshold);
    }

    /**
     * Creates a solve description with a fallback threshold of {@link #DefaultFallbackBatchThreshold}.
     *
     * @param velocityIterationCount Number of velocity iterations per substep.
     * @param substepCount           Number of substeps in the solve.
     */
    public SolveDescription(int velocityIterationCount, int substepCount) {
        this(velocityIterationCount, substepCount, DefaultFallbackBatchThreshold);
    }

    /**
     * Creates a solve description.
     *
     * @param velocityIterationCount Number of velocity iterations per substep.
     * @param substepCount           Number of substeps in the solve.
     * @param fallbackBatchThreshold Number of synchronized constraint batches to use before using a fallback approach.
     */
    public SolveDescription(int velocityIterationCount, int substepCount, int fallbackBatchThreshold) {
        this.SubstepCount = substepCount;
        this.VelocityIterationCount = velocityIterationCount;
        this.FallbackBatchThreshold = fallbackBatchThreshold;
        this.VelocityIterationScheduler = null;
        ValidateDescription();
    }

    /**
     * Creates a solve description using a velocity iteration scheduler.
     *
     * @param substepCount                   Number of substeps in the solve.
     * @param velocityIterationScheduler     Callback to determine iterations per substep.
     * @param fallbackVelocityIterationCount Number of velocity iterations per substep for any substep that is not given a positive number of velocity iterations by the scheduler.
     * @param fallbackBatchThreshold         Number of synchronized constraint batches to use before using a fallback approach.
     */
    public SolveDescription(int substepCount, SubstepVelocityIterationScheduler velocityIterationScheduler, int fallbackVelocityIterationCount, int fallbackBatchThreshold) {
        this.SubstepCount = substepCount;
        this.VelocityIterationCount = fallbackVelocityIterationCount;
        this.FallbackBatchThreshold = fallbackBatchThreshold;
        this.VelocityIterationScheduler = velocityIterationScheduler;
        ValidateDescription();
    }

    /**
     * Creates a solve description using a velocity iteration scheduler with default fallback counts.
     *
     * @param substepCount               Number of substeps in the solve.
     * @param velocityIterationScheduler Callback to determine iterations per substep.
     */
    public SolveDescription(int substepCount, SubstepVelocityIterationScheduler velocityIterationScheduler) {
        this(substepCount, velocityIterationScheduler, 1, DefaultFallbackBatchThreshold);
    }

    /**
     * Creates a solve description from a per-substep array of velocity iteration counts.
     *
     * @param substepVelocityIterations      Number of velocity iterations to use in each substep. Number of substeps will be determined by the length of the array.
     * @param fallbackVelocityIterationCount Number of velocity iterations per substep for any substep that is not given a positive number of velocity iterations by the scheduler.
     * @param fallbackBatchThreshold         Number of synchronized constraint batches to use before using a fallback approach.
     */
    public SolveDescription(int[] substepVelocityIterations, int fallbackVelocityIterationCount, int fallbackBatchThreshold) {
        this.SubstepCount = substepVelocityIterations.length;
        this.VelocityIterationCount = fallbackVelocityIterationCount;
        this.FallbackBatchThreshold = fallbackBatchThreshold;
        int[] copy = Arrays.copyOf(substepVelocityIterations, substepVelocityIterations.length);
        this.VelocityIterationScheduler = substepIndex -> copy[substepIndex];
        ValidateDescription();
    }

    /**
     * Creates a solve description from a per-substep array of velocity iteration counts with default fallback settings.
     *
     * @param substepVelocityIterations Number of velocity iterations to use in each substep.
     */
    public SolveDescription(int[] substepVelocityIterations) {
        this(substepVelocityIterations, 1, DefaultFallbackBatchThreshold);
    }

    /**
     * Creates a solve description from a per-substep buffer of velocity iteration counts.
     *
     * @param substepVelocityIterations      Buffer of velocity iterations per substep.
     * @param fallbackVelocityIterationCount Fallback velocity iteration count.
     * @param fallbackBatchThreshold         Fallback batch threshold.
     */
    public SolveDescription(Buffer<Integer> substepVelocityIterations, int fallbackVelocityIterationCount, int fallbackBatchThreshold) {
        int len = substepVelocityIterations.Length();
        int[] copy = new int[len];
        for (int i = 0; i < len; ++i) {
            copy[i] = substepVelocityIterations.get(i);
        }
        this.SubstepCount = len;
        this.VelocityIterationCount = fallbackVelocityIterationCount;
        this.FallbackBatchThreshold = fallbackBatchThreshold;
        this.VelocityIterationScheduler = substepIndex -> copy[substepIndex];
        ValidateDescription();
    }

    void ValidateDescription() {
        if (SubstepCount < 1) {
            throw new IllegalArgumentException("Substep count must be positive.");
        }
        if (VelocityIterationCount < 1) {
            throw new IllegalArgumentException("Velocity iteration count must be positive.");
        }
        if (FallbackBatchThreshold < 1) {
            throw new IllegalArgumentException("Fallback batch threshold must be positive.");
        }
    }

    /**
     * Creates a copy of this solve description.
     */
    public SolveDescription copy() {
        return new SolveDescription(SubstepCount, VelocityIterationScheduler, VelocityIterationCount, FallbackBatchThreshold);
    }

    /**
     * Callback executed to determine how many velocity iterations should be used for a given substep.
     */
    @FunctionalInterface
    public interface SubstepVelocityIterationScheduler {
        /**
         * Determines the number of velocity iterations to use for a given substep.
         *
         * @param substepIndex Index of the substep to schedule velocity iterations for.
         * @return Number of velocity iterations to use for the substep. If nonpositive, {@link SolveDescription#VelocityIterationCount} will be used for the substep instead.
         */
        int schedule(int substepIndex);
    }
}
