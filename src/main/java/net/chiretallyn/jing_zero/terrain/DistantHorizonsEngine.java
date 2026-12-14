package net.chiretallyn.jing_zero.terrain;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.shader.ShadercCompiler;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;
import net.chiretallyn.jing_zero.vulkan.VulkanPipelineCacheManager;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.chiretallyn.vulkan.*;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * <h1>DistantHorizonsEngine — 64x64 Multi-LOD Horizon Architecture</h1>
 * Built-in Seed-Based Distant Horizons SVO/LOD terrain generator engineered around
 * <b>64x64 block DH macro-chunks</b> (up to <b>8192 blocks = 128 DH macro-chunks</b> radius):
 * <ul>
 *   <li><b>Strict Loaded-Chunk Exclusion:</b> Passes an exact 64x64 loaded 16x16 chunk occupancy
 *       bitmask to both Vulkan Async Compute ({@code lod_svo_gen.comp}) and CPU fallback so ZERO DH
 *       geometry ever overlaps real loaded Minecraft chunks.</li>
 *   <li><b>Linear 1..16 LOD Rings &amp; Threshold:</b> Linear LOD stepping governed by
 *       {@code dhLodLevels (1..16)} and {@code dhLodTransitionThreshold (1..16)} DH macro-chunks.</li>
 *   <li><b>Dual Texture Modes:</b> {@code 0 = Real KTX2 Mips} (5-channel array slices) or
 *       {@code 1 = Palette Seed + Micro-Noise} ({@code PBR_FLAG_DH_PALETTE_NOISE = 8192}).</li>
 *   <li><b>Dual Geometry Modes:</b> {@code 0 = Voxel SVO} (stepped columns + forest canopies + cliff skirts)
 *       or {@code 1 = AAA Smooth Real Terrain} (continuous triangulated heightfield mesh with smooth
 *       slope/ridge normals and zero flat blocky slices).</li>
 *   <li><b>Zero-Stall Async Compute + TBB/Worker Pipeline:</b> Never calls blocking {@code submitOneShotCommand}
 *       on the Render Thread. Dispatches {@code lod_svo_gen.comp} into Queue 2's async compute buffer,
 *       polls its {@code VkTimelineSemaphore} non-blockingly, and builds mesh arrays on a background daemon thread.</li>
 * </ul>
 */
public final class DistantHorizonsEngine {

    public static final int DH_MACRO_CHUNK_BLOCKS = 64;
    public static final int MAX_DH_DISTANCE_BLOCKS = 8192;
    public static final int MIN_DH_DISTANCE_BLOCKS = 256;
    public static final int MAX_DH_REAL_TERRAIN_POLYS_PER_CHUNK = 512;
    public static final int PBR_FLAG_DH_PALETTE_NOISE = 8192;

    /**
     * Resolves the linear 1..16 quality polygon budget per 64x64 DH macro-chunk for AAA Real Terrain geometry:
     * Level 1 = 32 polys (4x4 quads) linearly scaling up to Level 16 = 512 polys (16x16 quads).
     */
    public static int resolveMaxPolysPerDhMacroChunk(int qualityLevel1To16) {
        int q = Math.max(1, Math.min(16, qualityLevel1To16));
        return q * 32; // Linear: 32 .. 512 polys/macro-chunk (512 at level 16)
    }

    /**
     * Resolves linear ring polygon count per 64x64 DH macro-chunk for ring index {@code ringIdx} in {@code [0..ringCount-1]}.
     */
    public static int resolveRingPolysPerDhMacroChunk(int qualityLevel1To16, int ringIdx, int ringCount) {
        int maxPolys = resolveMaxPolysPerDhMacroChunk(qualityLevel1To16);
        int denom = Math.max(1, ringCount);
        float frac = Math.max(0.0f, 1.0f - (float) Math.max(0, ringIdx) / (float) denom);
        return Math.max(8, Math.round(8 + (maxPolys - 8) * frac));
    }

    /**
     * Converts a 64x64 DH macro-chunk polygon budget into per-cell quad grid subdivision {@code subN} (1..16).
     */
    public static int resolveCellSubdivisionsForRealTerrain(int cellSizeBlocks, int ringPolysPerMacroChunk) {
        double macroChunksInCell = Math.max(0.25, ((double) cellSizeBlocks / DH_MACRO_CHUNK_BLOCKS) * ((double) cellSizeBlocks / DH_MACRO_CHUNK_BLOCKS));
        double targetQuads = (ringPolysPerMacroChunk * 0.5) * macroChunksInCell;
        int n = (int) Math.round(Math.sqrt(Math.max(1.0, targetQuads)));
        return Math.max(1, Math.min(16, n));
    }

