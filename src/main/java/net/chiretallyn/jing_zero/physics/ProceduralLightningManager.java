package net.chiretallyn.jing_zero.physics;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * <h1>ProceduralLightningManager</h1>
 * 0 ms Latency 3D Branching Midpoint-Displacement Lightning Geometry &amp; HDR Plasma Emitter for HWRT.
 * <p>
 * Synthesizes jagged multi-level branching lightning trees (ground strikes &amp; high-altitude cloud arcs)
 * directly as tapered 3D volumetric prism meshes inside {@link VulkanBLAS} / {@link VulkanTLAS} with
 * full-bright {@code PBR_FLAG_EMISSIVE} plasma emission, casting real-time specular reflections onto
 * rain puddles and water at the exact millisecond of discharge.
 */
public final class ProceduralLightningManager {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-ProceduralLightning");
    private static final ProceduralLightningManager INSTANCE = new ProceduralLightningManager();
    private static final int MAX_ACTIVE_BOLTS = 10;
    private static final int RETIRE_GRACE_FRAMES = 6;
    private static final int FULL_BRIGHT_PACKED_SLOT = -(((240) | (240 << 8)) + 2);

    private final Object lock = new Object();
    private final List<ActiveBolt> activeBolts = new ArrayList<>();
    private final List<RetiredBlas> retiredQueue = new ArrayList<>();

    private ProceduralLightningManager() {
    }

    public static ProceduralLightningManager getInstance() {
        return INSTANCE;
    }

    private static void subdivideBolt(
            List<Segment3D> out,
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            int depth,
            float disp,
            float rStart,
            float rEnd,
            boolean canBranch,
            ThreadLocalRandom rng) {
        if (depth <= 0) {
            out.add(new Segment3D(x0, y0, z0, x1, y1, z1, rStart, rEnd));
            return;
        }
        float mx = 0.5f * (x0 + x1) + (rng.nextFloat() - 0.5f) * disp;
        float my = 0.5f * (y0 + y1) + (rng.nextFloat() - 0.5f) * disp * 0.35f;
        float mz = 0.5f * (z0 + z1) + (rng.nextFloat() - 0.5f) * disp;
        float rMid = 0.5f * (rStart + rEnd);

        subdivideBolt(out, x0, y0, z0, mx, my, mz, depth - 1, disp * 0.54f, rStart, rMid, canBranch, rng);
        subdivideBolt(out, mx, my, mz, x1, y1, z1, depth - 1, disp * 0.54f, rMid, rEnd, canBranch, rng);

        // Secondary & tertiary Lichtenberg fractal branching forks shooting downward & outward
        if (canBranch && depth >= 2 && rng.nextFloat() < 0.56f) {
            float bDx = (x1 - x0) * 0.52f + (rng.nextFloat() - 0.5f) * disp * 2.45f;
            float bDy = -Math.abs(y1 - y0) * (0.30f + rng.nextFloat() * 0.42f) - 5.0f;
            float bDz = (z1 - z0) * 0.52f + (rng.nextFloat() - 0.5f) * disp * 2.45f;
            subdivideBolt(out, mx, my, mz, mx + bDx, my + bDy, mz + bDz,
                    depth - 2, disp * 0.56f, rMid * 0.68f, 0.05f, depth >= 4, rng);
        }
    }

