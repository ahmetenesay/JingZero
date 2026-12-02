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
package net.chiretallyn.bepu.physics.trees;

/**
 * Callback interface invoked when a swept bounding box intersects a leaf in a {@link Tree}.
 */
public interface ISweepLeafTester {

    /**
     * Tests the leaf at {@code leafIndex} against the sweep.
     *
     * @param leafIndex Index of the leaf in the tree.
     * @param maximumT  Single-element float array holding the mutable maximum sweep parameter.
     */
    void TestLeaf(int leafIndex, float[] maximumT);
}
