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

import net.chiretallyn.embree.EmbreeLoader;
import net.chiretallyn.embree.EmbreeNative;
import net.chiretallyn.embree.types.RTCHit;
import net.chiretallyn.embree.types.RTCHit8;
import net.chiretallyn.embree.types.RTCRay;
import net.chiretallyn.embree.types.RTCRay8;
import net.chiretallyn.embree.types.RTCRayHit;
import net.chiretallyn.embree.types.RTCRayHit8;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Default Intel Embree 4 BVH spatial acceleration bridge for BEPUphysics v2 raycasts,
 * sweeps, broadphase AABB queries, BVH-to-BVH overlap discovery, and static
 * {@code Mesh}/{@code BigCompound} queries.
 * <p>
 * Combines JingZero's {@link EmbreeWorldAccelerator.SpatialAABBScene} ({@code RTC_GEOMETRY_TYPE_USER}:
 * {@code rtcCollide}, {@code rtcPointQuery}, {@code rtcIntersect1}) with direct Panama FFM
 * {@link EmbreeNative} {@link TriangleMeshScene} ({@code RTC_GEOMETRY_TYPE_TRIANGLE}, watertight
 * {@code RTC_SCENE_FLAG_ROBUST}, {@code RTC_BUILD_QUALITY_HIGH}, zero-upcall C++/SIMD
 * {@code rtcIntersect1}, {@code rtcOccluded1}, and 8-wide AVX2 packet {@code rtcIntersect8}).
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

    // =========================================================================
    // Direct Embree 4 Native Triangle Mesh Scene (RTC_GEOMETRY_TYPE_TRIANGLE)
    // Zero JVM upcalls: rtcIntersect1, rtcOccluded1, and AVX2 8-wide rtcIntersect8
    // =========================================================================

    /**
     * Native Intel Embree 4 {@code RTC_GEOMETRY_TYPE_TRIANGLE} watertight SBVH scene for BEPU {@code Mesh} shapes.
     * Supports zero-upcall C++/SIMD single-ray intersection ({@code rtcIntersect1}), early-out occlusion
     * ({@code rtcOccluded1}), and 8-wide AVX2 ray packets ({@code rtcIntersect8}), with exact Möller–Trumbore fallback.
     */
    public static final class TriangleMeshScene implements AutoCloseable {
        private static final MemorySegment SHARED_DEVICE;
        private static final boolean DIRECT_EMBREE_READY;
        private static final ThreadLocal<RayScratch> RAY_SCRATCH = ThreadLocal.withInitial(RayScratch::new);

        static {
            MemorySegment dev = MemorySegment.NULL;
            boolean ok = false;
            if (BepuEngineDefaults.USE_EMBREE_ACCELERATION) {
                try {
                    if (EmbreeLoader.isAvailable()) {
                        dev = EmbreeNative.rtcNewDevice(MemorySegment.NULL);
                        ok = !dev.equals(MemorySegment.NULL);
                    }
                } catch (Throwable ignored) {
                    dev = MemorySegment.NULL;
                    ok = false;
                }
            }
            SHARED_DEVICE = dev;
            DIRECT_EMBREE_READY = ok;
        }

        private final int triangleCount;
        private final float[] fallbackTriangles; // 9 floats per triangle (ax,ay,az,bx,by,bz,cx,cy,cz)
        private final Arena nativeArena;
        private final MemorySegment rtcScene;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        /**
         * Builds a watertight high-quality Embree 4 triangle BVH from flat triangle vertices
         * ({@code 9 * triangleCount} floats: {@code [Ax,Ay,Az, Bx,By,Bz, Cx,Cy,Cz, ...]}).
         */
        public TriangleMeshScene(float[] triangleVertices, int triangleCount) {
            this.triangleCount = Math.max(0, triangleCount);
            this.fallbackTriangles = this.triangleCount > 0
                    ? java.util.Arrays.copyOf(triangleVertices, this.triangleCount * 9)
                    : new float[0];

            Arena arena = null;
            MemorySegment sc = MemorySegment.NULL;
            if (DIRECT_EMBREE_READY && this.triangleCount > 0) {
                try {
                    arena = Arena.ofShared();
                    sc = EmbreeNative.rtcNewScene(SHARED_DEVICE);
                    EmbreeNative.rtcSetSceneFlags(sc, EmbreeNative.RTC_SCENE_FLAG_ROBUST());
                    EmbreeNative.rtcSetSceneBuildQuality(sc, EmbreeNative.RTC_BUILD_QUALITY_HIGH());

                    MemorySegment geom = EmbreeNative.rtcNewGeometry(SHARED_DEVICE, EmbreeNative.RTC_GEOMETRY_TYPE_TRIANGLE());
                    int vertexCount = this.triangleCount * 3;
                    // Embree requires 16-byte padding at end of vertex buffer for SSE/AVX loads
                    MemorySegment vBuf = arena.allocate((long) vertexCount * 12L + 16L, 64);
                    MemorySegment iBuf = arena.allocate((long) this.triangleCount * 12L + 16L, 64);
                    MemorySegment.copy(this.fallbackTriangles, 0, vBuf, ValueLayout.JAVA_FLOAT, 0, this.triangleCount * 9);
                    for (int t = 0; t < this.triangleCount; ++t) {
                        int base = t * 3;
                        iBuf.setAtIndex(ValueLayout.JAVA_INT, base, base);
                        iBuf.setAtIndex(ValueLayout.JAVA_INT, base + 1, base + 1);
                        iBuf.setAtIndex(ValueLayout.JAVA_INT, base + 2, base + 2);
                    }
                    EmbreeNative.rtcSetSharedGeometryBuffer(geom, EmbreeNative.RTC_BUFFER_TYPE_VERTEX(), 0,
                            EmbreeNative.RTC_FORMAT_FLOAT3(), vBuf, 0L, 12L, vertexCount);
                    EmbreeNative.rtcSetSharedGeometryBuffer(geom, EmbreeNative.RTC_BUFFER_TYPE_INDEX(), 0,
                            EmbreeNative.RTC_FORMAT_UINT3(), iBuf, 0L, 12L, this.triangleCount);
                    EmbreeNative.rtcCommitGeometry(geom);
                    EmbreeNative.rtcAttachGeometry(sc, geom);
                    EmbreeNative.rtcReleaseGeometry(geom);
                    EmbreeNative.rtcCommitScene(sc);
                } catch (Throwable t) {
                    if (!sc.equals(MemorySegment.NULL)) {
                        try {
                            EmbreeNative.rtcReleaseScene(sc);
                        } catch (Throwable ignored) {
                        }
                    }
                    if (arena != null) {
                        arena.close();
                    }
                    arena = null;
                    sc = MemorySegment.NULL;
                }
            }
            this.nativeArena = arena;
            this.rtcScene = sc;
        }

        public boolean isNative() {
            return !closed.get() && !rtcScene.equals(MemorySegment.NULL);
        }

        public int getTriangleCount() {
            return triangleCount;
        }

        /**
         * Single-ray closest-hit intersection against the native Embree 4 triangle mesh ({@code rtcIntersect1}).
         * Uses a zero-allocation thread-local off-heap scratchpad.
         */
        public void raycast(float ox, float oy, float oz, float dx, float dy, float dz,
                            float tNear, float tFar, EmbreeWorldAccelerator.RayHitResult out) {
            out.reset();
            if (triangleCount <= 0 || closed.get()) return;
            if (!rtcScene.equals(MemorySegment.NULL)) {
                RayScratch scratch = RAY_SCRATCH.get();
                MemorySegment rh = scratch.rayHit;
                MemorySegment ray = RTCRayHit.ray(rh);
                MemorySegment hit = RTCRayHit.hit(rh);
                RTCRay.org_x(ray, ox);
                RTCRay.org_y(ray, oy);
                RTCRay.org_z(ray, oz);
                RTCRay.tnear(ray, tNear);
                RTCRay.dir_x(ray, dx);
                RTCRay.dir_y(ray, dy);
                RTCRay.dir_z(ray, dz);
                RTCRay.time(ray, 0.0f);
                RTCRay.tfar(ray, tFar);
                RTCRay.mask(ray, -1);
                RTCRay.id(ray, 0);
                RTCRay.flags(ray, 0);
                int invalid = EmbreeNative.RTC_INVALID_GEOMETRY_ID();
                RTCHit.geomID(hit, invalid);
                RTCHit.primID(hit, invalid);
                RTCHit.instID(hit, 0L, invalid);

                EmbreeNative.rtcIntersect1(rtcScene, rh, MemorySegment.NULL);
                if (RTCHit.geomID(hit) != invalid) {
                    out.hit = true;
                    out.t = RTCRay.tfar(ray);
                    out.primIndex = RTCHit.primID(hit);
                    out.faceIndex = RTCHit.primID(hit);
                    out.ngX = RTCHit.Ng_x(hit);
                    out.ngY = RTCHit.Ng_y(hit);
                    out.ngZ = RTCHit.Ng_z(hit);
                }
                return;
            }
            raycastFallback(ox, oy, oz, dx, dy, dz, tNear, tFar, out);
        }

        /**
         * Fast early-out visibility / shadow ray test via {@code rtcOccluded1}.
         * Uses a zero-allocation thread-local off-heap scratchpad.
         *
         * @return {@code true} if ANY triangle occludes the segment {@code [tNear, tFar]}.
         */
        public boolean isOccluded(float ox, float oy, float oz, float dx, float dy, float dz, float tNear, float tFar) {
            if (triangleCount <= 0 || closed.get()) return false;
            if (!rtcScene.equals(MemorySegment.NULL)) {
                MemorySegment ray = RAY_SCRATCH.get().ray;
                RTCRay.org_x(ray, ox);
                RTCRay.org_y(ray, oy);
                RTCRay.org_z(ray, oz);
                RTCRay.tnear(ray, tNear);
                RTCRay.dir_x(ray, dx);
                RTCRay.dir_y(ray, dy);
                RTCRay.dir_z(ray, dz);
                RTCRay.time(ray, 0.0f);
                RTCRay.tfar(ray, tFar);
                RTCRay.mask(ray, -1);
                RTCRay.id(ray, 0);
                RTCRay.flags(ray, 0);
                EmbreeNative.rtcOccluded1(rtcScene, ray, MemorySegment.NULL);
                return Float.isInfinite(RTCRay.tfar(ray)) && RTCRay.tfar(ray) < 0f;
            }
            EmbreeWorldAccelerator.RayHitResult res = new EmbreeWorldAccelerator.RayHitResult();
            raycastFallback(ox, oy, oz, dx, dy, dz, tNear, tFar, res);
            return res.hit;
        }

        /**
         * Casts up to {@code count} rays in 8-wide AVX2 packets using {@code EmbreeNative.rtcIntersect8}.
         * Uses a zero-allocation thread-local off-heap scratchpad.
         * Writes {@code -1} to {@code hitPrimIds[i]} on miss, or the hit triangle index and hit distance {@code hitT[i]} on hit.
         */
        public void raycastPacket8(
                float[] ox, float[] oy, float[] oz,
                float[] dx, float[] dy, float[] dz,
                float[] tNear, float[] tFar,
                int count,
                int[] hitPrimIds, float[] hitT,
                float[] hitNx, float[] hitNy, float[] hitNz) {
            if (count <= 0) return;
            if (!closed.get() && !rtcScene.equals(MemorySegment.NULL)) {
                int invalid = EmbreeNative.RTC_INVALID_GEOMETRY_ID();
                RayScratch scratch = RAY_SCRATCH.get();
                MemorySegment valid = scratch.valid8;
                MemorySegment rh8 = scratch.rayHit8;
                MemorySegment ray8 = RTCRayHit8.ray(rh8);
                MemorySegment hit8 = RTCRayHit8.hit(rh8);
                for (int base = 0; base < count; base += 8) {
                    int n = Math.min(8, count - base);
                    for (int lane = 0; lane < 8; ++lane) {
                        if (lane < n) {
                            int idx = base + lane;
                            valid.setAtIndex(ValueLayout.JAVA_INT, lane, -1);
                            RTCRay8.org_x(ray8, lane, ox[idx]);
                            RTCRay8.org_y(ray8, lane, oy[idx]);
                            RTCRay8.org_z(ray8, lane, oz[idx]);
                            RTCRay8.tnear(ray8, lane, tNear[idx]);
                            RTCRay8.dir_x(ray8, lane, dx[idx]);
                            RTCRay8.dir_y(ray8, lane, dy[idx]);
                            RTCRay8.dir_z(ray8, lane, dz[idx]);
                            RTCRay8.time(ray8, lane, 0.0f);
                            RTCRay8.tfar(ray8, lane, tFar[idx]);
                            RTCRay8.mask(ray8, lane, -1);
                            RTCRay8.id(ray8, lane, idx);
                            RTCRay8.flags(ray8, lane, 0);
                        } else {
                            valid.setAtIndex(ValueLayout.JAVA_INT, lane, 0);
                        }
                        RTCHit8.geomID(hit8, lane, invalid);
                        RTCHit8.primID(hit8, lane, invalid);
                    }
                    EmbreeNative.rtcIntersect8(valid, rtcScene, rh8, MemorySegment.NULL);
                    for (int lane = 0; lane < n; ++lane) {
                        int idx = base + lane;
                        if (RTCHit8.geomID(hit8, lane) != invalid) {
                            hitPrimIds[idx] = RTCHit8.primID(hit8, lane);
                            hitT[idx] = RTCRay8.tfar(ray8, lane);
                            hitNx[idx] = RTCHit8.Ng_x(hit8, lane);
                            hitNy[idx] = RTCHit8.Ng_y(hit8, lane);
                            hitNz[idx] = RTCHit8.Ng_z(hit8, lane);
                        } else {
                            hitPrimIds[idx] = -1;
                            hitT[idx] = tFar[idx];
                            hitNx[idx] = 0f;
                            hitNy[idx] = 0f;
                            hitNz[idx] = 0f;
                        }
                    }
                }
                return;
            }
            EmbreeWorldAccelerator.RayHitResult res = new EmbreeWorldAccelerator.RayHitResult();
            for (int i = 0; i < count; ++i) {
                raycastFallback(ox[i], oy[i], oz[i], dx[i], dy[i], dz[i], tNear[i], tFar[i], res);
                if (res.hit) {
                    hitPrimIds[i] = res.primIndex;
                    hitT[i] = res.t;
                    hitNx[i] = res.ngX;
                    hitNy[i] = res.ngY;
                    hitNz[i] = res.ngZ;
                } else {
                    hitPrimIds[i] = -1;
                    hitT[i] = tFar[i];
                    hitNx[i] = 0f;
                    hitNy[i] = 0f;
                    hitNz[i] = 0f;
                }
            }
        }

        private void raycastFallback(float ox, float oy, float oz, float dx, float dy, float dz,
                                     float tNear, float tFar, EmbreeWorldAccelerator.RayHitResult out) {
            out.reset();
            float bestT = tFar;
            int bestIdx = -1;
            float bnx = 0f, bny = 0f, bnz = 0f;
            for (int t = 0; t < triangleCount; ++t) {
                int o = t * 9;
                float ax = fallbackTriangles[o], ay = fallbackTriangles[o + 1], az = fallbackTriangles[o + 2];
                float e1x = fallbackTriangles[o + 3] - ax, e1y = fallbackTriangles[o + 4] - ay, e1z = fallbackTriangles[o + 5] - az;
                float e2x = fallbackTriangles[o + 6] - ax, e2y = fallbackTriangles[o + 7] - ay, e2z = fallbackTriangles[o + 8] - az;
                float px = dy * e2z - dz * e2y;
                float py = dz * e2x - dx * e2z;
                float pz = dx * e2y - dy * e2x;
                float det = e1x * px + e1y * py + e1z * pz;
                if (Math.abs(det) < 1e-12f) continue;
                float invDet = 1.0f / det;
                float tx = ox - ax, ty = oy - ay, tz = oz - az;
                float u = (tx * px + ty * py + tz * pz) * invDet;
                if (u < 0f || u > 1f) continue;
                float qx = ty * e1z - tz * e1y;
                float qy = tz * e1x - tx * e1z;
                float qz = tx * e1y - ty * e1x;
                float v = (dx * qx + dy * qy + dz * qz) * invDet;
                if (v < 0f || u + v > 1f) continue;
                float dist = (e2x * qx + e2y * qy + e2z * qz) * invDet;
                if (dist >= tNear && dist <= bestT) {
                    bestT = dist;
                    bestIdx = t;
                    bnx = e1y * e2z - e1z * e2y;
                    bny = e1z * e2x - e1x * e2z;
                    bnz = e1x * e2y - e1y * e2x;
                }
            }
            if (bestIdx >= 0) {
                out.hit = true;
                out.t = bestT;
                out.primIndex = bestIdx;
                out.faceIndex = bestIdx;
                out.ngX = bnx;
                out.ngY = bny;
                out.ngZ = bnz;
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            if (!rtcScene.equals(MemorySegment.NULL)) {
                try {
                    EmbreeNative.rtcReleaseScene(rtcScene);
                } catch (Throwable ignored) {
                }
            }
            if (nativeArena != null) {
                nativeArena.close();
            }
        }

        private static final class RayScratch {
            final Arena arena = Arena.ofAuto();
            final MemorySegment rayHit = arena.allocate(Math.max(RTCRayHit.sizeof(), 128L), 64);
            final MemorySegment ray = arena.allocate(Math.max(RTCRay.sizeof(), 64L), 64);
            final MemorySegment valid8 = arena.allocate(8L * Integer.BYTES, 64);
            final MemorySegment rayHit8 = arena.allocate(Math.max(RTCRayHit8.sizeof(), 1024L), 64);
        }
    }
}
