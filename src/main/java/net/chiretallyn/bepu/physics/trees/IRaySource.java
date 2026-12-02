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
 * Interface representing a batch of rays tested against a leaf.
 */
public interface IRaySource {

    /**
     * Gets the number of rays in the batch.
     */
    int RayCount();

    /**
     * Gets the ray data at {@code rayIndex}.
     */
    RayData GetRay(int rayIndex);

    /**
     * Gets the current maximum parametric distance {@code maximumT} for the ray at {@code rayIndex}.
     */
    float GetMaximumT(int rayIndex);

    /**
     * Sets the maximum parametric distance {@code maximumT} for the ray at {@code rayIndex}.
     */
    void SetMaximumT(int rayIndex, float maximumT);
}
