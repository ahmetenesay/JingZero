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
 * Callback interface invoked when a batch of rays intersects a leaf bounding box during batched tree traversal.
 */
public interface IBatchedRayLeafTester extends IRayLeafTester {

    /**
     * Tests a batch of rays against the leaf at {@code leafIndex}.
     *
     * @param leafIndex Index of the leaf in the tree.
     * @param rays      Batch of rays intersecting the leaf's bounding box.
     * @param pool      Buffer pool available for temporary allocations.
     */
    void RayTest(int leafIndex, RaySource rays, BufferPool pool);
}
