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

/**
 * Compile-time build flags corresponding to BEPUphysics v2 C# preprocessor directives
 * ({@code #if CHECKMATH}, {@code #if PROFILE}, {@code #if DEBUG}, {@code #if LEAKDEBUG}).
 * Because these are {@code static final boolean} constants, HotSpot C2 performs dead-code elimination
 * when disabled, ensuring zero runtime overhead.
 */
public final class BepuBuildFlags {

    /**
     * Equivalent to C# {@code #if CHECKMATH}. Enables NaN/Infinity validation checks in math routines.
     */
    public static final boolean CHECKMATH = false;

    /**
     * Equivalent to C# {@code #if PROFILE}. Enables {@code SimulationProfiler} stage timing instrumentation.
     */
    public static final boolean PROFILE = false;

    /**
     * Equivalent to C# {@code #if DEBUG}. Enables additional internal invariant assertions and pool tracking.
     */
    public static final boolean DEBUG = false;

    /**
     * Equivalent to C# {@code #if LEAKDEBUG}. Enables stack-trace allocation tracking in {@code BufferPool}.
     */
    public static final boolean LEAKDEBUG = false;

    private BepuBuildFlags() {
    }
}
