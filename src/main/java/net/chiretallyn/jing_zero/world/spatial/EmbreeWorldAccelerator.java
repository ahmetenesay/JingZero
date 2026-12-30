package net.chiretallyn.jing_zero.world.spatial;

import net.chiretallyn.embree.EmbreeLoader;
import net.chiretallyn.embree.EmbreeNative;
import net.chiretallyn.embree.callbacks.RTCBoundsFunction;
import net.chiretallyn.embree.callbacks.RTCCollideFunc;
import net.chiretallyn.embree.callbacks.RTCErrorFunction;
import net.chiretallyn.embree.callbacks.RTCPointQueryFunction;
import net.chiretallyn.embree.types.RTCBounds;
import net.chiretallyn.embree.types.RTCBoundsFunctionArguments;
import net.chiretallyn.embree.types.RTCCollision;
import net.chiretallyn.embree.types.RTCGrid;
import net.chiretallyn.embree.types.RTCHit;
import net.chiretallyn.embree.types.RTCHit16;
import net.chiretallyn.embree.types.RTCHit8;
import net.chiretallyn.embree.types.RTCIntersectArguments;
import net.chiretallyn.embree.types.RTCIntersectFunctionN;
import net.chiretallyn.embree.types.RTCIntersectFunctionNArguments;
import net.chiretallyn.embree.types.RTCOccludedFunctionN;
import net.chiretallyn.embree.types.RTCOccludedFunctionNArguments;
import net.chiretallyn.embree.types.RTCPointQuery;
import net.chiretallyn.embree.types.RTCPointQueryContext;
import net.chiretallyn.embree.types.RTCPointQueryFunctionArguments;
import net.chiretallyn.embree.types.RTCRay;
import net.chiretallyn.embree.types.RTCRay16;
import net.chiretallyn.embree.types.RTCRay8;
import net.chiretallyn.embree.types.RTCRayHit;
import net.chiretallyn.embree.types.RTCRayHit16;
import net.chiretallyn.embree.types.RTCRayHit8;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.world.WorldEngineCoordinator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Intel Embree 4 World Spatial &amp; Ray-Tracing Acceleration Engine (100% Panama FFM).
 * <p>
 * Exploits BOTH Embree 4's native SIMD ray traversal AND its non-ray-tracing BVH spatial superpowers:
 * <ul>
 *   <li><b>{@link VoxelRayScene} ({@code RTC_GEOMETRY_TYPE_QUAD}):</b> Pure C++/SIMD ray-quad traversal
 *       with zero JVM upcalls per ray. Supports single-ray ({@code rtcIntersect1}/{@code rtcOccluded1}),
 *       8-wide AVX2 packets ({@code rtcIntersect8}/{@code rtcOccluded8}), and 16-wide AVX-512 packets
 *       ({@code rtcIntersect16}/{@code rtcOccluded16}) for {@code BlockGetter.clip}, {@code hasLineOfSight},
 *       {@code Explosion.getSeenPercent}, explosion blast rays, and sky-light column occlusion.</li>
 *   <li><b>{@link SpatialAABBScene} ({@code RTC_GEOMETRY_TYPE_USER}):</b> Non-ray-tracing Embree 4 BVH engine
 *       storing entity/POI/light/collider AABBs in 64-byte aligned {@code tbbmalloc} segments:
 *       <ul>
 *         <li>{@code rtcCollide}: $O(N \log N)$ BVH-to-BVH broadphase collision pair discovery (Entity-vs-Entity &amp; Entity-vs-Block).</li>
 *         <li>{@code rtcPointQuery}: $O(\log N)$ nearest-neighbor (with dynamic radius-shrinking BVH pruning), spherical radius, and AABB overlap queries.</li>
 *         <li>{@code rtcIntersect1}/{@code rtcOccluded1}: Exact ray-vs-AABB picking for projectiles and entity targeting.</li>
 *       </ul>
 *   </li>
 * </ul>
 */
public final class EmbreeWorldAccelerator {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-EmbreeWorld");

    private static final Arena CALLBACK_ARENA = Arena.global();
    private static final AtomicLong REQUEST_ID_GEN = new AtomicLong(1L);

    private static final ConcurrentHashMap<Long, PointQueryState> POINT_QUERY_REGISTRY = new ConcurrentHashMap<>(256);
    private static final ConcurrentHashMap<Long, CollisionState> COLLIDE_REGISTRY = new ConcurrentHashMap<>(128);

    private static final MemorySegment DEVICE;
    private static final boolean AVAILABLE;
    private static final boolean NATIVE_RAY4;
    private static final boolean NATIVE_RAY8;
    private static final boolean NATIVE_RAY16;
    private static final long EMBREE_VERSION;

    private static final MemorySegment ERROR_STUB;
    private static final MemorySegment USER_BOUNDS_STUB;
    private static final MemorySegment USER_POINT_QUERY_STUB;
    private static final MemorySegment USER_INTERSECT_STUB;
    private static final MemorySegment USER_OCCLUDED_STUB;
    private static final MemorySegment COLLIDE_STUB;

    // Thread-local 64-byte aligned scratchpad for zero-allocation ray / point query structs
    private static final class EmbreeScratch {
        final Arena arena = net.chiretallyn.jing_zero.memory.JZMemoryEngine.createManagedThreadScratchArena();
        final MemorySegment rayHit1 = arena.allocate(Math.max(RTCRayHit.sizeof(), 128L), 64);
        final MemorySegment ray1 = arena.allocate(Math.max(RTCRay.sizeof(), 64L), 64);
        final MemorySegment rayHit8 = arena.allocate(Math.max(RTCRayHit8.sizeof(), 1024L), 64);
        final MemorySegment ray8 = arena.allocate(Math.max(RTCRay8.sizeof(), 512L), 64);
        final MemorySegment valid8 = arena.allocate(8L * Integer.BYTES, 64);
        final MemorySegment rayHit16 = arena.allocate(Math.max(RTCRayHit16.sizeof(), 2048L), 64);
        final MemorySegment ray16 = arena.allocate(Math.max(RTCRay16.sizeof(), 1024L), 64);
        final MemorySegment valid16 = arena.allocate(16L * Integer.BYTES, 64);
        final MemorySegment pointQuery = arena.allocate(Math.max(RTCPointQuery.sizeof(), 64L), 64);
        final MemorySegment pointQueryCtx = arena.allocate(Math.max(RTCPointQueryContext.sizeof(), 256L), 64);
        final MemorySegment intersectArgsCoherent = arena.allocate(Math.max(RTCIntersectArguments.sizeof(), 64L), 64);
        final MemorySegment intersectArgsIncoherent = arena.allocate(Math.max(RTCIntersectArguments.sizeof(), 64L), 64);

        EmbreeScratch() {
            intersectArgsCoherent.fill((byte) 0);
            RTCIntersectArguments.flags(intersectArgsCoherent, EmbreeNative.RTC_RAY_QUERY_FLAG_COHERENT());
            RTCIntersectArguments.feature_mask(intersectArgsCoherent, EmbreeNative.RTC_FEATURE_FLAG_QUAD());

            intersectArgsIncoherent.fill((byte) 0);
            RTCIntersectArguments.flags(intersectArgsIncoherent, EmbreeNative.RTC_RAY_QUERY_FLAG_INCOHERENT());
            RTCIntersectArguments.feature_mask(intersectArgsIncoherent, EmbreeNative.RTC_FEATURE_FLAG_QUAD());
        }
    }

    private static final ThreadLocal<EmbreeScratch> SCRATCH = ThreadLocal.withInitial(EmbreeScratch::new);

