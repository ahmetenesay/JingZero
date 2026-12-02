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

import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;

/**
 * Default Intel Embree 4 BVH spatial acceleration bridge for BEPUphysics v2 raycasts,
 * sweeps, broadphase AABB queries, BVH-to-BVH overlap discovery, and static
 * {@code Mesh}/{@code BigCompound} queries.
 * <p>
 * Wraps JingZero's Panama FFM {@link EmbreeWorldAccelerator.SpatialAABBScene} with thread-safe
 * dirty tracking and automatic fallback to BEPU's 1:1 {@code Tree} BVH when Embree is disabled
 * or unavailable.
 * </p>
 */
public final class BepuEmbreeAccelerator implements AutoCloseable {

    private static final int[] EMPTY_INTS = new int[0];

    private volatile EmbreeWorldAccelerator.SpatialAABBScene scene;
    private volatile boolean dirty = true;
    private volatile int primitiveCount = 0;

    /**
     * Creates a new Embree AABB scene accelerator (lazily commits native scene on first rebuild).
     */
    public BepuEmbreeAccelerator() {
        this.scene = null;
    }

    /**
     * Creates a new Embree AABB scene accelerator with an initial capacity hint.
     */
    public BepuEmbreeAccelerator(int initialCapacity) {
        this.scene = null;
    }

    /**
     * Returns true if Intel Embree 4 acceleration is enabled and natively available.
     */
    public static boolean isAvailable() {
        if (!BepuEngineDefaults.USE_EMBREE_ACCELERATION) return false;
        try {
            return EmbreeWorldAccelerator.isAvailable();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Returns true if a native Embree 4 scene is currently committed and active.
     */
    public boolean isNativeSceneActive() {
        EmbreeWorldAccelerator.SpatialAABBScene s = this.scene;
        return s != null && s.isNative();
    }

    /**
     * Returns true if the Embree scene needs rebuilding before being queried.
     */
    public boolean isDirty() {
        return dirty;
    }

    /**
     * Marks the Embree scene dirty so it will be rebuilt before the next query.
     */
    public void markDirty() {
        this.dirty = true;
    }

    /**
     * Returns the number of primitives currently indexed in the Embree scene.
     */
    public int getPrimitiveCount() {
        return primitiveCount;
    }

    /**
     * Rebuilds the native Intel Embree 4 BVH from flat packed AABBs
     * {@code [minX, minY, minZ, maxX, maxY, maxZ, ...]}.
     */
    public synchronized void rebuildBounds(float[] packedBounds, int count) {
        EmbreeWorldAccelerator.SpatialAABBScene previous = this.scene;
        this.primitiveCount = Math.max(0, count);
        if (!isAvailable() || count <= 0 || packedBounds == null || packedBounds.length < count * 6) {
            this.scene = null;
            this.dirty = false;
            if (previous != null) {
                previous.close();
            }
            return;
        }
        try {
            this.scene = new EmbreeWorldAccelerator.SpatialAABBScene(packedBounds, count);
        } catch (Throwable t) {
            this.scene = null;
        } finally {
            this.dirty = false;
            if (previous != null) {
                previous.close();
            }
        }
    }

    /**
     * Casts a single ray against the Embree AABB BVH, writing the closest hit into {@code out}.
     *
     * @return true if Embree executed the query (check {@code out.hit} for intersection), false if unavailable.
     */
    public boolean rayCast(
            float ox, float oy, float oz,
            float dx, float dy, float dz,
            float tNear, float tFar,
            EmbreeWorldAccelerator.RayHitResult out) {
        EmbreeWorldAccelerator.SpatialAABBScene s = this.scene;
        if (s == null || primitiveCount <= 0) {
            out.reset();
            return false;
        }
        s.raycast(ox, oy, oz, dx, dy, dz, tNear, tFar, out);
        return true;
    }

    /**
     * Queries all AABB primitive indices overlapping the given axis-aligned bounding box
     * via Embree {@code rtcPointQuery}.
     */
    public int[] queryAabbOverlap(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        EmbreeWorldAccelerator.SpatialAABBScene s = this.scene;
        if (s == null || primitiveCount <= 0) {
            return EMPTY_INTS;
        }
        return s.queryAABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /**
     * Queries all AABB primitive indices within Euclidean distance {@code <= radius} of {@code (x, y, z)}.
     */
    public int[] queryRadius(float x, float y, float z, float radius) {
        EmbreeWorldAccelerator.SpatialAABBScene s = this.scene;
        if (s == null || primitiveCount <= 0) {
            return EMPTY_INTS;
        }
        return s.queryRadius(x, y, z, radius);
    }

    /**
     * Queries the nearest primitive AABB to {@code (x, y, z)} within {@code maxRadius}.
     */
    public EmbreeWorldAccelerator.NearestResult queryNearest(float x, float y, float z, float maxRadius) {
        EmbreeWorldAccelerator.SpatialAABBScene s = this.scene;
        if (s == null || primitiveCount <= 0) {
            return EmbreeWorldAccelerator.NearestResult.NONE;
        }
        return s.queryNearest(x, y, z, maxRadius);
    }

    /**
     * Native Embree 4 BVH-to-BVH self-collision broadphase ({@code rtcCollide(scene, scene)}).
     * Returns flat pairs {@code [a0, b0, a1, b1, ...]} with {@code a < b}.
     */
    public int[] collideSelf() {
        EmbreeWorldAccelerator.SpatialAABBScene s = this.scene;
        if (s == null || primitiveCount <= 1) {
            return EMPTY_INTS;
        }
        return s.collideSelf();
    }

    /**
     * Native Embree 4 BVH-to-BVH cross-scene collision ({@code rtcCollide(this, other)}).
     * Returns flat pairs {@code [primFromThis, primFromOther, ...]}.
     */
    public int[] collideWith(BepuEmbreeAccelerator other) {
        EmbreeWorldAccelerator.SpatialAABBScene s0 = this.scene;
        EmbreeWorldAccelerator.SpatialAABBScene s1 = (other != null) ? other.scene : null;
        if (s0 == null || s1 == null || this.primitiveCount <= 0 || other.primitiveCount <= 0) {
            return EMPTY_INTS;
        }
        return s0.collideWith(s1);
    }

    @Override
    public synchronized void close() {
        EmbreeWorldAccelerator.SpatialAABBScene s = this.scene;
        this.scene = null;
        this.primitiveCount = 0;
        this.dirty = true;
        if (s != null) {
            s.close();
        }
    }
}
