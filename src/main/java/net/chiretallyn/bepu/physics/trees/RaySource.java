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

import net.chiretallyn.bepu.utilities.memory.Buffer;

import java.lang.foreign.ValueLayout;

/**
 * Source of remapped rays provided to {@link IBatchedRayLeafTester#RayTest(int, RaySource, net.chiretallyn.bepu.utilities.memory.BufferPool)}.
 */
public final class RaySource implements IRaySource {

    private final Buffer<TreeRay> treeRays;
    private final Buffer<RayData> rays;
    private final Buffer<Short> rayPointers;
    private final int rayPointersOffset;
    private final int rayCount;

    public RaySource(Buffer<TreeRay> treeRays, Buffer<RayData> rays, Buffer<Short> rayPointers, int rayPointersOffset, int rayCount) {
        this.treeRays = treeRays;
        this.rays = rays;
        this.rayPointers = rayPointers;
        this.rayPointersOffset = rayPointersOffset;
        this.rayCount = rayCount;
    }

    /**
     * Gets the number of rays in the batch.
     */
    @Override
    public int RayCount() {
        return rayCount;
    }

    /**
     * Gets the remapped ray index inside the underlying batch buffers.
     */
    public int getRemappedIndex(int rayIndex) {
        assert rayIndex >= 0 && rayIndex < rayCount : "The ray index must be within 0 and RayCount - 1.";
        return Short.toUnsignedInt(rayPointers.Memory.get(ValueLayout.JAVA_SHORT_UNALIGNED, (long) (rayPointersOffset + rayIndex) * 2L));
    }

    /**
     * Gets a reference to the data for a ray.
     *
     * @param rayIndex Index of the ray to grab.
     * @return Returns the ray in the ray source.
     */
    @Override
    public RayData GetRay(int rayIndex) {
        return rays.get(getRemappedIndex(rayIndex));
    }

    /**
     * Writes updated ray data back into the batch buffer.
     */
    public void SetRay(int rayIndex, RayData rayData) {
        rays.set(getRemappedIndex(rayIndex), rayData);
    }

    /**
     * Gets the maximum length of the ray in units of the ray's length.
     */
    @Override
    public float GetMaximumT(int rayIndex) {
        int remapped = getRemappedIndex(rayIndex);
        return treeRays.Memory.get(ValueLayout.JAVA_FLOAT_UNALIGNED, (long) remapped * TreeRay.BYTE_SIZE + TreeRay.OFFSET_MAXIMUM_T);
    }

    /**
     * Updates the maximum length of the ray in units of the ray's length.
     * Decreasing this value will prevent the traversal from visiting more distant nodes later in the traversal.
     */
    @Override
    public void SetMaximumT(int rayIndex, float maximumT) {
        int remapped = getRemappedIndex(rayIndex);
        treeRays.Memory.set(ValueLayout.JAVA_FLOAT_UNALIGNED, (long) remapped * TreeRay.BYTE_SIZE + TreeRay.OFFSET_MAXIMUM_T, maximumT);
    }
}
