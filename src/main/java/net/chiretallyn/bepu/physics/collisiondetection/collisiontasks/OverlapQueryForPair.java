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
package net.chiretallyn.bepu.physics.collisiondetection.collisiontasks;

import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Local-space AABB query target for a single compound/mesh pair.
 */
public final class OverlapQueryForPair {
    /**
     * Reference to the container shape (e.g. {@code Compound}, {@code BigCompound}, {@code Mesh}).
     */
    public Object Container;
    public Vector3 Min;
    public Vector3 Max;

    public OverlapQueryForPair() {
        this.Min = new Vector3();
        this.Max = new Vector3();
    }

    public OverlapQueryForPair(Object container, Vector3 min, Vector3 max) {
        this.Container = container;
        this.Min = new Vector3(min.X, min.Y, min.Z);
        this.Max = new Vector3(max.X, max.Y, max.Z);
    }
}
