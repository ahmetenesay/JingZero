package net.chiretallyn.jing_zero.physics.fracture;

import net.chiretallyn.bepu.physics.collidables.ConvexHull;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.physics.fracture.ShardMaterialProfile.ShardMorphology;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * <h1>VoronoiShardPrototypePool</h1>
 * Non-deterministic 7-morphology 3D convex polyhedron synthesizer &amp; rotating GPU {@link VulkanBLAS} pool.
 * <p>
 * Guarantees:
 * <ul>
 *   <li><b>100% Non-Deterministic Shapes:</b> Every slot draws live entropy from {@link ThreadLocalRandom}
 *       mixed with {@link System#nanoTime()} and a monotonic counter.</li>
 *   <li><b>Extreme Shape &amp; Size Diversity:</b> Distributes 64 rolling slots across 7 distinct physical
 *       fracture morphologies ({@link ShardMorphology}): cleaved block chunks, fibrous wood splinters,
 *       razor-thin glass blades, broad layered slabs, granular soil clods, multi-faceted jagged rocks,
 *       and paper-thin fluttering foliage chips — paired with 3 exact 1:1 physical-visual size tiers.</li>
 *   <li><b>Sub-Millimeter BEPU Collider Alignment:</b> Vertices are shifted to the exact BEPU
 *       {@link ConvexHull} center of mass so flat faces rest completely flush on terrain with zero gap.</li>
 * </ul>
 */
public final class VoronoiShardPrototypePool {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-ShardPool");
    private static final VoronoiShardPrototypePool INSTANCE = new VoronoiShardPrototypePool();

    private static final int MAX_SLOTS = JZPhysicsConfig.MAX_PROTOTYPE_COUNT; // 64
    private static final float EPS = 1e-5f;
    private static final float DEDUP_DIST_SQ = 1e-6f;
    private static final int RETIRE_GRACE_FRAMES = 6;

    /**
     * Five discrete physical-visual BEPU size tiers spanning ~3 cm crumbs/pebbles up to ~0.85 m cleaved slabs
     * (paired with 1 mm .. 4 cm micro-dust/sand specks in BlockFractureManager), keeping every BEPU ConvexHull
     * collider 1:1 aligned with its VulkanBLAS triangles (zero floating gap!).
     */
    public static final float[] SIZE_TIER_SCALES = {0.14f, 0.30f, 0.56f, 0.92f, 1.48f};
    public static final int SIZE_TIER_COUNT = SIZE_TIER_SCALES.length;

    private final ShardSlot[] slots = new ShardSlot[MAX_SLOTS];
    private final List<RetiredBlas> retiredBlasQueue = new ArrayList<>();
    private final AtomicLong totalShapesGenerated = new AtomicLong(0L);
    private final AtomicBoolean bgSynthQueued = new AtomicBoolean(false);
    private volatile int cachedTriangleCap = 96;
    private volatile long lastRefreshNanos = 0L;
    private volatile int rotatingCursor = 0;

    private VoronoiShardPrototypePool() {
    }

    public static VoronoiShardPrototypePool getInstance() {
        return INSTANCE;
    }

    public static ShardMorphology morphologyForSlot(int slotIndex) {
        ShardMorphology[] all = ShardMorphology.values();
        // Weighted distribution across 64 slots favoring rich rocks/chunks/slabs/splinters/glass/clumps/leaves
        int m = Math.floorMod(slotIndex, 16);
        return switch (m) {
            case 0, 1, 2 -> ShardMorphology.BLOCK_CHUNK;
            case 3, 4, 5 -> ShardMorphology.JAGGED_ROCK;
            case 6, 7 -> ShardMorphology.FLAT_SLAB;
            case 8, 9, 10 -> ShardMorphology.LONG_SPLINTER;
            case 11, 12 -> ShardMorphology.SHARP_GLASS_SHARD;
            case 13, 14 -> ShardMorphology.GRANULAR_CLUMP;
            default -> ShardMorphology.LEAF_CHIP;
        };
    }

    private static ShardMeshData bakePolyhedronToMeshData(
            long seed, ShardMorphology morphology, List<PolyFace> poly, int maxTris) {
        List<float[]> uniqueHull = new ArrayList<>();
        for (PolyFace f : poly) {
            for (float[] v : f.verts) {
                boolean found = false;
                for (float[] q : uniqueHull) {
                    float dx = v[0] - q[0], dy = v[1] - q[1], dz = v[2] - q[2];
                    if (dx * dx + dy * dy + dz * dz <= DEDUP_DIST_SQ) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    uniqueHull.add(new float[]{v[0], v[1], v[2]});
                }
            }
        }
        if (uniqueHull.size() < 4) {
            return null;
        }

        // Compute exact tetrahedral volume-weighted center of mass so BEPU ConvexHull center == BLAS origin (0,0,0)!
        double volSum6 = 0.0;
        double comX = 0.0, comY = 0.0, comZ = 0.0;
        float[] refPt = uniqueHull.get(0);
        for (PolyFace f : poly) {
            int fn = f.verts.size();
            if (fn < 3) continue;
            float[] v0 = f.verts.get(0);
            float[] v1 = f.verts.get(1);
            float[] v2 = f.verts.get(2);
            float e1x = v1[0] - v0[0], e1y = v1[1] - v0[1], e1z = v1[2] - v0[2];
            float e2x = v2[0] - v0[0], e2y = v2[1] - v0[1], e2z = v2[2] - v0[2];
            float fnx = e1y * e2z - e1z * e2y;
            float fny = e1z * e2x - e1x * e2z;
            float fnz = e1x * e2y - e1y * e2x;
            boolean flip = (fnx * f.nx + fny * f.ny + fnz * f.nz) < 0.0f;

            for (int j = 1; j < fn - 1; j++) {
                float[] a = f.verts.get(0);
                float[] b = flip ? f.verts.get(j + 1) : f.verts.get(j);
                float[] c = flip ? f.verts.get(j) : f.verts.get(j + 1);
                double ax = a[0] - refPt[0], ay = a[1] - refPt[1], az = a[2] - refPt[2];
                double bx = b[0] - refPt[0], by = b[1] - refPt[1], bz = b[2] - refPt[2];
                double cxv = c[0] - refPt[0], cyv = c[1] - refPt[1], czv = c[2] - refPt[2];
                double v6 = ax * (by * czv - bz * cyv) + ay * (bz * cxv - bx * czv) + az * (bx * cyv - by * cxv);
                volSum6 += v6;
                comX += v6 * (ax + bx + cxv) * 0.25;
                comY += v6 * (ay + by + cyv) * 0.25;
                comZ += v6 * (az + bz + czv) * 0.25;
            }
        }
        if (!Double.isFinite(volSum6) || volSum6 <= 6e-6) {
            return null;
        }
        float cx = (float) (refPt[0] + comX / volSum6);
        float cy = (float) (refPt[1] + comY / volSum6);
        float cz = (float) (refPt[2] + comZ / volSum6);

        int totalVerts = 0;
        int totalTris = 0;
        for (PolyFace f : poly) {
            if (f.verts.size() >= 3) {
                totalVerts += f.verts.size();
                totalTris += f.verts.size() - 2;
            }
        }
        if (totalTris < 4 || totalTris > maxTris || totalVerts < 4) {
            return null;
        }

        float[] posArr = new float[totalVerts * 3];
        float[] normArr = new float[totalVerts * 3];
        float[] uvArr = new float[totalVerts * 2];
        int[] idxArr = new int[totalTris * 3];

        float maxRadiusSq = 0.0f;
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;

        for (float[] p : uniqueHull) {
            p[0] -= cx;
            p[1] -= cy;
            p[2] -= cz;
            minX = Math.min(minX, p[0]);
            maxX = Math.max(maxX, p[0]);
            minY = Math.min(minY, p[1]);
            maxY = Math.max(maxY, p[1]);
            minZ = Math.min(minZ, p[2]);
            maxZ = Math.max(maxZ, p[2]);
            maxRadiusSq = Math.max(maxRadiusSq, p[0] * p[0] + p[1] * p[1] + p[2] * p[2]);
        }

        int vCursor = 0;
        int iCursor = 0;
        double signedVolume6 = 0.0;

        for (PolyFace f : poly) {
            int fn = f.verts.size();
            if (fn < 3) continue;

            float[] v0 = f.verts.get(0);
            float[] v1 = f.verts.get(1);
            float[] v2 = f.verts.get(2);

            float e1x = v1[0] - v0[0], e1y = v1[1] - v0[1], e1z = v1[2] - v0[2];
            float e2x = v2[0] - v0[0], e2y = v2[1] - v0[1], e2z = v2[2] - v0[2];
            float fnx = e1y * e2z - e1z * e2y;
            float fny = e1z * e2x - e1x * e2z;
            float fnz = e1x * e2y - e1y * e2x;

            float fLen = (float) Math.sqrt(fnx * fnx + fny * fny + fnz * fnz);
            float ux = f.nx, uy = f.ny, uz = f.nz;
            float uLen = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
            if (uLen > EPS) {
                ux /= uLen;
                uy /= uLen;
                uz /= uLen;
            }
            boolean flip = (fLen > 1e-7f) && ((fnx * ux + fny * uy + fnz * uz) < 0.0f);

            float[] ref = (Math.abs(uy) < 0.9f) ? new float[]{0, 1, 0} : new float[]{1, 0, 0};
            float tx = ref[1] * uz - ref[2] * uy;
            float ty = ref[2] * ux - ref[0] * uz;
            float tz = ref[0] * uy - ref[1] * ux;
            float tl = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
            tx /= tl;
            ty /= tl;
            tz /= tl;
            float bx = uy * tz - uz * ty;
            float by = uz * tx - ux * tz;
            float bz = ux * ty - uy * tx;

            int baseVertex = vCursor;
            for (int j = 0; j < fn; j++) {
                float[] raw = f.verts.get(j);
                float px = raw[0] - cx;
                float py = raw[1] - cy;
                float pz = raw[2] - cz;

                posArr[vCursor * 3] = px;
                posArr[vCursor * 3 + 1] = py;
                posArr[vCursor * 3 + 2] = pz;

                normArr[vCursor * 3] = ux;
                normArr[vCursor * 3 + 1] = uy;
                normArr[vCursor * 3 + 2] = uz;

                float uu = Math.max(0.05f, Math.min(0.95f, 0.5f + (px * tx + py * ty + pz * tz) * 0.95f));
                float vv = Math.max(0.05f, Math.min(0.95f, 0.5f + (px * bx + py * by + pz * bz) * 0.95f));
                uvArr[vCursor * 2] = uu;
                uvArr[vCursor * 2 + 1] = vv;
                vCursor++;
            }

            for (int j = 1; j < fn - 1; j++) {
                int ia = baseVertex;
                int ib = flip ? (baseVertex + j + 1) : (baseVertex + j);
                int ic = flip ? (baseVertex + j) : (baseVertex + j + 1);
                idxArr[iCursor++] = ia;
                idxArr[iCursor++] = ib;
                idxArr[iCursor++] = ic;

                double ax = posArr[ia * 3], ay = posArr[ia * 3 + 1], az = posArr[ia * 3 + 2];
                double bxv = posArr[ib * 3], byv = posArr[ib * 3 + 1], bzv = posArr[ib * 3 + 2];
                double cxv = posArr[ic * 3], cyv = posArr[ic * 3 + 1], czv = posArr[ic * 3 + 2];
                signedVolume6 += ax * (byv * czv - bzv * cyv)
                        + ay * (bzv * cxv - bxv * czv)
                        + az * (bxv * cyv - byv * cxv);
            }
        }

        float volume = (float) (signedVolume6 / 6.0);
        if (!Float.isFinite(volume) || volume <= 1e-6f) {
            return null;
        }

        float[] hullFlat = new float[uniqueHull.size() * 3];
        long fingerprint = 0x517CC1B727220A95L ^ seed ^ (morphology.ordinal() * 0xBF58476D1CE4E5B9L);
        for (int i = 0; i < uniqueHull.size(); i++) {
            float[] p = uniqueHull.get(i);
            hullFlat[i * 3] = p[0];
            hullFlat[i * 3 + 1] = p[1];
            hullFlat[i * 3 + 2] = p[2];
            fingerprint = fingerprint * 6364136223846793005L
                    ^ (Float.floatToRawIntBits(p[0]) * 31L + Float.floatToRawIntBits(p[1]) * 131L + Float.floatToRawIntBits(p[2]));
        }

        float wx = Math.max(0.02f, maxX - minX);
        float wy = Math.max(0.02f, maxY - minY);
        float wz = Math.max(0.02f, maxZ - minZ);
        float mass = Math.max(0.02f, volume * 2.4f);
        float ix = (mass / 12.0f) * (wy * wy + wz * wz);
        float iy = (mass / 12.0f) * (wx * wx + wz * wz);
        float iz = (mass / 12.0f) * (wx * wx + wy * wy);

        return new ShardMeshData(
                seed,
                morphology,
                posArr,
                normArr,
                uvArr,
                idxArr,
                hullFlat,
                vCursor,
                totalTris,
                (float) Math.sqrt(Math.max(1e-5f, maxRadiusSq)),
                volume,
                1.0f / Math.max(1e-5f, ix),
                1.0f / Math.max(1e-5f, iy),
                1.0f / Math.max(1e-5f, iz),
                fingerprint
        );
    }

    public synchronized void ensureInitialized() {
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        int targetCount = Math.max(JZPhysicsConfig.MIN_PROTOTYPE_COUNT,
                Math.min(MAX_SLOTS, cfg.fracturePrototypeCount));
        int triCap = Math.max(JZPhysicsConfig.MIN_SHARD_TRIANGLES,
                Math.min(JZPhysicsConfig.MAX_SHARD_TRIANGLES, cfg.fractureShardMaxTriangles));
        cachedTriangleCap = triCap;

        for (int i = 0; i < targetCount; i++) {
            if (slots[i] == null) {
                slots[i] = new ShardSlot(i);
            }
            if (slots[i].meshData == null) {
                slots[i].meshData = generateNonDeterministicConvexShard(slots[i].morphology, triCap);
            }
        }
    }

    public ShardSlot pickRandomSlot() {
        return pickSlotForMorphologies(null);
    }

    /**
     * Picks a non-deterministic active slot matching the block material's preferred fracture morphologies
     * (e.g., splinters for wood, thin blades for glass, chunky slabs for stone, wafers for leaves).
     */
    public ShardSlot pickSlotForMorphologies(ShardMorphology[] preferred) {
        ensureInitialized();
        int count = Math.max(JZPhysicsConfig.MIN_PROTOTYPE_COUNT,
                Math.min(MAX_SLOTS, JZPhysicsConfig.getInstance().fracturePrototypeCount));
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        ShardSlot chosen = null;
        if (preferred != null && preferred.length > 0) {
            ShardMorphology want = preferred[rng.nextInt(preferred.length)];
            int start = rng.nextInt(count);
            for (int step = 0; step < count; step++) {
                int idx = (start + step) % count;
                ShardSlot cand = slots[idx];
                if (cand != null && cand.morphology == want) {
                    chosen = cand;
                    break;
                }
            }
        }
        if (chosen == null) {
            chosen = slots[rng.nextInt(count)];
        }
        maybeScheduleRollingRefresh(count);
        return chosen;
    }

    public ShardSlot getSlot(int index) {
        ensureInitialized();
        int safe = Math.floorMod(index, MAX_SLOTS);
        if (slots[safe] == null) {
            slots[safe] = new ShardSlot(safe);
            slots[safe].meshData = generateNonDeterministicConvexShard(slots[safe].morphology, cachedTriangleCap);
        }
        return slots[safe];
    }

    public synchronized void onConfigChanged() {
        int triCap = Math.max(JZPhysicsConfig.MIN_SHARD_TRIANGLES,
                Math.min(JZPhysicsConfig.MAX_SHARD_TRIANGLES, JZPhysicsConfig.getInstance().fractureShardMaxTriangles));
        if (triCap != cachedTriangleCap) {
            cachedTriangleCap = triCap;
            int count = Math.max(JZPhysicsConfig.MIN_PROTOTYPE_COUNT,
                    Math.min(MAX_SLOTS, JZPhysicsConfig.getInstance().fracturePrototypeCount));
            for (int i = 0; i < count; i++) {
                if (slots[i] == null) {
                    slots[i] = new ShardSlot(i);
                }
                slots[i].pendingMesh = generateNonDeterministicConvexShard(slots[i].morphology, triCap);
            }
        }
    }

    private static float randF(boolean useTrng, ThreadLocalRandom rng, float min, float max) {
        return useTrng
                ? net.chiretallyn.jing_zero.hardware.HardwareTrng.nextFloat(min, max)
                : rng.nextFloat(min, max);
    }

    private synchronized void deferDestroyBlas(VulkanBLAS blas) {
        if (blas != null) {
            retiredBlasQueue.add(new RetiredBlas(blas, RETIRE_GRACE_FRAMES));
        }
    }

    private static double randD(boolean useTrng, ThreadLocalRandom rng, double min, double max) {
        return useTrng
                ? net.chiretallyn.jing_zero.hardware.HardwareTrng.nextDouble(min, max)
                : rng.nextDouble(min, max);
    }

    public long getTotalShapesGenerated() {
        return totalShapesGenerated.get();
    }

    public synchronized void shutdown() {
        for (int i = 0; i < MAX_SLOTS; i++) {
            if (slots[i] != null) {
                slots[i].close();
                slots[i] = null;
            }
        }
        for (RetiredBlas entry : retiredBlasQueue) {
            try {
                entry.blas().destroy();
            } catch (Throwable ignored) {
            }
        }
        retiredBlasQueue.clear();
    }

    public ShardMeshData generateNonDeterministicConvexShard(int maxTriangles) {
        ShardMorphology[] all = ShardMorphology.values();
        return generateNonDeterministicConvexShard(all[ThreadLocalRandom.current().nextInt(all.length)], maxTriangles);
    }

    public synchronized void tickRenderThread(VulkanContext ctx) {
        if (!retiredBlasQueue.isEmpty()) {
            for (int i = retiredBlasQueue.size() - 1; i >= 0; i--) {
                RetiredBlas entry = retiredBlasQueue.get(i);
                if (entry.remainingGraceFrames() <= 1) {
                    try {
                        entry.blas().destroy();
                    } catch (Throwable ignored) {
                    }
                    retiredBlasQueue.remove(i);
                } else {
                    retiredBlasQueue.set(i, new RetiredBlas(entry.blas(), entry.remainingGraceFrames() - 1));
                }
            }
        }
        int rebuilt = 0;
        if (ctx != null && ctx.isInitialized() && ctx.isRayTracingEnabled()) {
            for (int i = 0; i < MAX_SLOTS && rebuilt < 2; i++) {
                ShardSlot slot = slots[i];
                if (slot != null && (slot.pendingMesh != null || (slot.blas == null && slot.meshData != null))) {
                    slot.getOrBuildBlasOnRenderThread(ctx);
                    rebuilt++;
                }
            }
        }
    }

    // =========================================================================
    // Non-Deterministic 7-Morphology Convex Polyhedron Synthesizer
    // =========================================================================

    /**
     * Immutable CPU convex polyhedron shard mesh verified for positive volume and exact BEPU hull alignment.
     */
    public record ShardMeshData(
            long generationSeed,
            ShardMorphology morphology,
            float[] positionsXyz,
            float[] normalsXyz,
            float[] uvs,
            int[] indices,
            float[] uniqueHullPoints,
            int vertexCount,
            int triangleCount,
            float boundingRadius,
            float signedVolume,
            float invInertiaX,
            float invInertiaY,
            float invInertiaZ,
            long geometryFingerprint
    ) {
        public ConvexHull createBepuConvexHull(BufferPool pool, Vector3 outCenter) {
            return createScaledBepuConvexHull(pool, 1.0f, outCenter);
        }

        public ConvexHull createScaledBepuConvexHull(BufferPool pool, float uniformScale, Vector3 outCenter) {
            int n = uniqueHullPoints.length / 3;
            Vector3[] pts = new Vector3[n];
            for (int i = 0; i < n; i++) {
                pts[i] = new Vector3(
                        uniqueHullPoints[i * 3] * uniformScale,
                        uniqueHullPoints[i * 3 + 1] * uniformScale,
                        uniqueHullPoints[i * 3 + 2] * uniformScale
                );
            }
            return new ConvexHull(pts, pool, outCenter);
        }
    }

    public static final class ShardSlot {
        public final int slotIndex;
        public final ShardMorphology morphology;
        private final Arena offHeapArena = Arena.ofShared();
        public volatile ShardMeshData meshData;
        public volatile VulkanBLAS blas;
        public volatile long meshVersion = 1L;
        private volatile ShardMeshData pendingMesh;

        ShardSlot(int slotIndex) {
            this.slotIndex = slotIndex;
            this.morphology = morphologyForSlot(slotIndex);
        }

        public VulkanBLAS getOrBuildBlasOnRenderThread(VulkanContext ctx) {
            ShardMeshData pending = pendingMesh;
            if (pending != null) {
                pendingMesh = null;
                rebuildBlasInternal(ctx, pending);
            } else if ((blas == null || blas.isDestroyed() || (!blas.isBuilt() && !blas.isPendingGpuBuild())) && meshData != null) {
                rebuildBlasInternal(ctx, meshData);
            }
            return blas;
        }

        private void rebuildBlasInternal(VulkanContext ctx, ShardMeshData data) {
            if (data == null || data.vertexCount() <= 0 || data.triangleCount() <= 0) {
                return;
            }
            if (ctx == null || !ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
                this.meshData = data;
                this.meshVersion++;
                return;
            }
            VulkanBLAS prev = this.blas;
            if (prev != null) {
                VoronoiShardPrototypePool.getInstance().deferDestroyBlas(prev);
            }

            try (Arena tmp = TbbArena.ofConfined()) {
                int vCount = data.vertexCount();
                int tCount = data.triangleCount();
                MemorySegment posFloat32 = tmp.allocate((long) vCount * 12L, 4L);
                MemorySegment packed16 = tmp.allocate((long) vCount * 16L, 16L);
                MemorySegment idx32 = tmp.allocate((long) tCount * 12L, 4L);

                float[] pos = data.positionsXyz();
                float[] norm = data.normalsXyz();
                float[] uv = data.uvs();
                for (int i = 0; i < vCount; i++) {
                    long pOff = (long) i * 12L;
                    posFloat32.set(ValueLayout.JAVA_FLOAT, pOff, pos[i * 3]);
                    posFloat32.set(ValueLayout.JAVA_FLOAT, pOff + 4L, pos[i * 3 + 1]);
                    posFloat32.set(ValueLayout.JAVA_FLOAT, pOff + 8L, pos[i * 3 + 2]);

                    long mOff = (long) i * 16L;
                    packed16.set(ValueLayout.JAVA_SHORT, mOff, Float.floatToFloat16(pos[i * 3]));
                    packed16.set(ValueLayout.JAVA_SHORT, mOff + 2L, Float.floatToFloat16(pos[i * 3 + 1]));
                    packed16.set(ValueLayout.JAVA_SHORT, mOff + 4L, Float.floatToFloat16(pos[i * 3 + 2]));
                    packed16.set(ValueLayout.JAVA_SHORT, mOff + 6L, Float.floatToFloat16(uv[i * 2]));
                    packed16.set(ValueLayout.JAVA_SHORT, mOff + 8L, Float.floatToFloat16(norm[i * 3]));
                    packed16.set(ValueLayout.JAVA_SHORT, mOff + 10L, Float.floatToFloat16(norm[i * 3 + 1]));
                    packed16.set(ValueLayout.JAVA_SHORT, mOff + 12L, Float.floatToFloat16(norm[i * 3 + 2]));
                    packed16.set(ValueLayout.JAVA_SHORT, mOff + 14L, Float.floatToFloat16(uv[i * 2 + 1]));
                }
                MemorySegment.copy(data.indices(), 0, idx32, ValueLayout.JAVA_INT, 0L, tCount * 3);

                VulkanBLAS nextBlas = new VulkanBLAS(ctx.getDevice(), VulkanBLAS.BuildProfile.DYNAMIC_ENTITY);
                nextBlas.buildEntityMeshFromHost(posFloat32, packed16, vCount, idx32, tCount);
                this.meshData = data;
                this.blas = nextBlas;
                this.meshVersion++;
            } catch (Throwable t) {
                LOGGER.warn("[ShardPool] BLAS build failed for slot {}: {}", slotIndex, t.getMessage());
            }
        }

        void close() {
            if (blas != null) {
                try {
                    blas.destroy();
                } catch (Throwable ignored) {
                }
                blas = null;
            }
            meshData = null;
            pendingMesh = null;
            if (offHeapArena.scope().isAlive()) {
                try {
                    offHeapArena.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private record RetiredBlas(VulkanBLAS blas, int remainingGraceFrames) {
    }

    private static List<PolyFace> createInitialBoxPolyhedron(float hx, float hy, float hz) {
        List<PolyFace> faces = new ArrayList<>(6);
        faces.add(new PolyFace(1, 0, 0, Arrays.asList(
                new float[]{hx, -hy, -hz}, new float[]{hx, hy, -hz}, new float[]{hx, hy, hz}, new float[]{hx, -hy, hz})));
        faces.add(new PolyFace(-1, 0, 0, Arrays.asList(
                new float[]{-hx, -hy, hz}, new float[]{-hx, hy, hz}, new float[]{-hx, hy, -hz}, new float[]{-hx, -hy, -hz})));
        faces.add(new PolyFace(0, 1, 0, Arrays.asList(
                new float[]{-hx, hy, hz}, new float[]{hx, hy, hz}, new float[]{hx, hy, -hz}, new float[]{-hx, hy, -hz})));
        faces.add(new PolyFace(0, -1, 0, Arrays.asList(
                new float[]{-hx, -hy, -hz}, new float[]{hx, -hy, -hz}, new float[]{hx, -hy, hz}, new float[]{-hx, -hy, hz})));
        faces.add(new PolyFace(0, 0, 1, Arrays.asList(
                new float[]{-hx, -hy, hz}, new float[]{hx, -hy, hz}, new float[]{hx, hy, hz}, new float[]{-hx, hy, hz})));
        faces.add(new PolyFace(0, 0, -1, Arrays.asList(
                new float[]{hx, -hy, -hz}, new float[]{-hx, -hy, -hz}, new float[]{-hx, hy, -hz}, new float[]{hx, hy, -hz})));
        return faces;
    }

    private static List<PolyFace> clipPolyhedronHalfSpace(
            List<PolyFace> poly, float nx, float ny, float nz, float d) {
        List<PolyFace> nextFaces = new ArrayList<>(poly.size() + 1);
        List<float[]> capPoints = new ArrayList<>(12);

        for (PolyFace face : poly) {
            List<float[]> clipped = clipPolygon(face.verts, nx, ny, nz, d, capPoints);
            if (clipped.size() >= 3) {
                nextFaces.add(new PolyFace(face.nx, face.ny, face.nz, clipped));
            }
        }

        List<float[]> uniqueCap = deduplicatePoints(capPoints);
        if (uniqueCap.size() >= 3) {
            float cx = 0, cy = 0, cz = 0;
            for (float[] p : uniqueCap) {
                cx += p[0];
                cy += p[1];
                cz += p[2];
            }
            float invN = 1.0f / uniqueCap.size();
            cx *= invN;
            cy *= invN;
            cz *= invN;

            float[] ref = (Math.abs(ny) < 0.9f) ? new float[]{0, 1, 0} : new float[]{1, 0, 0};
            float tx = ref[1] * nz - ref[2] * ny;
            float ty = ref[2] * nx - ref[0] * nz;
            float tz = ref[0] * ny - ref[1] * nx;
            float tLen = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
            if (tLen < EPS) return null;
            tx /= tLen;
            ty /= tLen;
            tz /= tLen;
            float bx = ny * tz - nz * ty;
            float by = nz * tx - nx * tz;
            float bz = nx * ty - ny * tx;

            final float fCx = cx, fCy = cy, fCz = cz;
            final float fTx = tx, fTy = ty, fTz = tz;
            final float fBx = bx, fBy = by, fBz = bz;

            record AngledPt(float[] p, double angle) {
            }
            List<AngledPt> sorted = new ArrayList<>(uniqueCap.size());
            for (float[] p : uniqueCap) {
                float rx = p[0] - fCx;
                float ry = p[1] - fCy;
                float rz = p[2] - fCz;
                double pu = rx * fTx + ry * fTy + rz * fTz;
                double pv = rx * fBx + ry * fBy + rz * fBz;
                sorted.add(new AngledPt(p, Math.atan2(pv, pu)));
            }
            sorted.sort(Comparator.comparingDouble(AngledPt::angle));
            List<float[]> capVerts = new ArrayList<>(sorted.size());
            for (AngledPt ap : sorted) {
                capVerts.add(ap.p());
            }
            nextFaces.add(new PolyFace(nx, ny, nz, capVerts));
        }

        return nextFaces;
    }

    private static List<float[]> clipPolygon(
            List<float[]> verts, float nx, float ny, float nz, float d, List<float[]> capPoints) {
        int n = verts.size();
        if (n < 3) return List.of();
        List<float[]> out = new ArrayList<>(n + 1);

        float[] prev = verts.get(n - 1);
        float prevDist = prev[0] * nx + prev[1] * ny + prev[2] * nz - d;
        boolean prevIn = prevDist <= EPS;

        for (int i = 0; i < n; i++) {
            float[] curr = verts.get(i);
            float currDist = curr[0] * nx + curr[1] * ny + curr[2] * nz - d;
            boolean currIn = currDist <= EPS;

            if (currIn != prevIn) {
                float denom = prevDist - currDist;
                float t = (Math.abs(denom) > 1e-8f) ? (prevDist / denom) : 0.5f;
                t = Math.max(0.0f, Math.min(1.0f, t));
                float[] inter = new float[]{
                        prev[0] + t * (curr[0] - prev[0]),
                        prev[1] + t * (curr[1] - prev[1]),
                        prev[2] + t * (curr[2] - prev[2])
                };
                out.add(inter);
                capPoints.add(inter);
            }
            if (currIn) {
                out.add(curr);
                if (Math.abs(currDist) <= 5e-4f) {
                    capPoints.add(curr);
                }
            }
            prev = curr;
            prevDist = currDist;
            prevIn = currIn;
        }
        return deduplicateConsecutive(out);
    }

    private static List<float[]> deduplicateConsecutive(List<float[]> pts) {
        if (pts.size() <= 1) return pts;
        List<float[]> res = new ArrayList<>(pts.size());
        for (float[] p : pts) {
            if (res.isEmpty()) {
                res.add(p);
            } else {
                float[] last = res.get(res.size() - 1);
                float dx = p[0] - last[0], dy = p[1] - last[1], dz = p[2] - last[2];
                if (dx * dx + dy * dy + dz * dz > DEDUP_DIST_SQ) {
                    res.add(p);
                }
            }
        }
        if (res.size() >= 2) {
            float[] first = res.get(0);
            float[] last = res.get(res.size() - 1);
            float dx = first[0] - last[0], dy = first[1] - last[1], dz = first[2] - last[2];
            if (dx * dx + dy * dy + dz * dz <= DEDUP_DIST_SQ) {
                res.remove(res.size() - 1);
            }
        }
        return res;
    }

    private static List<float[]> deduplicatePoints(List<float[]> pts) {
        List<float[]> out = new ArrayList<>(pts.size());
        for (float[] p : pts) {
            boolean dup = false;
            for (float[] q : out) {
                float dx = p[0] - q[0], dy = p[1] - q[1], dz = p[2] - q[2];
                if (dx * dx + dy * dy + dz * dz <= DEDUP_DIST_SQ) {
                    dup = true;
                    break;
                }
            }
            if (!dup) out.add(p);
        }
        return out;
    }

    private static int estimateTriangleCount(List<PolyFace> poly) {
        int tris = 0;
        for (PolyFace f : poly) {
            if (f.verts.size() >= 3) {
                tris += f.verts.size() - 2;
            }
        }
        return tris;
    }

    private void maybeScheduleRollingRefresh(int activeCount) {
        boolean useTrng = JZPhysicsConfig.getInstance().fractureRngMode == JZPhysicsConfig.RNG_MODE_TRUE_RANDOM;
        long intervalNs = useTrng ? 90_000_000L : 450_000_000L;
        long now = System.nanoTime();
        if (now - lastRefreshNanos < intervalNs) {
            return;
        }
        if (!bgSynthQueued.compareAndSet(false, true)) {
            return;
        }
        lastRefreshNanos = now;
        final int targetIdx = useTrng
                ? Math.floorMod(net.chiretallyn.jing_zero.hardware.HardwareTrng.nextInt(activeCount), activeCount)
                : Math.floorMod(rotatingCursor++, activeCount);
        final int triCap = cachedTriangleCap;
        try {
            TbbThreadingBridge.enqueueCompute(() -> {
                try {
                    ShardSlot target = slots[targetIdx];
                    if (target != null) {
                        target.pendingMesh = generateNonDeterministicConvexShard(target.morphology, triCap);
                    }
                } catch (Throwable ignored) {
                } finally {
                    bgSynthQueued.set(false);
                }
            });
        } catch (Throwable ignored) {
            bgSynthQueued.set(false);
        }
    }

    /**
     * Generates a fresh, non-deterministic watertight convex shard tailored to {@code morphology},
     * centered at its exact geometric/BEPU center of mass so resting contacts sit completely flush.
     */
    public ShardMeshData generateNonDeterministicConvexShard(ShardMorphology morphology, int maxTriangles) {
        int clampedMaxTris = Math.max(16, Math.min(128, maxTriangles));
        boolean useTrng = JZPhysicsConfig.getInstance().fractureRngMode == JZPhysicsConfig.RNG_MODE_TRUE_RANDOM;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        long seed = (useTrng
                ? net.chiretallyn.jing_zero.hardware.HardwareTrng.nextLong()
                : rng.nextLong())
                ^ System.nanoTime()
                ^ (totalShapesGenerated.incrementAndGet() * 0x9E3779B97F4A7C15L);

        for (int attempt = 0; attempt < 6; attempt++) {
            float hx, hy, hz;
            int minCuts, maxCuts;
            float cutMinFrac, cutMaxFrac;
            boolean biasRimCuts = false;

            switch (morphology) {
                case BLOCK_CHUNK -> {
                    // Recognizable cleaved block chunks with crisp flat exterior faces + chipped corners
                    hx = randF(useTrng, rng, 0.11f, 0.24f);
                    hy = randF(useTrng, rng, 0.09f, 0.22f);
                    hz = randF(useTrng, rng, 0.11f, 0.24f);
                    minCuts = 3;
                    maxCuts = 7;
                    cutMinFrac = 0.68f;
                    cutMaxFrac = 0.90f;
                }
                case LONG_SPLINTER -> {
                    // Long fibrous wood splinters / snapped beams (strong aspect ratio!)
                    hx = randF(useTrng, rng, 0.20f, 0.38f);
                    hy = randF(useTrng, rng, 0.032f, 0.068f);
                    hz = randF(useTrng, rng, 0.040f, 0.088f);
                    minCuts = 4;
                    maxCuts = 9;
                    cutMinFrac = 0.65f;
                    cutMaxFrac = 0.90f;
                }
                case SHARP_GLASS_SHARD -> {
                    // Razor-thin polygonal glass / ice blades with acute silhouette cuts
                    hx = randF(useTrng, rng, 0.10f, 0.24f);
                    hy = randF(useTrng, rng, 0.012f, 0.024f);
                    hz = randF(useTrng, rng, 0.09f, 0.22f);
                    minCuts = 5;
                    maxCuts = 10;
                    cutMinFrac = 0.58f;
                    cutMaxFrac = 0.86f;
                    biasRimCuts = true;
                }
                case FLAT_SLAB -> {
                    // Broad layered rock/slate/brick plates that slap flat onto the floor
                    hx = randF(useTrng, rng, 0.13f, 0.26f);
                    hy = randF(useTrng, rng, 0.030f, 0.068f);
                    hz = randF(useTrng, rng, 0.12f, 0.24f);
                    minCuts = 5;
                    maxCuts = 11;
                    cutMinFrac = 0.64f;
                    cutMaxFrac = 0.88f;
                    biasRimCuts = true;
                }
                case GRANULAR_CLUMP -> {
                    // Compact irregular soil/sand/gravel/snow aggregate clods
                    hx = randF(useTrng, rng, 0.06f, 0.13f);
                    hy = randF(useTrng, rng, 0.05f, 0.11f);
                    hz = randF(useTrng, rng, 0.06f, 0.13f);
                    minCuts = 8;
                    maxCuts = 15;
                    cutMinFrac = 0.60f;
                    cutMaxFrac = 0.86f;
                }
                case LEAF_CHIP -> {
                    // Delicate lightweight fluttering leaf/petal wafers
                    hx = randF(useTrng, rng, 0.07f, 0.15f);
                    hy = randF(useTrng, rng, 0.008f, 0.015f);
                    hz = randF(useTrng, rng, 0.06f, 0.13f);
                    minCuts = 4;
                    maxCuts = 8;
                    cutMinFrac = 0.62f;
                    cutMaxFrac = 0.88f;
                    biasRimCuts = true;
                }
                default -> { // JAGGED_ROCK
                    // Rich multi-faceted Voronoi rock polyhedra (high face complexity, NOT simple tetrahedra!)
                    hx = randF(useTrng, rng, 0.10f, 0.24f);
                    hy = randF(useTrng, rng, 0.09f, 0.21f);
                    hz = randF(useTrng, rng, 0.10f, 0.24f);
                    minCuts = (clampedMaxTris >= 96) ? 10 : 7;
                    maxCuts = (clampedMaxTris >= 96) ? 18 : 13;
                    cutMinFrac = 0.62f;
                    cutMaxFrac = 0.88f;
                }
            }

            List<PolyFace> poly = createInitialBoxPolyhedron(hx, hy, hz);
            int targetCuts = useTrng
                    ? net.chiretallyn.jing_zero.hardware.HardwareTrng.nextInt(minCuts, maxCuts + 1)
                    : rng.nextInt(minCuts, maxCuts + 1);

            for (int cut = 0; cut < targetCuts; cut++) {
                float nx, ny, nz;
                if (biasRimCuts && cut < targetCuts - 1) {
                    // Mostly lateral rim cuts preserving the flat top & bottom faces of glass/slabs/leaves!
                    double phi = randD(useTrng, rng, 0.0, Math.PI * 2.0);
                    ny = randF(useTrng, rng, -0.28f, 0.28f);
                    float rxy = (float) Math.sqrt(Math.max(0.01f, 1.0f - ny * ny));
                    nx = (float) (rxy * Math.cos(phi));
                    nz = (float) (rxy * Math.sin(phi));
                } else {
                    double u = randD(useTrng, rng, -1.0, 1.0);
                    double phi = randD(useTrng, rng, 0.0, Math.PI * 2.0);
                    double rxy = Math.sqrt(Math.max(0.0, 1.0 - u * u));
                    nx = (float) (rxy * Math.cos(phi));
                    ny = (float) u;
                    nz = (float) (rxy * Math.sin(phi));
                }

                float minProj = Float.POSITIVE_INFINITY;
                float maxProj = Float.NEGATIVE_INFINITY;
                for (PolyFace f : poly) {
                    for (float[] v : f.verts) {
                        float p = v[0] * nx + v[1] * ny + v[2] * nz;
                        if (p < minProj) minProj = p;
                        if (p > maxProj) maxProj = p;
                    }
                }
                float span = maxProj - minProj;
                if (span < 0.03f) {
                    continue;
                }
                float d = minProj + span * randF(useTrng, rng, cutMinFrac, cutMaxFrac);

                List<PolyFace> candidate = clipPolyhedronHalfSpace(poly, nx, ny, nz, d);
                if (candidate == null || candidate.size() < 5) {
                    continue;
                }
                int estTris = estimateTriangleCount(candidate);
                if (estTris > clampedMaxTris) {
                    break;
                }
                poly = candidate;
            }

            ShardMeshData baked = bakePolyhedronToMeshData(seed, morphology, poly, clampedMaxTris);
            if (baked != null) {
                return baked;
            }
        }

        List<PolyFace> fallbackBox = createInitialBoxPolyhedron(0.24f, 0.16f, 0.22f);
        List<PolyFace> sliced = clipPolyhedronHalfSpace(fallbackBox, 0.57735f, 0.57735f, 0.57735f, 0.22f);
        ShardMeshData baked = bakePolyhedronToMeshData(
                seed, morphology, (sliced != null && sliced.size() >= 5) ? sliced : fallbackBox, clampedMaxTris);
        if (baked != null) {
            return baked;
        }
        throw new IllegalStateException("Failed to synthesize valid convex shard mesh");
    }

    private record PolyFace(float nx, float ny, float nz, List<float[]> verts) {
    }
}
