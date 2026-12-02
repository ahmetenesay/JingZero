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

import net.chiretallyn.bepu.physics.trees.RayData;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Wide SIMD bundle of rays for vectorized ray-vs-shape intersection tests.
 */
public final class RayWide {
    public Vector3Wide Origin;
    public Vector3Wide Direction;

    public RayWide() {
        this.Origin = new Vector3Wide();
        this.Direction = new Vector3Wide();
    }

    /**
     * Gathers a scalar ray into lane 0.
     */
    public void Gather(RayData ray) {
        GatherSlot(0, ray);
    }

    /**
     * Gathers a scalar ray into lane {@code slotIndex}.
     */
    public void GatherSlot(int slotIndex, RayData ray) {
        Vector3Wide.WriteSlot(ray.Origin, slotIndex, Origin);
        Vector3Wide.WriteSlot(ray.Direction, slotIndex, Direction);
    }
}
