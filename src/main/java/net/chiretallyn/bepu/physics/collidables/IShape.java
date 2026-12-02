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
package net.chiretallyn.bepu.physics.collidables;

import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Defines a type usable as a shape by collidables.
 */
public interface IShape {

    /**
     * Unique type id for this shape type.
     */
    int TypeId();

    /**
     * Creates a shape batch for this type of shape.
     *
     * @param pool            Buffer pool used to create the batch.
     * @param initialCapacity Initial capacity to allocate within the batch.
     * @param shapeBatches    The set of shapes to contain this batch.
     * @return Shape batch for the shape type.
     */
    ShapeBatch CreateShapeBatch(BufferPool pool, int initialCapacity, Shapes shapeBatches);
}
