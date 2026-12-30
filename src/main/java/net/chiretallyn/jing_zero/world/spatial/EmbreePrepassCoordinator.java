package net.chiretallyn.jing_zero.world.spatial;

import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * <h1>EmbreePrepassCoordinator</h1>
 * Intel Embree 4 CPU Pre-Scan Coordinator governed strictly by {@link JZVideoConfig#rayTracingDevice}:
 * <ul>
 *   <li><b>0 — Dedicated GPU (100% GPU):</b> Completely bypassed (0 Embree calls, 0.00 ms CPU overhead).</li>
 *   <li><b>1 — Hybrid (GPU + Intel Embree 4 Pre-Scan):</b> Executes 8/16-wide SIMD Embree 4 coarse
 *       frustum + occlusion pre-culling for chunk sections/entities and sun-shadow interior probes,
 *       reducing GPU meshlet / TLAS / BLAS workload and supplying GPU early-out hint flags.</li>
 *   <li><b>2 — CPU-Weighted (Embree 4 + Raster/Compute):</b> Runs Embree 4 CPU BVH pre-scan &amp;
 *       light/occlusion masks to feed Rasterization or Compute Path Tracing without hardware RT.</li>
 * </ul>
 */
public final class EmbreePrepassCoordinator {

    private static final EmbreePrepassCoordinator INSTANCE = new EmbreePrepassCoordinator();
    // Telemetry counters (verifiable by tests & performance HUD)
    private final AtomicLong prescanInvocations = new AtomicLong(0L);
    private final AtomicLong totalCandidatesTested = new AtomicLong(0L);
    private final AtomicLong totalSectionsCulled = new AtomicLong(0L);
    private final AtomicLong totalEntitiesCulled = new AtomicLong(0L);
    // Latest pre-culled chunk column keys (2D packed chunkX<<32 | chunkZ) & sun-prioritized column keys
    private final Set<Long> occludedColumnKeys = ConcurrentHashMap.newKeySet();
    private final Set<Long> sunVisibleColumnKeys = ConcurrentHashMap.newKeySet();
    private volatile int activeDeviceMode = 0; // 0 = Dedicated GPU (OFF), 1 = Hybrid, 2 = CPU-Weighted
    private volatile boolean interiorSunShadowHint = false;
    private volatile long lastPrescanNanos = 0L;
    private EmbreePrepassCoordinator() {
    }

    public static EmbreePrepassCoordinator getInstance() {
        return INSTANCE;
    }

    public int getDeviceMode() {
        return activeDeviceMode;
    }

    public void setDeviceMode(int rayTracingDevice) {
        int clamped = Math.max(0, Math.min(2, rayTracingDevice));
        this.activeDeviceMode = clamped;
        if (clamped == 0) {
            this.interiorSunShadowHint = false;
            this.occludedColumnKeys.clear();
            this.sunVisibleColumnKeys.clear();
        }
    }

    /**
     * Returns {@code true} ONLY when {@code rayTracingDevice != 0} (Hybrid or CPU-Weighted).
     * Dedicated GPU mode ({@code 0}) always returns {@code false} for strict 0 ms CPU overhead.
     */
    public boolean isPrescanEnabled() {
        return activeDeviceMode != 0;
    }

    public boolean isInteriorSunShadowHint() {
        return activeDeviceMode != 0 && interiorSunShadowHint;
    }

    public boolean isColumnPreCulled(long packedColumnKey2D) {
        return activeDeviceMode != 0 && occludedColumnKeys.contains(packedColumnKey2D);
    }

    public boolean isColumnSunPrioritized(long packedColumnKey2D) {
        return activeDeviceMode != 0 && sunVisibleColumnKeys.contains(packedColumnKey2D);
    }

    public long getPrescanInvocations() {
        return prescanInvocations.get();
    }

    public long getTotalCandidatesTested() {
        return totalCandidatesTested.get();
    }

    public long getTotalSectionsCulled() {
        return totalSectionsCulled.get();
    }

    public long getTotalEntitiesCulled() {
        return totalEntitiesCulled.get();
    }

    public long getLastPrescanNanos() {
        return lastPrescanNanos;
    }

    public void resetTelemetry() {
        prescanInvocations.set(0L);
        totalCandidatesTested.set(0L);
        totalSectionsCulled.set(0L);
        totalEntitiesCulled.set(0L);
        lastPrescanNanos = 0L;
        interiorSunShadowHint = false;
        occludedColumnKeys.clear();
        sunVisibleColumnKeys.clear();
    }

    /**
     * Executes an Embree 4 CPU coarse frustum + occlusion + sun-visibility pre-scan over candidate AABBs
     * against solid occluder boxes.
     * <p>
     * <b>Zero-Overhead Guarantee:</b> When {@code activeDeviceMode == 0} (Dedicated GPU), returns
     * immediately without building any Embree scene, casting any ray, or incrementing invocation counters.
     *
     * @param camX             camera world X
     * @param camY             camera world Y
     * @param camZ             camera world Z
     * @param fwdX             normalized camera forward X
     * @param fwdY             normalized camera forward Y
     * @param fwdZ             normalized camera forward Z
     * @param sunDirX          normalized sun direction X
     * @param sunDirY          normalized sun direction Y
     * @param sunDirZ          normalized sun direction Z
     * @param occluderBounds6  solid occluder AABBs {@code [minX,minY,minZ,maxX,maxY,maxZ, ...]}
     * @param occluderCount    number of occluder AABBs
     * @param candidateBounds6 candidate section/entity AABBs {@code [minX,minY,minZ,maxX,maxY,maxZ, ...]}
     * @param candidateKeys    optional packed column keys (may be null for entity pre-scan)
     * @param candidateCount   number of candidates
     * @param isEntityPass     true for entity pre-cull, false for terrain section/column pre-cull
     */
    public PrescanResult runCoarsePrepass(
            float camX, float camY, float camZ,
            float fwdX, float fwdY, float fwdZ,
            float sunDirX, float sunDirY, float sunDirZ,
            float[] occluderBounds6, int occluderCount,
            float[] candidateBounds6, long[] candidateKeys, int candidateCount,
            boolean isEntityPass) {
        if (activeDeviceMode == 0) {
            return PrescanResult.skipped(candidateCount);
        }
        int n = (candidateBounds6 == null || candidateCount <= 0)
                ? 0 : Math.min(candidateCount, candidateBounds6.length / 6);
        if (n == 0) {
            return PrescanResult.skipped(0);
        }

        long t0 = System.nanoTime();
        prescanInvocations.incrementAndGet();
        totalCandidatesTested.addAndGet(n);

        boolean[] visible = new boolean[n];
        boolean[] sunVis = new boolean[n];
        java.util.Arrays.fill(visible, true);
        java.util.Arrays.fill(sunVis, true);

        int occN = (occluderBounds6 == null || occluderCount <= 0)
                ? 0 : Math.min(occluderCount, occluderBounds6.length / 6);

        // Normalize forward & sun vectors safely
        float fLen = (float) Math.sqrt(fwdX * fwdX + fwdY * fwdY + fwdZ * fwdZ);
        float fx = fLen > 1e-5f ? (fwdX / fLen) : 0.0f;
        float fy = fLen > 1e-5f ? (fwdY / fLen) : 0.0f;
        float fz = fLen > 1e-5f ? (fwdZ / fLen) : 1.0f;

        float sLen = (float) Math.sqrt(sunDirX * sunDirX + sunDirY * sunDirY + sunDirZ * sunDirZ);
        float sx = sLen > 1e-5f ? (sunDirX / sLen) : 0.45f;
        float sy = sLen > 1e-5f ? (sunDirY / sLen) : 0.82f;
        float sz = sLen > 1e-5f ? (sunDirZ / sLen) : 0.35f;

        // 1. Fast coarse half-space frustum cone pre-cull (conservative cos(82 deg) = -0.14 margin)
        //    For surviving candidates, generate a conservative 5-point bundle (center + 4 spread corners at 65%
        //    half-extents) so a single thin pillar/tree trunk can NEVER falsely pop out an entire 16x16x16 chunk!
        final int raysPerCand = 5;
        int rayCandCount = 0;
        int[] rayToCand = new int[n];
        float[] ox = new float[n * raysPerCand];
        float[] oy = new float[n * raysPerCand];
        float[] oz = new float[n * raysPerCand];
        float[] dx = new float[n * raysPerCand];
        float[] dy = new float[n * raysPerCand];
        float[] dz = new float[n * raysPerCand];
        float[] tNear = new float[n * raysPerCand];
        float[] tFar = new float[n * raysPerCand];

        int culled = 0;
        for (int i = 0; i < n; i++) {
            int o = i * 6;
            float cx = 0.5f * (candidateBounds6[o] + candidateBounds6[o + 3]);
            float cy = 0.5f * (candidateBounds6[o + 1] + candidateBounds6[o + 4]);
            float cz = 0.5f * (candidateBounds6[o + 2] + candidateBounds6[o + 5]);
            float hx = 0.5f * (candidateBounds6[o + 3] - candidateBounds6[o]);
            float hy = 0.5f * (candidateBounds6[o + 4] - candidateBounds6[o + 1]);
            float hz = 0.5f * (candidateBounds6[o + 5] - candidateBounds6[o + 2]);
            float radius = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);

            float vx = cx - camX;
            float vy = cy - camY;
            float vz = cz - camZ;
            float distSq = vx * vx + vy * vy + vz * vz;
            float dist = (float) Math.sqrt(Math.max(distSq, 1e-6f));

            // Keep everything touching/very close to camera unconditionally visible
            if (dist <= radius + 4.0f) {
                continue;
            }
            float dotFwd = (vx * fx + vy * fy + vz * fz) / dist;
            if (dotFwd < -0.25f - (radius / dist)) {
                visible[i] = false;
                culled++;
                continue;
            }

            if (occN > 0) {
                float sxOff = hx * 0.65f;
                float syOff = hy * 0.65f;
                float szOff = hz * 0.65f;
                int baseR = rayCandCount * raysPerCand;
                float[] ptx = {cx, cx - sxOff, cx + sxOff, cx - sxOff, cx + sxOff};
                float[] pty = {cy, cy + syOff, cy + syOff, cy - syOff, cy - syOff};
                float[] ptz = {cz, cz - szOff, cz + szOff, cz + szOff, cz - szOff};
                for (int k = 0; k < raysPerCand; k++) {
                    float rx = ptx[k] - camX;
                    float ry = pty[k] - camY;
                    float rz = ptz[k] - camZ;
                    float rDist = (float) Math.sqrt(Math.max(rx * rx + ry * ry + rz * rz, 1e-6f));
                    float invD = 1.0f / rDist;
                    int rIdx = baseR + k;
                    ox[rIdx] = camX;
                    oy[rIdx] = camY;
                    oz[rIdx] = camZ;
                    dx[rIdx] = rx * invD;
                    dy[rIdx] = ry * invD;
                    dz[rIdx] = rz * invD;
                    tNear[rIdx] = 0.25f;
                    // Stop ray strictly in front of the candidate's near bounding face so candidate never self-occludes
                    tFar[rIdx] = Math.max(0.30f, rDist - radius - 0.25f);
                }
                rayToCand[rayCandCount++] = i;
            }
        }

        // 2. Embree 4 Native SIMD Packet Occlusion Pre-Scan (8/16-wide rtcOccluded8/16) + Sun Shadow Probe
        boolean interiorShadow = false;
        if (occN > 0 && (rayCandCount > 0 || !isEntityPass)) {
            try (EmbreeWorldAccelerator.VoxelRayScene occScene =
                         new EmbreeWorldAccelerator.VoxelRayScene(occluderBounds6, occN)) {
                if (rayCandCount > 0) {
                    int totalRays = rayCandCount * raysPerCand;
                    boolean[] occOut = new boolean[totalRays];
                    occScene.occludedBatch(ox, oy, oz, dx, dy, dz, tNear, tFar, occOut, totalRays);
                    for (int c = 0; c < rayCandCount; c++) {
                        int baseR = c * raysPerCand;
                        boolean allBlocked = true;
                        for (int k = 0; k < raysPerCand; k++) {
                            if (!occOut[baseR + k]) {
                                allBlocked = false;
                                break;
                            }
                        }
                        if (allBlocked) {
                            int cand = rayToCand[c];
                            if (visible[cand]) {
                                visible[cand] = false;
                                culled++;
                            }
                        }
                    }
                }

                // 8-ray sun-visibility hemisphere probe around camera to detect fully enclosed interiors/caves
                if (!isEntityPass && sy > 0.05f) {
                    float[] sox = new float[8], soy = new float[8], soz = new float[8];
                    float[] sdx = new float[8], sdy = new float[8], sdz = new float[8];
                    float[] stn = new float[8], stf = new float[8];
                    boolean[] sOcc = new boolean[8];
                    float[] jitterX = {0f, 1.5f, -1.5f, 0f, 0f, 1.2f, -1.2f, 0.6f};
                    float[] jitterZ = {0f, 0f, 0f, 1.5f, -1.5f, 1.2f, -1.2f, -0.6f};
                    for (int k = 0; k < 8; k++) {
                        sox[k] = camX + jitterX[k];
                        soy[k] = camY + 0.5f;
                        soz[k] = camZ + jitterZ[k];
                        sdx[k] = sx;
                        sdy[k] = sy;
                        sdz[k] = sz;
                        stn[k] = 0.25f;
                        stf[k] = 96.0f;
                    }
                    occScene.occludedBatch(sox, soy, soz, sdx, sdy, sdz, stn, stf, sOcc, 8);
                    int blockedCount = 0;
                    for (boolean b : sOcc) {
                        if (b) blockedCount++;
                    }
                    interiorShadow = (blockedCount >= 7);
                }

                // Sun-visibility prioritization for visible candidate sections (feeds BLAS/mesh priority queue)
                if (!isEntityPass && candidateKeys != null && sy > 0.05f) {
                    int sunRayCount = 0;
                    for (int i = 0; i < n; i++) {
                        if (!visible[i]) {
                            sunVis[i] = false;
                            continue;
                        }
                        int o = i * 6;
                        ox[sunRayCount] = 0.5f * (candidateBounds6[o] + candidateBounds6[o + 3]);
                        oy[sunRayCount] = candidateBounds6[o + 4] + 0.5f;
                        oz[sunRayCount] = 0.5f * (candidateBounds6[o + 2] + candidateBounds6[o + 5]);
                        dx[sunRayCount] = sx;
                        dy[sunRayCount] = sy;
                        dz[sunRayCount] = sz;
                        tNear[sunRayCount] = 0.25f;
                        tFar[sunRayCount] = 96.0f;
                        rayToCand[sunRayCount] = i;
                        sunRayCount++;
                    }
                    if (sunRayCount > 0) {
                        boolean[] sunOcc = new boolean[sunRayCount];
                        occScene.occludedBatch(ox, oy, oz, dx, dy, dz, tNear, tFar, sunOcc, sunRayCount);
                        for (int r = 0; r < sunRayCount; r++) {
                            sunVis[rayToCand[r]] = !sunOcc[r];
                        }
                    }
                }
            }
        }

        // Update frame visibility sets for TerrainRenderEngine & BLAS priority routing
        if (!isEntityPass) {
            this.interiorSunShadowHint = interiorShadow;
            if (candidateKeys != null) {
                occludedColumnKeys.clear();
                sunVisibleColumnKeys.clear();
                int keyLen = Math.min(n, candidateKeys.length);
                for (int i = 0; i < keyLen; i++) {
                    if (!visible[i]) {
                        occludedColumnKeys.add(candidateKeys[i]);
                    } else if (sunVis[i]) {
                        sunVisibleColumnKeys.add(candidateKeys[i]);
                    }
                }
            }
            totalSectionsCulled.addAndGet(culled);
        } else {
            totalEntitiesCulled.addAndGet(culled);
        }

        long elapsed = System.nanoTime() - t0;
        this.lastPrescanNanos = elapsed;
        return new PrescanResult(true, visible, sunVis, n, culled, interiorShadow, elapsed);
    }

    /**
     * Immutable summary of one Embree 4 CPU pre-scan pass.
     */
    public record PrescanResult(
            boolean executed,
            boolean[] visibleMask,
            boolean[] sunVisibleMask,
            int testedCount,
            int culledCount,
            boolean interiorShadowHint,
            long elapsedNanos
    ) {
        public static PrescanResult skipped(int count) {
            boolean[] vis = new boolean[Math.max(0, count)];
            java.util.Arrays.fill(vis, true);
            return new PrescanResult(false, vis, vis, 0, 0, false, 0L);
        }
    }
}