    private static VulkanBLAS buildBoltBlas(VulkanContext ctx, List<Segment3D> segments) {
        if (segments == null || segments.isEmpty()) return null;
        final int sides = 3; // Triangular plasma prism: crisp 3D thickness from all angles with ultra-fast BLAS build
        int segCount = segments.size();
        int vCount = segCount * sides * 2;
        int tCount = segCount * sides * 2;

        try (Arena tmp = TbbArena.ofConfined()) {
            MemorySegment posFloat32 = tmp.allocate((long) vCount * 12L, 4L);
            MemorySegment packed16 = tmp.allocate((long) vCount * 16L, 16L);
            MemorySegment idx32 = tmp.allocate((long) tCount * 12L, 4L);

            int vCursor = 0;
            int iCursor = 0;
            float[] angles = {0.0f, (float) (Math.PI * 2.0 / 3.0), (float) (Math.PI * 4.0 / 3.0)};

            for (Segment3D s : segments) {
                float dx = s.x1 - s.x0, dy = s.y1 - s.y0, dz = s.z1 - s.z0;
                float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (len < 1e-4f) continue;
                float ux = dx / len, uy = dy / len, uz = dz / len;
                float ax = Math.abs(ux) < 0.85f ? 1.0f : 0.0f;
                float ay = Math.abs(ux) < 0.85f ? 0.0f : 1.0f;
                float tx = uy * 0.0f - uz * ay;
                float ty = uz * ax - ux * 0.0f;
                float tz = ux * ay - uy * ax;
                float tLen = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
                if (tLen > 1e-5f) {
                    tx /= tLen;
                    ty /= tLen;
                    tz /= tLen;
                }
                float bx = uy * tz - uz * ty;
                float by = uz * tx - ux * tz;
                float bz = ux * ty - uy * tx;

                int baseV = vCursor;
                for (int ring = 0; ring < 2; ring++) {
                    float cx = (ring == 0) ? s.x0 : s.x1;
                    float cy = (ring == 0) ? s.y0 : s.y1;
                    float cz = (ring == 0) ? s.z0 : s.z1;
                    float rad = (ring == 0) ? s.r0 : s.r1;
                    for (int k = 0; k < sides; k++) {
                        float ca = (float) Math.cos(angles[k]);
                        float sa = (float) Math.sin(angles[k]);
                        float nx = tx * ca + bx * sa;
                        float ny = ty * ca + by * sa;
                        float nz = tz * ca + bz * sa;
                        float vx = cx + nx * rad;
                        float vy = cy + ny * rad;
                        float vz = cz + nz * rad;

                        long pOff = (long) vCursor * 12L;
                        posFloat32.set(ValueLayout.JAVA_FLOAT, pOff, vx);
                        posFloat32.set(ValueLayout.JAVA_FLOAT, pOff + 4L, vy);
                        posFloat32.set(ValueLayout.JAVA_FLOAT, pOff + 8L, vz);

                        long mOff = (long) vCursor * 16L;
                        packed16.set(ValueLayout.JAVA_SHORT, mOff, Float.floatToFloat16(vx));
                        packed16.set(ValueLayout.JAVA_SHORT, mOff + 2L, Float.floatToFloat16(vy));
                        packed16.set(ValueLayout.JAVA_SHORT, mOff + 4L, Float.floatToFloat16(vz));
                        packed16.set(ValueLayout.JAVA_SHORT, mOff + 6L, Float.floatToFloat16(0.5f));
                        packed16.set(ValueLayout.JAVA_SHORT, mOff + 8L, Float.floatToFloat16(nx));
                        packed16.set(ValueLayout.JAVA_SHORT, mOff + 10L, Float.floatToFloat16(ny));
                        packed16.set(ValueLayout.JAVA_SHORT, mOff + 12L, Float.floatToFloat16(nz));
                        packed16.set(ValueLayout.JAVA_SHORT, mOff + 14L, Float.floatToFloat16(0.5f));
                        vCursor++;
                    }
                }
                for (int k = 0; k < sides; k++) {
                    int kNext = (k + 1) % sides;
                    int a0 = baseV + k;
                    int a1 = baseV + kNext;
                    int b0 = baseV + sides + k;
                    int b1 = baseV + sides + kNext;
                    idx32.setAtIndex(ValueLayout.JAVA_INT, iCursor++, a0);
                    idx32.setAtIndex(ValueLayout.JAVA_INT, iCursor++, a1);
                    idx32.setAtIndex(ValueLayout.JAVA_INT, iCursor++, b1);
                    idx32.setAtIndex(ValueLayout.JAVA_INT, iCursor++, a0);
                    idx32.setAtIndex(ValueLayout.JAVA_INT, iCursor++, b1);
                    idx32.setAtIndex(ValueLayout.JAVA_INT, iCursor++, b0);
                }
            }
            if (vCursor <= 0 || iCursor <= 0) return null;
            VulkanBLAS blas = new VulkanBLAS(ctx.getDevice(), VulkanBLAS.BuildProfile.DYNAMIC_ENTITY);
            blas.buildEntityMeshFromHost(posFloat32, packed16, vCursor, idx32, iCursor / 3);
            return blas;
        } catch (Throwable t) {
            LOGGER.warn("[ProceduralLightning] BLAS build failed: {}", t.getMessage());
            return null;
        }
    }

