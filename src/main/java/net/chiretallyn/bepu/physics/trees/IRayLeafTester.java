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

import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Callback interface invoked when a ray intersects a leaf bounding box during tree traversal.
 */
public interface IRayLeafTester {

    /**
     * Tests a ray against the leaf at {@code leafIndex}.
     *
     * @param leafIndex Index of the leaf in the tree.
     * @param rayData   Origin, direction, and identifier of the ray.
     * @param maximumT  Single-element float array containing the mutable maximum parametric ray distance.
     * @param pool      Buffer pool available for temporary allocations.
     */
    void TestLeaf(int leafIndex, RayData rayData, float[] maximumT, BufferPool pool);
}
