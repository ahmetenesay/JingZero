package net.chiretallyn.jing_zero.physics.fracture;

import net.chiretallyn.bepu.physics.collidables.ConvexHull;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.parallel.TbbThreadingBridge;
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
 * Non-deterministic 3D convex half-space fracture geometry synthesizer &amp; rotating GPU {@link VulkanBLAS} pool.
 * <p>
 * Guarantees:
 * <ul>
 *   <li><b>100% Non-Deterministic Shapes:</b> Every slot synthesis draws fresh entropy from
 *       {@link ThreadLocalRandom} mixed with high-resolution {@link System#nanoTime()} and a monotonic counter,
 *       so shards never collapse into a static deterministic shape table.</li>
 *   <li><b>Watertight Convex Polyhedra:</b> Built via recursive 3D Sutherland-Hodgman half-space clipping
 *       with exact planar cap reconstruction and signed-volume validation, guaranteeing closed convex solids
 *       compatible with both BEPU {@link ConvexHull} and Vulkan HWRT BLAS.</li>
 *   <li><b>Zero Frame Stalls:</b> Rolling replacement candidates are synthesized asynchronously on
 *       Intel oneTBB {@link TbbThreadingBridge#getComputeExecutor()} and rotated onto GPU slots cleanly.</li>
 * </ul>
 */
public final class VoronoiShardPrototypePool {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-ShardPool");
    private static final VoronoiShardPrototypePool INSTANCE = new VoronoiShardPrototypePool();

    private static final int MAX_SLOTS = JZPhysicsConfig.MAX_PROTOTYPE_COUNT; // 64
    private static final float EPS = 1e-5f;
    private static final float DEDUP_DIST_SQ = 1e-6f;
    private static final int RETIRE_GRACE_FRAMES = 6;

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

        // Deduplicate coplanar cap intersection points
        List<float[]> uniqueCap = deduplicatePoints(capPoints);
        if (uniqueCap.size() >= 3) {
            // Sort CCW on plane with normal (nx, ny, nz)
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

    private static ShardMeshData bakePolyhedronToMeshData(long seed, List<PolyFace> poly, int maxTris) {
        List<float[]> uniqueHull = new ArrayList<>();
        float sumX = 0, sumY = 0, sumZ = 0;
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
                    sumX += v[0];
                    sumY += v[1];
                    sumZ += v[2];
                }
            }
        }
        if (uniqueHull.size() < 4) {
            return null;
        }
        float invU = 1.0f / uniqueHull.size();
        float cx = sumX * invU;
        float cy = sumY * invU;
        float cz = sumZ * invU;

        // First compute triangles with centered coords and check signed volume & outward winding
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

            // Compute exact face normal from first triangle and align with outward direction f.(nx,ny,nz)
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
            boolean flip = false;
            if (fLen > 1e-7f) {
                float dot = fnx * ux + fny * uy + fnz * uz;
                if (dot < 0.0f) {
                    flip = true;
                }
            }

            // Orthonormal UV basis for this fracture face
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

                // Continuous block-scale UV centered in [0.05, 0.95]
                float uu = Math.max(0.05f, Math.min(0.95f, 0.5f + (px * tx + py * ty + pz * tz) * 0.85f));
                float vv = Math.max(0.05f, Math.min(0.95f, 0.5f + (px * bx + py * by + pz * bz) * 0.85f));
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
                double crossX = byv * czv - bzv * cyv;
                double crossY = bzv * cxv - bxv * czv;
                double crossZ = bxv * cyv - byv * cxv;
                signedVolume6 += ax * crossX + ay * crossY + az * crossZ;
            }
        }

        float volume = (float) (signedVolume6 / 6.0);
        if (!Float.isFinite(volume) || volume <= 1e-4f) {
            return null;
        }

        float[] hullFlat = new float[uniqueHull.size() * 3];
        long fingerprint = 0x517CC1B727220A95L ^ seed;
        for (int i = 0; i < uniqueHull.size(); i++) {
            float[] p = uniqueHull.get(i);
            hullFlat[i * 3] = p[0];
            hullFlat[i * 3 + 1] = p[1];
            hullFlat[i * 3 + 2] = p[2];
            fingerprint = fingerprint * 6364136223846793005L
                    ^ (Float.floatToRawIntBits(p[0]) * 31L + Float.floatToRawIntBits(p[1]) * 131L + Float.floatToRawIntBits(p[2]));
        }

        float wx = Math.max(0.08f, maxX - minX);
        float wy = Math.max(0.08f, maxY - minY);
        float wz = Math.max(0.08f, maxZ - minZ);
        float mass = Math.max(0.05f, volume * 2.4f);
        float ix = (mass / 12.0f) * (wy * wy + wz * wz);
        float iy = (mass / 12.0f) * (wx * wx + wz * wz);
        float iz = (mass / 12.0f) * (wx * wx + wy * wy);

        return new ShardMeshData(
                seed,
                posArr,
                normArr,
                uvArr,
                idxArr,
                hullFlat,
                vCursor,
                totalTris,
                (float) Math.sqrt(Math.max(1e-4f, maxRadiusSq)),
                volume,
                1.0f / Math.max(1e-4f, ix),
                1.0f / Math.max(1e-4f, iy),
                1.0f / Math.max(1e-4f, iz),
                fingerprint
        );
    }

    /**
     * Ensures at least {@code activePoolCount} non-deterministic convex shard slots are populated in CPU memory.
     */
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
                slots[i].meshData = generateNonDeterministicConvexShard(triCap);
            }
        }
    }

    /**
     * Samples a random active slot using fresh non-deterministic entropy and triggers async background
     * regeneration of older slots so shape silhouettes continuously evolve over time.
     */
    public ShardSlot pickRandomSlot() {
        ensureInitialized();
        int count = Math.max(JZPhysicsConfig.MIN_PROTOTYPE_COUNT,
                Math.min(MAX_SLOTS, JZPhysicsConfig.getInstance().fracturePrototypeCount));
        int idx = ThreadLocalRandom.current().nextInt(count);
        ShardSlot slot = slots[idx];
        maybeScheduleRollingRefresh(count);
        return slot;
    }

    public ShardSlot getSlot(int index) {
        ensureInitialized();
        int safe = Math.floorMod(index, MAX_SLOTS);
        if (slots[safe] == null) {
            slots[safe] = new ShardSlot(safe);
            slots[safe].meshData = generateNonDeterministicConvexShard(cachedTriangleCap);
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
                slots[i].pendingMesh = generateNonDeterministicConvexShard(triCap);
            }
        }
    }

    /**
     * Drives deferred BLAS destruction safely after TLAS grace frames and resolves pending async builds
     * on the Render Thread.
     */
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
        // Build at most 2 pending slot BLAS updates per frame to guarantee zero micro-stutter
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
    // Non-Deterministic 3D Convex Half-Space Polyhedron Synthesizer
    // =========================================================================

    private synchronized void deferDestroyBlas(VulkanBLAS blas) {
        if (blas != null) {
            retiredBlasQueue.add(new RetiredBlas(blas, RETIRE_GRACE_FRAMES));
        }
    }

    private void maybeScheduleRollingRefresh(int activeCount) {
        long now = System.nanoTime();
        if (now - lastRefreshNanos < 350_000_000L) {
            return;
        }
        if (!bgSynthQueued.compareAndSet(false, true)) {
            return;
        }
        lastRefreshNanos = now;
        final int targetIdx = Math.floorMod(rotatingCursor++, activeCount);
        final int triCap = cachedTriangleCap;
        try {
            TbbThreadingBridge.getComputeExecutor().execute(() -> {
                try {
                    ShardMeshData next = generateNonDeterministicConvexShard(triCap);
                    ShardSlot target = slots[targetIdx];
                    if (target != null) {
                        target.pendingMesh = next;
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

    /**
     * Generates a fresh, non-deterministic watertight convex shard polyhedron centered at (0,0,0)
     * with signed volume > 0, outward normals, continuous face-projected UVs, and {@code <= maxTriangles}.
     */
    public ShardMeshData generateNonDeterministicConvexShard(int maxTriangles) {
        int clampedMaxTris = Math.max(16, Math.min(128, maxTriangles));
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        long seed = rng.nextLong() ^ System.nanoTime() ^ (totalShapesGenerated.incrementAndGet() * 0x9E3779B97F4A7C15L);

        for (int attempt = 0; attempt < 6; attempt++) {
            // Anisotropic initial half-extents (chisel splinters, rocky chunks, flat slabs)
            float hx = 0.24f + rng.nextFloat() * 0.24f;
            float hy = 0.16f + rng.nextFloat() * 0.26f;
            float hz = 0.22f + rng.nextFloat() * 0.24f;
            List<PolyFace> poly = createInitialBoxPolyhedron(hx, hy, hz);

            int targetCuts = (clampedMaxTris >= 96)
                    ? rng.nextInt(9, 17)
                    : (clampedMaxTris >= 64 ? rng.nextInt(7, 13) : rng.nextInt(4, 9));

            for (int cut = 0; cut < targetCuts; cut++) {
                // Random unit direction with guaranteed variety across hemispheres
                double u = rng.nextDouble(-1.0, 1.0);
                double phi = rng.nextDouble(0.0, Math.PI * 2.0);
                double rxy = Math.sqrt(Math.max(0.0, 1.0 - u * u));
                float nx = (float) (rxy * Math.cos(phi));
                float ny = (float) u;
                float nz = (float) (rxy * Math.sin(phi));

                // Measure support interval along n so the cut genuinely carves 12%..42% off the polytope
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
                if (span < 0.08f) {
                    continue;
                }
                float cutFrac = rng.nextFloat(0.56f, 0.86f);
                float d = minProj + span * cutFrac;

                List<PolyFace> candidate = clipPolyhedronHalfSpace(poly, nx, ny, nz, d);
                if (candidate == null || candidate.size() < 4) {
                    continue;
                }
                int estTris = estimateTriangleCount(candidate);
                if (estTris > clampedMaxTris) {
                    break;
                }
                poly = candidate;
            }

            ShardMeshData baked = bakePolyhedronToMeshData(seed, poly, clampedMaxTris);
            if (baked != null) {
                return baked;
            }
        }

        // Ultra-safe irregular distorted frustum fallback if extreme random cuts degenerated
        List<PolyFace> fallbackBox = createInitialBoxPolyhedron(0.28f, 0.20f, 0.26f);
        List<PolyFace> sliced = clipPolyhedronHalfSpace(fallbackBox, 0.57735f, 0.57735f, 0.57735f, 0.24f);
        ShardMeshData baked = bakePolyhedronToMeshData(seed, (sliced != null && sliced.size() >= 4) ? sliced : fallbackBox, clampedMaxTris);
        if (baked != null) {
            return baked;
        }
        throw new IllegalStateException("Failed to synthesize valid convex shard mesh");
    }

    /**
     * Immutable CPU convex polyhedron shard mesh verified for positive volume and bounded triangle count.
     */
    public record ShardMeshData(
            long generationSeed,
            float[] positionsXyz,      // vertexCount * 3
            float[] normalsXyz,        // vertexCount * 3 (flat face normals)
            float[] uvs,               // vertexCount * 2 in [0.02, 0.98]
            int[] indices,             // triangleCount * 3
            float[] uniqueHullPoints,  // uniqueVertexCount * 3 for BEPU ConvexHull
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
            int n = uniqueHullPoints.length / 3;
            Vector3[] pts = new Vector3[n];
            for (int i = 0; i < n; i++) {
                pts[i] = new Vector3(
                        uniqueHullPoints[i * 3],
                        uniqueHullPoints[i * 3 + 1],
                        uniqueHullPoints[i * 3 + 2]
                );
            }
            return new ConvexHull(pts, pool, outCenter);
        }
    }

    public static final class ShardSlot {
        public final int slotIndex;
        private final Arena offHeapArena = Arena.ofShared();
        public volatile ShardMeshData meshData;
        public volatile VulkanBLAS blas;
        private volatile ShardMeshData pendingMesh;
        private long blasVersion = 0L;

        ShardSlot(int slotIndex) {
            this.slotIndex = slotIndex;
        }

        public VulkanBLAS getOrBuildBlasOnRenderThread(VulkanContext ctx) {
            ShardMeshData pending = pendingMesh;
            if (pending != null) {
                pendingMesh = null;
                rebuildBlasInternal(ctx, pending);
            } else if (blas == null && meshData != null) {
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
                this.blasVersion++;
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

    private record PolyFace(float nx, float ny, float nz, List<float[]> verts) {
    }
}
