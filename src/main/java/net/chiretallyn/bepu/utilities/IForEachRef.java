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
 * Defines loop body interfaces for zero-allocation iteration callbacks ({@code IForEachRef}, {@code IForEach},
 * {@code IBreakableForEach}, {@code IBreakableForEachRef}).
 * <p>Source: {@code BepuUtilities/IForEachRef.cs}</p>
 *
 * @param <T> Type to enumerate over.
 */
@FunctionalInterface
public interface IForEachRef<T> {
    /**
     * Executes one iteration of the loop body.
     */
    void LoopBody(T i);

    /**
     * Defines a loop body function able to handle the equivalent of a foreach's body.
     */
    @FunctionalInterface
    interface IForEach<T> {
        void LoopBody(T i);
    }

    /**
     * Defines a loop body function able to handle the equivalent of a foreach's body that supports breaking early.
     */
    @FunctionalInterface
    interface IBreakableForEach<T> {
        /**
         * Executes one iteration of the loop body.
         *
         * @param i Visited element.
         * @return True if the loop should continue, false otherwise.
         */
        boolean LoopBody(T i);
    }

    /**
     * Defines a ref-parameter breakable loop body function.
     */
    @FunctionalInterface
    interface IBreakableForEachRef<T> {
        /**
         * Executes one iteration of the loop body.
         *
         * @param i Visited element.
         * @return True if the loop should continue, false otherwise.
         */
        boolean LoopBody(T i);
    }
}