    /**
     * Spawns a ground-hitting branching 3D lightning tree at {@code (x, y, z)} with 0 ms visual delay.
     */
    public void spawnStrikeBolt(int entityId, double x, double y, double z) {
        List<Segment3D> segs = new ArrayList<>(320);
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        float topY = 110.0f + rng.nextFloat() * 48.0f;
        float topX = (rng.nextFloat() - 0.5f) * 38.0f;
        float topZ = (rng.nextFloat() - 0.5f) * 38.0f;

        // Thick blazing plasma core + dramatic multi-level branching forks (visible across the entire storm!)
        subdivideBolt(segs, topX, topY, topZ, 0.0f, 0.0f, 0.0f, 6, 13.5f, 0.46f, 0.22f, true, rng);
        // Add wider ionized O2/N2 plasma halo sheath around main trunk segments so bolts glow brightly from afar
        int coreCount = segs.size();
        for (int i = 0; i < coreCount; i += 2) {
            Segment3D s = segs.get(i);
            if (s.r0 >= 0.22f) {
                segs.add(new Segment3D(s.x0, s.y0, s.z0, s.x1, s.y1, s.z1, s.r0 * 2.4f, s.r1 * 2.4f));
            }
        }
        enqueueBolt(new ActiveBolt(x, y, z, 0.52f + rng.nextFloat() * 0.16f, segs));
    }

    /**
     * Spawns an intra-cloud horizontal/diagonal branching plasma discharge high in the storm deck.
     */
    public void spawnCloudArc(double x, double y, double z) {
        List<Segment3D> segs = new ArrayList<>(220);
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double ang = rng.nextDouble(0.0, Math.PI * 2.0);
        float len = 72.0f + rng.nextFloat() * 88.0f;
        float ex = (float) (Math.cos(ang) * len);
        float ez = (float) (Math.sin(ang) * len);
        float ey = -22.0f + rng.nextFloat() * 34.0f;

        // Sprawling cloud-to-cloud spider lightning sheet arc
        subdivideBolt(segs, 0.0f, 0.0f, 0.0f, ex, ey, ez, 5, 13.0f, 0.52f, 0.20f, true, rng);
        int coreCount = segs.size();
        for (int i = 0; i < coreCount; i += 2) {
            Segment3D s = segs.get(i);
            if (s.r0 >= 0.24f) {
                segs.add(new Segment3D(s.x0, s.y0, s.z0, s.x1, s.y1, s.z1, s.r0 * 2.6f, s.r1 * 2.6f));
            }
        }
        enqueueBolt(new ActiveBolt(x, y, z, 0.44f + rng.nextFloat() * 0.16f, segs));
    }

    private void enqueueBolt(ActiveBolt bolt) {
        synchronized (lock) {
            while (activeBolts.size() >= MAX_ACTIVE_BOLTS) {
                ActiveBolt old = activeBolts.remove(0);
                if (old.blas != null) {
                    retiredQueue.add(new RetiredBlas(old.blas, RETIRE_GRACE_FRAMES));
                }
            }
            activeBolts.add(bolt);
        }
    }

    public void submitBoltsToTlas(VulkanTLAS tlas) {
        if (tlas == null) return;
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || !ctx.isRayTracingEnabled()) return;

