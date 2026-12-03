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
package net.chiretallyn.bepu.utilities;

import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.memory.TbbAllocator;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;

/**
 * Central configuration and factory for BEPUphysics v2's default 4-engine native acceleration stack in JingZero:
 * <ol>
 *   <li><b>Intel oneTBB / tbbmalloc:</b> default allocator ({@link BufferPool}) and default dispatcher ({@link TbbThreadDispatcher}).</li>
 *   <li><b>Java 25 Vector API:</b> primary SIMD backend ({@link BepuSimd}) for all {@code *Wide} kernels.</li>
 *   <li><b>Intel oneMKL:</b> default batch linear algebra, VML transcendental, and pose-integration accelerator ({@link BepuMklAccelerator}).</li>
 *   <li><b>Intel Embree 4:</b> default BVH raycast, sweep, and static mesh query accelerator ({@link BepuEmbreeAccelerator}).</li>
 * </ol>
 */
public final class BepuEngineDefaults {

    /**
     * Enables Intel oneTBB {@code tbbmalloc} as default memory backend for {@link BufferPool}.
     */
    public static volatile boolean USE_TBB_ALLOCATOR = true;

    /**
     * Enables Intel oneTBB {@link TbbThreadDispatcher} as default simulation dispatcher.
     */
    public static volatile boolean USE_TBB_DISPATCHER = true;

    /**
     * Alias for {@link #USE_TBB_DISPATCHER}.
     */
    public static volatile boolean USE_TBB_DEFAULT_DISPATCHER = true;

    /**
     * Enables Intel oneMKL batch acceleration for integration, mass tensors, and symmetric solves.
     */
    public static volatile boolean USE_MKL_ACCELERATION = true;

    /**
     * Enables Intel Embree 4 BVH acceleration for raycasts, sweeps, broadphase, and static mesh queries.
     */
    public static volatile boolean USE_EMBREE_ACCELERATION = true;

    private BepuEngineDefaults() {
    }

    /**
     * Creates the default {@link BufferPool} backed by Intel oneTBB {@code tbbmalloc}.
     */
    public static BufferPool createDefaultBufferPool() {
        return new BufferPool();
    }

    /**
     * Creates the default {@link IThreadDispatcher} backed by Intel oneTBB (with pure Java fallback if native libs are absent).
     */
    public static IThreadDispatcher createDefaultDispatcher() {
        if (USE_TBB_DISPATCHER) {
            return new TbbThreadDispatcher();
        }
        return new ThreadDispatcher(Math.max(1, Runtime.getRuntime().availableProcessors()));
    }

    /**
     * Creates the default {@link IThreadDispatcher} with an explicit worker count.
     */
    public static IThreadDispatcher createDefaultDispatcher(int workerCount) {
        if (USE_TBB_DISPATCHER) {
            return new TbbThreadDispatcher(workerCount);
        }
        return new ThreadDispatcher(workerCount);
    }

    /**
     * Returns a human-readable capability diagnostic summary of the active 4-engine stack.
     */
    public static String getEngineSummary() {
        boolean tbb = TbbAllocator.isAvailable();
        boolean mkl = false;
        try {
            mkl = MklMath.isNativeAvailable();
        } catch (Throwable ignored) {
        }
        boolean embree = false;
        try {
            embree = EmbreeWorldAccelerator.isAvailable();
        } catch (Throwable ignored) {
        }
        return String.format(
                "BepuPhysics2-Java25 [VectorAPI=%d-wide (%s), oneTBB=%s, oneMKL=%s, Embree4=%s]",
                BepuSimd.VECTOR_WIDTH,
                BepuSimd.FLOAT_SPECIES.toString(),
                tbb ? "ACTIVE" : "FALLBACK",
                mkl ? "ACTIVE" : "FALLBACK",
                embree ? "ACTIVE" : "FALLBACK");
    }
}