    static {
        MemorySegment dev = MemorySegment.NULL;
        boolean ok = false;
        boolean r4 = false, r8 = false, r16 = false;
        long ver = 0L;

        MemorySegment errStub = MemorySegment.NULL;
        MemorySegment boundsStub = MemorySegment.NULL;
        MemorySegment pqStub = MemorySegment.NULL;
        MemorySegment isectStub = MemorySegment.NULL;
        MemorySegment occlStub = MemorySegment.NULL;
        MemorySegment colStub = MemorySegment.NULL;

        try {
            // EmbreeLoader.ensureLoaded() already ensures Embree's built-in TBB dependency is loaded.
            EmbreeLoader.ensureLoaded();

            if (EmbreeLoader.isLoaded()) {
                errStub = RTCErrorFunction.allocate((userPtr, code, str) -> {
                    String msg = "";
                    if (str != null && !str.equals(MemorySegment.NULL)) {
                        try {
                            msg = str.reinterpret(1024L).getString(0L);
                        } catch (Throwable ignored) {
                        }
                    }
                    LOGGER.warn("[Embree4] Device error code={}: {}", code, msg);
                }, CALLBACK_ARENA);

                // Thread-safe, zero-allocation bounds callback reading [minX,minY,minZ,maxX,maxY,maxZ] directly from native pointer
                boundsStub = RTCBoundsFunction.allocate(argsPtr -> {
                    MemorySegment args = argsPtr.reinterpret(RTCBoundsFunctionArguments.sizeof());
                    MemorySegment dataPtr = RTCBoundsFunctionArguments.geometryUserPtr(args);
                    int primID = RTCBoundsFunctionArguments.primID(args);
                    MemorySegment out = RTCBoundsFunctionArguments.bounds_o(args).reinterpret(RTCBounds.sizeof());
                    MemorySegment box = MemorySegment.ofAddress(dataPtr.address() + (long) primID * 24L).reinterpret(24L);
                    RTCBounds.lower_x(out, box.get(ValueLayout.JAVA_FLOAT, 0L));
                    RTCBounds.lower_y(out, box.get(ValueLayout.JAVA_FLOAT, 4L));
                    RTCBounds.lower_z(out, box.get(ValueLayout.JAVA_FLOAT, 8L));
                    RTCBounds.upper_x(out, box.get(ValueLayout.JAVA_FLOAT, 12L));
                    RTCBounds.upper_y(out, box.get(ValueLayout.JAVA_FLOAT, 16L));
                    RTCBounds.upper_z(out, box.get(ValueLayout.JAVA_FLOAT, 20L));
                }, CALLBACK_ARENA);

                // Point-query callback for nearest-neighbor (dynamic BVH pruning), radius, and AABB overlap queries
                pqStub = RTCPointQueryFunction.allocate(argsPtr -> {
                    MemorySegment args = argsPtr.reinterpret(RTCPointQueryFunctionArguments.sizeof());
                    long reqId = RTCPointQueryFunctionArguments.userPtr(args).address();
                    PointQueryState state = POINT_QUERY_REGISTRY.get(reqId);
                    if (state == null) return false;

                    int primID = RTCPointQueryFunctionArguments.primID(args);
                    int base = primID * 6;
                    float[] b = state.bounds;
                    if (base < 0 || base + 5 >= b.length) return false;

                    float minX = b[base];
                    float minY = b[base + 1];
                    float minZ = b[base + 2];
                    float maxX = b[base + 3];
                    float maxY = b[base + 4];
                    float maxZ = b[base + 5];

                    if (state.mode == PointQueryMode.AABB) {
                        if (minX <= state.qMaxX && maxX >= state.qMinX
                                && minY <= state.qMaxY && maxY >= state.qMinY
                                && minZ <= state.qMaxZ && maxZ >= state.qMinZ) {
                            state.results.add(primID);
                        }
                        return false;
                    }

                    MemorySegment query = RTCPointQueryFunctionArguments.query(args).reinterpret(RTCPointQuery.sizeof());
                    float qx = RTCPointQuery.x(query);
                    float qy = RTCPointQuery.y(query);
                    float qz = RTCPointQuery.z(query);
                    float distSq = arvoDistSq(qx, qy, qz, minX, minY, minZ, maxX, maxY, maxZ);

                    if (state.mode == PointQueryMode.RADIUS) {
                        if (distSq <= state.radiusSq) {
                            state.results.add(primID);
                        }
                        return false;
                    }

                    // NEAREST mode: shrink query radius dynamically so Embree prunes distant BVH subtrees!
                    if (distSq < state.bestDistSq || (distSq == state.bestDistSq && state.bestPrimId < 0)) {
                        state.bestDistSq = distSq;
                        state.bestPrimId = primID;
                        RTCPointQuery.radius(query, (float) Math.sqrt(distSq));
                        return true;
                    }
                    return false;
                }, CALLBACK_ARENA);

                // Ray-AABB Kay-Kajiya slab intersector for RTC_GEOMETRY_TYPE_USER (supports N=1,4,8,16 SoA packets)
                isectStub = RTCIntersectFunctionN.allocate(argsPtr -> {
                    MemorySegment args = argsPtr.reinterpret(RTCIntersectFunctionNArguments.sizeof());
                    int N = RTCIntersectFunctionNArguments.N(args);
                    if (N <= 0) return;
                    int primID = RTCIntersectFunctionNArguments.primID(args);
                    int geomID = RTCIntersectFunctionNArguments.geomID(args);
                    MemorySegment valid = RTCIntersectFunctionNArguments.valid(args).reinterpret((long) N * Integer.BYTES);
                    MemorySegment dataPtr = RTCIntersectFunctionNArguments.geometryUserPtr(args);
                    MemorySegment box = MemorySegment.ofAddress(dataPtr.address() + (long) primID * 24L).reinterpret(24L);
                    float minX = box.get(ValueLayout.JAVA_FLOAT, 0L);
                    float minY = box.get(ValueLayout.JAVA_FLOAT, 4L);
                    float minZ = box.get(ValueLayout.JAVA_FLOAT, 8L);
                    float maxX = box.get(ValueLayout.JAVA_FLOAT, 12L);
                    float maxY = box.get(ValueLayout.JAVA_FLOAT, 16L);
                    float maxZ = box.get(ValueLayout.JAVA_FLOAT, 20L);

                    // RTCRayHitN has 12 ray fields + >=9 hit fields, each of length N floats/ints
                    long strideBytes = (long) N * 4L;
                    MemorySegment rh = RTCIntersectFunctionNArguments.rayhit(args).reinterpret(22L * strideBytes);

                    for (int lane = 0; lane < N; lane++) {
                        if (valid.getAtIndex(ValueLayout.JAVA_INT, lane) == 0) continue;
                        long laneOff = (long) lane * 4L;
                        float ox = rh.get(ValueLayout.JAVA_FLOAT, laneOff);
                        float oy = rh.get(ValueLayout.JAVA_FLOAT, strideBytes + laneOff);
                        float oz = rh.get(ValueLayout.JAVA_FLOAT, 2L * strideBytes + laneOff);
                        float tNear = rh.get(ValueLayout.JAVA_FLOAT, 3L * strideBytes + laneOff);
                        float dx = rh.get(ValueLayout.JAVA_FLOAT, 4L * strideBytes + laneOff);
                        float dy = rh.get(ValueLayout.JAVA_FLOAT, 5L * strideBytes + laneOff);
                        float dz = rh.get(ValueLayout.JAVA_FLOAT, 6L * strideBytes + laneOff);
                        float tFar = rh.get(ValueLayout.JAVA_FLOAT, 8L * strideBytes + laneOff);

                        float tMin = tNear;
                        float tMax = tFar;
                        int hitAxis = 0;
                        float hitSign = -1.0F;

                        // X slab
                        if (Math.abs(dx) < 1e-12F) {
                            if (ox < minX || ox > maxX) continue;
                        } else {
                            float inv = 1.0F / dx;
                            float t0 = (minX - ox) * inv;
                            float t1 = (maxX - ox) * inv;
                            float s = -1.0F;
                            if (t0 > t1) { float tmp = t0; t0 = t1; t1 = tmp; s = 1.0F; }
                            if (t0 > tMin) { tMin = t0; hitAxis = 0; hitSign = s; }
                            if (t1 < tMax) tMax = t1;
                            if (tMin > tMax) continue;
                        }
                        // Y slab
                        if (Math.abs(dy) < 1e-12F) {
                            if (oy < minY || oy > maxY) continue;
                        } else {
                            float inv = 1.0F / dy;
                            float t0 = (minY - oy) * inv;
                            float t1 = (maxY - oy) * inv;
                            float s = -1.0F;
                            if (t0 > t1) { float tmp = t0; t0 = t1; t1 = tmp; s = 1.0F; }
                            if (t0 > tMin) { tMin = t0; hitAxis = 1; hitSign = s; }
                            if (t1 < tMax) tMax = t1;
                            if (tMin > tMax) continue;
                        }
                        // Z slab
                        if (Math.abs(dz) < 1e-12F) {
                            if (oz < minZ || oz > maxZ) continue;
                        } else {
                            float inv = 1.0F / dz;
                            float t0 = (minZ - oz) * inv;
                            float t1 = (maxZ - oz) * inv;
                            float s = -1.0F;
                            if (t0 > t1) { float tmp = t0; t0 = t1; t1 = tmp; s = 1.0F; }
                            if (t0 > tMin) { tMin = t0; hitAxis = 2; hitSign = s; }
                            if (t1 < tMax) tMax = t1;
                            if (tMin > tMax) continue;
                        }

                        if (tMin >= tNear && tMin <= tFar) {
                            rh.set(ValueLayout.JAVA_FLOAT, 8L * strideBytes + laneOff, tMin);
                            rh.set(ValueLayout.JAVA_FLOAT, 12L * strideBytes + laneOff, hitAxis == 0 ? hitSign : 0.0F);
                            rh.set(ValueLayout.JAVA_FLOAT, 13L * strideBytes + laneOff, hitAxis == 1 ? hitSign : 0.0F);
                            rh.set(ValueLayout.JAVA_FLOAT, 14L * strideBytes + laneOff, hitAxis == 2 ? hitSign : 0.0F);
                            rh.set(ValueLayout.JAVA_FLOAT, 15L * strideBytes + laneOff, 0.0F);
                            rh.set(ValueLayout.JAVA_FLOAT, 16L * strideBytes + laneOff, 0.0F);
                            rh.set(ValueLayout.JAVA_INT, 17L * strideBytes + laneOff, primID);
                            rh.set(ValueLayout.JAVA_INT, 18L * strideBytes + laneOff, geomID);
                        }
                    }
                }, CALLBACK_ARENA);

                // Ray-AABB occlusion callback for RTC_GEOMETRY_TYPE_USER
                occlStub = RTCOccludedFunctionN.allocate(argsPtr -> {
                    MemorySegment args = argsPtr.reinterpret(RTCOccludedFunctionNArguments.sizeof());
                    int N = RTCOccludedFunctionNArguments.N(args);
                    if (N <= 0) return;
                    int primID = RTCOccludedFunctionNArguments.primID(args);
                    MemorySegment valid = RTCOccludedFunctionNArguments.valid(args).reinterpret((long) N * Integer.BYTES);
                    MemorySegment dataPtr = RTCOccludedFunctionNArguments.geometryUserPtr(args);
                    MemorySegment box = MemorySegment.ofAddress(dataPtr.address() + (long) primID * 24L).reinterpret(24L);
                    float minX = box.get(ValueLayout.JAVA_FLOAT, 0L);
                    float minY = box.get(ValueLayout.JAVA_FLOAT, 4L);
                    float minZ = box.get(ValueLayout.JAVA_FLOAT, 8L);
                    float maxX = box.get(ValueLayout.JAVA_FLOAT, 12L);
                    float maxY = box.get(ValueLayout.JAVA_FLOAT, 16L);
                    float maxZ = box.get(ValueLayout.JAVA_FLOAT, 20L);

                    long strideBytes = (long) N * 4L;
                    MemorySegment r = RTCOccludedFunctionNArguments.ray(args).reinterpret(12L * strideBytes);
                    for (int lane = 0; lane < N; lane++) {
                        if (valid.getAtIndex(ValueLayout.JAVA_INT, lane) == 0) continue;
                        long laneOff = (long) lane * 4L;
                        float ox = r.get(ValueLayout.JAVA_FLOAT, laneOff);
                        float oy = r.get(ValueLayout.JAVA_FLOAT, strideBytes + laneOff);
                        float oz = r.get(ValueLayout.JAVA_FLOAT, 2L * strideBytes + laneOff);
                        float tNear = r.get(ValueLayout.JAVA_FLOAT, 3L * strideBytes + laneOff);
                        float dx = r.get(ValueLayout.JAVA_FLOAT, 4L * strideBytes + laneOff);
                        float dy = r.get(ValueLayout.JAVA_FLOAT, 5L * strideBytes + laneOff);
                        float dz = r.get(ValueLayout.JAVA_FLOAT, 6L * strideBytes + laneOff);
                        float tFar = r.get(ValueLayout.JAVA_FLOAT, 8L * strideBytes + laneOff);

                        if (rayIntersectsAABB(ox, oy, oz, dx, dy, dz, tNear, tFar, minX, minY, minZ, maxX, maxY, maxZ)) {
                            r.set(ValueLayout.JAVA_FLOAT, 8L * strideBytes + laneOff, Float.NEGATIVE_INFINITY);
                        }
                    }
                }, CALLBACK_ARENA);

                // Thread-safe BVH-to-BVH collision collector callback for rtcCollide
                colStub = RTCCollideFunc.allocate((userPtr, collisionsPtr, numCollisions) -> {
                    if (numCollisions <= 0) return;
                    long reqId = userPtr.address();
                    CollisionState state = COLLIDE_REGISTRY.get(reqId);
                    if (state == null) return;

                    MemorySegment cols = collisionsPtr.reinterpret((long) numCollisions * RTCCollision.sizeof());
                    float[] b0 = state.bounds0;
                    float[] b1 = state.bounds1;
                    boolean self = state.selfCollide;

                    // Collect locally then merge once under lock to minimize contention across TBB worker threads
                    int[] localPairs = new int[numCollisions * 2];
                    int localCount = 0;
                    for (int i = 0; i < numCollisions; i++) {
                        MemorySegment c = RTCCollision.asSlice(cols, i);
                        int p0 = RTCCollision.primID0(c);
                        int p1 = RTCCollision.primID1(c);
                        if (self && p0 >= p1) continue;
                        int off0 = p0 * 6;
                        int off1 = p1 * 6;
                        if (b0[off0] <= b1[off1 + 3] && b0[off0 + 3] >= b1[off1]
                                && b0[off0 + 1] <= b1[off1 + 4] && b0[off0 + 4] >= b1[off1 + 1]
                                && b0[off0 + 2] <= b1[off1 + 5] && b0[off0 + 5] >= b1[off1 + 2]) {
                            localPairs[localCount++] = p0;
                            localPairs[localCount++] = p1;
                        }
                    }
                    if (localCount > 0) {
                        state.addPairs(localPairs, localCount);
                    }
                }, CALLBACK_ARENA);

                dev = EmbreeNative.rtcNewDevice(MemorySegment.NULL);
                if (dev != null && !dev.equals(MemorySegment.NULL)) {
                    EmbreeNative.rtcSetDeviceErrorFunction(dev, errStub, MemorySegment.NULL);
                    ver = EmbreeNative.rtcGetDeviceProperty(dev, EmbreeNative.RTC_DEVICE_PROPERTY_VERSION());
                    r4 = EmbreeNative.rtcGetDeviceProperty(dev, EmbreeNative.RTC_DEVICE_PROPERTY_NATIVE_RAY4_SUPPORTED()) != 0L;
                    r8 = EmbreeNative.rtcGetDeviceProperty(dev, EmbreeNative.RTC_DEVICE_PROPERTY_NATIVE_RAY8_SUPPORTED()) != 0L;
                    r16 = EmbreeNative.rtcGetDeviceProperty(dev, EmbreeNative.RTC_DEVICE_PROPERTY_NATIVE_RAY16_SUPPORTED()) != 0L;
                    ok = true;
                    LOGGER.info("[EmbreeWorldAccelerator] Intel Embree {} Device Online | Native SIMD Packets: Ray4={}, Ray8={}, Ray16={}",
                            ver, r4, r8, r16);
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[EmbreeWorldAccelerator] Embree 4 initialization failed, using Java fallback: {}", t.getMessage());
            ok = false;
        }

        DEVICE = dev;
        AVAILABLE = ok;
        NATIVE_RAY4 = r4;
        NATIVE_RAY8 = r8;
        NATIVE_RAY16 = r16;
        EMBREE_VERSION = ver;

        ERROR_STUB = errStub;
        USER_BOUNDS_STUB = boundsStub;
        USER_POINT_QUERY_STUB = pqStub;
        USER_INTERSECT_STUB = isectStub;
        USER_OCCLUDED_STUB = occlStub;
        COLLIDE_STUB = colStub;
    }

    private EmbreeWorldAccelerator() {}

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    public static long getEmbreeVersion() {
        return EMBREE_VERSION;
    }

    public static boolean isNativeRay8Supported() {
        return NATIVE_RAY8;
    }

    public static boolean isNativeRay16Supported() {
        return NATIVE_RAY16;
    }

    public static String getCapabilitySummary() {
        if (!AVAILABLE) return "Unavailable (Java Fallback)";
        String isa = NATIVE_RAY16 ? "AVX-512 (16-wide)" : (NATIVE_RAY8 ? "AVX2 (8-wide)" : (NATIVE_RAY4 ? "SSE4.2 (4-wide)" : "Scalar"));
        return "Embree " + EMBREE_VERSION + " [" + isa + " | BVH Ray+PointQuery+Collide]";
    }

    // =========================================================================
    // RESULT & STATE TYPES
    // =========================================================================

    private static void initRayHit1(
            MemorySegment ray, MemorySegment hit,
            float ox, float oy, float oz,
            float dx, float dy, float dz,
            float tNear, float tFar) {
        RTCRay.org_x(ray, ox);
        RTCRay.org_y(ray, oy);
        RTCRay.org_z(ray, oz);
        RTCRay.tnear(ray, tNear);
        RTCRay.dir_x(ray, dx);
        RTCRay.dir_y(ray, dy);
        RTCRay.dir_z(ray, dz);
        RTCRay.time(ray, 0.0F);
        RTCRay.tfar(ray, tFar);
        RTCRay.mask(ray, -1);
        RTCRay.id(ray, 0);
        RTCRay.flags(ray, 0);
        int invalid = EmbreeNative.RTC_INVALID_GEOMETRY_ID();
        RTCHit.geomID(hit, invalid);
        RTCHit.primID(hit, invalid);
        RTCHit.instID(hit, 0L, invalid);
    }

    public record NearestResult(int primIndex, float distanceSq) {
        public static final NearestResult NONE = new NearestResult(-1, Float.POSITIVE_INFINITY);
        public boolean found() { return primIndex >= 0; }
    }

    private enum PointQueryMode { NEAREST, RADIUS, AABB }

    private static final class PointQueryState {
        final PointQueryMode mode;
        final float[] bounds;
        final float radiusSq;
        final float qMinX, qMinY, qMinZ, qMaxX, qMaxY, qMaxZ;
        int bestPrimId = -1;
        float bestDistSq;
        final IntList results;

        PointQueryState(float[] bounds, float maxRadius) {
            this.mode = PointQueryMode.NEAREST;
            this.bounds = bounds;
            this.radiusSq = maxRadius * maxRadius;
            this.bestDistSq = this.radiusSq;
            this.qMinX = this.qMinY = this.qMinZ = this.qMaxX = this.qMaxY = this.qMaxZ = 0.0F;
            this.results = null;
        }

        PointQueryState(float[] bounds, float radius, boolean isRadiusMode) {
            this.mode = PointQueryMode.RADIUS;
            this.bounds = bounds;
            this.radiusSq = radius * radius;
            this.bestDistSq = this.radiusSq;
            this.qMinX = this.qMinY = this.qMinZ = this.qMaxX = this.qMaxY = this.qMaxZ = 0.0F;
            this.results = new IntList(32);
        }

        PointQueryState(float[] bounds, float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
            this.mode = PointQueryMode.AABB;
            this.bounds = bounds;
            this.radiusSq = 0.0F;
            this.bestDistSq = 0.0F;
            this.qMinX = minX;
            this.qMinY = minY;
            this.qMinZ = minZ;
            this.qMaxX = maxX;
            this.qMaxY = maxY;
            this.qMaxZ = maxZ;
            this.results = new IntList(32);
        }
    }

    private static final class CollisionState {
        final float[] bounds0;
        final float[] bounds1;
        final boolean selfCollide;
        private int[] pairs = new int[128];
        private int count = 0;

        CollisionState(float[] bounds0, float[] bounds1, boolean selfCollide) {
            this.bounds0 = bounds0;
            this.bounds1 = bounds1;
            this.selfCollide = selfCollide;
        }

        synchronized void addPairs(int[] src, int len) {
            int needed = count + len;
            if (needed > pairs.length) {
                int nextCap = Math.max(pairs.length * 2, needed);
                pairs = java.util.Arrays.copyOf(pairs, nextCap);
            }
            System.arraycopy(src, 0, pairs, count, len);
            count = needed;
        }

        synchronized int[] toArray() {
            return java.util.Arrays.copyOf(pairs, count);
        }
    }

    private static final class IntList {
        private int[] data;
        private int size;

        IntList(int initialCap) {
            this.data = new int[initialCap];
        }

        void add(int v) {
            if (size == data.length) {
                data = java.util.Arrays.copyOf(data, data.length * 2);
            }
            data[size++] = v;
        }

        int[] toArray() {
            return java.util.Arrays.copyOf(data, size);
        }
    }

    // =========================================================================
    // 1. VOXEL RAY SCENE (RTC_GEOMETRY_TYPE_QUAD — 100% NATIVE C++ SIMD RAYCAST)
    // =========================================================================

    private static void intersectRayFallback(
            float[] bounds, int count,
            float ox, float oy, float oz,
            float dx, float dy, float dz,
            float tNear, float tFar,
            RayHitResult out) {
        float bestT = tFar;
        int bestIdx = -1;
        int bestAxis = 0;
        float bestSign = 0.0F;
        for (int i = 0; i < count; i++) {
            int o = i * 6;
            float minX = bounds[o], minY = bounds[o + 1], minZ = bounds[o + 2];
            float maxX = bounds[o + 3], maxY = bounds[o + 4], maxZ = bounds[o + 5];
            float tMin = tNear;
            float tMax = bestT;
            int axis = 0;
            float sign = -1.0F;
            if (Math.abs(dx) < 1e-12F) {
                if (ox < minX || ox > maxX) continue;
            } else {
                float inv = 1.0F / dx;
                float t0 = (minX - ox) * inv;
                float t1 = (maxX - ox) * inv;
                float s = -1.0F;
                if (t0 > t1) { float tmp = t0; t0 = t1; t1 = tmp; s = 1.0F; }
                if (t0 > tMin) { tMin = t0; axis = 0; sign = s; }
                if (t1 < tMax) tMax = t1;
                if (tMin > tMax) continue;
            }
            if (Math.abs(dy) < 1e-12F) {
                if (oy < minY || oy > maxY) continue;
            } else {
                float inv = 1.0F / dy;
                float t0 = (minY - oy) * inv;
                float t1 = (maxY - oy) * inv;
                float s = -1.0F;
                if (t0 > t1) { float tmp = t0; t0 = t1; t1 = tmp; s = 1.0F; }
                if (t0 > tMin) { tMin = t0; axis = 1; sign = s; }
                if (t1 < tMax) tMax = t1;
                if (tMin > tMax) continue;
            }
            if (Math.abs(dz) < 1e-12F) {
                if (oz < minZ || oz > maxZ) continue;
            } else {
                float inv = 1.0F / dz;
                float t0 = (minZ - oz) * inv;
                float t1 = (maxZ - oz) * inv;
                float s = -1.0F;
                if (t0 > t1) { float tmp = t0; t0 = t1; t1 = tmp; s = 1.0F; }
                if (t0 > tMin) { tMin = t0; axis = 2; sign = s; }
                if (t1 < tMax) tMax = t1;
                if (tMin > tMax) continue;
            }
            if (tMin >= tNear && tMin <= bestT) {
                bestT = tMin;
                bestIdx = i;
                bestAxis = axis;
                bestSign = sign;
            }
        }
        out.reset();
        if (bestIdx >= 0) {
            out.hit = true;
            out.t = bestT;
            out.primIndex = bestIdx;
            out.faceIndex = (bestAxis == 2) ? (bestSign < 0.0F ? 0 : 1)
                    : ((bestAxis == 1) ? (bestSign < 0.0F ? 2 : 3) : (bestSign < 0.0F ? 4 : 5));
            out.ngX = bestAxis == 0 ? bestSign : 0.0F;
            out.ngY = bestAxis == 1 ? bestSign : 0.0F;
            out.ngZ = bestAxis == 2 ? bestSign : 0.0F;
        }
    }

    // =========================================================================
    // 2. SPATIAL AABB SCENE (RTC_GEOMETRY_TYPE_USER — BEYOND RAY TRACING!)
    //    rtcCollide (BVH-vs-BVH) + rtcPointQuery (k-NN / Radius / AABB) + Ray Picking
    // =========================================================================

    private static void putVert(MemorySegment buf, long index, float x, float y, float z) {
        long off = index * 16L;
        buf.set(ValueLayout.JAVA_FLOAT, off, x);
        buf.set(ValueLayout.JAVA_FLOAT, off + 4L, y);
        buf.set(ValueLayout.JAVA_FLOAT, off + 8L, z);
        buf.set(ValueLayout.JAVA_FLOAT, off + 12L, 0.0F);
    }

    // =========================================================================
    // GEOMETRY HELPERS & FALLBACKS
    // =========================================================================

    public static float arvoDistSq(
            float px, float py, float pz,
            float minX, float minY, float minZ,
            float maxX, float maxY, float maxZ) {
        float dx = 0.0F;
        if (px < minX) dx = minX - px;
        else if (px > maxX) dx = px - maxX;

        float dy = 0.0F;
        if (py < minY) dy = minY - py;
        else if (py > maxY) dy = py - maxY;

        float dz = 0.0F;
        if (pz < minZ) dz = minZ - pz;
        else if (pz > maxZ) dz = pz - maxZ;

        return dx * dx + dy * dy + dz * dz;
    }

    private static boolean rayIntersectsAABB(
            float ox, float oy, float oz,
            float dx, float dy, float dz,
            float tNear, float tFar,
            float minX, float minY, float minZ,
            float maxX, float maxY, float maxZ) {
        float tMin = tNear;
        float tMax = tFar;
        if (Math.abs(dx) < 1e-12F) {
            if (ox < minX || ox > maxX) return false;
        } else {
            float inv = 1.0F / dx;
            float t0 = (minX - ox) * inv;
            float t1 = (maxX - ox) * inv;
            if (t0 > t1) { float tmp = t0; t0 = t1; t1 = tmp; }
            if (t0 > tMin) tMin = t0;
            if (t1 < tMax) tMax = t1;
            if (tMin > tMax) return false;
        }
        if (Math.abs(dy) < 1e-12F) {
            if (oy < minY || oy > maxY) return false;
        } else {
            float inv = 1.0F / dy;
            float t0 = (minY - oy) * inv;
            float t1 = (maxY - oy) * inv;
            if (t0 > t1) { float tmp = t0; t0 = t1; t1 = tmp; }
            if (t0 > tMin) tMin = t0;
            if (t1 < tMax) tMax = t1;
            if (tMin > tMax) return false;
        }
        if (Math.abs(dz) < 1e-12F) {
            if (oz < minZ || oz > maxZ) return false;
        } else {
            float inv = 1.0F / dz;
            float t0 = (minZ - oz) * inv;
            float t1 = (maxZ - oz) * inv;
            if (t0 > t1) { float tmp = t0; t0 = t1; t1 = tmp; }
            if (t0 > tMin) tMin = t0;
            if (t1 < tMax) tMax = t1;
            if (tMin > tMax) return false;
        }
        return tMin <= tFar && tMax >= tNear;
    }

    public static final class RayHitResult {
        public boolean hit;
        public float t;
        public int primIndex;
        public int faceIndex;
        public int instIndex = -1;
        public float ngX, ngY, ngZ;

        public void reset() {
            this.hit = false;
            this.t = Float.POSITIVE_INFINITY;
            this.primIndex = -1;
            this.faceIndex = -1;
            this.instIndex = -1;
            this.ngX = 0.0F;
            this.ngY = 0.0F;
            this.ngZ = 0.0F;
        }
    }

    /**
     * Embree 4 {@code RTC_GEOMETRY_TYPE_USER} BVH scene for dynamic entities, POIs, light sources,
     * vibration listeners, and world colliders.
     * <p>
     * Provides native hardware-accelerated:
     * <ul>
     *   <li>{@link #collideSelf()} and {@link #collideWith(SpatialAABBScene)} via {@code rtcCollide}</li>
     *   <li>{@link #queryNearest(float, float, float, float)} via {@code rtcPointQuery} with dynamic radius shrinking</li>
     *   <li>{@link #queryRadius(float, float, float, float)} via {@code rtcPointQuery}</li>
     *   <li>{@link #queryAABB(float, float, float, float, float, float)} via {@code rtcPointQuery}</li>
     *   <li>{@link #raycast(float, float, float, float, float, float, float, float, RayHitResult)} via {@code rtcIntersect1}</li>
     * </ul>
     */
    public static final class SpatialAABBScene implements AutoCloseable {
        private final Arena nativeArena;
        private final MemorySegment nativeBounds;
        private final MemorySegment geometry;
        private final MemorySegment scene;
        private final float[] bounds;
        private final int count;
        private final boolean dynamicRefit;
        private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
        private final AtomicBoolean closed = new AtomicBoolean(false);

        public SpatialAABBScene(float[] aabbBounds, int count) {
            this(aabbBounds, count, false);
        }

        public SpatialAABBScene(float[] aabbBounds, int count, boolean dynamicRefit) {
            int n = (aabbBounds == null || count <= 0) ? 0 : Math.min(count, aabbBounds.length / 6);
            this.count = n;
            this.dynamicRefit = dynamicRefit;
            this.bounds = (n > 0) ? java.util.Arrays.copyOf(aabbBounds, n * 6) : new float[0];

            Arena ar = null;
            MemorySegment buf = MemorySegment.NULL;
            MemorySegment gm = MemorySegment.NULL;
            MemorySegment sc = MemorySegment.NULL;

            if (AVAILABLE && n > 0) {
                try {
                    ar = TbbArena.ofShared();
                    buf = ar.allocate((long) n * 6L * Float.BYTES, 64);
                    MemorySegment.copy(this.bounds, 0, buf, ValueLayout.JAVA_FLOAT, 0, n * 6);

                    sc = EmbreeNative.rtcNewScene(DEVICE);
                    if (dynamicRefit) {
                        EmbreeNative.rtcSetSceneFlags(sc, EmbreeNative.RTC_SCENE_FLAG_DYNAMIC());
                    }
                    EmbreeNative.rtcSetSceneBuildQuality(sc, EmbreeNative.RTC_BUILD_QUALITY_LOW());

                    gm = EmbreeNative.rtcNewGeometry(DEVICE, EmbreeNative.RTC_GEOMETRY_TYPE_USER());
                    if (dynamicRefit) {
                        EmbreeNative.rtcSetGeometryBuildQuality(gm, EmbreeNative.RTC_BUILD_QUALITY_REFIT());
                    }
                    EmbreeNative.rtcSetGeometryUserPrimitiveCount(gm, n);
                    EmbreeNative.rtcSetGeometryUserData(gm, buf);
                    EmbreeNative.rtcSetGeometryBoundsFunction(gm, USER_BOUNDS_STUB, buf);
                    EmbreeNative.rtcSetGeometryPointQueryFunction(gm, USER_POINT_QUERY_STUB);
                    EmbreeNative.rtcSetGeometryIntersectFunction(gm, USER_INTERSECT_STUB);
                    EmbreeNative.rtcSetGeometryOccludedFunction(gm, USER_OCCLUDED_STUB);

                    EmbreeNative.rtcCommitGeometry(gm);
                    EmbreeNative.rtcAttachGeometry(sc, gm);
                    if (!dynamicRefit) {
                        EmbreeNative.rtcReleaseGeometry(gm);
                        gm = MemorySegment.NULL;
                    }
                    EmbreeNative.rtcJoinCommitScene(sc);
                } catch (Throwable t) {
                    LOGGER.warn("[EmbreeWorldAccelerator] SpatialAABBScene build failed, using fallback: {}", t.getMessage());
                    if (!gm.equals(MemorySegment.NULL)) {
                        try {
                            EmbreeNative.rtcReleaseGeometry(gm);
                        } catch (Throwable ignored) {
                        }
                    }
                    if (!sc.equals(MemorySegment.NULL)) {
                        try { EmbreeNative.rtcReleaseScene(sc); } catch (Throwable ignored) {}
                    }
                    if (ar != null) {
                        try { ar.close(); } catch (Throwable ignored) {}
                    }
                    gm = MemorySegment.NULL;
                    sc = MemorySegment.NULL;
                    ar = null;
                    buf = MemorySegment.NULL;
                }
            }

            this.nativeArena = ar;
            this.nativeBounds = buf;
            this.geometry = gm;
            this.scene = sc;
        }

        /**
         * Updates all AABB bounds in-place and triggers an Embree 4 {@code RTC_BUILD_QUALITY_REFIT}
         * scene refit without reallocating native buffers or tearing down the BVH.
         */
        public boolean updateBoundsAndRefit(float[] updatedBounds) {
            if (closed.get() || count == 0 || updatedBounds == null || updatedBounds.length < count * 6) {
                return false;
            }
            lock.writeLock().lock();
            try {
                if (closed.get()) return false;
                System.arraycopy(updatedBounds, 0, this.bounds, 0, count * 6);
                if (!scene.equals(MemorySegment.NULL) && !nativeBounds.equals(MemorySegment.NULL)) {
                    MemorySegment.copy(this.bounds, 0, nativeBounds, ValueLayout.JAVA_FLOAT, 0, count * 6);
                    if (!geometry.equals(MemorySegment.NULL)) {
                        EmbreeNative.rtcCommitGeometry(geometry);
                    }
                    EmbreeNative.rtcCommitScene(scene);
                }
                return true;
            } finally {
                lock.writeLock().unlock();
            }
        }

        public int getCount() {
            return count;
        }

        public boolean isNative() {
            return !closed.get() && !scene.equals(MemorySegment.NULL);
        }

        /**
         * Native Embree 4 BVH-to-BVH self-collision broadphase ({@code rtcCollide(scene, scene)}).
         * Returns flat pairs {@code [a0, b0, a1, b1, ...]} with {@code a < b} for every overlapping AABB pair.
         */
        public int[] collideSelf() {
            return collideInternal(this, true);
        }

        /**
         * Native Embree 4 BVH-to-BVH cross-scene broadphase collision ({@code rtcCollide(this, other)}).
         * Returns flat pairs {@code [primFromThis, primFromOther, ...]}.
         */
        public int[] collideWith(SpatialAABBScene other) {
            if (other == null) return new int[0];
            return collideInternal(other, other == this);
        }

        private int[] collideInternal(SpatialAABBScene other, boolean selfCollide) {
            if (this.count == 0 || other.count == 0 || this.closed.get() || other.closed.get()) {
                return new int[0];
            }
            WorldEngineCoordinator.recordEmbreeCollisions(1);

            // Deadlock-free dual read-lock ordering
            SpatialAABBScene first = (System.identityHashCode(this) <= System.identityHashCode(other)) ? this : other;
            SpatialAABBScene second = (first == this) ? other : this;
            first.lock.readLock().lock();
            if (second != first) second.lock.readLock().lock();
            try {
                if (!this.closed.get() && !other.closed.get()
                        && !this.scene.equals(MemorySegment.NULL) && !other.scene.equals(MemorySegment.NULL)) {
                    long reqId = REQUEST_ID_GEN.getAndIncrement();
                    CollisionState state = new CollisionState(this.bounds, other.bounds, selfCollide);
                    COLLIDE_REGISTRY.put(reqId, state);
                    try {
                        EmbreeNative.rtcCollide(this.scene, other.scene, COLLIDE_STUB, MemorySegment.ofAddress(reqId));
                        return state.toArray();
                    } finally {
                        COLLIDE_REGISTRY.remove(reqId);
                    }
                }
            } finally {
                if (second != first) second.lock.readLock().unlock();
                first.lock.readLock().unlock();
            }

            // Software fallback
            IntList out = new IntList(32);
            for (int i = 0; i < this.count; i++) {
                int o0 = i * 6;
                int jStart = selfCollide ? (i + 1) : 0;
                for (int j = jStart; j < other.count; j++) {
                    int o1 = j * 6;
                    if (this.bounds[o0] <= other.bounds[o1 + 3] && this.bounds[o0 + 3] >= other.bounds[o1]
                            && this.bounds[o0 + 1] <= other.bounds[o1 + 4] && this.bounds[o0 + 4] >= other.bounds[o1 + 1]
                            && this.bounds[o0 + 2] <= other.bounds[o1 + 5] && this.bounds[o0 + 5] >= other.bounds[o1 + 2]) {
                        out.add(i);
                        out.add(j);
                    }
                }
            }
            return out.toArray();
        }

        /**
         * Native Embree 4 $O(\log N)$ nearest-neighbor query via {@code rtcPointQuery}
         * with dynamic radius-shrinking BVH pruning.
         */
        public NearestResult queryNearest(float x, float y, float z, float maxRadius) {
            if (count == 0 || closed.get() || maxRadius < 0.0F) return NearestResult.NONE;
            WorldEngineCoordinator.recordEmbreePointQueries(1);

            lock.readLock().lock();
            try {
                if (!closed.get() && !scene.equals(MemorySegment.NULL)) {
                    EmbreeScratch sc = SCRATCH.get();
                    MemorySegment q = sc.pointQuery;
                    MemorySegment ctx = sc.pointQueryCtx;
                    ctx.fill((byte) 0);
                    RTCPointQueryContext.instStackSize(ctx, 0);

                    RTCPointQuery.x(q, x);
                    RTCPointQuery.y(q, y);
                    RTCPointQuery.z(q, z);
                    RTCPointQuery.time(q, 0.0F);
                    RTCPointQuery.radius(q, maxRadius);

                    long reqId = REQUEST_ID_GEN.getAndIncrement();
                    PointQueryState state = new PointQueryState(this.bounds, maxRadius);
                    POINT_QUERY_REGISTRY.put(reqId, state);
                    try {
                        EmbreeNative.rtcPointQuery(scene, q, ctx, MemorySegment.NULL, MemorySegment.ofAddress(reqId));
                        return state.bestPrimId >= 0 ? new NearestResult(state.bestPrimId, state.bestDistSq) : NearestResult.NONE;
                    } finally {
                        POINT_QUERY_REGISTRY.remove(reqId);
                    }
                }
            } finally {
                lock.readLock().unlock();
            }

            float bestSq = maxRadius * maxRadius;
            int bestId = -1;
            for (int i = 0; i < count; i++) {
                int o = i * 6;
                float d2 = arvoDistSq(x, y, z, bounds[o], bounds[o + 1], bounds[o + 2], bounds[o + 3], bounds[o + 4], bounds[o + 5]);
                if (d2 < bestSq || (d2 == bestSq && bestId < 0)) {
                    bestSq = d2;
                    bestId = i;
                }
            }
            return bestId >= 0 ? new NearestResult(bestId, bestSq) : NearestResult.NONE;
        }

        /**
         * Native Embree 4 $O(\log N + k)$ spherical radius query via {@code rtcPointQuery}.
         * Returns all primitive indices whose AABB is within Euclidean distance {@code <= radius} of {@code (x, y, z)}.
         */
        public int[] queryRadius(float x, float y, float z, float radius) {
            if (count == 0 || closed.get() || radius < 0.0F) return new int[0];
            WorldEngineCoordinator.recordEmbreePointQueries(1);

            lock.readLock().lock();
            try {
                if (!closed.get() && !scene.equals(MemorySegment.NULL)) {
                    EmbreeScratch sc = SCRATCH.get();
                    MemorySegment q = sc.pointQuery;
                    MemorySegment ctx = sc.pointQueryCtx;
                    ctx.fill((byte) 0);
                    RTCPointQueryContext.instStackSize(ctx, 0);

                    RTCPointQuery.x(q, x);
                    RTCPointQuery.y(q, y);
                    RTCPointQuery.z(q, z);
                    RTCPointQuery.time(q, 0.0F);
                    RTCPointQuery.radius(q, radius);

                    long reqId = REQUEST_ID_GEN.getAndIncrement();
                    PointQueryState state = new PointQueryState(this.bounds, radius, true);
                    POINT_QUERY_REGISTRY.put(reqId, state);
                    try {
                        EmbreeNative.rtcPointQuery(scene, q, ctx, MemorySegment.NULL, MemorySegment.ofAddress(reqId));
                        return state.results.toArray();
                    } finally {
                        POINT_QUERY_REGISTRY.remove(reqId);
                    }
                }
            } finally {
                lock.readLock().unlock();
            }

            float r2 = radius * radius;
            IntList out = new IntList(16);
            for (int i = 0; i < count; i++) {
                int o = i * 6;
                if (arvoDistSq(x, y, z, bounds[o], bounds[o + 1], bounds[o + 2], bounds[o + 3], bounds[o + 4], bounds[o + 5]) <= r2) {
                    out.add(i);
                }
            }
            return out.toArray();
        }

        /**
         * Native Embree 4 $O(\log N + k)$ AABB overlap query via enclosing-sphere {@code rtcPointQuery}
         * plus exact AABB narrowphase filtering.
         */
        public int[] queryAABB(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
            if (count == 0 || closed.get()) return new int[0];
            WorldEngineCoordinator.recordEmbreePointQueries(1);

            float cx = (minX + maxX) * 0.5F;
            float cy = (minY + maxY) * 0.5F;
            float cz = (minZ + maxZ) * 0.5F;
            float hx = (maxX - minX) * 0.5F;
            float hy = (maxY - minY) * 0.5F;
            float hz = (maxZ - minZ) * 0.5F;
            float enclosingRadius = (float) Math.sqrt(hx * hx + hy * hy + hz * hz) + 1e-4F;

            lock.readLock().lock();
            try {
                if (!closed.get() && !scene.equals(MemorySegment.NULL)) {
                    EmbreeScratch sc = SCRATCH.get();
                    MemorySegment q = sc.pointQuery;
                    MemorySegment ctx = sc.pointQueryCtx;
                    ctx.fill((byte) 0);
                    RTCPointQueryContext.instStackSize(ctx, 0);

                    RTCPointQuery.x(q, cx);
                    RTCPointQuery.y(q, cy);
                    RTCPointQuery.z(q, cz);
                    RTCPointQuery.time(q, 0.0F);
                    RTCPointQuery.radius(q, enclosingRadius);

                    long reqId = REQUEST_ID_GEN.getAndIncrement();
                    PointQueryState state = new PointQueryState(this.bounds, minX, minY, minZ, maxX, maxY, maxZ);
                    POINT_QUERY_REGISTRY.put(reqId, state);
                    try {
                        EmbreeNative.rtcPointQuery(scene, q, ctx, MemorySegment.NULL, MemorySegment.ofAddress(reqId));
                        return state.results.toArray();
                    } finally {
                        POINT_QUERY_REGISTRY.remove(reqId);
                    }
                }
            } finally {
                lock.readLock().unlock();
            }

            IntList out = new IntList(16);
            for (int i = 0; i < count; i++) {
                int o = i * 6;
                if (bounds[o] <= maxX && bounds[o + 3] >= minX
                        && bounds[o + 1] <= maxY && bounds[o + 4] >= minY
                        && bounds[o + 2] <= maxZ && bounds[o + 5] >= minZ) {
                    out.add(i);
                }
            }
            return out.toArray();
        }

        /**
         * Ray-vs-AABB closest-hit picking against user-geometry AABBs (e.g. projectile &amp; entity targeting).
         */
        public void raycast(
                float ox, float oy, float oz,
                float dx, float dy, float dz,
                float tNear, float tFar,
                RayHitResult out) {
            out.reset();
            if (count == 0 || closed.get()) return;
            WorldEngineCoordinator.recordEmbreeRays(1);

            lock.readLock().lock();
            try {
                if (!closed.get() && !scene.equals(MemorySegment.NULL)) {
                    EmbreeScratch sc = SCRATCH.get();
                    MemorySegment rh = sc.rayHit1;
                    MemorySegment ray = RTCRayHit.ray(rh);
                    MemorySegment hit = RTCRayHit.hit(rh);
                    RTCRay.org_x(ray, ox);
                    RTCRay.org_y(ray, oy);
                    RTCRay.org_z(ray, oz);
                    RTCRay.tnear(ray, tNear);
                    RTCRay.dir_x(ray, dx);
                    RTCRay.dir_y(ray, dy);
                    RTCRay.dir_z(ray, dz);
                    RTCRay.time(ray, 0.0F);
                    RTCRay.tfar(ray, tFar);
                    RTCRay.mask(ray, -1);
                    RTCRay.id(ray, 0);
                    RTCRay.flags(ray, 0);

                    int invalid = EmbreeNative.RTC_INVALID_GEOMETRY_ID();
                    RTCHit.geomID(hit, invalid);
                    RTCHit.primID(hit, invalid);
                    RTCHit.instID(hit, 0L, invalid);

                    EmbreeNative.rtcIntersect1(scene, rh, MemorySegment.NULL);
                    if (RTCHit.geomID(hit) != invalid) {
                        out.hit = true;
                        out.t = RTCRay.tfar(ray);
                        out.primIndex = RTCHit.primID(hit);
                        out.faceIndex = -1;
                        out.ngX = RTCHit.Ng_x(hit);
                        out.ngY = RTCHit.Ng_y(hit);
                        out.ngZ = RTCHit.Ng_z(hit);
                    }
                    return;
                }
            } finally {
                lock.readLock().unlock();
            }

            intersectRayFallback(bounds, count, ox, oy, oz, dx, dy, dz, tNear, tFar, out);
        }

        /**
         * 8-wide SIMD Embree 4 {@code rtcOccluded8} occlusion packet test against all AABBs in this scene.
         */
        public void occludedBatch8(
                float[] ox, float[] oy, float[] oz,
                float[] dx, float[] dy, float[] dz,
                float[] tNear, float[] tFar,
                boolean[] outOccluded, int rayCount) {
            if (outOccluded == null || rayCount <= 0) return;
            int n = Math.min(rayCount, outOccluded.length);
            if (count == 0 || closed.get()) {
                java.util.Arrays.fill(outOccluded, 0, n, false);
                return;
            }
            WorldEngineCoordinator.recordEmbreeRays(n);
            lock.readLock().lock();
            try {
                if (!closed.get() && !scene.equals(MemorySegment.NULL) && NATIVE_RAY8) {
                    EmbreeScratch sc = SCRATCH.get();
                    MemorySegment valid = sc.valid8;
                    MemorySegment ray8 = sc.ray8;
                    for (int base = 0; base < n; base += 8) {
                        int lanes = Math.min(8, n - base);
                        for (int l = 0; l < 8; l++) {
                            if (l < lanes) {
                                int idx = base + l;
                                valid.setAtIndex(ValueLayout.JAVA_INT, l, -1);
                                RTCRay8.org_x(ray8, l, ox[idx]);
                                RTCRay8.org_y(ray8, l, oy[idx]);
                                RTCRay8.org_z(ray8, l, oz[idx]);
                                RTCRay8.tnear(ray8, l, tNear[idx]);
                                RTCRay8.dir_x(ray8, l, dx[idx]);
                                RTCRay8.dir_y(ray8, l, dy[idx]);
                                RTCRay8.dir_z(ray8, l, dz[idx]);
                                RTCRay8.time(ray8, l, 0.0F);
                                RTCRay8.tfar(ray8, l, tFar[idx]);
                                RTCRay8.mask(ray8, l, -1);
                                RTCRay8.id(ray8, l, idx);
                                RTCRay8.flags(ray8, l, 0);
                            } else {
                                valid.setAtIndex(ValueLayout.JAVA_INT, l, 0);
                            }
                        }
                        EmbreeNative.rtcOccluded8(valid, scene, ray8, MemorySegment.NULL);
                        for (int l = 0; l < lanes; l++) {
                            outOccluded[base + l] = Float.isInfinite(RTCRay8.tfar(ray8, l)) && RTCRay8.tfar(ray8, l) < 0.0F;
                        }
                    }
                    return;
                }
            } finally {
                lock.readLock().unlock();
            }
            for (int i = 0; i < n; i++) {
                outOccluded[i] = isOccludedFallback(bounds, count, ox[i], oy[i], oz[i], dx[i], dy[i], dz[i], tNear[i], tFar[i]);
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            lock.writeLock().lock();
            try {
                if (!geometry.equals(MemorySegment.NULL)) {
                    EmbreeNative.rtcReleaseGeometry(geometry);
                }
                if (!scene.equals(MemorySegment.NULL)) {
                    EmbreeNative.rtcReleaseScene(scene);
                }
                if (nativeArena != null) {
                    nativeArena.close();
                }
            } catch (Throwable ignored) {
            } finally {
                lock.writeLock().unlock();
            }
        }
    }

    /**
     * Embree 4 {@code RTC_GEOMETRY_TYPE_QUAD} BVH scene built from axis-aligned block/voxel boxes.
     * Executes ray-box intersections and shadow/LOS occlusion tests 100% natively inside {@code embree4.dll}
     * with ZERO JVM upcalls per ray.
     */
    public static final class VoxelRayScene implements AutoCloseable {
        private final MemorySegment scene;
        private final float[] fallbackBounds;
        private final int boxCount;
        private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
        private final AtomicBoolean closed = new AtomicBoolean(false);

        /**
         * Builds a committed Embree 4 quad-mesh BVH from {@code boxCount} AABBs
         * ({@code bounds[i*6 + 0..5] = minX, minY, minZ, maxX, maxY, maxZ}).
         */
        public VoxelRayScene(float[] bounds, int boxCount) {
            this(bounds, boxCount, false);
        }

        /**
         * Builds a committed Embree 4 quad-mesh BVH from {@code boxCount} AABBs.
         * When {@code highQualityAcoustic} is enabled, uses {@code RTC_BUILD_QUALITY_MEDIUM}
         * and TBB-parallel {@code rtcJoinCommitScene} for high-bounce (up to 16-bounce) acoustic tracing.
         */
        public VoxelRayScene(float[] bounds, int boxCount, boolean highQualityAcoustic) {
            int count = (bounds == null || boxCount <= 0) ? 0 : Math.min(boxCount, bounds.length / 6);
            this.boxCount = count;
            this.fallbackBounds = (count > 0) ? java.util.Arrays.copyOf(bounds, count * 6) : new float[0];

            MemorySegment sc = MemorySegment.NULL;
            if (AVAILABLE && count > 0) {
                try {
                    sc = EmbreeNative.rtcNewScene(DEVICE);
                    EmbreeNative.rtcSetSceneFlags(sc, EmbreeNative.RTC_SCENE_FLAG_ROBUST());
                    EmbreeNative.rtcSetSceneBuildQuality(sc,
                            highQualityAcoustic
                                    ? EmbreeNative.RTC_BUILD_QUALITY_MEDIUM()
                                    : EmbreeNative.RTC_BUILD_QUALITY_LOW());

                    MemorySegment geom = EmbreeNative.rtcNewGeometry(DEVICE, EmbreeNative.RTC_GEOMETRY_TYPE_QUAD());
                    long vertCount = (long) count * 8L;
                    long quadCount = (long) count * 6L;

                    MemorySegment vBuf = EmbreeNative.rtcSetNewGeometryBuffer(
                            geom, EmbreeNative.RTC_BUFFER_TYPE_VERTEX(), 0,
                            EmbreeNative.RTC_FORMAT_FLOAT3(), 16L, vertCount).reinterpret(vertCount * 16L);
                    MemorySegment iBuf = EmbreeNative.rtcSetNewGeometryBuffer(
                            geom, EmbreeNative.RTC_BUFFER_TYPE_INDEX(), 0,
                            EmbreeNative.RTC_FORMAT_UINT4(), 16L, quadCount).reinterpret(quadCount * 16L);

                    for (int b = 0; b < count; b++) {
                        int off = b * 6;
                        float x0 = bounds[off], y0 = bounds[off + 1], z0 = bounds[off + 2];
                        float x1 = bounds[off + 3], y1 = bounds[off + 4], z1 = bounds[off + 5];

                        long vBase = (long) b * 8L;
                        putVert(vBuf, vBase, x0, y0, z0);
                        putVert(vBuf, vBase + 1, x1, y0, z0);
                        putVert(vBuf, vBase + 2, x1, y1, z0);
                        putVert(vBuf, vBase + 3, x0, y1, z0);
                        putVert(vBuf, vBase + 4, x0, y0, z1);
                        putVert(vBuf, vBase + 5, x1, y0, z1);
                        putVert(vBuf, vBase + 6, x1, y1, z1);
                        putVert(vBuf, vBase + 7, x0, y1, z1);

                        int vi = b * 8;
                        long qBase = (long) b * 6L;
                        // 6 faces: -Z, +Z, -Y, +Y, -X, +X
                        putQuad(iBuf, qBase, vi, vi + 3, vi + 2, vi + 1);
                        putQuad(iBuf, qBase + 1, vi + 4, vi + 5, vi + 6, vi + 7);
                        putQuad(iBuf, qBase + 2, vi, vi + 1, vi + 5, vi + 4);
                        putQuad(iBuf, qBase + 3, vi + 3, vi + 7, vi + 6, vi + 2);
                        putQuad(iBuf, qBase + 4, vi, vi + 4, vi + 7, vi + 3);
                        putQuad(iBuf, qBase + 5, vi + 1, vi + 2, vi + 6, vi + 5);
                    }

                    EmbreeNative.rtcCommitGeometry(geom);
                    EmbreeNative.rtcAttachGeometry(sc, geom);
                    EmbreeNative.rtcReleaseGeometry(geom);
                    if (highQualityAcoustic) {
                        EmbreeNative.rtcJoinCommitScene(sc);
                    } else {
                        EmbreeNative.rtcCommitScene(sc);
                    }
                } catch (Throwable t) {
                    LOGGER.warn("[EmbreeWorldAccelerator] VoxelRayScene build failed, using fallback: {}", t.getMessage());
                    if (!sc.equals(MemorySegment.NULL)) {
                        try { EmbreeNative.rtcReleaseScene(sc); } catch (Throwable ignored) {}
                    }
                    sc = MemorySegment.NULL;
                }
            }
            this.scene = sc;
        }

        private static void putQuad(MemorySegment buf, long index, int v0, int v1, int v2, int v3) {
            long off = index * 16L;
            buf.set(ValueLayout.JAVA_INT, off, v0);
            buf.set(ValueLayout.JAVA_INT, off + 4L, v1);
            buf.set(ValueLayout.JAVA_INT, off + 8L, v2);
            buf.set(ValueLayout.JAVA_INT, off + 12L, v3);
        }

        public int getBoxCount() {
            return boxCount;
        }

        public boolean getBoxBounds(int boxIndex, float[] out6) {
            if (out6 == null || out6.length < 6 || boxIndex < 0 || boxIndex >= boxCount) {
                return false;
            }
            int o = boxIndex * 6;
            out6[0] = fallbackBounds[o];
            out6[1] = fallbackBounds[o + 1];
            out6[2] = fallbackBounds[o + 2];
            out6[3] = fallbackBounds[o + 3];
            out6[4] = fallbackBounds[o + 4];
            out6[5] = fallbackBounds[o + 5];
            return true;
        }

        public boolean isNative() {
            return !closed.get() && !scene.equals(MemorySegment.NULL);
        }

        public void intersectRay(
                float ox, float oy, float oz,
                float dx, float dy, float dz,
                float tNear, float tFar,
                RayHitResult out) {
            out.reset();
            if (boxCount == 0 || closed.get()) return;
            WorldEngineCoordinator.recordEmbreeRays(1);

            lock.readLock().lock();
            try {
                if (!closed.get() && !scene.equals(MemorySegment.NULL)) {
                    EmbreeScratch sc = SCRATCH.get();
                    MemorySegment rh = sc.rayHit1;
                    MemorySegment ray = RTCRayHit.ray(rh);
                    MemorySegment hit = RTCRayHit.hit(rh);

                    RTCRay.org_x(ray, ox);
                    RTCRay.org_y(ray, oy);
                    RTCRay.org_z(ray, oz);
                    RTCRay.tnear(ray, tNear);
                    RTCRay.dir_x(ray, dx);
                    RTCRay.dir_y(ray, dy);
                    RTCRay.dir_z(ray, dz);
                    RTCRay.time(ray, 0.0F);
                    RTCRay.tfar(ray, tFar);
                    RTCRay.mask(ray, -1);
                    RTCRay.id(ray, 0);
                    RTCRay.flags(ray, 0);

                    int invalid = EmbreeNative.RTC_INVALID_GEOMETRY_ID();
                    RTCHit.geomID(hit, invalid);
                    RTCHit.primID(hit, invalid);
                    RTCHit.instID(hit, 0L, invalid);

                    EmbreeNative.rtcIntersect1(scene, rh, MemorySegment.NULL);

                    if (RTCHit.geomID(hit) != invalid) {
                        int primId = RTCHit.primID(hit);
                        out.hit = true;
                        out.t = RTCRay.tfar(ray);
                        out.primIndex = primId / 6;
                        out.faceIndex = primId % 6;
                        out.ngX = RTCHit.Ng_x(hit);
                        out.ngY = RTCHit.Ng_y(hit);
                        out.ngZ = RTCHit.Ng_z(hit);
                    }
                    return;
                }
            } finally {
                lock.readLock().unlock();
            }

            // Software fallback
            intersectRayFallback(fallbackBounds, boxCount, ox, oy, oz, dx, dy, dz, tNear, tFar, out);
        }

        public boolean isOccluded(
                float ox, float oy, float oz,
                float dx, float dy, float dz,
                float tNear, float tFar) {
            if (boxCount == 0 || closed.get()) return false;
            WorldEngineCoordinator.recordEmbreeRays(1);

            lock.readLock().lock();
            try {
                if (!closed.get() && !scene.equals(MemorySegment.NULL)) {
                    EmbreeScratch sc = SCRATCH.get();
                    MemorySegment ray = sc.ray1;
                    RTCRay.org_x(ray, ox);
                    RTCRay.org_y(ray, oy);
                    RTCRay.org_z(ray, oz);
                    RTCRay.tnear(ray, tNear);
                    RTCRay.dir_x(ray, dx);
                    RTCRay.dir_y(ray, dy);
                    RTCRay.dir_z(ray, dz);
                    RTCRay.time(ray, 0.0F);
                    RTCRay.tfar(ray, tFar);
                    RTCRay.mask(ray, -1);
                    RTCRay.id(ray, 0);
                    RTCRay.flags(ray, 0);

                    EmbreeNative.rtcOccluded1(scene, ray, MemorySegment.NULL);
                    return RTCRay.tfar(ray) < 0.0F;
                }
            } finally {
                lock.readLock().unlock();
            }

            return isOccludedFallback(fallbackBounds, boxCount, ox, oy, oz, dx, dy, dz, tNear, tFar);
        }

        /**
         * Batched SIMD ray occlusion test — dispatches 16-wide packets ({@code rtcOccluded16}) or
         * 8-wide AVX2 packets ({@code rtcOccluded8}) depending on host CPU native packet width.
         */
        public void occludedBatch(
                float[] ox, float[] oy, float[] oz,
                float[] dx, float[] dy, float[] dz,
                float[] tNear, float[] tFar,
                boolean[] outOccluded, int count) {
            if (count <= 0 || outOccluded == null) return;
            int n = Math.min(count, outOccluded.length);
            if (boxCount == 0 || closed.get()) {
                java.util.Arrays.fill(outOccluded, 0, n, false);
                return;
            }
            WorldEngineCoordinator.recordEmbreeRays(n);

            lock.readLock().lock();
            try {
                if (!closed.get() && !scene.equals(MemorySegment.NULL)) {
                    if (NATIVE_RAY16) {
                        occludedBatch16Internal(ox, oy, oz, dx, dy, dz, tNear, tFar, outOccluded, n);
                    } else if (NATIVE_RAY8) {
                        occludedBatch8Internal(ox, oy, oz, dx, dy, dz, tNear, tFar, outOccluded, n);
                    } else {
                        occludedBatch16Internal(ox, oy, oz, dx, dy, dz, tNear, tFar, outOccluded, n);
                    }
                    return;
                }
            } finally {
                lock.readLock().unlock();
            }

            for (int i = 0; i < n; i++) {
                outOccluded[i] = isOccludedFallback(fallbackBounds, boxCount, ox[i], oy[i], oz[i], dx[i], dy[i], dz[i], tNear[i], tFar[i]);
            }
        }

        /**
         * Explicit 16-wide SIMD packet occlusion test via {@code EmbreeNative.rtcOccluded16}.
         */
        public void occludedBatch16(
                float[] ox, float[] oy, float[] oz,
                float[] dx, float[] dy, float[] dz,
                float[] tNear, float[] tFar,
                boolean[] outOccluded, int count) {
            if (count <= 0 || outOccluded == null) return;
            int n = Math.min(count, outOccluded.length);
            if (boxCount == 0 || closed.get()) {
                java.util.Arrays.fill(outOccluded, 0, n, false);
                return;
            }
            WorldEngineCoordinator.recordEmbreeRays(n);

            lock.readLock().lock();
            try {
                if (!closed.get() && !scene.equals(MemorySegment.NULL)) {
                    occludedBatch16Internal(ox, oy, oz, dx, dy, dz, tNear, tFar, outOccluded, n);
                    return;
                }
            } finally {
                lock.readLock().unlock();
            }

            for (int i = 0; i < n; i++) {
                outOccluded[i] = isOccludedFallback(fallbackBounds, boxCount, ox[i], oy[i], oz[i], dx[i], dy[i], dz[i], tNear[i], tFar[i]);
            }
        }

        private void occludedBatch8Internal(
                float[] ox, float[] oy, float[] oz,
                float[] dx, float[] dy, float[] dz,
                float[] tNear, float[] tFar,
                boolean[] outOccluded, int n) {
            EmbreeScratch sc = SCRATCH.get();
            MemorySegment valid = sc.valid8;
            MemorySegment ray8 = sc.ray8;
            for (int base = 0; base < n; base += 8) {
                int lanes = Math.min(8, n - base);
                for (int l = 0; l < 8; l++) {
                    if (l < lanes) {
                        int idx = base + l;
                        valid.setAtIndex(ValueLayout.JAVA_INT, l, -1);
                        RTCRay8.org_x(ray8, l, ox[idx]);
                        RTCRay8.org_y(ray8, l, oy[idx]);
                        RTCRay8.org_z(ray8, l, oz[idx]);
                        RTCRay8.tnear(ray8, l, tNear[idx]);
                        RTCRay8.dir_x(ray8, l, dx[idx]);
                        RTCRay8.dir_y(ray8, l, dy[idx]);
                        RTCRay8.dir_z(ray8, l, dz[idx]);
                        RTCRay8.time(ray8, l, 0.0F);
                        RTCRay8.tfar(ray8, l, tFar[idx]);
                        RTCRay8.mask(ray8, l, -1);
                        RTCRay8.id(ray8, l, idx);
                        RTCRay8.flags(ray8, l, 0);
                    } else {
                        valid.setAtIndex(ValueLayout.JAVA_INT, l, 0);
                    }
                }
                EmbreeNative.rtcOccluded8(valid, scene, ray8, MemorySegment.NULL);
                for (int l = 0; l < lanes; l++) {
                    outOccluded[base + l] = RTCRay8.tfar(ray8, l) < 0.0F;
                }
            }
        }

        private void occludedBatch16Internal(
                float[] ox, float[] oy, float[] oz,
                float[] dx, float[] dy, float[] dz,
                float[] tNear, float[] tFar,
                boolean[] outOccluded, int n) {
            EmbreeScratch sc = SCRATCH.get();
            MemorySegment valid = sc.valid16;
            MemorySegment ray16 = sc.ray16;
            for (int base = 0; base < n; base += 16) {
                int lanes = Math.min(16, n - base);
                for (int l = 0; l < 16; l++) {
                    if (l < lanes) {
                        int idx = base + l;
                        valid.setAtIndex(ValueLayout.JAVA_INT, l, -1);
                        RTCRay16.org_x(ray16, l, ox[idx]);
                        RTCRay16.org_y(ray16, l, oy[idx]);
                        RTCRay16.org_z(ray16, l, oz[idx]);
                        RTCRay16.tnear(ray16, l, tNear[idx]);
                        RTCRay16.dir_x(ray16, l, dx[idx]);
                        RTCRay16.dir_y(ray16, l, dy[idx]);
                        RTCRay16.dir_z(ray16, l, dz[idx]);
                        RTCRay16.time(ray16, l, 0.0F);
                        RTCRay16.tfar(ray16, l, tFar[idx]);
                        RTCRay16.mask(ray16, l, -1);
                        RTCRay16.id(ray16, l, idx);
                        RTCRay16.flags(ray16, l, 0);
                    } else {
                        valid.setAtIndex(ValueLayout.JAVA_INT, l, 0);
                    }
                }
                EmbreeNative.rtcOccluded16(valid, scene, ray16, MemorySegment.NULL);
                for (int l = 0; l < lanes; l++) {
                    outOccluded[base + l] = RTCRay16.tfar(ray16, l) < 0.0F;
                }
            }
        }

        /**
         * Batched SIMD closest-hit ray intersection ({@code rtcIntersect8} / {@code rtcIntersect16}).
         * Writes hit distance {@code outT[i]} (or {@code tFar[i]} on miss) and box index {@code outBoxIdx[i]} ({@code -1} on miss).
         */
        public void intersectBatch(
                float[] ox, float[] oy, float[] oz,
                float[] dx, float[] dy, float[] dz,
                float[] tNear, float[] tFar,
                float[] outT, int[] outBoxIdx, int count) {
            intersectBatchWithFaces(ox, oy, oz, dx, dy, dz, tNear, tFar, outT, outBoxIdx, null, count);
        }

        /**
         * Batched SIMD closest-hit ray intersection ({@code rtcIntersect8} / {@code rtcIntersect16})
         * writing hit distance {@code outT[i]}, box index {@code outBoxIdx[i]} ({@code -1} on miss),
         * and optional box face index {@code outFaceIdx[i]} ({@code 0=-Z, 1=+Z, 2=-Y, 3=+Y, 4=-X, 5=+X}).
         */
        public void intersectBatchWithFaces(
                float[] ox, float[] oy, float[] oz,
                float[] dx, float[] dy, float[] dz,
                float[] tNear, float[] tFar,
                float[] outT, int[] outBoxIdx, int[] outFaceIdx, int count) {
            intersectBatchWithFaces(ox, oy, oz, dx, dy, dz, tNear, tFar, outT, outBoxIdx, outFaceIdx, count, true);
        }

        /**
         * Batched SIMD closest-hit ray intersection ({@code rtcIntersect8} / {@code rtcIntersect16})
         * with explicit Embree 4 {@code RTCIntersectArguments} coherence hint
         * ({@code RTC_RAY_QUERY_FLAG_COHERENT} for primary/Fresnel rays vs {@code INCOHERENT} for diffuse bounces).
         */
        public void intersectBatchWithFaces(
                float[] ox, float[] oy, float[] oz,
                float[] dx, float[] dy, float[] dz,
                float[] tNear, float[] tFar,
                float[] outT, int[] outBoxIdx, int[] outFaceIdx, int count, boolean coherent) {
            if (count <= 0 || outT == null || outBoxIdx == null) return;
            int n = Math.min(count, Math.min(outT.length, outBoxIdx.length));
            if (outFaceIdx != null) {
                n = Math.min(n, outFaceIdx.length);
            }
            if (boxCount == 0 || closed.get()) {
                for (int i = 0; i < n; i++) {
                    outT[i] = tFar[i];
                    outBoxIdx[i] = -1;
                    if (outFaceIdx != null) outFaceIdx[i] = -1;
                }
                return;
            }
            WorldEngineCoordinator.recordEmbreeRays(n);

            lock.readLock().lock();
            try {
                if (!closed.get() && !scene.equals(MemorySegment.NULL)) {
                    if (NATIVE_RAY16 && n > 8) {
                        intersectBatch16Internal(ox, oy, oz, dx, dy, dz, tNear, tFar, outT, outBoxIdx, outFaceIdx, n, coherent);
                    } else if (NATIVE_RAY8) {
                        intersectBatch8Internal(ox, oy, oz, dx, dy, dz, tNear, tFar, outT, outBoxIdx, outFaceIdx, n, coherent);
                    } else {
                        intersectBatch16Internal(ox, oy, oz, dx, dy, dz, tNear, tFar, outT, outBoxIdx, outFaceIdx, n, coherent);
                    }
                    return;
                }
            } finally {
                lock.readLock().unlock();
            }

            RayHitResult tmp = new RayHitResult();
            for (int i = 0; i < n; i++) {
                intersectRayFallback(fallbackBounds, boxCount, ox[i], oy[i], oz[i], dx[i], dy[i], dz[i], tNear[i], tFar[i], tmp);
                outT[i] = tmp.hit ? tmp.t : tFar[i];
                outBoxIdx[i] = tmp.hit ? tmp.primIndex : -1;
                if (outFaceIdx != null) {
                    outFaceIdx[i] = tmp.hit ? tmp.faceIndex : -1;
                }
            }
        }

        private void intersectBatch8Internal(
                float[] ox, float[] oy, float[] oz,
                float[] dx, float[] dy, float[] dz,
                float[] tNear, float[] tFar,
                float[] outT, int[] outBoxIdx, int[] outFaceIdx, int n, boolean coherent) {
            EmbreeScratch sc = SCRATCH.get();
            MemorySegment valid = sc.valid8;
            MemorySegment rh8 = sc.rayHit8;
            MemorySegment ray8 = RTCRayHit8.ray(rh8);
            MemorySegment hit8 = RTCRayHit8.hit(rh8);
            MemorySegment args = coherent ? sc.intersectArgsCoherent : sc.intersectArgsIncoherent;
            int invalid = EmbreeNative.RTC_INVALID_GEOMETRY_ID();

            for (int base = 0; base < n; base += 8) {
                int lanes = Math.min(8, n - base);
                for (int l = 0; l < 8; l++) {
                    if (l < lanes) {
                        int idx = base + l;
                        valid.setAtIndex(ValueLayout.JAVA_INT, l, -1);
                        RTCRay8.org_x(ray8, l, ox[idx]);
                        RTCRay8.org_y(ray8, l, oy[idx]);
                        RTCRay8.org_z(ray8, l, oz[idx]);
                        RTCRay8.tnear(ray8, l, tNear[idx]);
                        RTCRay8.dir_x(ray8, l, dx[idx]);
                        RTCRay8.dir_y(ray8, l, dy[idx]);
                        RTCRay8.dir_z(ray8, l, dz[idx]);
                        RTCRay8.time(ray8, l, 0.0F);
                        RTCRay8.tfar(ray8, l, tFar[idx]);
                        RTCRay8.mask(ray8, l, -1);
                        RTCRay8.id(ray8, l, idx);
                        RTCRay8.flags(ray8, l, 0);
                        RTCHit8.geomID(hit8, l, invalid);
                        RTCHit8.primID(hit8, l, invalid);
                        RTCHit8.instID(hit8, 0L, l, invalid);
                    } else {
                        valid.setAtIndex(ValueLayout.JAVA_INT, l, 0);
                    }
                }
                EmbreeNative.rtcIntersect8(valid, scene, rh8, args);
                for (int l = 0; l < lanes; l++) {
                    int idx = base + l;
                    if (RTCHit8.geomID(hit8, l) != invalid) {
                        int primId = RTCHit8.primID(hit8, l);
                        outT[idx] = RTCRay8.tfar(ray8, l);
                        outBoxIdx[idx] = primId / 6;
                        if (outFaceIdx != null) outFaceIdx[idx] = primId % 6;
                    } else {
                        outT[idx] = tFar[idx];
                        outBoxIdx[idx] = -1;
                        if (outFaceIdx != null) outFaceIdx[idx] = -1;
                    }
                }
            }
        }

        private void intersectBatch16Internal(
                float[] ox, float[] oy, float[] oz,
                float[] dx, float[] dy, float[] dz,
                float[] tNear, float[] tFar,
                float[] outT, int[] outBoxIdx, int[] outFaceIdx, int n, boolean coherent) {
            EmbreeScratch sc = SCRATCH.get();
            MemorySegment valid = sc.valid16;
            MemorySegment rh16 = sc.rayHit16;
            MemorySegment ray16 = RTCRayHit16.ray(rh16);
            MemorySegment hit16 = RTCRayHit16.hit(rh16);
            MemorySegment args = coherent ? sc.intersectArgsCoherent : sc.intersectArgsIncoherent;
            int invalid = EmbreeNative.RTC_INVALID_GEOMETRY_ID();

            for (int base = 0; base < n; base += 16) {
                int lanes = Math.min(16, n - base);
                for (int l = 0; l < 16; l++) {
                    if (l < lanes) {
                        int idx = base + l;
                        valid.setAtIndex(ValueLayout.JAVA_INT, l, -1);
                        RTCRay16.org_x(ray16, l, ox[idx]);
                        RTCRay16.org_y(ray16, l, oy[idx]);
                        RTCRay16.org_z(ray16, l, oz[idx]);
                        RTCRay16.tnear(ray16, l, tNear[idx]);
                        RTCRay16.dir_x(ray16, l, dx[idx]);
                        RTCRay16.dir_y(ray16, l, dy[idx]);
                        RTCRay16.dir_z(ray16, l, dz[idx]);
                        RTCRay16.time(ray16, l, 0.0F);
                        RTCRay16.tfar(ray16, l, tFar[idx]);
                        RTCRay16.mask(ray16, l, -1);
                        RTCRay16.id(ray16, l, idx);
                        RTCRay16.flags(ray16, l, 0);
                        RTCHit16.geomID(hit16, l, invalid);
                        RTCHit16.primID(hit16, l, invalid);
                        RTCHit16.instID(hit16, 0L, l, invalid);
                    } else {
                        valid.setAtIndex(ValueLayout.JAVA_INT, l, 0);
                    }
                }
                EmbreeNative.rtcIntersect16(valid, scene, rh16, args);
                for (int l = 0; l < lanes; l++) {
                    int idx = base + l;
                    if (RTCHit16.geomID(hit16, l) != invalid) {
                        int primId = RTCHit16.primID(hit16, l);
                        outT[idx] = RTCRay16.tfar(ray16, l);
                        outBoxIdx[idx] = primId / 6;
                        if (outFaceIdx != null) outFaceIdx[idx] = primId % 6;
                    } else {
                        outT[idx] = tFar[idx];
                        outBoxIdx[idx] = -1;
                        if (outFaceIdx != null) outFaceIdx[idx] = -1;
                    }
                }
            }
        }

        /**
         * Returns the underlying native {@code RTCScene} pointer (or {@code MemorySegment.NULL}).
         */
        public MemorySegment getNativeScene() {
            return closed.get() ? MemorySegment.NULL : scene;
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            lock.writeLock().lock();
            try {
                if (!scene.equals(MemorySegment.NULL)) {
                    EmbreeNative.rtcReleaseScene(scene);
                }
            } catch (Throwable ignored) {
            } finally {
                lock.writeLock().unlock();
            }
        }
    }

    /**
     * Embree 4 {@code RTC_GEOMETRY_TYPE_GRID} terrain/water heightfield BVH scene.
     * Uses a single {@link RTCGrid} descriptor + shared vertex array (saving dramatic memory vs explicit triangles)
     * with {@code RTC_SCENE_FLAG_DYNAMIC} and {@code RTC_BUILD_QUALITY_REFIT} for fast in-place height updates.
     */
    public static final class TerrainGridScene implements AutoCloseable {
        private final int width;
        private final int height;
        private final float originX;
        private final float originZ;
        private final float cellSizeX;
        private final float cellSizeZ;
        private final float[] heightsY;
        private final MemorySegment scene;
        private final MemorySegment gridGeom;
        private final MemorySegment vertexBuf;
        private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
        private final AtomicBoolean closed = new AtomicBoolean(false);

        public TerrainGridScene(
                int width, int height,
                float originX, float originZ,
                float cellSizeX, float cellSizeZ,
                float[] initialHeightsY) {
            this.width = Math.max(2, width);
            this.height = Math.max(2, height);
            this.originX = originX;
            this.originZ = originZ;
            this.cellSizeX = cellSizeX;
            this.cellSizeZ = cellSizeZ;
            int vertCount = this.width * this.height;
            this.heightsY = new float[vertCount];
            if (initialHeightsY != null) {
                System.arraycopy(initialHeightsY, 0, this.heightsY, 0, Math.min(vertCount, initialHeightsY.length));
            }

            MemorySegment sc = MemorySegment.NULL;
            MemorySegment gm = MemorySegment.NULL;
            MemorySegment vBuf = MemorySegment.NULL;

            if (AVAILABLE) {
                try {
                    sc = EmbreeNative.rtcNewScene(DEVICE);
                    EmbreeNative.rtcSetSceneFlags(sc, EmbreeNative.RTC_SCENE_FLAG_DYNAMIC() | EmbreeNative.RTC_SCENE_FLAG_ROBUST());
                    EmbreeNative.rtcSetSceneBuildQuality(sc, EmbreeNative.RTC_BUILD_QUALITY_LOW());

                    gm = EmbreeNative.rtcNewGeometry(DEVICE, EmbreeNative.RTC_GEOMETRY_TYPE_GRID());
                    EmbreeNative.rtcSetGeometryBuildQuality(gm, EmbreeNative.RTC_BUILD_QUALITY_REFIT());

                    vBuf = EmbreeNative.rtcSetNewGeometryBuffer(
                            gm, EmbreeNative.RTC_BUFFER_TYPE_VERTEX(), 0,
                            EmbreeNative.RTC_FORMAT_FLOAT3(), 16L, vertCount).reinterpret((long) vertCount * 16L);

                    for (int z = 0; z < this.height; z++) {
                        float wz = originZ + z * cellSizeZ;
                        for (int x = 0; x < this.width; x++) {
                            int idx = z * this.width + x;
                            float wx = originX + x * cellSizeX;
                            EmbreeWorldAccelerator.putVert(vBuf, idx, wx, this.heightsY[idx], wz);
                        }
                    }

                    long gridStructBytes = RTCGrid.layout().byteSize();
                    MemorySegment gBuf = EmbreeNative.rtcSetNewGeometryBuffer(
                            gm, EmbreeNative.RTC_BUFFER_TYPE_GRID(), 0,
                            EmbreeNative.RTC_FORMAT_GRID(), gridStructBytes, 1L).reinterpret(gridStructBytes);
                    RTCGrid.startVertexID(gBuf, 0);
                    RTCGrid.stride(gBuf, this.width);
                    RTCGrid.width(gBuf, (short) this.width);
                    RTCGrid.height(gBuf, (short) this.height);

                    EmbreeNative.rtcCommitGeometry(gm);
                    EmbreeNative.rtcAttachGeometry(sc, gm);
                    EmbreeNative.rtcJoinCommitScene(sc);
                } catch (Throwable t) {
                    LOGGER.warn("[EmbreeWorldAccelerator] TerrainGridScene build failed, using fallback: {}", t.getMessage());
                    if (!gm.equals(MemorySegment.NULL)) {
                        try {
                            EmbreeNative.rtcReleaseGeometry(gm);
                        } catch (Throwable ignored) {
                        }
                    }
                    if (!sc.equals(MemorySegment.NULL)) {
                        try {
                            EmbreeNative.rtcReleaseScene(sc);
                        } catch (Throwable ignored) {
                        }
                    }
                    gm = MemorySegment.NULL;
                    sc = MemorySegment.NULL;
                    vBuf = MemorySegment.NULL;
                }
            }

            this.scene = sc;
            this.gridGeom = gm;
            this.vertexBuf = vBuf;
        }

        private static float intersectTriangleMoller(
                float ox, float oy, float oz, float dx, float dy, float dz,
                float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz,
                float tNear, float tBest) {
            float e1x = bx - ax, e1y = by - ay, e1z = bz - az;
            float e2x = cx - ax, e2y = cy - ay, e2z = cz - az;
            float px = dy * e2z - dz * e2y;
            float py = dz * e2x - dx * e2z;
            float pz = dx * e2y - dy * e2x;
            float det = e1x * px + e1y * py + e1z * pz;
            if (Math.abs(det) < 1e-8F) return Float.POSITIVE_INFINITY;
            float invDet = 1.0F / det;
            float tx = ox - ax, ty = oy - ay, tz = oz - az;
            float u = (tx * px + ty * py + tz * pz) * invDet;
            if (u < 0.0F || u > 1.0F) return Float.POSITIVE_INFINITY;
            float qx = ty * e1z - tz * e1y;
            float qy = tz * e1x - tx * e1z;
            float qz = tx * e1y - ty * e1x;
            float v = (dx * qx + dy * qy + dz * qz) * invDet;
            if (v < 0.0F || u + v > 1.0F) return Float.POSITIVE_INFINITY;
            float t = (e2x * qx + e2y * qy + e2z * qz) * invDet;
            return (t >= tNear && t < tBest) ? t : Float.POSITIVE_INFINITY;
        }

        public boolean isNative() {
            return !closed.get() && !scene.equals(MemorySegment.NULL);
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }

        /**
         * Updates grid vertex Y elevations in-place and triggers an Embree {@code RTC_BUILD_QUALITY_REFIT} refit.
         */
        public boolean updateHeights(float[] newHeightsY) {
            if (closed.get() || newHeightsY == null || newHeightsY.length < width * height) {
                return false;
            }
            lock.writeLock().lock();
            try {
                if (closed.get()) return false;
                System.arraycopy(newHeightsY, 0, heightsY, 0, width * height);
                if (!scene.equals(MemorySegment.NULL) && !gridGeom.equals(MemorySegment.NULL) && !vertexBuf.equals(MemorySegment.NULL)) {
                    for (int i = 0; i < heightsY.length; i++) {
                        vertexBuf.set(ValueLayout.JAVA_FLOAT, (long) i * 16L + 4L, heightsY[i]);
                    }
                    EmbreeNative.rtcUpdateGeometryBuffer(gridGeom, EmbreeNative.RTC_BUFFER_TYPE_VERTEX(), 0);
                    EmbreeNative.rtcCommitGeometry(gridGeom);
                    EmbreeNative.rtcCommitScene(scene);
                }
                return true;
            } finally {
                lock.writeLock().unlock();
            }
        }

        public void raycast(
                float ox, float oy, float oz,
                float dx, float dy, float dz,
                float tNear, float tFar,
                RayHitResult out) {
            out.reset();
            if (closed.get()) return;
            WorldEngineCoordinator.recordEmbreeRays(1);

            lock.readLock().lock();
            try {
                if (!closed.get() && !scene.equals(MemorySegment.NULL)) {
                    EmbreeScratch sc = SCRATCH.get();
                    MemorySegment rh = sc.rayHit1;
                    MemorySegment ray = RTCRayHit.ray(rh);
                    MemorySegment hit = RTCRayHit.hit(rh);
                    initRayHit1(ray, hit, ox, oy, oz, dx, dy, dz, tNear, tFar);

                    int invalid = EmbreeNative.RTC_INVALID_GEOMETRY_ID();
                    EmbreeNative.rtcIntersect1(scene, rh, MemorySegment.NULL);
                    if (RTCHit.geomID(hit) != invalid) {
                        out.hit = true;
                        out.t = RTCRay.tfar(ray);
                        out.primIndex = RTCHit.primID(hit);
                        out.ngX = RTCHit.Ng_x(hit);
                        out.ngY = RTCHit.Ng_y(hit);
                        out.ngZ = RTCHit.Ng_z(hit);
                    }
                    return;
                }
            } finally {
                lock.readLock().unlock();
            }

            // Software heightfield quad-pair fallback when native Embree is unavailable
            float bestT = tFar;
            for (int z = 0; z < height - 1; z++) {
                float z0 = originZ + z * cellSizeZ;
                float z1 = z0 + cellSizeZ;
                for (int x = 0; x < width - 1; x++) {
                    float x0 = originX + x * cellSizeX;
                    float x1 = x0 + cellSizeX;
                    float y00 = heightsY[z * width + x];
                    float y10 = heightsY[z * width + x + 1];
                    float y01 = heightsY[(z + 1) * width + x];
                    float y11 = heightsY[(z + 1) * width + x + 1];
                    float t0 = intersectTriangleMoller(ox, oy, oz, dx, dy, dz, x0, y00, z0, x1, y10, z0, x1, y11, z1, tNear, bestT);
                    if (t0 < bestT) {
                        bestT = t0;
                        out.hit = true;
                        out.t = t0;
                        out.primIndex = z * (width - 1) + x;
                        out.ngY = 1.0F;
                    }
                    float t1 = intersectTriangleMoller(ox, oy, oz, dx, dy, dz, x0, y00, z0, x1, y11, z1, x0, y01, z1, tNear, bestT);
                    if (t1 < bestT) {
                        bestT = t1;
                        out.hit = true;
                        out.t = t1;
                        out.primIndex = z * (width - 1) + x;
                        out.ngY = 1.0F;
                    }
                }
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            lock.writeLock().lock();
            try {
                if (!gridGeom.equals(MemorySegment.NULL)) {
                    EmbreeNative.rtcReleaseGeometry(gridGeom);
                }
                if (!scene.equals(MemorySegment.NULL)) {
                    EmbreeNative.rtcReleaseScene(scene);
                }
            } catch (Throwable ignored) {
            } finally {
                lock.writeLock().unlock();
            }
        }
    }

    /**
     * Embree 4 {@code RTC_GEOMETRY_TYPE_INSTANCE} two-level TLAS sharing one template {@link VoxelRayScene}
     * across {@code N} rigid {@code 4x4} row-major transforms with {@code RTC_BUILD_QUALITY_REFIT}.
     */
    public static final class InstancedPropScene implements AutoCloseable {
        private final VoxelRayScene template;
        private final int instanceCount;
        private final float[][] transformsRowMajor;
        private final MemorySegment topScene;
        private final MemorySegment[] instanceGeoms;
        private final Arena xfmArena;
        private final MemorySegment xfmStaging;
        private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
        private final AtomicBoolean closed = new AtomicBoolean(false);

        public InstancedPropScene(VoxelRayScene template, float[][] transformsRowMajor4x4) {
            this.template = template;
            this.instanceCount = transformsRowMajor4x4 == null ? 0 : transformsRowMajor4x4.length;
            this.transformsRowMajor = new float[this.instanceCount][16];
            for (int i = 0; i < this.instanceCount; i++) {
                if (transformsRowMajor4x4[i] != null && transformsRowMajor4x4[i].length >= 16) {
                    System.arraycopy(transformsRowMajor4x4[i], 0, this.transformsRowMajor[i], 0, 16);
                } else {
                    this.transformsRowMajor[i][0] = 1.0F;
                    this.transformsRowMajor[i][5] = 1.0F;
                    this.transformsRowMajor[i][10] = 1.0F;
                    this.transformsRowMajor[i][15] = 1.0F;
                }
            }

            MemorySegment top = MemorySegment.NULL;
            MemorySegment[] geoms = new MemorySegment[this.instanceCount];
            java.util.Arrays.fill(geoms, MemorySegment.NULL);
            Arena ar = null;
            MemorySegment xfmBuf = MemorySegment.NULL;

            if (AVAILABLE && this.instanceCount > 0 && template != null && template.isNative()) {
                try {
                    ar = TbbArena.ofShared();
                    xfmBuf = ar.allocate(ValueLayout.JAVA_FLOAT, 16L);
                    top = EmbreeNative.rtcNewScene(DEVICE);
                    EmbreeNative.rtcSetSceneFlags(top, EmbreeNative.RTC_SCENE_FLAG_DYNAMIC() | EmbreeNative.RTC_SCENE_FLAG_ROBUST());
                    EmbreeNative.rtcSetSceneBuildQuality(top, EmbreeNative.RTC_BUILD_QUALITY_LOW());

                    MemorySegment templateScene = template.getNativeScene();
                    for (int i = 0; i < this.instanceCount; i++) {
                        MemorySegment inst = EmbreeNative.rtcNewGeometry(DEVICE, EmbreeNative.RTC_GEOMETRY_TYPE_INSTANCE());
                        EmbreeNative.rtcSetGeometryInstancedScene(inst, templateScene);
                        EmbreeNative.rtcSetGeometryBuildQuality(inst, EmbreeNative.RTC_BUILD_QUALITY_LOW());
                        MemorySegment.copy(this.transformsRowMajor[i], 0, xfmBuf, ValueLayout.JAVA_FLOAT, 0L, 12);
                        EmbreeNative.rtcSetGeometryTransform(inst, 0, EmbreeNative.RTC_FORMAT_FLOAT3X4_ROW_MAJOR(), xfmBuf);
                        EmbreeNative.rtcCommitGeometry(inst);
                        EmbreeNative.rtcAttachGeometryByID(top, inst, i);
                        geoms[i] = inst;
                    }
                    EmbreeNative.rtcJoinCommitScene(top);
                } catch (Throwable t) {
                    LOGGER.warn("[EmbreeWorldAccelerator] InstancedPropScene build failed: {}", t.getMessage());
                    for (MemorySegment g : geoms) {
                        if (!g.equals(MemorySegment.NULL)) {
                            try {
                                EmbreeNative.rtcReleaseGeometry(g);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                    java.util.Arrays.fill(geoms, MemorySegment.NULL);
                    if (!top.equals(MemorySegment.NULL)) {
                        try {
                            EmbreeNative.rtcReleaseScene(top);
                        } catch (Throwable ignored) {
                        }
                    }
                    if (ar != null) {
                        try {
                            ar.close();
                        } catch (Throwable ignored) {
                        }
                    }
                    top = MemorySegment.NULL;
                    ar = null;
                    xfmBuf = MemorySegment.NULL;
                }
            }

            this.topScene = top;
            this.instanceGeoms = geoms;
            this.xfmArena = ar;
            this.xfmStaging = xfmBuf;
        }

        public boolean isNative() {
            return !closed.get() && !topScene.equals(MemorySegment.NULL);
        }

        public int getInstanceCount() {
            return instanceCount;
        }

        /**
         * Updates instance {@code idx}'s transform and triggers a fast TLAS {@code rtcCommitScene} refit.
         */
        public boolean updateInstanceTransform(int instanceIdx, float[] rowMajor4x4) {
            if (closed.get() || instanceIdx < 0 || instanceIdx >= instanceCount || rowMajor4x4 == null || rowMajor4x4.length < 16) {
                return false;
            }
            lock.writeLock().lock();
            try {
                if (closed.get()) return false;
                System.arraycopy(rowMajor4x4, 0, transformsRowMajor[instanceIdx], 0, 16);
                if (!topScene.equals(MemorySegment.NULL) && !instanceGeoms[instanceIdx].equals(MemorySegment.NULL)) {
                    MemorySegment.copy(rowMajor4x4, 0, xfmStaging, ValueLayout.JAVA_FLOAT, 0L, 12);
                    EmbreeNative.rtcSetGeometryTransform(
                            instanceGeoms[instanceIdx], 0, EmbreeNative.RTC_FORMAT_FLOAT3X4_ROW_MAJOR(), xfmStaging);
                    EmbreeNative.rtcCommitGeometry(instanceGeoms[instanceIdx]);
                    EmbreeNative.rtcCommitScene(topScene);
                }
                return true;
            } finally {
                lock.writeLock().unlock();
            }
        }

        public void raycast(
                float ox, float oy, float oz,
                float dx, float dy, float dz,
                float tNear, float tFar,
                RayHitResult out) {
            out.reset();
            if (closed.get() || instanceCount == 0 || template == null) return;
            WorldEngineCoordinator.recordEmbreeRays(1);

            lock.readLock().lock();
            try {
                if (!closed.get() && !topScene.equals(MemorySegment.NULL)) {
                    EmbreeScratch sc = SCRATCH.get();
                    MemorySegment rh = sc.rayHit1;
                    MemorySegment ray = RTCRayHit.ray(rh);
                    MemorySegment hit = RTCRayHit.hit(rh);
                    initRayHit1(ray, hit, ox, oy, oz, dx, dy, dz, tNear, tFar);

                    int invalid = EmbreeNative.RTC_INVALID_GEOMETRY_ID();
                    EmbreeNative.rtcIntersect1(topScene, rh, MemorySegment.NULL);
                    if (RTCHit.geomID(hit) != invalid) {
                        int primId = RTCHit.primID(hit);
                        out.hit = true;
                        out.t = RTCRay.tfar(ray);
                        out.instIndex = RTCHit.instID(hit, 0L);
                        out.primIndex = primId / 6;
                        out.faceIndex = primId % 6;
                        out.ngX = RTCHit.Ng_x(hit);
                        out.ngY = RTCHit.Ng_y(hit);
                        out.ngZ = RTCHit.Ng_z(hit);
                    }
                    return;
                }
            } finally {
                lock.readLock().unlock();
            }

            // Software translation/rigid-transform fallback using template raycast
            RayHitResult local = new RayHitResult();
            float bestT = tFar;
            for (int i = 0; i < instanceCount; i++) {
                float[] m = transformsRowMajor[i];
                // Rigid inverse for orthonormal upper 3x3 + translation column m[3], m[7], m[11]
                float tx = ox - m[3], ty = oy - m[7], tz = oz - m[11];
                float lox = m[0] * tx + m[4] * ty + m[8] * tz;
                float loy = m[1] * tx + m[5] * ty + m[9] * tz;
                float loz = m[2] * tx + m[6] * ty + m[10] * tz;
                float ldx = m[0] * dx + m[4] * dy + m[8] * dz;
                float ldy = m[1] * dx + m[5] * dy + m[9] * dz;
                float ldz = m[2] * dx + m[6] * dy + m[10] * dz;
                template.intersectRay(lox, loy, loz, ldx, ldy, ldz, tNear, bestT, local);
                if (local.hit && local.t < bestT) {
                    bestT = local.t;
                    out.hit = true;
                    out.t = local.t;
                    out.instIndex = i;
                    out.primIndex = local.primIndex;
                    out.faceIndex = local.faceIndex;
                    out.ngX = m[0] * local.ngX + m[1] * local.ngY + m[2] * local.ngZ;
                    out.ngY = m[4] * local.ngX + m[5] * local.ngY + m[6] * local.ngZ;
                    out.ngZ = m[8] * local.ngX + m[9] * local.ngY + m[10] * local.ngZ;
                }
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            lock.writeLock().lock();
            try {
                for (MemorySegment g : instanceGeoms) {
                    if (!g.equals(MemorySegment.NULL)) {
                        EmbreeNative.rtcReleaseGeometry(g);
                    }
                }
                if (!topScene.equals(MemorySegment.NULL)) {
                    EmbreeNative.rtcReleaseScene(topScene);
                }
                if (xfmArena != null) {
                    xfmArena.close();
                }
            } catch (Throwable ignored) {
            } finally {
                lock.writeLock().unlock();
            }
        }
    }

    private static boolean isOccludedFallback(
            float[] bounds, int count,
            float ox, float oy, float oz,
            float dx, float dy, float dz,
            float tNear, float tFar) {
        for (int i = 0; i < count; i++) {
            int o = i * 6;
            if (rayIntersectsAABB(ox, oy, oz, dx, dy, dz, tNear, tFar,
                    bounds[o], bounds[o + 1], bounds[o + 2], bounds[o + 3], bounds[o + 4], bounds[o + 5])) {
                return true;
            }
        }
        return false;
    }
}