        long now = System.nanoTime();
        synchronized (lock) {
            // Drain retired BLAS safely after TLAS grace frames
            if (!retiredQueue.isEmpty()) {
                List<RetiredBlas> keep = new ArrayList<>(retiredQueue.size());
                for (RetiredBlas rb : retiredQueue) {
                    if (rb.framesLeft() <= 1) {
                        try {
                            rb.blas().destroy();
                        } catch (Throwable ignored) {
                        }
                    } else {
                        keep.add(new RetiredBlas(rb.blas(), rb.framesLeft() - 1));
                    }
                }
                retiredQueue.clear();
                retiredQueue.addAll(keep);
            }

            if (activeBolts.isEmpty()) return;

            Iterator<ActiveBolt> it = activeBolts.iterator();
            while (it.hasNext()) {
                ActiveBolt b = it.next();
                float flicker = b.flickerScale(now);
                if (flicker <= 0.01f) {
                    it.remove();
                    if (b.blas != null) {
                        retiredQueue.add(new RetiredBlas(b.blas, RETIRE_GRACE_FRAMES));
                    }
                    continue;
                }
                if (!b.blasAttempted) {
                    b.blasAttempted = true;
                    b.blas = buildBoltBlas(ctx, b.segments);
                }
                if (b.blas == null || !b.blas.isBuilt() || b.blas.isDestroyed()) continue;

                float pulseScale = 0.72f + 0.45f * flicker;
                float[] mat3x4 = new float[]{
                        pulseScale, 0.0f, 0.0f, (float) b.anchorX,
                        0.0f, 1.0f, 0.0f, (float) b.anchorY,
                        0.0f, 0.0f, pulseScale, (float) b.anchorZ
                };
                int pbrFlags = VulkanPbrMaterialManager.PBR_FLAG_EMISSIVE | VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART;
                tlas.addInstance(
                        b.blas,
                        mat3x4,
                        tlas.getInstanceCount(),
                        0x01,
                        0,
                        0,
                        VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE,
                        pbrFlags,
                        FULL_BRIGHT_PACKED_SLOT
                );
            }
        }
    }

    public void clearAll() {
        synchronized (lock) {
            for (ActiveBolt b : activeBolts) {
                if (b.blas != null) {
                    retiredQueue.add(new RetiredBlas(b.blas, RETIRE_GRACE_FRAMES));
                }
            }
            activeBolts.clear();
        }
    }

    public void shutdown() {
        synchronized (lock) {
            for (ActiveBolt b : activeBolts) {
                if (b.blas != null) {
                    try {
                        b.blas.destroy();
                    } catch (Throwable ignored) {
                    }
                }
            }
            activeBolts.clear();
            for (RetiredBlas rb : retiredQueue) {
                try {
                    rb.blas().destroy();
                } catch (Throwable ignored) {
                }
            }
            retiredQueue.clear();
        }
    }

    private record RetiredBlas(VulkanBLAS blas, int framesLeft) {
    }

    private record Segment3D(
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float r0, float r1
    ) {
    }

    private static final class ActiveBolt {
        final double anchorX, anchorY, anchorZ;
        final long spawnNanos;
        final float durationSec;
        final List<Segment3D> segments;
        VulkanBLAS blas;
        boolean blasAttempted = false;

        ActiveBolt(double anchorX, double anchorY, double anchorZ, float durationSec, List<Segment3D> segments) {
            this.anchorX = anchorX;
            this.anchorY = anchorY;
            this.anchorZ = anchorZ;
            this.spawnNanos = System.nanoTime();
            this.durationSec = durationSec;
            this.segments = segments;
        }

        float flickerScale(long nowNanos) {
            float age = (nowNanos - spawnNanos) * 1e-9f;
            if (age < 0.0f || age >= durationSec) return 0.0f;
            float u = age / durationSec;
            // Realistic double return-stroke pulse (blinding initial strike + 2nd restrike)
            if (u < 0.22f) return 1.0f;
            if (u < 0.34f) return 0.32f;
            if (u < 0.58f) return 0.92f;
            return Math.max(0.0f, (1.0f - u) / 0.42f);
        }
    }
}