    private static float sampleContinuousMicroRelief(float wx, float wz, long seed, float ampBlocks) {
        if (ampBlocks <= 0.05f) return 0f;
        double sx = wx * 0.042 + (seed & 0xFFFFL) * 0.0013;
        double sz = wz * 0.042 + ((seed >>> 16) & 0xFFFFL) * 0.0013;
        double w1 = Math.sin(sx * 1.13 + Math.cos(sz * 0.87)) * Math.cos(sz * 1.09 - Math.sin(sx * 0.71));
        double w2 = Math.sin(sx * 2.41 - sz * 1.93) * 0.45;
        return (float) ((w1 + w2) * 0.68 * ampBlocks);
    }
    private static final Logger LOGGER = LogManager.getLogger("JingZero-DistantHorizons");
    private static final DistantHorizonsEngine INSTANCE = new DistantHorizonsEngine();
    private static final int GRID_SIDE = 64; // 64x64 = 4096 terrain cells around camera
    private static final int LOADED_MASK_SIDE_CHUNKS = 64; // 64x64 loaded 16x16 chunks = 1024x1024m exact mask
    private static final int LOADED_MASK_WORDS = (LOADED_MASK_SIDE_CHUNKS * LOADED_MASK_SIDE_CHUNKS) / 32; // 128 uint32s
    private static final long LOADED_MASK_BUFFER_BYTES = 16L + (long) LOADED_MASK_WORDS * 4L; // 528 bytes
    private static final int GPU_SLOTS = 2;
    private static final long LOD_STATIC_KEY_OPAQUE = 0x4000000000000001L;
    private static final long LOD_STATIC_KEY_WATER = 0x4000000000000002L;
    private final MemorySegment[] descSets = {MemorySegment.NULL, MemorySegment.NULL};
    private final VulkanVramCleaner.VulkanBufferCarrier[] cellsBuffers = new VulkanVramCleaner.VulkanBufferCarrier[GPU_SLOTS];
    private final MemorySegment[] mappedCells = {MemorySegment.NULL, MemorySegment.NULL};
    private final VulkanVramCleaner.VulkanBufferCarrier[] maskBuffers = new VulkanVramCleaner.VulkanBufferCarrier[GPU_SLOTS];
    private final MemorySegment[] mappedMasks = {MemorySegment.NULL, MemorySegment.NULL};
    private final AtomicBoolean cpuBuildInFlight = new AtomicBoolean(false);
    private final AtomicReference<DhMeshCpuData> completedMeshUpload = new AtomicReference<>(null);
    private final ExecutorService dhBuilderExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "JingZero-DH64-Builder");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private volatile boolean enabled = true;
    private volatile int lodDevice = 1; // 0=Embree/CPU, 1=Shader (Async Compute)
    private volatile int distanceBlocks = 2048; // 256 .. 8192 (multiples of 64)
    private volatile int lodLevels = 8; // 1 .. 16 linear
    private volatile int lodTransitionThreshold = 4; // 1 .. 16 DH macro-chunks (64x64) per LOD ring
    private volatile int lodTextureMode = 0; // 0=KTX2 Mips, 1=Palette Seed + Noise
    private volatile int lodGeometryMode = 1; // 0=Voxel, 1=AAA Smooth Real Terrain
    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment setLayout = MemorySegment.NULL;
    private MemorySegment descPool = MemorySegment.NULL;
    private MemorySegment pipeLayout = MemorySegment.NULL;
    private MemorySegment computePipeline = MemorySegment.NULL;
    private boolean gpuInitAttempted = false;
    private int lastOriginX = Integer.MIN_VALUE;
    private int lastOriginZ = Integer.MIN_VALUE;
    private long lastSeed = Long.MIN_VALUE;
    private int lastDimFlags = -1;
    private int lastMaskHash = 0;
    private int lastDeviceMode = -1;
    private int lastDistanceBlocks = -1;
    private int lastLodLevels = -1;
    private int lastTransitionThreshold = -1;
    private int lastTextureMode = -1;
    private int lastGeometryMode = -1;
    private VulkanBLAS opaqueLodBlas = null;
    private VulkanBLAS waterLodBlas = null;
    private float builtOriginX = 0f;
    private float builtOriginZ = 0f;
    // Async GPU & background worker state (zero Render Thread stalls)
    private volatile PendingGpuJob pendingGpuJob = null;
    private volatile InFlightGpuReadback inFlightGpuReadback = null;

    private DistantHorizonsEngine() {
    }

    public static DistantHorizonsEngine getInstance() {
        return INSTANCE;
    }

    private static boolean isChunkLoadedCpu(int cx, int cz, int minCx, int minCz, int[] maskBits) {
        int rx = cx - minCx;
        int rz = cz - minCz;
        if (rx < 0 || rz < 0 || rx >= LOADED_MASK_SIDE_CHUNKS || rz >= LOADED_MASK_SIDE_CHUNKS) {
            return false;
        }
        int bitIdx = rz * LOADED_MASK_SIDE_CHUNKS + rx;
        return ((maskBits[bitIdx >>> 5] >>> (bitIdx & 31)) & 1) != 0;
    }

    private static boolean cellOverlapsLoadedChunkCpu(
            float x0, float z0, int cellSize, int minCx, int minCz, int[] maskBits) {
        int cMinX = (int) Math.floor(x0 / 16.0);
        int cMaxX = (int) Math.floor((x0 + cellSize - 0.01) / 16.0);
        int cMinZ = (int) Math.floor(z0 / 16.0);
        int cMaxZ = (int) Math.floor((z0 + cellSize - 0.01) / 16.0);
        int spanX = Math.min(cMaxX - cMinX, 8);
        int spanZ = Math.min(cMaxZ - cMinZ, 8);
        for (int dz = 0; dz <= spanZ; dz++) {
            for (int dx = 0; dx <= spanX; dx++) {
                if (isChunkLoadedCpu(cMinX + dx, cMinZ + dz, minCx, minCz, maskBits)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static int hashU32(int v) {
        v ^= (v >>> 16);
        v *= 0x7feb352d;
        v ^= (v >>> 15);
        v *= 0x846ca68b;
        v ^= (v >>> 16);
        return v;
    }

    private static float valueNoise2D(float px, float pz, int seedMix) {
        int ix = (int) Math.floor(px);
        int iz = (int) Math.floor(pz);
        float fx = px - ix;
        float fz = pz - iz;
        float ux = fx * fx * (3.0f - 2.0f * fx);
        float uz = fz * fz * (3.0f - 2.0f * fz);
        float a = (hashU32(ix * 374761393 ^ iz * 668265263 ^ seedMix) & 0xFFFFFF) * (1.0f / 16777216.0f);
        float b = (hashU32((ix + 1) * 374761393 ^ iz * 668265263 ^ seedMix) & 0xFFFFFF) * (1.0f / 16777216.0f);
        float c = (hashU32(ix * 374761393 ^ (iz + 1) * 668265263 ^ seedMix) & 0xFFFFFF) * (1.0f / 16777216.0f);
        float d = (hashU32((ix + 1) * 374761393 ^ (iz + 1) * 668265263 ^ seedMix) & 0xFFFFFF) * (1.0f / 16777216.0f);
        float ab = a + (b - a) * ux;
        float cd = c + (d - c) * ux;
        return ab + (cd - ab) * uz;
    }

    private static float fbm2D(float px, float pz, int seedMix, int octaves) {
        float sum = 0f, amp = 0.5f, norm = 0f;
        for (int i = 0; i < octaves; i++) {
            sum += amp * valueNoise2D(px, pz, seedMix + i * 1013904223);
            norm += amp;
            px = px * 2.03f + 17.1f;
            pz = pz * 2.03f + 31.7f;
            amp *= 0.5f;
        }
        return sum / Math.max(1e-4f, norm);
    }

    private static int packRgba(float r, float g, float b, float a) {
        int ri = Math.max(0, Math.min(255, Math.round(r * 255f)));
        int gi = Math.max(0, Math.min(255, Math.round(g * 255f)));
        int bi = Math.max(0, Math.min(255, Math.round(b * 255f)));
        int ai = Math.max(0, Math.min(255, Math.round(a * 255f)));
        return ri | (gi << 8) | (bi << 16) | (ai << 24);
    }

    private static float evalCpuHeight(float wx, float wz, int seedMix, float seaLevel, int dimFlags, int minBuildY, int lodLevel) {
        if ((dimFlags & 2) != 0) {
            float r = (float) Math.hypot(wx, wz);
            float island = fbm2D(wx * 0.0085f, wz * 0.0085f, seedMix, 4);
            float ridge = fbm2D(wx * 0.022f, wz * 0.022f, seedMix ^ 0x9E3779B9, 3);
            return (r < 96f || island > 0.54f) ? (48f + (island - 0.45f) * 44f + ridge * 12f) : -32f;
        }
        if ((dimFlags & 1) != 0) {
            return 32f + fbm2D(wx * 0.006f, wz * 0.006f, seedMix, 4) * 58f;
        }
        int oct = Math.max(2, 5 - (lodLevel / 4));
        float cont = fbm2D(wx * 0.0016f, wz * 0.0016f, seedMix, oct);
        float hills = fbm2D(wx * 0.0072f, wz * 0.0072f, seedMix ^ 0x517cc1b7, oct);
        float ridgeRaw = 1f - Math.abs(fbm2D(wx * 0.014f, wz * 0.014f, seedMix ^ 0xA5A5A5A5, Math.max(2, oct - 1)) * 2f - 1f);
        float ridge = ridgeRaw * ridgeRaw;
        float river = Math.abs(fbm2D(wx * 0.0031f, wz * 0.0031f, seedMix ^ 0x6C8E9CF5, 3) * 2f - 1f);

        float elev = seaLevel - 18f + cont * 44f + (hills - 0.45f) * 30f;
        if (cont > 0.54f) {
            float mf = (cont - 0.54f) * 2.25f;
            elev += (mf * mf) * (54f + ridge * 48f);
        }
        float tR = Math.max(0f, Math.min(1f, (0.065f - river) / 0.065f));
        float riverSmooth = tR * tR * (3f - 2f * tR);
        float eFactor = Math.max(0f, Math.min(1f, (elev - (seaLevel - 2f)) / 30f));
        elev = elev + ((seaLevel - 2.5f) - elev) * (riverSmooth * eFactor * 0.85f);
        return Math.max(minBuildY + 8f, Math.min(268f, elev));
    }

    private static void generateCpuSeedFallback(
            int originX, int originZ, int cellSizeBlocks, long seed, int seaLevel, int dimFlags, int minBuildY,
            float camX, float camZ, int maxDistBlocks, int lodLevels, int transitionThreshold,
            int textureMode, int geometryMode, int maskMinCx, int maskMinCz, int[] loadedMaskBits, int[] outCells) {
        int seedMix = hashU32(((int) seed) ^ ((int) (seed >>> 32) * 0x9E3779B9));
        for (int gz = 0; gz < GRID_SIDE; gz++) {
            for (int gx = 0; gx < GRID_SIDE; gx++) {
                float x0 = originX + gx * cellSizeBlocks;
                float z0 = originZ + gz * cellSizeBlocks;
                float cx = x0 + 0.5f * cellSizeBlocks;
                float cz = z0 + 0.5f * cellSizeBlocks;
                int outIdx = (gz * GRID_SIDE + gx) * 4;

                float distCheb = Math.max(Math.abs(cx - camX), Math.abs(cz - camZ));
                if (distCheb > maxDistBlocks || cellOverlapsLoadedChunkCpu(x0, z0, cellSizeBlocks, maskMinCx, maskMinCz, loadedMaskBits)) {
                    outCells[outIdx] = 0;
                    outCells[outIdx + 1] = 0;
                    outCells[outIdx + 2] = 0;
                    outCells[outIdx + 3] = 0;
                    continue;
                }

                float distMacro64 = distCheb * (1.0f / DH_MACRO_CHUNK_BLOCKS);
                int lodLevel = Math.max(0, Math.min(lodLevels - 1, (int) Math.floor(distMacro64 / transitionThreshold)));
                float lodSnap = (geometryMode == 0) ? Math.max(1f, (1 + lodLevel) * 2f) : 1f;
                float sx = (geometryMode == 0) ? ((float) Math.floor(cx / lodSnap) * lodSnap + 0.5f * lodSnap) : cx;
                float sz = (geometryMode == 0) ? ((float) Math.floor(cz / lodSnap) * lodSnap + 0.5f * lodSnap) : cz;

                float hRaw = evalCpuHeight(sx, sz, seedMix, seaLevel, dimFlags, minBuildY, lodLevel);
                float hN = evalCpuHeight(sx, sz - cellSizeBlocks, seedMix, seaLevel, dimFlags, minBuildY, lodLevel);
                float hS = evalCpuHeight(sx, sz + cellSizeBlocks, seedMix, seaLevel, dimFlags, minBuildY, lodLevel);
                float hW = evalCpuHeight(sx - cellSizeBlocks, sz, seedMix, seaLevel, dimFlags, minBuildY, lodLevel);
                float hE = evalCpuHeight(sx + cellSizeBlocks, sz, seedMix, seaLevel, dimFlags, minBuildY, lodLevel);
                float minNeigh = Math.min(Math.min(hN, hS), Math.min(hW, hE));

                float nx = hW - hE;
                float ny = Math.max(2f, 2f * cellSizeBlocks);
                float nz = hN - hS;
                float invLen = 1.0f / (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                nx *= invLen;
                ny *= invLen;
                nz *= invLen;

                float micro = (textureMode == 1)
                        ? (valueNoise2D(sx * 0.125f, sz * 0.125f, seedMix ^ 0x9E3779B9) - 0.5f) * 0.18f : 0f;
                float h;
                int matTag;
                int rgba;
                int svoMask;
                int canopy = 0;
                if ((dimFlags & 2) != 0) {
                    h = (geometryMode == 0) ? (float) Math.floor(hRaw) : hRaw;
                    matTag = 6;
                    rgba = packRgba(0.86f + micro, 0.88f + micro, 0.72f + micro, 1f);
                    svoMask = (h > 0f) ? 0x0E : 0x00;
                } else if ((dimFlags & 1) != 0) {
                    h = (geometryMode == 0) ? (float) Math.floor(hRaw) : hRaw;
                    matTag = 5;
                    rgba = packRgba(0.55f + micro, 0.22f + micro, 0.20f + micro, 1f);
                    svoMask = 0x0F;
                } else {
                    float temp = fbm2D(sx * 0.0020f, sz * 0.0020f, seedMix ^ 0x13579BDF, 3);
                    float humid = fbm2D(sx * 0.0024f, sz * 0.0024f, seedMix ^ 0xCAFEBABE, 3);
                    if (hRaw <= seaLevel) {
                        h = seaLevel;
                        matTag = 0;
                        rgba = packRgba(0.18f + micro * 0.25f, 0.44f + micro * 0.25f, 0.70f + micro * 0.25f, 0.86f);
                    } else if (hRaw > 118f || (temp < 0.28f && hRaw > 76f)) {
                        h = (geometryMode == 0) ? (float) Math.floor(hRaw) : hRaw;
                        matTag = (hRaw > 134f || temp < 0.25f) ? 4 : 3;
                        rgba = (matTag == 4)
                                ? packRgba(0.93f + micro, 0.96f + micro, 1.0f, 1f)
                                : packRgba(0.49f + micro, 0.51f + micro, 0.54f + micro, 1f);
                    } else if (hRaw <= seaLevel + 2.5f || (temp > 0.72f && humid < 0.45f)) {
                        h = (geometryMode == 0) ? (float) Math.floor(hRaw) : hRaw;
                        matTag = 2;
                        rgba = packRgba(0.86f + micro, 0.81f + micro, 0.61f + micro, 1f);
                    } else {
                        h = (geometryMode == 0) ? (float) Math.floor(hRaw) : hRaw;
                        if (ny < 0.68f) {
                            matTag = 3;
                            rgba = packRgba(0.46f + micro, 0.48f + micro, 0.50f + micro, 1f);
                        } else {
                            matTag = 1;
                            float treeNoise = valueNoise2D(sx * 0.06f, sz * 0.06f, seedMix ^ 0xDEADBEEF);
                            if (humid > 0.52f && hRaw > seaLevel + 3f && hRaw < 108f && treeNoise > 0.56f) {
                                canopy = Math.max(3, Math.min(10, Math.round(4f + (treeNoise - 0.56f) * 14f)));
                                rgba = packRgba(0.19f + micro, 0.44f + micro, 0.17f + micro, 1f);
                            } else {
                                rgba = packRgba(0.36f + micro, 0.62f + micro, 0.28f + micro, 1f);
                            }
                        }
                    }
                    svoMask = 1 | (h > 32f ? 2 : 0) | (h > 80f ? 4 : 0) | (h > 140f ? 8 : 0);
                }

                int minNeighClamped = Math.max(-2048, Math.min(2048, (int) Math.floor(minNeigh)));
                int nxEnc = Math.max(0, Math.min(255, Math.round(nx * 127f) + 128));
                int nzEnc = Math.max(0, Math.min(255, Math.round(nz * 127f) + 128));

                outCells[outIdx] = Float.floatToRawIntBits(h);
                outCells[outIdx + 1] = rgba;
                outCells[outIdx + 2] = (matTag & 0xFF) | ((lodLevel & 0xFF) << 8) | ((minNeighClamped & 0xFFFF) << 16);
                outCells[outIdx + 3] = (svoMask & 0xFF) | (nxEnc << 8) | (nzEnc << 16) | ((canopy & 0xFF) << 24);
            }
        }
    }

    private static DhMeshCpuData buildMeshCpuFromLodGrid(
            int originX, int originZ, int cellSizeBlocks, int textureMode, int geometryMode,
            int lodQualityLevels, int lodTransitionMacro, long worldSeed,
            float camX, float camZ, int[] cells) {
        VulkanPbrMaterialManager pbr = VulkanPbrMaterialManager.getInstance();
        int[] tagSlices = {
                pbr.resolveBlockStateFaceMaterial(Blocks.WATER.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.GRASS_BLOCK.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.SAND.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.STONE.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.SNOW_BLOCK.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.NETHERRACK.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.END_STONE.defaultBlockState(), Direction.UP).faceSlice(),
                pbr.resolveBlockStateFaceMaterial(Blocks.OAK_LEAVES.defaultBlockState(), Direction.UP).faceSlice()
        };
        int stoneSideSlice = pbr.resolveBlockStateFaceMaterial(Blocks.STONE.defaultBlockState(), Direction.NORTH).faceSlice();
        int waterSlice = tagSlices[0];
        int leavesSlice = tagSlices[7];
        int pbrTexFlags = (textureMode == 1)
                ? PBR_FLAG_DH_PALETTE_NOISE
                : VulkanPbrMaterialManager.PBR_FLAG_HAS_5CH_ARRAY;

        int maxCells = GRID_SIDE * GRID_SIDE;
        float[] wPos = new float[maxCells * 12];
        float[] wNorm = new float[maxCells * 12];
        float[] wUv = new float[maxCells * 8];
        int[] wRgba = new int[maxCells * 4];
        int[] wLight = new int[maxCells * 4];
        int[] wSlice = new int[maxCells * 4];
        int[] wPhys = new int[maxCells * 4];
        int[] wFlags = new int[maxCells * 4];
        int[] wIdx = new int[maxCells * 6];
        int wV = 0, wI = 0;

        final int fullDayLight = (240 << 16);
        final float tileRepeat = (float) cellSizeBlocks * 0.25f;

        if (geometryMode == 1) {
            // AAA REAL TERRAIN GEOMETRY MODE: continuous multi-resolution subdivided heightfield mesh
            // Scaling linearly 1..16 up to 512 polygons per 64x64 DH macro-chunk (16x16 quads/chunk at L16)!
            float[] gridY = new float[maxCells];
            float[] gridNx = new float[maxCells];
            float[] gridNy = new float[maxCells];
            float[] gridNz = new float[maxCells];
            int[] gridMat = new int[maxCells];
            int[] gridRgba = new int[maxCells];
            boolean[] gridValid = new boolean[maxCells];
            int[] cellSubN = new int[maxCells];

            for (int i = 0; i < maxCells; i++) {
                int cOff = i * 4;
                int metaW = cells[cOff + 3];
                if ((metaW & 0xFF) == 0) continue;
                float topY = Float.intBitsToFloat(cells[cOff]);
                if (topY < -60f) continue;
                gridValid[i] = true;
                gridY[i] = topY;
                gridRgba[i] = cells[cOff + 1];
                gridMat[i] = Math.max(0, Math.min(6, cells[cOff + 2] & 0xFF));
                float nx = (((metaW >>> 8) & 0xFF) - 128) / 127.0f;
                float nz = (((metaW >>> 16) & 0xFF) - 128) / 127.0f;
                float ny = (float) Math.sqrt(Math.max(0.02f, 1.0f - Math.min(0.98f, nx * nx + nz * nz)));
                gridNx[i] = nx;
                gridNy[i] = ny;
                gridNz[i] = nz;
            }

            int totalSubVerts = 0;
            int totalSubPrims = 0;
            final int MAX_REAL_TERRAIN_QUADS = 120_000;
            for (int gz = 0; gz < GRID_SIDE - 1; gz++) {
                for (int gx = 0; gx < GRID_SIDE - 1; gx++) {
                    int i00 = gz * GRID_SIDE + gx;
                    int i10 = i00 + 1;
                    int i01 = i00 + GRID_SIDE;
                    int i11 = i01 + 1;
                    if (!gridValid[i00] || !gridValid[i10] || !gridValid[i01] || !gridValid[i11]) continue;
                    boolean allWater = (gridMat[i00] == 0 && gridMat[i10] == 0 && gridMat[i01] == 0 && gridMat[i11] == 0);
                    if (allWater) continue;

                    float wxCenter = originX + (gx + 1.0f) * cellSizeBlocks;
                    float wzCenter = originZ + (gz + 1.0f) * cellSizeBlocks;
                    float distMacro64 = Math.max(Math.abs(wxCenter - camX), Math.abs(wzCenter - camZ)) / DH_MACRO_CHUNK_BLOCKS;
                    int ring = Math.max(0, Math.min(lodQualityLevels - 1, (int) Math.floor(distMacro64 / Math.max(1, lodTransitionMacro))));
                    int ringPolys = resolveRingPolysPerDhMacroChunk(lodQualityLevels, ring, lodQualityLevels);
                    int subN = resolveCellSubdivisionsForRealTerrain(cellSizeBlocks, ringPolys);
                    while (subN > 1 && (totalSubPrims + subN * subN) > MAX_REAL_TERRAIN_QUADS) {
                        subN--;
                    }
                    cellSubN[i00] = subN;
                    totalSubVerts += (subN + 1) * (subN + 1);
                    totalSubPrims += subN * subN;
                }
            }

            float[] opPos = new float[Math.max(1, totalSubVerts) * 3];
            float[] opNorm = new float[Math.max(1, totalSubVerts) * 3];
            float[] opUv = new float[Math.max(1, totalSubVerts) * 2];
            int[] opRgba = new int[Math.max(1, totalSubVerts)];
            int[] opLight = new int[Math.max(1, totalSubVerts)];
            int[] opSlice = new int[Math.max(1, totalSubVerts)];
            int[] opPhys = new int[Math.max(1, totalSubVerts)];
            int[] opFlags = new int[Math.max(1, totalSubVerts)];
            int[] opIdx = new int[Math.max(1, totalSubPrims) * 6];
            int opV = 0, opI = 0;

            for (int gz = 0; gz < GRID_SIDE - 1; gz++) {
                for (int gx = 0; gx < GRID_SIDE - 1; gx++) {
                    int i00 = gz * GRID_SIDE + gx;
                    int i10 = i00 + 1;
                    int i01 = i00 + GRID_SIDE;
                    int i11 = i01 + 1;
                    if (!gridValid[i00] || !gridValid[i10] || !gridValid[i01] || !gridValid[i11]) {
                        continue;
                    }
                    float x0 = (gx + 0.5f) * cellSizeBlocks;
                    float x1 = x0 + cellSizeBlocks;
                    float z0 = (gz + 0.5f) * cellSizeBlocks;
                    float z1 = z0 + cellSizeBlocks;

                    int m0 = gridMat[i00];
                    boolean allWater = (m0 == 0 && gridMat[i10] == 0 && gridMat[i01] == 0 && gridMat[i11] == 0);
                    if (allWater) {
                        float wy = gridY[i00];
                        wI = appendQuad(wPos, wNorm, wUv, wRgba, wLight, wSlice, wPhys, wFlags, wIdx, wV, wI,
                                x0, wy, z0, 0f, 0f,
                                x1, wy, z0, tileRepeat, 0f,
                                x1, wy, z1, tileRepeat, tileRepeat,
                                x0, wy, z1, 0f, tileRepeat,
                                0f, 1f, 0f, gridRgba[i00], fullDayLight, waterSlice, 0,
                                pbrTexFlags | VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT);
                        wV += 4;
                        continue;
                    }

                    int subN = Math.max(1, cellSubN[i00]);
                    int matPick = (m0 != 0) ? m0 : (gridMat[i10] != 0 ? gridMat[i10] : (gridMat[i01] != 0 ? gridMat[i01] : gridMat[i11]));
                    int topSlice = tagSlices[matPick];
                    int topFlags = pbrTexFlags | ((textureMode == 0 && matPick == 1) ? VulkanPbrMaterialManager.PBR_FLAG_FOLIAGE_TINT : 0);

                    if (subN == 1) {
                        setV(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opV,
                                x0, gridY[i00], z0, 0f, 0f, gridNx[i00], gridNy[i00], gridNz[i00], gridRgba[i00], fullDayLight, topSlice, 0, topFlags);
                        setV(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opV + 1,
                                x1, gridY[i10], z0, tileRepeat, 0f, gridNx[i10], gridNy[i10], gridNz[i10], gridRgba[i10], fullDayLight, topSlice, 0, topFlags);
                        setV(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opV + 2,
                                x1, gridY[i11], z1, tileRepeat, tileRepeat, gridNx[i11], gridNy[i11], gridNz[i11], gridRgba[i11], fullDayLight, topSlice, 0, topFlags);
                        setV(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opV + 3,
                                x0, gridY[i01], z1, 0f, tileRepeat, gridNx[i01], gridNy[i01], gridNz[i01], gridRgba[i01], fullDayLight, topSlice, 0, topFlags);
                        opIdx[opI] = opV;
                        opIdx[opI + 1] = opV + 3;
                        opIdx[opI + 2] = opV + 2;
                        opIdx[opI + 3] = opV;
                        opIdx[opI + 4] = opV + 2;
                        opIdx[opI + 5] = opV + 1;
                        opV += 4;
                        opI += 6;
                    } else {
                        int baseV = opV;
                        float reliefAmp = Math.min(10.0f, 2.5f + 0.14f * Math.abs(gridY[i11] - gridY[i00]));
                        for (int sz = 0; sz <= subN; sz++) {
                            float v = (float) sz / (float) subN;
                            for (int sx = 0; sx <= subN; sx++) {
                                float u = (float) sx / (float) subN;
                                float su = u * u * (3.0f - 2.0f * u);
                                float sv = v * v * (3.0f - 2.0f * v);
                                float yTop = gridY[i00] + (gridY[i10] - gridY[i00]) * su;
                                float yBot = gridY[i01] + (gridY[i11] - gridY[i01]) * su;
                                float baseY = yTop + (yBot - yTop) * sv;

                                float env = 16.0f * u * (1.0f - u) * v * (1.0f - v);
                                float lx = x0 + (x1 - x0) * u;
                                float lz = z0 + (z1 - z0) * v;
                                float y = baseY + sampleContinuousMicroRelief(originX + lx, originZ + lz, worldSeed, reliefAmp * env);

                                float nx = ((gridNx[i00] * (1f - u) + gridNx[i10] * u) * (1f - v)) + ((gridNx[i01] * (1f - u) + gridNx[i11] * u) * v);
                                float ny = ((gridNy[i00] * (1f - u) + gridNy[i10] * u) * (1f - v)) + ((gridNy[i01] * (1f - u) + gridNy[i11] * u) * v);
                                float nz = ((gridNz[i00] * (1f - u) + gridNz[i10] * u) * (1f - v)) + ((gridNz[i01] * (1f - u) + gridNz[i11] * u) * v);
                                float nLen = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                                if (nLen > 1e-4f) {
                                    nx /= nLen;
                                    ny /= nLen;
                                    nz /= nLen;
                                } else {
                                    nx = 0f;
                                    ny = 1f;
                                    nz = 0f;
                                }

                                int rgbaPick = (u < 0.5f) ? ((v < 0.5f) ? gridRgba[i00] : gridRgba[i01]) : ((v < 0.5f) ? gridRgba[i10] : gridRgba[i11]);
                                setV(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opV++,
                                        lx, y, lz, u * tileRepeat, v * tileRepeat,
                                        nx, ny, nz, rgbaPick, fullDayLight, topSlice, 0, topFlags);
                            }
                        }
                        int stride = subN + 1;
                        for (int sz = 0; sz < subN; sz++) {
                            for (int sx = 0; sx < subN; sx++) {
                                int a = baseV + sz * stride + sx;
                                int b = a + 1;
                                int c = a + stride;
                                int d = c + 1;
                                opIdx[opI] = a;
                                opIdx[opI + 1] = c;
                                opIdx[opI + 2] = d;
                                opIdx[opI + 3] = a;
                                opIdx[opI + 4] = d;
                                opIdx[opI + 5] = b;
                                opI += 6;
                            }
                        }
                    }
                }
            }

            return new DhMeshCpuData(
                    (float) originX, (float) originZ,
                    opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI,
                    wPos, wNorm, wUv, wRgba, wLight, wSlice, wPhys, wFlags, wIdx, wV, wI);
        }

        int maxQuads = maxCells * 6; // Voxel SVO mode: top + 4 cliff skirts + optional forest canopy
        float[] opPos = new float[maxQuads * 12];
        float[] opNorm = new float[maxQuads * 12];
        float[] opUv = new float[maxQuads * 8];
        int[] opRgba = new int[maxQuads * 4];
        int[] opLight = new int[maxQuads * 4];
        int[] opSlice = new int[maxQuads * 4];
        int[] opPhys = new int[maxQuads * 4];
        int[] opFlags = new int[maxQuads * 4];
        int[] opIdx = new int[maxQuads * 6];
        int opV = 0, opI = 0;

        if (false) {
            // Legacy placeholder kept unused
        } else {
            // VOXEL SVO MODE: stepped multi-LOD cubic terrain + forest canopy crowns + watertight cliff skirts
            for (int gz = 0; gz < GRID_SIDE; gz++) {
                for (int gx = 0; gx < GRID_SIDE; gx++) {
                    int cOff = (gz * GRID_SIDE + gx) * 4;
                    int metaW = cells[cOff + 3];
                    if ((metaW & 0xFF) == 0) continue;
                    float topY = Float.intBitsToFloat(cells[cOff]);
                    if (topY < -60.0f) continue;

                    int rgba = cells[cOff + 1];
                    int metaZ = cells[cOff + 2];
                    int matTag = Math.max(0, Math.min(6, metaZ & 0xFF));
                    float minNeighY = (short) ((metaZ >>> 16) & 0xFFFF);
                    int canopy = (metaW >>> 24) & 0xFF;

                    float x0 = gx * cellSizeBlocks;
                    float x1 = x0 + cellSizeBlocks;
                    float z0 = gz * cellSizeBlocks;
                    float z1 = z0 + cellSizeBlocks;

                    if (matTag == 0) {
                        wI = appendQuad(wPos, wNorm, wUv, wRgba, wLight, wSlice, wPhys, wFlags, wIdx, wV, wI,
                                x0, topY, z0, 0f, 0f,
                                x1, topY, z0, tileRepeat, 0f,
                                x1, topY, z1, tileRepeat, tileRepeat,
                                x0, topY, z1, 0f, tileRepeat,
                                0f, 1f, 0f, rgba, fullDayLight, waterSlice, 0,
                                pbrTexFlags | VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT);
                        wV += 4;
                        continue;
                    }

                    int topSlice = (canopy > 0) ? leavesSlice : tagSlices[matTag];
                    float surfY = topY + (canopy > 0 ? Math.min(6f, canopy * 0.5f) : 0f);
                    int topFlags = pbrTexFlags | ((textureMode == 0 && (matTag == 1 || canopy > 0))
                            ? VulkanPbrMaterialManager.PBR_FLAG_FOLIAGE_TINT : 0);

                    opI = appendQuad(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI,
                            x0, surfY, z0, 0f, 0f,
                            x1, surfY, z0, tileRepeat, 0f,
                            x1, surfY, z1, tileRepeat, tileRepeat,
                            x0, surfY, z1, 0f, tileRepeat,
                            0f, 1f, 0f, rgba, fullDayLight, topSlice, 0, topFlags);
                    opV += 4;

                    float botY = Math.min(topY - 2.0f, minNeighY - 2.0f);
                    if (surfY - botY > 0.5f) {
                        float hSpan = Math.max(1.0f, (surfY - botY) * 0.25f);
                        int sideSlice = (canopy > 0 && surfY - topY > 1.5f) ? leavesSlice : stoneSideSlice;
                        int sideColor = (textureMode == 1) ? rgba : 0xFFFFFFFF;
                        opI = appendQuad(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI,
                                x0, surfY, z1, 0f, 0f, x1, surfY, z1, tileRepeat, 0f, x1, botY, z1, tileRepeat, hSpan, x0, botY, z1, 0f, hSpan,
                                0f, 0f, 1f, sideColor, fullDayLight, sideSlice, 0, pbrTexFlags);
                        opV += 4;
                        opI = appendQuad(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI,
                                x1, surfY, z0, 0f, 0f, x0, surfY, z0, tileRepeat, 0f, x0, botY, z0, tileRepeat, hSpan, x1, botY, z0, 0f, hSpan,
                                0f, 0f, -1f, sideColor, fullDayLight, sideSlice, 0, pbrTexFlags);
                        opV += 4;
                        opI = appendQuad(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI,
                                x1, surfY, z1, 0f, 0f, x1, surfY, z0, tileRepeat, 0f, x1, botY, z0, tileRepeat, hSpan, x1, botY, z1, 0f, hSpan,
                                1f, 0f, 0f, sideColor, fullDayLight, sideSlice, 0, pbrTexFlags);
                        opV += 4;
                        opI = appendQuad(opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI,
                                x0, surfY, z0, 0f, 0f, x0, surfY, z1, tileRepeat, 0f, x0, botY, z1, tileRepeat, hSpan, x0, botY, z0, 0f, hSpan,
                                -1f, 0f, 0f, sideColor, fullDayLight, sideSlice, 0, pbrTexFlags);
                        opV += 4;
                    }
                }
            }
        }

        return new DhMeshCpuData(
                (float) originX, (float) originZ,
                opPos, opNorm, opUv, opRgba, opLight, opSlice, opPhys, opFlags, opIdx, opV, opI,
                wPos, wNorm, wUv, wRgba, wLight, wSlice, wPhys, wFlags, wIdx, wV, wI);
    }

    private static VulkanBLAS uploadLodBlas(
            MemorySegment dev,
            float[] pos, float[] norm, float[] uv,
            int[] rgba, int[] light, int[] slice, int[] phys, int[] flags, int[] idx,
            int vCount, int iCount) {
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment mPos = arena.allocate((long) vCount * 12L, 4L);
            MemorySegment mNorm = arena.allocate((long) vCount * 12L, 4L);
            MemorySegment mUv = arena.allocate((long) vCount * 8L, 4L);
            MemorySegment mRgba = arena.allocate((long) vCount * 4L, 4L);
            MemorySegment mLight = arena.allocate((long) vCount * 4L, 4L);
            MemorySegment mSlice = arena.allocate((long) vCount * 4L, 4L);
            MemorySegment mPhys = arena.allocate((long) vCount * 4L, 4L);
            MemorySegment mFlags = arena.allocate((long) vCount * 4L, 4L);
            MemorySegment mIdx = arena.allocate((long) iCount * 4L, 4L);

            MemorySegment.copy(pos, 0, mPos, ValueLayout.JAVA_FLOAT, 0, vCount * 3);
            MemorySegment.copy(norm, 0, mNorm, ValueLayout.JAVA_FLOAT, 0, vCount * 3);
            MemorySegment.copy(uv, 0, mUv, ValueLayout.JAVA_FLOAT, 0, vCount * 2);
            MemorySegment.copy(rgba, 0, mRgba, ValueLayout.JAVA_INT, 0, vCount);
            MemorySegment.copy(light, 0, mLight, ValueLayout.JAVA_INT, 0, vCount);
            MemorySegment.copy(slice, 0, mSlice, ValueLayout.JAVA_INT, 0, vCount);
            MemorySegment.copy(phys, 0, mPhys, ValueLayout.JAVA_INT, 0, vCount);
            MemorySegment.copy(flags, 0, mFlags, ValueLayout.JAVA_INT, 0, vCount);
            MemorySegment.copy(idx, 0, mIdx, ValueLayout.JAVA_INT, 0, iCount);

            VulkanBLAS blas = new VulkanBLAS(dev, VulkanBLAS.BuildProfile.STATIC_TERRAIN);
            blas.buildFromMacroColumnMesh(mPos, mNorm, mUv, mRgba, mLight, mSlice, mPhys, mFlags,
                    vCount, mIdx, iCount / 3, VulkanBLAS.BuildProfile.STATIC_TERRAIN);
            return blas;
        }
    }

    private static int appendQuad(
            float[] pos, float[] norm, float[] uv,
            int[] rgba, int[] light, int[] slice, int[] phys, int[] flags, int[] idx,
            int vBase, int iOff,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            float nx, float ny, float nz,
            int col, int lgt, int slc, int phy, int flg) {
        setV(pos, norm, uv, rgba, light, slice, phys, flags, vBase, x0, y0, z0, u0, v0, nx, ny, nz, col, lgt, slc, phy, flg);
        setV(pos, norm, uv, rgba, light, slice, phys, flags, vBase + 1, x1, y1, z1, u1, v1, nx, ny, nz, col, lgt, slc, phy, flg);
        setV(pos, norm, uv, rgba, light, slice, phys, flags, vBase + 2, x2, y2, z2, u2, v2, nx, ny, nz, col, lgt, slc, phy, flg);
        setV(pos, norm, uv, rgba, light, slice, phys, flags, vBase + 3, x3, y3, z3, u3, v3, nx, ny, nz, col, lgt, slc, phy, flg);
        idx[iOff] = vBase;
        idx[iOff + 1] = vBase + 3;
        idx[iOff + 2] = vBase + 2;
        idx[iOff + 3] = vBase;
        idx[iOff + 4] = vBase + 2;
        idx[iOff + 5] = vBase + 1;
        return iOff + 6;
    }

    private static void setV(
            float[] pos, float[] norm, float[] uv,
            int[] rgba, int[] light, int[] slice, int[] phys, int[] flags, int vi,
            float x, float y, float z, float u, float v,
            float nx, float ny, float nz,
            int col, int lgt, int slc, int phy, int flg) {
        int p3 = vi * 3;
        pos[p3] = x;
        pos[p3 + 1] = y;
        pos[p3 + 2] = z;
        norm[p3] = nx;
        norm[p3 + 1] = ny;
        norm[p3 + 2] = nz;
        int u2 = vi * 2;
        uv[u2] = u;
        uv[u2 + 1] = v;
        rgba[vi] = col;
        light[vi] = lgt;
        slice[vi] = slc;
        phys[vi] = phy;
        flags[vi] = flg;
    }

    private static int resolveDimFlags(Level level) {
        String key = level.dimension().location().getPath();
        if ("the_nether".equals(key)) return 1;
        if ("the_end".equals(key)) return 2;
        return 0;
    }

    private static long resolveWorldSeed(Level level, int dimFlags) {
        if (level instanceof net.minecraft.server.level.ServerLevel sl) {
            return sl.getSeed();
        }
        try {
            var server = net.minecraft.client.Minecraft.getInstance().getSingleplayerServer();
            if (server != null) {
                return server.overworld().getSeed();
            }
        } catch (Throwable ignored) {
        }
        return ((long) level.dimension().location().toString().hashCode() * 0x517CC1B727220A95L)
                ^ ((long) dimFlags * 0x9E3779B97F4A7C15L);
    }

    /**
     * Backwards-compatible 3-argument configuration overload.
     */
    public synchronized void configure(boolean enabled, int lodDevice, int radiusChunks) {
        int distBlk = Math.max(MIN_DH_DISTANCE_BLOCKS,
                Math.min(MAX_DH_DISTANCE_BLOCKS, ((Math.max(16, radiusChunks) * 16 + 63) / 64) * 64));
        configure(enabled, lodDevice, distBlk, this.lodLevels, this.lodTransitionThreshold,
                this.lodTextureMode, this.lodGeometryMode);
    }

    /**
     * Full 64x64 DH Multi-LOD Horizon configuration matching all 5 Video Settings menu controls.
     */
    public synchronized void configure(
            boolean enabled,
            int lodDevice,
            int distanceBlocks,
            int lodLevels,
            int transitionThreshold,
            int textureMode,
            int geometryMode) {
        this.enabled = enabled;
        this.lodDevice = (lodDevice == 0) ? 0 : 1;
        this.distanceBlocks = Math.max(MIN_DH_DISTANCE_BLOCKS,
                Math.min(MAX_DH_DISTANCE_BLOCKS, ((distanceBlocks + 32) / DH_MACRO_CHUNK_BLOCKS) * DH_MACRO_CHUNK_BLOCKS));
        this.lodLevels = Math.max(1, Math.min(16, lodLevels));
        this.lodTransitionThreshold = Math.max(1, Math.min(16, transitionThreshold));
        this.lodTextureMode = (textureMode == 1) ? 1 : 0;
        this.lodGeometryMode = (geometryMode == 0) ? 0 : 1;
        if (!enabled) {
            pendingGpuJob = null;
            inFlightGpuReadback = null;
            completedMeshUpload.set(null);
            releaseLodBlases();
            lastOriginX = Integer.MIN_VALUE;
        }
    }

    public boolean hasPendingGpuDispatch() {
        return enabled && pendingGpuJob != null && !computePipeline.equals(MemorySegment.NULL);
    }

    /**
     * Records {@code lod_svo_gen.comp} into Queue 2's async compute command buffer (ZERO blocking on Render Thread).
     */
    public boolean recordPendingGpuCompute(MemorySegment cmd, Arena arena, int frameSlot) {
        PendingGpuJob job = pendingGpuJob;
        if (!enabled || job == null || computePipeline.equals(MemorySegment.NULL)) {
            return false;
        }
        int slot = Math.floorMod(frameSlot, GPU_SLOTS);
        if (mappedMasks[slot].equals(MemorySegment.NULL) || descSets[slot].equals(MemorySegment.NULL)) {
            return false;
        }
        pendingGpuJob = null;

        // Upload loaded 16x16 chunk bitmask into slot-specific host-coherent SSBO
        MemorySegment mMask = mappedMasks[slot];
        mMask.set(ValueLayout.JAVA_INT, 0L, job.maskMinChunkX());
        mMask.set(ValueLayout.JAVA_INT, 4L, job.maskMinChunkZ());
        mMask.set(ValueLayout.JAVA_INT, 8L, LOADED_MASK_SIDE_CHUNKS);
        mMask.set(ValueLayout.JAVA_INT, 12L, (job.textureMode() & 1) | ((job.geometryMode() & 1) << 1));
        MemorySegment.copy(job.loadedMaskBits(), 0, mMask, ValueLayout.JAVA_INT, 16L, LOADED_MASK_WORDS);

        Vulkan.vkCmdBindPipeline(cmd, 1 /* COMPUTE */, computePipeline);
        MemorySegment pSet = arena.allocateFrom(ValueLayout.JAVA_LONG, descSets[slot].address());
        Vulkan.vkCmdBindDescriptorSets(cmd, 1, pipeLayout, 0, 1, pSet, 0, MemorySegment.NULL);

        MemorySegment pushBuf = arena.allocate(64, 4);
        ByteBuffer bb = pushBuf.asByteBuffer().order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(job.originX()).putInt(job.originZ()).putInt(job.cellSizeBlocks()).putInt(GRID_SIDE);
        bb.putInt((int) job.seed()).putInt((int) (job.seed() >>> 32)).putInt(job.seaLevel()).putInt(job.dimFlags());
        bb.putFloat(job.camX()).putFloat(job.camZ()).putFloat((float) job.minBuildY()).putFloat((float) job.distBlocks());
        bb.putInt(job.lodLevels()).putInt(job.transitionThreshold()).putInt(job.textureMode()).putInt(job.geometryMode());

        Vulkan.vkCmdPushConstants(cmd, pipeLayout, 0x00000020, 0, 64, pushBuf);
        int groups = (GRID_SIDE + 7) / 8;
        Vulkan.vkCmdDispatch(cmd, groups, groups, 1);

        MemorySegment barrier = VkMemoryBarrier.allocate(arena);
        VkMemoryBarrier.sType(barrier, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
        VkMemoryBarrier.pNext(barrier, MemorySegment.NULL);
        VkMemoryBarrier.srcAccessMask(barrier, 0x00000040 /* SHADER_WRITE */);
        VkMemoryBarrier.dstAccessMask(barrier, 0x00004000 /* HOST_READ */);
        Vulkan.vkCmdPipelineBarrier(cmd, 0x00000800 /* COMPUTE_SHADER */, 0x00004000 /* HOST */,
                0, 1, barrier, 0, MemorySegment.NULL, 0, MemorySegment.NULL);

        inFlightGpuReadback = new InFlightGpuReadback(
                slot, Long.MAX_VALUE, true,
                job.originX(), job.originZ(), job.cellSizeBlocks(),
                job.textureMode(), job.geometryMode());
        return true;
    }

    /**
     * Called by {@link VulkanContext#endFrame} immediately after submitting Queue 2 (or fallback Queue 0)
     * with the timeline semaphore value or frame counter that signals readback completion.
     */
    public void markGpuComputeSubmitted(int frameSlot, long completionTarget, boolean usesComputeTimeline) {
        InFlightGpuReadback cur = inFlightGpuReadback;
        if (cur != null && cur.slot() == Math.floorMod(frameSlot, GPU_SLOTS)) {
            inFlightGpuReadback = new InFlightGpuReadback(
                    cur.slot(), completionTarget, usesComputeTimeline,
                    cur.originX(), cur.originZ(), cur.cellSizeBlocks(),
                    cur.textureMode(), cur.geometryMode());
        }
    }

    public synchronized void updateAndRegister(
            Level level,
            double camX,
            double camZ,
            int loadedRadiusBlocks,
            VulkanTLAS tlas,
            int blocksAtlasId,
            long frameSyncId) {
        if (!enabled || level == null || tlas == null) {
            return;
        }
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
            return;
        }

        // 1. Upload any completed off-thread DH mesh non-blockingly into GPU BLASes
        DhMeshCpuData readyMesh = completedMeshUpload.getAndSet(null);
        if (readyMesh != null) {
            applyCompletedMeshUpload(ctx, readyMesh);
        }

        // 2. Non-blocking poll for completed Queue 2 Async Compute DH SVO output -> offload meshing to worker thread
        InFlightGpuReadback rb = inFlightGpuReadback;
        if (rb != null && rb.completionTarget() != Long.MAX_VALUE && !cpuBuildInFlight.get()) {
            boolean done = rb.usesComputeTimeline()
                    ? ctx.isComputeTimelineCompleted(rb.completionTarget())
                    : (ctx.getSubmittedFrameCounter() >= rb.completionTarget() + 2L);
            if (done) {
                inFlightGpuReadback = null;
                int slot = rb.slot();
                if (!mappedCells[slot].equals(MemorySegment.NULL)) {
                    int[] rawCells = new int[GRID_SIDE * GRID_SIDE * 4];
                    MemorySegment.copy(mappedCells[slot], ValueLayout.JAVA_INT, 0L, rawCells, 0, rawCells.length);
                    dispatchBackgroundMeshBuild(rb.originX(), rb.originZ(), rb.cellSizeBlocks(),
                            rb.textureMode(), rb.geometryMode(), rawCells);
                }
            }
        }

        // 3. Build exact loaded 16x16 chunk occupancy bitmask around camera (strict zero-overlap guarantee)
        int camChunkX = ((int) Math.floor(camX)) >> 4;
        int camChunkZ = ((int) Math.floor(camZ)) >> 4;
        int maskMinChunkX = camChunkX - (LOADED_MASK_SIDE_CHUNKS / 2);
        int maskMinChunkZ = camChunkZ - (LOADED_MASK_SIDE_CHUNKS / 2);
        int[] loadedMaskBits = new int[LOADED_MASK_WORDS];
        var chunkSrc = level.getChunkSource();
        for (int rz = 0; rz < LOADED_MASK_SIDE_CHUNKS; rz++) {
            int cz = maskMinChunkZ + rz;
            int rowBase = rz * LOADED_MASK_SIDE_CHUNKS;
            for (int rx = 0; rx < LOADED_MASK_SIDE_CHUNKS; rx++) {
                if (chunkSrc.hasChunk(maskMinChunkX + rx, cz)) {
                    int bitIdx = rowBase + rx;
                    loadedMaskBits[bitIdx >>> 5] |= (1 << (bitIdx & 31));
                }
            }
        }
        int maskHash = Arrays.hashCode(loadedMaskBits) ^ (maskMinChunkX * 31) ^ (maskMinChunkZ * 131);

        // 4. Compute 64x64 DH macro-chunk snapped world origin and cell resolution for up to 8192m distance
        int effDistBlocks = Math.max(Math.max(MIN_DH_DISTANCE_BLOCKS, loadedRadiusBlocks + DH_MACRO_CHUNK_BLOCKS),
                Math.min(MAX_DH_DISTANCE_BLOCKS, distanceBlocks));
        int cellSizeBlocks = Math.max(16, ((effDistBlocks * 2 + GRID_SIDE - 1) / GRID_SIDE + 15) & ~15);
        int halfSpan = (GRID_SIDE * cellSizeBlocks) / 2;
        int snapX = ((int) Math.floor(camX / DH_MACRO_CHUNK_BLOCKS)) * DH_MACRO_CHUNK_BLOCKS - halfSpan;
        int snapZ = ((int) Math.floor(camZ / DH_MACRO_CHUNK_BLOCKS)) * DH_MACRO_CHUNK_BLOCKS - halfSpan;
        int dimFlags = resolveDimFlags(level);
        long seed = resolveWorldSeed(level, dimFlags);

        // Dynamic GPU overload balancing via HybridWorkloadScheduler
        boolean offloadToCpu = (lodDevice == 0)
                || net.chiretallyn.jing_zero.terrain.HybridWorkloadScheduler.getInstance().shouldOffloadDhToCpu();
        int effectiveDeviceMode = offloadToCpu ? 0 : 1;

        boolean needsRebuild = (snapX != lastOriginX || snapZ != lastOriginZ
                || seed != lastSeed || dimFlags != lastDimFlags
                || maskHash != lastMaskHash
                || effectiveDeviceMode != lastDeviceMode
                || effDistBlocks != lastDistanceBlocks
                || lodLevels != lastLodLevels
                || lodTransitionThreshold != lastTransitionThreshold
                || lodTextureMode != lastTextureMode
                || lodGeometryMode != lastGeometryMode);

        if (needsRebuild && pendingGpuJob == null && inFlightGpuReadback == null && !cpuBuildInFlight.get()) {
            lastOriginX = snapX;
            lastOriginZ = snapZ;
            lastSeed = seed;
            lastDimFlags = dimFlags;
            lastMaskHash = maskHash;
            lastDeviceMode = effectiveDeviceMode;
            lastDistanceBlocks = effDistBlocks;
            lastLodLevels = lodLevels;
            lastTransitionThreshold = lodTransitionThreshold;
            lastTextureMode = lodTextureMode;
            lastGeometryMode = lodGeometryMode;

            if (effectiveDeviceMode == 1 && ensureGpuPipeline(ctx)) {
                pendingGpuJob = new PendingGpuJob(
                        snapX, snapZ, cellSizeBlocks, seed,
                        level.getSeaLevel(), dimFlags, level.getMinBuildHeight(),
                        (float) camX, (float) camZ, effDistBlocks,
                        lodLevels, lodTransitionThreshold, lodTextureMode, lodGeometryMode,
                        maskMinChunkX, maskMinChunkZ, loadedMaskBits);
            } else {
                // Fully asynchronous CPU/Embree 64x64 multi-LOD evaluation + meshing off Render Thread
                final int fOriginX = snapX, fOriginZ = snapZ, fCell = cellSizeBlocks;
                final long fSeed = seed;
                final int fSea = level.getSeaLevel(), fDim = dimFlags, fMinY = level.getMinBuildHeight();
                final float fCamX = (float) camX, fCamZ = (float) camZ;
                final int fDist = effDistBlocks, fLevels = lodLevels, fThresh = lodTransitionThreshold;
                final int fTexMode = lodTextureMode, fGeomMode = lodGeometryMode;
                final int fMaskX = maskMinChunkX, fMaskZ = maskMinChunkZ;
                cpuBuildInFlight.set(true);
                dhBuilderExecutor.execute(() -> {
                    try {
                        int[] rawCells = new int[GRID_SIDE * GRID_SIDE * 4];
                        generateCpuSeedFallback(
                                fOriginX, fOriginZ, fCell, fSeed, fSea, fDim, fMinY,
                                fCamX, fCamZ, fDist, fLevels, fThresh, fTexMode, fGeomMode,
                                fMaskX, fMaskZ, loadedMaskBits, rawCells);
                        DhMeshCpuData built = buildMeshCpuFromLodGrid(
                                fOriginX, fOriginZ, fCell, fTexMode, fGeomMode,
                                fLevels, fThresh, fSeed, fCamX, fCamZ, rawCells);
                        if (built != null) {
                            completedMeshUpload.set(built);
                        }
                    } catch (Throwable t) {
                        LOGGER.warn("[DistantHorizonsEngine] Async CPU DH build warning: {}", t.getMessage());
                    } finally {
                        cpuBuildInFlight.set(false);
                    }
                });
            }
        }

        // 5. Register currently resident opaque & water DH BLASes into frame TLAS
        if (opaqueLodBlas != null && opaqueLodBlas.isBuilt()
                && !opaqueLodBlas.getHandle().equals(MemorySegment.NULL)) {
            tlas.touchStaticChunkInstance(
                    LOD_STATIC_KEY_OPAQUE, opaqueLodBlas,
                    builtOriginX, 0f, builtOriginZ,
                    0, blocksAtlasId, VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE,
                    (lodTextureMode == 1) ? PBR_FLAG_DH_PALETTE_NOISE : 0,
                    frameSyncId);
        }
        if (waterLodBlas != null && waterLodBlas.isBuilt()
                && !waterLodBlas.getHandle().equals(MemorySegment.NULL)) {
            tlas.touchStaticChunkInstance(
                    LOD_STATIC_KEY_WATER, waterLodBlas,
                    builtOriginX, 0f, builtOriginZ,
                    2, blocksAtlasId, VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS,
                    VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT
                            | ((lodTextureMode == 1) ? PBR_FLAG_DH_PALETTE_NOISE : 0),
                    frameSyncId);
        }
    }

    private void dispatchBackgroundMeshBuild(
            int originX, int originZ, int cellSizeBlocks, int textureMode, int geometryMode, int[] rawCells) {
        if (!cpuBuildInFlight.compareAndSet(false, true)) {
            return;
        }
        final int snapLevels = this.lodLevels;
        final int snapThresh = this.lodTransitionThreshold;
        final long snapSeed = this.lastSeed;
        final float snapCamX = originX + (GRID_SIDE * cellSizeBlocks) * 0.5f;
        final float snapCamZ = originZ + (GRID_SIDE * cellSizeBlocks) * 0.5f;
        dhBuilderExecutor.execute(() -> {
            try {
                DhMeshCpuData built = buildMeshCpuFromLodGrid(originX, originZ, cellSizeBlocks, textureMode, geometryMode,
                        snapLevels, snapThresh, snapSeed, snapCamX, snapCamZ, rawCells);
                if (built != null) {
                    completedMeshUpload.set(built);
                }
            } catch (Throwable t) {
                LOGGER.warn("[DistantHorizonsEngine] Background GPU-readback DH mesh build warning: {}", t.getMessage());
            } finally {
                cpuBuildInFlight.set(false);
            }
        });
    }

    private void applyCompletedMeshUpload(VulkanContext ctx, DhMeshCpuData data) {
        releaseLodBlases();
        this.builtOriginX = data.originX();
        this.builtOriginZ = data.originZ();
        if (data.opV() > 0 && data.opI() > 0) {
            opaqueLodBlas = uploadLodBlas(ctx.getDevice(),
                    data.opPos(), data.opNorm(), data.opUv(),
                    data.opRgba(), data.opLight(), data.opSlice(), data.opPhys(), data.opFlags(),
                    data.opIdx(), data.opV(), data.opI());
        }
        if (data.wV() > 0 && data.wI() > 0) {
            waterLodBlas = uploadLodBlas(ctx.getDevice(),
                    data.wPos(), data.wNorm(), data.wUv(),
                    data.wRgba(), data.wLight(), data.wSlice(), data.wPhys(), data.wFlags(),
                    data.wIdx(), data.wV(), data.wI());
        }
    }

    private boolean ensureGpuPipeline(VulkanContext ctx) {
        if (!computePipeline.equals(MemorySegment.NULL)) {
            return true;
        }
        if (gpuInitAttempted) {
            return false;
        }
        gpuInitAttempted = true;
        this.device = ctx.getDevice();
        if (device == null || device.equals(MemorySegment.NULL)) {
            return false;
        }
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

        try (Arena arena = TbbArena.ofConfined()) {
            long cellBufBytes = (long) GRID_SIDE * GRID_SIDE * 16L;
            for (int s = 0; s < GPU_SLOTS; s++) {
                cellsBuffers[s] = ctx.allocateBuffer(cellBufBytes, 0x20 /* STORAGE_BUFFER */, 2 | 4 /* HOST_VISIBLE | COHERENT */);
                MemorySegment pMap = arena.allocate(Vulkan.C_POINTER);
                VulkanFastCmd.mapMemory(device.address(), cellsBuffers[s].memory().address(), 0L, cellBufBytes, 0, pMap.address());
                mappedCells[s] = MemorySegment.ofAddress(pMap.get(ValueLayout.JAVA_LONG, 0)).reinterpret(cellBufBytes);

                maskBuffers[s] = ctx.allocateBuffer(LOADED_MASK_BUFFER_BYTES, 0x20 /* STORAGE_BUFFER */, 2 | 4);
                VulkanFastCmd.mapMemory(device.address(), maskBuffers[s].memory().address(), 0L, LOADED_MASK_BUFFER_BYTES, 0, pMap.address());
                mappedMasks[s] = MemorySegment.ofAddress(pMap.get(ValueLayout.JAVA_LONG, 0)).reinterpret(LOADED_MASK_BUFFER_BYTES);
            }

            MemorySegment bindings = VkDescriptorSetLayoutBinding.allocateArray(2, arena);
            MemorySegment b0 = VkDescriptorSetLayoutBinding.asSlice(bindings, 0);
            VkDescriptorSetLayoutBinding.binding(b0, 0);
            VkDescriptorSetLayoutBinding.descriptorType(b0, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
            VkDescriptorSetLayoutBinding.descriptorCount(b0, 1);
            VkDescriptorSetLayoutBinding.stageFlags(b0, 0x00000020 /* COMPUTE */);
            VkDescriptorSetLayoutBinding.pImmutableSamplers(b0, MemorySegment.NULL);

            MemorySegment b1 = VkDescriptorSetLayoutBinding.asSlice(bindings, 1);
            VkDescriptorSetLayoutBinding.binding(b1, 1);
            VkDescriptorSetLayoutBinding.descriptorType(b1, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
            VkDescriptorSetLayoutBinding.descriptorCount(b1, 1);
            VkDescriptorSetLayoutBinding.stageFlags(b1, 0x00000020 /* COMPUTE */);
            VkDescriptorSetLayoutBinding.pImmutableSamplers(b1, MemorySegment.NULL);

            MemorySegment setInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
            VkDescriptorSetLayoutCreateInfo.sType(setInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
            VkDescriptorSetLayoutCreateInfo.pNext(setInfo, MemorySegment.NULL);
            VkDescriptorSetLayoutCreateInfo.flags(setInfo, 0);
            VkDescriptorSetLayoutCreateInfo.bindingCount(setInfo, 2);
            VkDescriptorSetLayoutCreateInfo.pBindings(setInfo, bindings);

            MemorySegment pSetL = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateDescriptorSetLayout(device, setInfo, vkAlloc, pSetL) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            this.setLayout = MemorySegment.ofAddress(pSetL.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment pLayoutArr = arena.allocateFrom(ValueLayout.JAVA_LONG, setLayout.address());
            MemorySegment pushRange = VkPushConstantRange.allocate(arena);
            VkPushConstantRange.stageFlags(pushRange, 0x00000020);
            VkPushConstantRange.offset(pushRange, 0);
            VkPushConstantRange.size(pushRange, 64);

            MemorySegment plInfo = VkPipelineLayoutCreateInfo.allocate(arena);
            VkPipelineLayoutCreateInfo.sType(plInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
            VkPipelineLayoutCreateInfo.pNext(plInfo, MemorySegment.NULL);
            VkPipelineLayoutCreateInfo.flags(plInfo, 0);
            VkPipelineLayoutCreateInfo.setLayoutCount(plInfo, 1);
            VkPipelineLayoutCreateInfo.pSetLayouts(plInfo, pLayoutArr);
            VkPipelineLayoutCreateInfo.pushConstantRangeCount(plInfo, 1);
            VkPipelineLayoutCreateInfo.pPushConstantRanges(plInfo, pushRange);

            MemorySegment pPipeL = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreatePipelineLayout(device, plInfo, vkAlloc, pPipeL) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            this.pipeLayout = MemorySegment.ofAddress(pPipeL.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment poolSize = VkDescriptorPoolSize.allocate(arena);
            VkDescriptorPoolSize.type(poolSize, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
            VkDescriptorPoolSize.descriptorCount(poolSize, GPU_SLOTS * 2);

            MemorySegment poolInfo = VkDescriptorPoolCreateInfo.allocate(arena);
            VkDescriptorPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO());
            VkDescriptorPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
            VkDescriptorPoolCreateInfo.flags(poolInfo, 0);
            VkDescriptorPoolCreateInfo.maxSets(poolInfo, GPU_SLOTS);
            VkDescriptorPoolCreateInfo.poolSizeCount(poolInfo, 1);
            VkDescriptorPoolCreateInfo.pPoolSizes(poolInfo, poolSize);

            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateDescriptorPool(device, poolInfo, vkAlloc, pPool) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            this.descPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment pSetLayouts = arena.allocate(ValueLayout.JAVA_LONG, GPU_SLOTS);
            for (int s = 0; s < GPU_SLOTS; s++) {
                pSetLayouts.setAtIndex(ValueLayout.JAVA_LONG, s, setLayout.address());
            }
            MemorySegment allocInfo = VkDescriptorSetAllocateInfo.allocate(arena);
            VkDescriptorSetAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO());
            VkDescriptorSetAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkDescriptorSetAllocateInfo.descriptorPool(allocInfo, descPool);
            VkDescriptorSetAllocateInfo.descriptorSetCount(allocInfo, GPU_SLOTS);
            VkDescriptorSetAllocateInfo.pSetLayouts(allocInfo, pSetLayouts);

            MemorySegment pSets = arena.allocate(ValueLayout.JAVA_LONG, GPU_SLOTS);
            if (Vulkan.vkAllocateDescriptorSets(device, allocInfo, pSets) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            for (int s = 0; s < GPU_SLOTS; s++) {
                descSets[s] = MemorySegment.ofAddress(pSets.getAtIndex(ValueLayout.JAVA_LONG, s));

                MemorySegment bufInfos = VkDescriptorBufferInfo.allocateArray(2, arena);
                MemorySegment bi0 = VkDescriptorBufferInfo.asSlice(bufInfos, 0);
                VkDescriptorBufferInfo.buffer(bi0, cellsBuffers[s].buffer());
                VkDescriptorBufferInfo.offset(bi0, 0L);
                VkDescriptorBufferInfo.range(bi0, cellBufBytes);

                MemorySegment bi1 = VkDescriptorBufferInfo.asSlice(bufInfos, 1);
                VkDescriptorBufferInfo.buffer(bi1, maskBuffers[s].buffer());
                VkDescriptorBufferInfo.offset(bi1, 0L);
                VkDescriptorBufferInfo.range(bi1, LOADED_MASK_BUFFER_BYTES);

                MemorySegment writes = VkWriteDescriptorSet.allocateArray(2, arena);
                MemorySegment w0 = VkWriteDescriptorSet.asSlice(writes, 0);
                VkWriteDescriptorSet.sType(w0, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                VkWriteDescriptorSet.pNext(w0, MemorySegment.NULL);
                VkWriteDescriptorSet.dstSet(w0, descSets[s]);
                VkWriteDescriptorSet.dstBinding(w0, 0);
                VkWriteDescriptorSet.dstArrayElement(w0, 0);
                VkWriteDescriptorSet.descriptorCount(w0, 1);
                VkWriteDescriptorSet.descriptorType(w0, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
                VkWriteDescriptorSet.pImageInfo(w0, MemorySegment.NULL);
                VkWriteDescriptorSet.pBufferInfo(w0, bi0);
                VkWriteDescriptorSet.pTexelBufferView(w0, MemorySegment.NULL);

                MemorySegment w1 = VkWriteDescriptorSet.asSlice(writes, 1);
                VkWriteDescriptorSet.sType(w1, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                VkWriteDescriptorSet.pNext(w1, MemorySegment.NULL);
                VkWriteDescriptorSet.dstSet(w1, descSets[s]);
                VkWriteDescriptorSet.dstBinding(w1, 1);
                VkWriteDescriptorSet.dstArrayElement(w1, 0);
                VkWriteDescriptorSet.descriptorCount(w1, 1);
                VkWriteDescriptorSet.descriptorType(w1, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
                VkWriteDescriptorSet.pImageInfo(w1, MemorySegment.NULL);
                VkWriteDescriptorSet.pBufferInfo(w1, bi1);
                VkWriteDescriptorSet.pTexelBufferView(w1, MemorySegment.NULL);

                Vulkan.vkUpdateDescriptorSets(device, 2, writes, 0, MemorySegment.NULL);
            }

            boolean preferJit = JZVideoConfig.getInstance().shaderCompileType != 0;
            byte[] spv = ShadercCompiler.loadOrCompileSpv("/shaders/vulkan/compiled/lod_svo_gen.spv", preferJit);
            MemorySegment spvSeg = arena.allocate(spv.length);
            MemorySegment.copy(spv, 0, spvSeg, ValueLayout.JAVA_BYTE, 0, spv.length);

            MemorySegment modInfo = VkShaderModuleCreateInfo.allocate(arena);
            VkShaderModuleCreateInfo.sType(modInfo, Vulkan.VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO());
            VkShaderModuleCreateInfo.pNext(modInfo, MemorySegment.NULL);
            VkShaderModuleCreateInfo.flags(modInfo, 0);
            VkShaderModuleCreateInfo.codeSize(modInfo, spv.length);
            VkShaderModuleCreateInfo.pCode(modInfo, spvSeg);

            MemorySegment pMod = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateShaderModule(device, modInfo, vkAlloc, pMod) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            MemorySegment compMod = MemorySegment.ofAddress(pMod.get(ValueLayout.JAVA_LONG, 0));

            try {
                MemorySegment stage = VkPipelineShaderStageCreateInfo.allocate(arena);
                VkPipelineShaderStageCreateInfo.sType(stage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
                VkPipelineShaderStageCreateInfo.pNext(stage, MemorySegment.NULL);
                VkPipelineShaderStageCreateInfo.flags(stage, 0);
                VkPipelineShaderStageCreateInfo.stage(stage, 0x00000020);
                VkPipelineShaderStageCreateInfo.module(stage, compMod);
                VkPipelineShaderStageCreateInfo.pName(stage, arena.allocateFrom("main"));
                VkPipelineShaderStageCreateInfo.pSpecializationInfo(stage, MemorySegment.NULL);

                MemorySegment compInfo = VkComputePipelineCreateInfo.allocate(arena);
                VkComputePipelineCreateInfo.sType(compInfo, Vulkan.VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO());
                VkComputePipelineCreateInfo.pNext(compInfo, MemorySegment.NULL);
                VkComputePipelineCreateInfo.flags(compInfo, 0);
                VkComputePipelineCreateInfo.stage(compInfo, stage);
                VkComputePipelineCreateInfo.layout(compInfo, pipeLayout);
                VkComputePipelineCreateInfo.basePipelineHandle(compInfo, MemorySegment.NULL);
                VkComputePipelineCreateInfo.basePipelineIndex(compInfo, -1);

                MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
                MemorySegment cache = VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
                if (Vulkan.vkCreateComputePipelines(device, cache, 1, compInfo, vkAlloc, pPipe) == Vulkan.VK_SUCCESS()) {
                    this.computePipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
                    LOGGER.info("[DistantHorizonsEngine] Async 64x64 Multi-LOD GPU pipeline initialized (grid={}x{}, maxDist={}m, linearLODs=1..16).",
                            GRID_SIDE, GRID_SIDE, MAX_DH_DISTANCE_BLOCKS);
                    return true;
                }
            } finally {
                Vulkan.vkDestroyShaderModule(device, compMod, vkAlloc);
            }
        } catch (Throwable t) {
            LOGGER.warn("[DistantHorizonsEngine] GPU compute init unavailable ({}); using async CPU fallback.", t.getMessage());
        }
        return false;
    }

    public int getDistanceBlocks() {
        return distanceBlocks;
    }

    public int getLodLevels() {
        return lodLevels;
    }

    public int getLodTransitionThreshold() {
        return lodTransitionThreshold;
    }

    public int getLodTextureMode() {
        return lodTextureMode;
    }

    public int getLodGeometryMode() {
        return lodGeometryMode;
    }

    private void releaseLodBlases() {
        if (opaqueLodBlas != null) {
            opaqueLodBlas.destroy();
            opaqueLodBlas = null;
        }
        if (waterLodBlas != null) {
            waterLodBlas.destroy();
            waterLodBlas = null;
        }
    }

    public synchronized void destroy() {
        pendingGpuJob = null;
        inFlightGpuReadback = null;
        completedMeshUpload.set(null);
        releaseLodBlases();
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
            if (!computePipeline.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipeline(device, computePipeline, vkAlloc);
                computePipeline = MemorySegment.NULL;
            }
            if (!pipeLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipelineLayout(device, pipeLayout, vkAlloc);
                pipeLayout = MemorySegment.NULL;
            }
            if (!descPool.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyDescriptorPool(device, descPool, vkAlloc);
                descPool = MemorySegment.NULL;
            }
            if (!setLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyDescriptorSetLayout(device, setLayout, vkAlloc);
                setLayout = MemorySegment.NULL;
            }
            for (int s = 0; s < GPU_SLOTS; s++) {
                descSets[s] = MemorySegment.NULL;
                if (cellsBuffers[s] != null) {
                    if (!mappedCells[s].equals(MemorySegment.NULL)) {
                        VulkanFastCmd.unmapMemory(device.address(), cellsBuffers[s].memory().address());
                        mappedCells[s] = MemorySegment.NULL;
                    }
                    cellsBuffers[s].close();
                    cellsBuffers[s] = null;
                }
                if (maskBuffers[s] != null) {
                    if (!mappedMasks[s].equals(MemorySegment.NULL)) {
                        VulkanFastCmd.unmapMemory(device.address(), maskBuffers[s].memory().address());
                        mappedMasks[s] = MemorySegment.NULL;
                    }
                    maskBuffers[s].close();
                    maskBuffers[s] = null;
                }
            }
        }
        device = MemorySegment.NULL;
        gpuInitAttempted = false;
        lastOriginX = Integer.MIN_VALUE;
    }

    private record PendingGpuJob(
            int originX, int originZ, int cellSizeBlocks, long seed,
            int seaLevel, int dimFlags, int minBuildY,
            float camX, float camZ, int distBlocks,
            int lodLevels, int transitionThreshold, int textureMode, int geometryMode,
            int maskMinChunkX, int maskMinChunkZ, int[] loadedMaskBits) {
    }

    private record InFlightGpuReadback(
            int slot, long completionTarget, boolean usesComputeTimeline,
            int originX, int originZ, int cellSizeBlocks,
            int textureMode, int geometryMode) {
    }

    private record DhMeshCpuData(
            float originX, float originZ,
            float[] opPos, float[] opNorm, float[] opUv,
            int[] opRgba, int[] opLight, int[] opSlice, int[] opPhys, int[] opFlags, int[] opIdx, int opV, int opI,
            float[] wPos, float[] wNorm, float[] wUv,
            int[] wRgba, int[] wLight, int[] wSlice, int[] wPhys, int[] wFlags, int[] wIdx, int wV, int wI) {
    }
}
