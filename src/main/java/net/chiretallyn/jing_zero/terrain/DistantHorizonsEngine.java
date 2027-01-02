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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * <h1>DistantHorizonsEngine — Real-World 64x64 Hierarchical Quadtree Horizon</h1>
 * Seed-accurate, dimension-aware, biome-aware, mod-compatible Distant Horizons LOD engine
 * spanning up to <b>8,192 blocks (128 macro-chunks)</b> radius around the player:
 * <ul>
 *   <li><b>100% Real World Data ({@link DhWorldSampler}):</b> Zero fake FBM terrain. Superflat worlds
 *       align at their exact layer Y (zero sky terrain); Void presets stay void; Normal/Amplified/Large Biomes
 *       match real mountain peaks, snowlines, mushroom islands, badlands strata, deserts, oceans, and rivers;
 *       Nether strips its ceiling roof; The End preserves void &amp; islands; modded dimensions/biomes/blocks
 *       resolve through real {@code ChunkGenerator}, {@code BiomeSource}, {@code MapColor}, and live chunk learning.</li>
 *   <li><b>Linear 1..16 Detail in BOTH Geometry Modes:</b> Every 64x64 (and outer 128/256/512/1024) quadtree leaf
 *       subdivides internally into {@code subN x subN} real height columns (up to 16x16 per 64x64 = 4m grid with
 *       1-block vertical steps) for BOTH Voxel SVO (with 2D greedy merging + watertight cliff skirts) AND
 *       Smooth Real Terrain (with real corner heights, slope normals, cliff rock transitions, and border skirts).</li>
 *   <li><b>Per-Cell Loaded-Chunk Exclusion:</b> Uses an 80x80 loaded 16x16 chunk occupancy bitmask (±640m) so
 *       ZERO DH geometry overlaps real chunks while leaving ZERO giant gap ring.</li>
 *   <li><b>Per-Vertex KTX2 + Modded Palette Fallback:</b> Uses true KTX2 5-channel array slices wherever
 *       present, and seamlessly falls back per-vertex to {@code PBR_FLAG_DH_PALETTE_NOISE} with authentic sRGB
 *       colors for snow, mycelium, ice, terracotta, water, lava, cherry/spruce leaves, and modded blocks.</li>
 *   <li><b>Real-Sample-Driven GPU Async Compute:</b> Feeds real sampled world heights/colors/mats into
 *       {@code lod_svo_gen.comp} (binding 2) on Queue 2 for parallel loaded-mask culling, slope normals,
 *       steep-cliff classification, and 4-bit SVO occupancy strata packing with zero Render Thread stalls.</li>
 * </ul>
 */
public final class DistantHorizonsEngine {

    public static final int DH_MACRO_CHUNK_BLOCKS = 64;
    public static final int MAX_DH_DISTANCE_BLOCKS = 65535; // 65,535 blocks max horizon distance
    public static final int MIN_DH_DISTANCE_BLOCKS = 256;
    public static final int MAX_DH_REAL_TERRAIN_POLYS_PER_CHUNK = 4096; // 8x previous 512 budget
    public static final int MAX_DH_SUBDIVISION = 128; // Supports up to 128x128 per 64x64 macro-chunk (32,768 tris = 8x old Level 16)
    public static final int PBR_FLAG_DH_PALETTE_NOISE = 8192;

    private static final Logger LOGGER = LogManager.getLogger("JingZero-DistantHorizons");
    private static final DistantHorizonsEngine INSTANCE = new DistantHorizonsEngine();

    // GPU overview & async compute grid (64x64 real world summaries around camera)
    private static final int GPU_GRID_SIDE = 64;
    private static final int GPU_SLOTS = VulkanContext.MAX_FRAMES_IN_FLIGHT;
    // 80x80 loaded 16x16 chunks = 1280x1280m (±640m around camera, safely covering max 32-chunk render dist!)
    private static final int LOADED_MASK_SIDE_CHUNKS = 80;
    private static final int LOADED_MASK_WORDS = (LOADED_MASK_SIDE_CHUNKS * LOADED_MASK_SIDE_CHUNKS) / 32; // 200 uint32s
    private static final long LOADED_MASK_BUFFER_BYTES = 16L + (long) LOADED_MASK_WORDS * 4L; // 816 bytes

    private static final long LOD_STATIC_KEY_OPAQUE_BASE = 0x4000000000000010L;
    private static final long LOD_STATIC_KEY_WATER_BASE = 0x4000000000000020L;
    private static final int DH_BVH_STRIP_COUNT = 4; // 0=NORTH, 1=SOUTH, 2=WEST, 3=EAST (disjoint non-overlapping AABBs!)
    private static final int MAX_TOTAL_QUADS = 1_800_000; // 2x base budget at 1x resolution; scales up to 4.0M at 8x (int32 index buffers)
    private static final VectorSpecies<Float> FLOAT_SPECIES = FloatVector.SPECIES_PREFERRED;
    // High-throughput pipelined TBB batches (safe at BELOW_NORMAL priority via TbbParallel global observer ->
    // keeps all cores flat at ~100% throughput & loads 4x more DH tiles/min with ZERO Render-Thread starvation!)
    private static final long PROGRESSIVE_SAMPLE_BUDGET_NANOS = 80_000_000L; // 80 ms/slice smooth high-throughput pipelining
    private static final int PROGRESSIVE_MAX_NEW_TILES_PER_PASS = 256;

    private final DhWorldSampler worldSampler = new DhWorldSampler();
    private final ConcurrentHashMap<Integer, ResolvedMat> matCache = new ConcurrentHashMap<>();

    private final MemorySegment[] descSets = newNullSegmentArray(GPU_SLOTS);
    private final VulkanVramCleaner.VulkanBufferCarrier[] cellsBuffers = new VulkanVramCleaner.VulkanBufferCarrier[GPU_SLOTS];
    private final MemorySegment[] mappedCells = newNullSegmentArray(GPU_SLOTS);
    private final VulkanVramCleaner.VulkanBufferCarrier[] maskBuffers = new VulkanVramCleaner.VulkanBufferCarrier[GPU_SLOTS];
    private final MemorySegment[] mappedMasks = newNullSegmentArray(GPU_SLOTS);
    private final VulkanVramCleaner.VulkanBufferCarrier[] realSampleBuffers = new VulkanVramCleaner.VulkanBufferCarrier[GPU_SLOTS];
    private final MemorySegment[] mappedRealSamples = newNullSegmentArray(GPU_SLOTS);
    private final AtomicBoolean buildInFlight = new AtomicBoolean(false);
    private final AtomicReference<PendingGpuPayload> readyGpuPayload = new AtomicReference<>(null);
    private final AtomicReference<DhMeshCpuData> completedMeshUpload = new AtomicReference<>(null);
    private volatile int lodDevice = 1; // 0=CPU, 1=GPU Compute (real-sample-driven)
    private volatile boolean loggedFirstBuildOnce = false;

    /**
     * Resolves the linear 1..16 quality polygon budget per 64x64 DH macro-chunk at standard 1x resolution:
     * Level 1 = 2,048 polys linearly scaling up to Level 16 = 32,768 polys (8x previous 4,096; 128x128 grid).
     */
    public static int resolveMaxPolysPerDhMacroChunk(int qualityLevel1To16) {
        return resolveMaxPolysPerDhMacroChunk(qualityLevel1To16, 1);
    }

    private volatile boolean enabled = true;
    private volatile int lodTextureMode = 0; // 0=KTX2 Mips (with per-vertex palette fallback), 1=Palette + Noise
    private volatile int distanceBlocks = 2048; // 256 .. 8192 (multiples of 64)
    private volatile int lodLevels = 8; // 1 .. 16 linear
    private volatile int lodResolutionScale = 1; // 1 .. 8 general resolution density multiplier (1=standard, 8=8x ultra)
    private volatile int lodGenAlgorithm = 0;    // 0=Parallel (TBB all cores), 1=Sequential (SIMD-lane capped smooth streaming)
    private volatile int lodTransitionThreshold = 4; // 1 .. 16 DH macro-chunks (64x64) per LOD ring
    private volatile int lodGeometryMode = 1; // 0=Voxel SVO, 1=Smooth Real Terrain
    private volatile int volumetricFlowMode = 1; // 0=Static Sampling, 1=Seamless Continuous Flow
    private volatile boolean rasterShadingOnly = true; // True = shade DH via hardware meshlet rasterization / non-RT shading
    private int lastCenterSnapX = Integer.MIN_VALUE;

    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment setLayout = MemorySegment.NULL;
    private MemorySegment descPool = MemorySegment.NULL;
    private MemorySegment pipeLayout = MemorySegment.NULL;
    private MemorySegment computePipeline = MemorySegment.NULL;
    private boolean gpuInitAttempted = false;
    private int lastCenterSnapZ = Integer.MIN_VALUE;
    private String lastDimKey = "";
    private long lastSeed = Long.MIN_VALUE;
    private volatile boolean hasMoreProgressiveTiles = false;
    private int lastMaskHash = 0;
    private final int[] lastBuiltMaskBits = new int[LOADED_MASK_WORDS];
    private final int[] prevBuiltMaskBits = new int[LOADED_MASK_WORDS];
    private boolean hasLastBuiltMask = false;
    private long lastMaskRebuildNs = 0L;
    private int lastDeviceMode = -1;
    private int lastDistanceBlocks = -1;
    private int lastLodLevels = -1;
    private int lastResolutionScale = -1;
    private int lastGenAlgorithm = -1;
    private int lastTransitionThreshold = -1;
    private int lastTextureMode = -1;
    private int lastGeometryMode = -1;
    private int progressiveTickCooldown = 0;
    private int borderCaptureCursor = 0;
    private String lastCaptureDimKey = "";
    private volatile int lastUploadedTileCount = 0;
    private volatile int lastUploadedOpVerts = 0;
    private volatile int lastUploadedOpIndices = 0;

    // Staggered 1-strip-per-frame Render-Thread BLAS upload pipeline: eliminates 400ms+ Render-Thread
    // stalls when uploading 3.9M-vertex 10km DH horizons while keeping old horizon 100% visible!
    private DhMeshCpuData stagedUploadData = null;
    private VulkanBLAS[] stagedOpBlas = null;
    private VulkanBLAS[] stagedWatBlas = null;
    private int stagedStripStep = 0; // 0..3 = opaque strips, 4..7 = water strips

    private static MemorySegment[] newNullSegmentArray(int len) {
        MemorySegment[] arr = new MemorySegment[len];
        Arrays.fill(arr, MemorySegment.NULL);
        return arr;
    }

    private final VulkanBLAS[] opaqueLodBlas = new VulkanBLAS[DH_BVH_STRIP_COUNT];
    private final VulkanBLAS[] waterLodBlas = new VulkanBLAS[DH_BVH_STRIP_COUNT];
    private net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.CachedChunkMeshlets opaqueLodMeshlets = null;
    private float builtOriginX = 0f;
    private float builtOriginZ = 0f;

    // Double-buffered staging for newly uploaded DH BLAS strips: kept here until EVERY strip reports
    // isBuilt() == true, then swapped atomically so DH NEVER flickers or disappears mid-rebuild!
    private VulkanBLAS[] pendingOpaqueLodBlas = null;
    private VulkanBLAS[] pendingWaterLodBlas = null;
    private net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.CachedChunkMeshlets pendingOpaqueLodMeshlets = null;
    private float pendingBuiltOriginX = 0f;
    private float pendingBuiltOriginZ = 0f;
    private boolean hasPendingDhSwap = false;

    private volatile PendingGpuJob pendingGpuJob = null;
    private volatile InFlightGpuReadback inFlightGpuReadback = null;

    private DistantHorizonsEngine() {
    }

    public static DistantHorizonsEngine getInstance() {
        return INSTANCE;
    }

    /**
     * Resolves the linear 1..16 quality polygon budget per 64x64 DH macro-chunk scaled by
     * {@code resolutionScale1To8} (1 = standard density with Level 16 at 32,768 polys, 8 = 8x ultra density).
     */
    public static int resolveMaxPolysPerDhMacroChunk(int qualityLevel1To16, int resolutionScale1To8) {
        int q = Math.max(1, Math.min(16, qualityLevel1To16));
        int scale = Math.max(1, Math.min(8, resolutionScale1To8));
        return q * 2048 * scale;
    }

    public static int resolveRingPolysPerDhMacroChunk(int qualityLevel1To16, int ringIdx, int ringCount, int resolutionScale1To8) {
        int scale = Math.max(1, Math.min(8, resolutionScale1To8));
        int maxPolys = resolveMaxPolysPerDhMacroChunk(qualityLevel1To16, scale);
        int minPolys = 128 * scale; // 8x previous 16 * scale minimum
        int denom = Math.max(1, ringCount);
        float frac = Math.max(0.0f, 1.0f - (float) Math.max(0, ringIdx) / (float) denom);
        return Math.max(minPolys, Math.round(minPolys + (maxPolys - minPolys) * frac));
    }

    /**
     * Resolves linear ring polygon count per 64x64 DH macro-chunk for ring index {@code ringIdx} in {@code [0..ringCount-1]}.
     */
    public static int resolveRingPolysPerDhMacroChunk(int qualityLevel1To16, int ringIdx, int ringCount) {
        return resolveRingPolysPerDhMacroChunk(qualityLevel1To16, ringIdx, ringCount, 1);
    }

    /**
     * Converts a 64x64 DH macro-chunk polygon budget into per-cell quad grid subdivision {@code subN} (1..128).
     */
    public static int resolveCellSubdivisionsForRealTerrain(int cellSizeBlocks, int ringPolysPerMacroChunk) {
        double macroChunksInCell = Math.max(0.25,
                ((double) cellSizeBlocks / DH_MACRO_CHUNK_BLOCKS) * ((double) cellSizeBlocks / DH_MACRO_CHUNK_BLOCKS));
        double targetQuads = (ringPolysPerMacroChunk * 0.5) * macroChunksInCell;
        int n = (int) Math.round(Math.sqrt(Math.max(1.0, targetQuads)));
        return Math.max(1, Math.min(MAX_DH_SUBDIVISION, n));
    }

    /**
     * Resolves internal {@code subN x subN} subdivision for a quadtree leaf node of size {@code nodeSizeBlocks}
     * (64, 128, 256, 512, 1024+), scaled by general resolution multiplier {@code resolutionScale1To8} (1..8):
     * Level 16 @ 1x -> 128x128 (32,768 tris = 8x previous Level 16 polygon count).
     */
    public static int resolveSubdivisionsForLeaf(int nodeSizeBlocks, int ringPolysPerMacroChunk, boolean touchesLoadedBorder, int resolutionScale1To8) {
        int scale = Math.max(1, Math.min(8, resolutionScale1To8));
        double linearScale = Math.sqrt(scale);
        int n = (int) Math.round(Math.sqrt(Math.max(2.0, ringPolysPerMacroChunk * 0.5)));
        if (nodeSizeBlocks >= 1024) {
            n = Math.min(n, Math.min(64, (int) Math.round(24.0 * linearScale)));
        } else if (nodeSizeBlocks >= 512) {
            n = Math.min(n, Math.min(80, (int) Math.round(28.0 * linearScale)));
        } else if (nodeSizeBlocks >= 256) {
            n = Math.min(n, Math.min(96, (int) Math.round(40.0 * linearScale)));
        } else if (nodeSizeBlocks >= 128) {
            n = Math.min(n, Math.min(MAX_DH_SUBDIVISION, (int) Math.round(56.0 * linearScale)));
        }
        int maxSub = (scale >= 2) ? MAX_DH_SUBDIVISION : Math.min(MAX_DH_SUBDIVISION, (int) Math.round(128.0 * linearScale));
        if (touchesLoadedBorder && nodeSizeBlocks == DH_MACRO_CHUNK_BLOCKS) {
            // Strictly snap border 64x64 leaves to exact powers of two ({8, 16, 32, 64, 128})
            if (n <= 8) return 8;
            if (n <= 18) return 16;
            if (n <= 40) return 32;
            if (n <= 80) return 64;
            return MAX_DH_SUBDIVISION;
        }
        return Math.max(4, Math.min(maxSub, n));
    }

    public static int resolveSubdivisionsForLeaf(int nodeSizeBlocks, int ringPolysPerMacroChunk, boolean touchesLoadedBorder) {
        return resolveSubdivisionsForLeaf(nodeSizeBlocks, ringPolysPerMacroChunk, touchesLoadedBorder, 1);
    }

    private static int resolveEffectiveMaxQuads(int resolutionScale1To8) {
        int scale = Math.max(1, Math.min(8, resolutionScale1To8));
        return Math.min(4_000_000, MAX_TOTAL_QUADS + (scale - 1) * 315_000);
    }

    private ExecutorService resolveDhExecutor() {
        // Run Distant Horizons sampling/meshing on the dedicated DISTANT_HORIZONS_ARENA
        // (TBB priority=low, OS HighQoS + LOWEST (-2) + soft E-core bias on hybrid CPUs)
        // so DH uses idle CPU gaps ("hermit crab") without starving Render/Audio/Server/Physics!
        return net.chiretallyn.jing_zero.threading.TbbThreadingBridge.getDistantHorizonsExecutor();
    }

    static List<QuadLeaf> buildQuadtreeLeaves(
            int centerSnapX, int centerSnapZ, int effDistBlocks,
            int lodLevels, int transitionThreshold,
            int maskMinCx, int maskMinCz, int[] loadedMaskBits) {
        return buildQuadtreeLeaves(centerSnapX, centerSnapZ, effDistBlocks,
                lodLevels, transitionThreshold, maskMinCx, maskMinCz, loadedMaskBits, 1);
    }

    static List<QuadLeaf> buildQuadtreeLeaves(
            int centerSnapX, int centerSnapZ, int effDistBlocks,
            int lodLevels, int transitionThreshold,
            int maskMinCx, int maskMinCz, int[] loadedMaskBits,
            int resolutionScale1To8) {
        int rootHalf = DH_MACRO_CHUNK_BLOCKS;
        while (rootHalf < effDistBlocks && rootHalf < MAX_DH_DISTANCE_BLOCKS) {
            rootHalf <<= 1;
        }
        int rootSize = rootHalf * 2;
        int rootX = centerSnapX - rootHalf;
        int rootZ = centerSnapZ - rootHalf;

        List<QuadLeaf> leaves = new ArrayList<>(1024);
        subdivideNode(rootX, rootZ, rootSize, centerSnapX, centerSnapZ, effDistBlocks,
                lodLevels, transitionThreshold, maskMinCx, maskMinCz, loadedMaskBits, resolutionScale1To8, leaves);
        leaves.sort(Comparator.comparingDouble(QuadLeaf::distMacro));
        return leaves;
    }

    private static void subdivideNode(
            int nx, int nz, int size,
            int camX, int camZ, int effDistBlocks,
            int lodLevels, int transitionThreshold,
            int maskMinCx, int maskMinCz, int[] loadedMaskBits,
            int resolutionScale1To8,
            List<QuadLeaf> outLeaves) {
        double distBlocks = boxChebDist(nx, nz, size, camX, camZ);
        if (distBlocks > effDistBlocks) {
            return;
        }
        boolean fullyLoaded = isBoxFullyCoveredByLoadedChunks(nx, nz, size, maskMinCx, maskMinCz, loadedMaskBits);
        if (fullyLoaded) {
            return;
        }
        boolean partiallyLoaded = isBoxPartiallyCoveredByLoadedChunks(nx, nz, size, maskMinCx, maskMinCz, loadedMaskBits);
        double distMacro = distBlocks / (double) DH_MACRO_CHUNK_BLOCKS;

        if (size > DH_MACRO_CHUNK_BLOCKS) {
            boolean shouldSplit = partiallyLoaded
                    || (size >= 1024 && distMacro < 92.0)
                    || (size == 512 && distMacro < 46.0)
                    || (size == 256 && distMacro < 26.0)
                    || (size == 128 && distMacro < Math.max(14.0, Math.min(24.0, transitionThreshold * 4.0)));
            if (shouldSplit) {
                int half = size >>> 1;
                subdivideNode(nx, nz, half, camX, camZ, effDistBlocks, lodLevels, transitionThreshold, maskMinCx, maskMinCz, loadedMaskBits, resolutionScale1To8, outLeaves);
                subdivideNode(nx + half, nz, half, camX, camZ, effDistBlocks, lodLevels, transitionThreshold, maskMinCx, maskMinCz, loadedMaskBits, resolutionScale1To8, outLeaves);
                subdivideNode(nx, nz + half, half, camX, camZ, effDistBlocks, lodLevels, transitionThreshold, maskMinCx, maskMinCz, loadedMaskBits, resolutionScale1To8, outLeaves);
                subdivideNode(nx + half, nz + half, half, camX, camZ, effDistBlocks, lodLevels, transitionThreshold, maskMinCx, maskMinCz, loadedMaskBits, resolutionScale1To8, outLeaves);
                return;
            }
        }

        int ringIdx = Math.max(0, Math.min(lodLevels - 1, (int) Math.floor(distMacro / Math.max(1, transitionThreshold))));
        int ringPolys = resolveRingPolysPerDhMacroChunk(lodLevels, ringIdx, lodLevels, resolutionScale1To8);
        int subN = resolveSubdivisionsForLeaf(size, ringPolys, partiallyLoaded, resolutionScale1To8);
        outLeaves.add(new QuadLeaf(nx, nz, size, subN, distMacro, partiallyLoaded));
    }

    private static double boxChebDist(int x0, int z0, int size, int px, int pz) {
        int x1 = x0 + size;
        int z1 = z0 + size;
        int dx = (px < x0) ? (x0 - px) : (px > x1 ? (px - x1) : 0);
        int dz = (pz < z0) ? (z0 - pz) : (pz > z1 ? (pz - z1) : 0);
        return Math.max(dx, dz);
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

    private static boolean isBoxFullyCoveredByLoadedChunks(int x0, int z0, int size, int minCx, int minCz, int[] maskBits) {
        int cMinX = x0 >> 4;
        int cMaxX = (x0 + size - 1) >> 4;
        int cMinZ = z0 >> 4;
        int cMaxZ = (z0 + size - 1) >> 4;
        if (cMinX < minCx || cMinZ < minCz
                || cMaxX >= minCx + LOADED_MASK_SIDE_CHUNKS
                || cMaxZ >= minCz + LOADED_MASK_SIDE_CHUNKS) {
            return false;
        }
        for (int cz = cMinZ; cz <= cMaxZ; cz++) {
            for (int cx = cMinX; cx <= cMaxX; cx++) {
                if (!isChunkLoadedCpu(cx, cz, minCx, minCz, maskBits)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean isBoxPartiallyCoveredByLoadedChunks(int x0, int z0, int size, int minCx, int minCz, int[] maskBits) {
        int cMinX = Math.max(minCx, x0 >> 4);
        int cMaxX = Math.min(minCx + LOADED_MASK_SIDE_CHUNKS - 1, (x0 + size - 1) >> 4);
        int cMinZ = Math.max(minCz, z0 >> 4);
        int cMaxZ = Math.min(minCz + LOADED_MASK_SIDE_CHUNKS - 1, (z0 + size - 1) >> 4);
        for (int cz = cMinZ; cz <= cMaxZ; cz++) {
            for (int cx = cMinX; cx <= cMaxX; cx++) {
                if (isChunkLoadedCpu(cx, cz, minCx, minCz, maskBits)) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean hasPendingGpuDispatch() {
        return enabled && pendingGpuJob != null && !computePipeline.equals(MemorySegment.NULL);
    }

    private static boolean shouldSkipSubCellForLoadedChunks(
            int x0, int z0, int x1, int z1, int minCx, int minCz, int[] maskBits) {
        int sizeX = Math.max(1, x1 - x0);
        int sizeZ = Math.max(1, z1 - z0);
        if (sizeX <= 16 && sizeZ <= 16) {
            int cx = ((x0 + x1) >> 1) >> 4;
            int cz = ((z0 + z1) >> 1) >> 4;
            // Require full 4-neighbor loaded ring so border cells never leave 1-chunk flickering gaps
            return isChunkLoadedCpu(cx, cz, minCx, minCz, maskBits)
                    && isChunkLoadedCpu(cx - 1, cz, minCx, minCz, maskBits)
                    && isChunkLoadedCpu(cx + 1, cz, minCx, minCz, maskBits)
                    && isChunkLoadedCpu(cx, cz - 1, minCx, minCz, maskBits)
                    && isChunkLoadedCpu(cx, cz + 1, minCx, minCz, maskBits);
        }
        // Only skip a coarse DH cell when 100% of its covered chunks are already loaded!
        // DH meshlets carry a backward D32F depth bias so real chunks always win cleanly with ZERO seam holes.
        int cMinX = Math.max(minCx, x0 >> 4);
        int cMaxX = Math.min(minCx + LOADED_MASK_SIDE_CHUNKS - 1, (x1 - 1) >> 4);
        int cMinZ = Math.max(minCz, z0 >> 4);
        int cMaxZ = Math.min(minCz + LOADED_MASK_SIDE_CHUNKS - 1, (z1 - 1) >> 4);
        if (cMinX > cMaxX || cMinZ > cMaxZ) {
            return false;
        }
        for (int cz = cMinZ; cz <= cMaxZ; cz++) {
            for (int cx = cMinX; cx <= cMaxX; cx++) {
                if (!isChunkLoadedCpu(cx, cz, minCx, minCz, maskBits)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static ResolvedMat computeMaterial(int stateId, boolean isWater, boolean isLava, int textureMode) {
        int pbrPalette = PBR_FLAG_DH_PALETTE_NOISE;
        if (isWater) {
            // Water uses palette+noise (with continuous seamless world-space wave flow when enabled in shader!)
            return new ResolvedMat(0, 0, pbrPalette | VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT, true, false, false);
        }
        if (isLava) {
            return new ResolvedMat(0, 0, pbrPalette | VulkanPbrMaterialManager.PBR_FLAG_LAVA | VulkanPbrMaterialManager.PBR_FLAG_EMISSIVE,
                    false, true, false);
        }
        // NEVER set PBR_FLAG_EMISSIVE on non-lava DH terrain cells: a single sampled torch/lichen/ore at cell center
        // otherwise lights an entire 16-64m DH quad neon bright at night!
        if (textureMode == 1) {
            BlockState st = DhWorldSampler.stateFromId(stateId);
            boolean isLeaves = !st.isAir() && (st.getBlock() instanceof LeavesBlock);
            return new ResolvedMat(0, 0, pbrPalette, false, false, isLeaves);
        }

        // textureMode == 0: Real KTX2 Mips when available, seamless per-vertex palette fallback when missing (snow, mycelium, ice, modded blocks!)
        BlockState st = DhWorldSampler.stateFromId(stateId);
        if (st.isAir()) {
            return new ResolvedMat(0, 0, pbrPalette, false, false, false);
        }
        try {
            var pbr = VulkanPbrMaterialManager.getInstance();
            var resolved = pbr.resolveBlockStateFaceMaterial(st, Direction.UP);
            boolean has5ch = resolved.faceSlice() > 0
                    && (resolved.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_HAS_5CH_ARRAY) != 0;
            boolean isLeaves = (st.getBlock() instanceof LeavesBlock);
            if (has5ch) {
                int fl = resolved.pbrFlags()
                        & ~PBR_FLAG_DH_PALETTE_NOISE
                        & ~VulkanPbrMaterialManager.PBR_FLAG_EMISSIVE
                        & ~VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT;
                return new ResolvedMat(resolved.faceSlice(), resolved.sharedPhysicsSlice(), fl, false, false, isLeaves);
            }
            return new ResolvedMat(0, 0, pbrPalette, false, false, isLeaves);
        } catch (Throwable ignored) {
            return new ResolvedMat(0, 0, pbrPalette, false, false, false);
        }
    }

    private static int resolveCliffStateId(DhWorldSampler.WorldGenContext ctx) {
        if (ctx.isEnd()) return Block.getId(Blocks.END_STONE.defaultBlockState());
        if (ctx.isNether() || ctx.hasCeiling()) return Block.getId(ctx.defaultBlock());
        if (ctx.isFlat() && !ctx.flatTopState().isAir()) return Block.getId(ctx.flatTopState());
        return Block.getId(ctx.defaultBlock().isAir() ? Blocks.STONE.defaultBlockState() : ctx.defaultBlock());
    }

    private static int resolveCliffRgba(int cliffStateId) {
        BlockState st = DhWorldSampler.stateFromId(cliffStateId);
        int rgb = DhWorldSampler.resolveBlockSrgbColor(st, null, 0, 64, 0);
        return DhWorldSampler.argbToPackedRgba8(0xFF000000 | (rgb & 0xFFFFFF));
    }

    private static float resolveVoxelNeighborBottomY(
            TileSpatialLookup lookup, int wx, int wz, float selfTopY,
            float baseMinY, float fallbackDrop, boolean includeCanopy) {
        if (lookup != null) {
            float nY = lookup.sampleTopHeight(wx, wz, includeCanopy);
            if (!Float.isNaN(nY)) {
                return Math.max(baseMinY, nY);
            }
        }
        return Math.max(baseMinY, selfTopY - fallbackDrop);
    }

    /**
     * Splits the hollow Distant Horizons horizon ring into 4 disjoint, non-overlapping cardinal
     * strip BLASes (NORTH, SOUTH, WEST, EAST) around the inner loaded-chunk hole.
     * <p>
     * A single monolithic ring BLAS produces one massive 4096x4096m AABB enclosing the player
     * and overlapping 100% of loaded chunks, forcing every near-field RT ray to descend into
     * DH BVH nodes. Splitting into 4 disjoint strips keeps the entire inner loaded volume 100%
     * free of DH TLAS AABB overlap!
     */
    private static MeshAccum[] splitIntoDisjointStrips(
            float[] pos, float[] norm, float[] uv,
            int[] rgba, int[] light, int[] slice, int[] phys, int[] flags, int[] idx,
            int vCount, int iCount, float innerHoleHalf) {
        MeshAccum[] buckets = new MeshAccum[DH_BVH_STRIP_COUNT];
        if (vCount <= 0 || iCount < 3) {
            return buckets;
        }
        int triCount = iCount / 3;
        int[][] vertRemap = new int[DH_BVH_STRIP_COUNT][];
        int estVerts = Math.max(256, vCount / 3);
        int estIdx = Math.max(384, iCount / 3);
        for (int s = 0; s < DH_BVH_STRIP_COUNT; s++) {
            buckets[s] = new MeshAccum(estVerts, estIdx);
            vertRemap[s] = new int[vCount];
            Arrays.fill(vertRemap[s], -1);
        }

        float hole = Math.max(32.0f, innerHoleHalf);
        for (int t = 0; t < triCount; t++) {
            int i0 = idx[t * 3];
            int i1 = idx[t * 3 + 1];
            int i2 = idx[t * 3 + 2];
            if (i0 < 0 || i0 >= vCount || i1 < 0 || i1 >= vCount || i2 < 0 || i2 >= vCount) {
                continue;
            }
            float cx = (pos[i0 * 3] + pos[i1 * 3] + pos[i2 * 3]) * (1.0f / 3.0f);
            float cz = (pos[i0 * 3 + 2] + pos[i1 * 3 + 2] + pos[i2 * 3 + 2]) * (1.0f / 3.0f);
            int strip;
            if (cz < -hole) {
                strip = 0; // NORTH
            } else if (cz >= hole) {
                strip = 1; // SOUTH
            } else if (cx < -hole) {
                strip = 2; // WEST
            } else if (cx >= hole) {
                strip = 3; // EAST
            } else if (Math.abs(cz) >= Math.abs(cx)) {
                strip = (cz < 0.0f) ? 0 : 1;
            } else {
                strip = (cx < 0.0f) ? 2 : 3;
            }

            MeshAccum acc = buckets[strip];
            int[] remap = vertRemap[strip];
            acc.ensureVerts(3, 3);
            int r0 = remap[i0];
            if (r0 < 0) {
                r0 = acc.vCount++;
                remap[i0] = r0;
                acc.putVert(r0, pos[i0 * 3], pos[i0 * 3 + 1], pos[i0 * 3 + 2], uv[i0 * 2], uv[i0 * 2 + 1],
                        norm[i0 * 3], norm[i0 * 3 + 1], norm[i0 * 3 + 2],
                        rgba[i0], light[i0], slice[i0], phys[i0], flags[i0]);
            }
            int r1 = remap[i1];
            if (r1 < 0) {
                r1 = acc.vCount++;
                remap[i1] = r1;
                acc.putVert(r1, pos[i1 * 3], pos[i1 * 3 + 1], pos[i1 * 3 + 2], uv[i1 * 2], uv[i1 * 2 + 1],
                        norm[i1 * 3], norm[i1 * 3 + 1], norm[i1 * 3 + 2],
                        rgba[i1], light[i1], slice[i1], phys[i1], flags[i1]);
            }
            int r2 = remap[i2];
            if (r2 < 0) {
                r2 = acc.vCount++;
                remap[i2] = r2;
                acc.putVert(r2, pos[i2 * 3], pos[i2 * 3 + 1], pos[i2 * 3 + 2], uv[i2 * 2], uv[i2 * 2 + 1],
                        norm[i2 * 3], norm[i2 * 3 + 1], norm[i2 * 3 + 2],
                        rgba[i2], light[i2], slice[i2], phys[i2], flags[i2]);
            }
            acc.idx[acc.iCount++] = r0;
            acc.idx[acc.iCount++] = r1;
            acc.idx[acc.iCount++] = r2;
        }
        return buckets;
    }

    private static VulkanBLAS[] uploadLodBlasStrips(
            MemorySegment dev,
            float[] pos, float[] norm, float[] uv,
            int[] rgba, int[] light, int[] slice, int[] phys, int[] flags, int[] idx,
            int vCount, int iCount, float innerHoleHalf) {
        VulkanBLAS[] out = new VulkanBLAS[DH_BVH_STRIP_COUNT];
        MeshAccum[] buckets = splitIntoDisjointStrips(pos, norm, uv, rgba, light, slice, phys, flags, idx, vCount, iCount, innerHoleHalf);
        for (int s = 0; s < DH_BVH_STRIP_COUNT; s++) {
            MeshAccum acc = buckets[s];
            if (acc != null && acc.vCount > 0 && acc.iCount >= 3) {
                out[s] = uploadLodBlas(dev, acc.pos, acc.norm, acc.uv, acc.rgba, acc.light,
                        acc.slice, acc.phys, acc.flags, acc.idx, acc.vCount, acc.iCount);
            }
        }
        return out;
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

    /**
     * Backwards-compatible 3-argument configuration overload.
     */
    public synchronized void configure(boolean enabled, int lodDevice, int radiusChunks) {
        int distBlk = Math.max(MIN_DH_DISTANCE_BLOCKS,
                Math.min(MAX_DH_DISTANCE_BLOCKS, ((Math.max(16, radiusChunks) * 16 + 63) / 64) * 64));
        configure(enabled, lodDevice, distBlk, this.lodLevels, this.lodTransitionThreshold,
                this.lodTextureMode, this.lodGeometryMode, this.volumetricFlowMode);
    }

    // -------------------------------------------------------------------------
    // Quadtree Leaf Construction (centered on 64-block-snapped camera position)
    // -------------------------------------------------------------------------

    /**
     * Backwards-compatible 7-argument configuration overload.
     */
    public synchronized void configure(
            boolean enabled, int lodDevice, int distanceBlocks, int lodLevels,
            int transitionThreshold, int textureMode, int geometryMode) {
        configure(enabled, lodDevice, distanceBlocks, lodLevels, transitionThreshold,
                textureMode, geometryMode, this.volumetricFlowMode);
    }

    /**
     * Full 64x64 DH Multi-LOD Horizon configuration matching all Video Settings menu controls.
     */
    public synchronized void configure(
            boolean enabled,
            int lodDevice,
            int distanceBlocks,
            int lodLevels,
            int transitionThreshold,
            int textureMode,
            int geometryMode,
            int volumetricFlowMode) {
        configure(enabled, lodDevice, distanceBlocks, lodLevels, transitionThreshold,
                textureMode, geometryMode, volumetricFlowMode, this.rasterShadingOnly);
    }

    /**
     * Java Vector API (SIMD AVX2+FMA / AVX-512) smooth heightfield normal kernel across interior grid rows.
     */
    private static void computeSmoothNormalsSimd(float[] cornerY, int subN, float step, float[] vNx, float[] vNy, float[] vNz) {
        int stride = subN + 1;
        int lanes = FLOAT_SPECIES.length();
        float inv2Step = 1.0f / Math.max(1.0f, 2.0f * step);
        FloatVector vInv2Step = FloatVector.broadcast(FLOAT_SPECIES, inv2Step);
        FloatVector vOne = FloatVector.broadcast(FLOAT_SPECIES, 1.0f);

        for (int cz = 0; cz <= subN; cz++) {
            int zn = Math.max(0, cz - 1);
            int zs = Math.min(subN, cz + 1);
            float invDzSpan = 1.0f / Math.max(1.0f, (zs - zn) * step);
            FloatVector vInvDz = FloatVector.broadcast(FLOAT_SPECIES, invDzSpan);
            int rowBase = cz * stride;
            int rowN = zn * stride;
            int rowS = zs * stride;

            // Left border column cx = 0 (scalar)
            {
                int xe = Math.min(subN, 1);
                float nx = (cornerY[rowBase] - cornerY[rowBase + xe]) / Math.max(1.0f, xe * step);
                float nz = (cornerY[rowN] - cornerY[rowS]) * invDzSpan;
                float inv = 1.0f / (float) Math.sqrt(nx * nx + 1.0f + nz * nz);
                vNx[rowBase] = nx * inv;
                vNy[rowBase] = inv;
                vNz[rowBase] = nz * inv;
            }

            // Interior columns cx in [1 .. subN - 1] vectorized via FloatVector SIMD!
            int cx = 1;
            int limit = subN - lanes;
            for (; cx <= limit; cx += lanes) {
                FloatVector hW = FloatVector.fromArray(FLOAT_SPECIES, cornerY, rowBase + cx - 1);
                FloatVector hE = FloatVector.fromArray(FLOAT_SPECIES, cornerY, rowBase + cx + 1);
                FloatVector hN = FloatVector.fromArray(FLOAT_SPECIES, cornerY, rowN + cx);
                FloatVector hS = FloatVector.fromArray(FLOAT_SPECIES, cornerY, rowS + cx);

                FloatVector nx = hW.sub(hE).mul(vInv2Step);
                FloatVector nz = hN.sub(hS).mul(vInvDz);
                FloatVector lenSq = nx.fma(nx, nz.fma(nz, vOne));
                FloatVector invLen = vOne.div(lenSq.lanewise(VectorOperators.SQRT));

                nx.mul(invLen).intoArray(vNx, rowBase + cx);
                invLen.intoArray(vNy, rowBase + cx);
                nz.mul(invLen).intoArray(vNz, rowBase + cx);
            }

            // Remaining tail + right border column cx = subN (scalar)
            for (; cx <= subN; cx++) {
                int xw = Math.max(0, cx - 1);
                int xe = Math.min(subN, cx + 1);
                float nx = (cornerY[rowBase + xw] - cornerY[rowBase + xe]) / Math.max(1.0f, (xe - xw) * step);
                float nz = (cornerY[rowN + cx] - cornerY[rowS + cx]) * invDzSpan;
                float inv = 1.0f / (float) Math.sqrt(nx * nx + 1.0f + nz * nz);
                vNx[rowBase + cx] = nx * inv;
                vNy[rowBase + cx] = inv;
                vNz[rowBase + cx] = nz * inv;
            }
        }
    }

    public synchronized void configure(
            boolean enabled,
            int lodDevice,
            int distanceBlocks,
            int lodLevels,
            int transitionThreshold,
            int textureMode,
            int geometryMode,
            int volumetricFlowMode,
            boolean rasterShadingOnly) {
        configure(enabled, lodDevice, distanceBlocks, lodLevels, transitionThreshold,
                textureMode, geometryMode, volumetricFlowMode, rasterShadingOnly, this.lodResolutionScale, this.lodGenAlgorithm);
    }

    private boolean hasAnyOpaqueLodBlas() {
        for (int s = 0; s < DH_BVH_STRIP_COUNT; s++) {
            if (opaqueLodBlas[s] != null) return true;
        }
        return false;
    }

    public boolean isRasterShadingOnly() {
        return rasterShadingOnly;
    }

    public synchronized void configure(
            boolean enabled,
            int lodDevice,
            int distanceBlocks,
            int lodLevels,
            int transitionThreshold,
            int textureMode,
            int geometryMode,
            int volumetricFlowMode,
            boolean rasterShadingOnly,
            int resolutionScale1To8) {
        configure(enabled, lodDevice, distanceBlocks, lodLevels, transitionThreshold,
                textureMode, geometryMode, volumetricFlowMode, rasterShadingOnly, resolutionScale1To8, this.lodGenAlgorithm);
    }

    public synchronized void configure(
            boolean enabled,
            int lodDevice,
            int distanceBlocks,
            int lodLevels,
            int transitionThreshold,
            int textureMode,
            int geometryMode,
            int volumetricFlowMode,
            boolean rasterShadingOnly,
            int resolutionScale1To8,
            int genAlgorithm) {
        this.enabled = enabled;
        this.lodDevice = Math.max(0, Math.min(2, lodDevice)); // 0=CPU, 1=dGPU Compute, 2=iGPU Compute (Auto fallback dGPU)
        this.lodGenAlgorithm = (genAlgorithm == 1) ? 1 : 0;
        this.distanceBlocks = Math.max(MIN_DH_DISTANCE_BLOCKS,
                Math.min(MAX_DH_DISTANCE_BLOCKS, ((distanceBlocks + 32) / DH_MACRO_CHUNK_BLOCKS) * DH_MACRO_CHUNK_BLOCKS));
        this.lodLevels = Math.max(1, Math.min(16, lodLevels));
        this.lodResolutionScale = Math.max(1, Math.min(8, resolutionScale1To8));
        this.lodTransitionThreshold = Math.max(1, Math.min(16, transitionThreshold));
        this.lodTextureMode = (textureMode == 1) ? 1 : 0;
        this.lodGeometryMode = (geometryMode == 0) ? 0 : 1;
        this.volumetricFlowMode = (volumetricFlowMode == 0) ? 0 : 1;
        boolean prevRasterOnly = this.rasterShadingOnly;
        this.rasterShadingOnly = rasterShadingOnly;
        if (!enabled) {
            pendingGpuJob = null;
            inFlightGpuReadback = null;
            readyGpuPayload.set(null);
            completedMeshUpload.set(null);
            hasMoreProgressiveTiles = false;
            releaseLodBlases();
            lastCenterSnapX = Integer.MIN_VALUE;
        } else if (prevRasterOnly && !rasterShadingOnly && !hasAnyOpaqueLodBlas() && opaqueLodMeshlets != null) {
            // User switched DH back from raster-only to HWRT: trigger rebuild so opaqueLodBlas strips are constructed
            lastCenterSnapX = Integer.MIN_VALUE;
        }
    }

    /**
     * Captures a real loaded 16x16 chunk into the Tier A persistent surface cache.
     * Call on the main/render thread (e.g., before chunk unload or progressively on loaded chunks).
     */
    public void captureLoadedChunk(Level level, LevelChunk chunk) {
        if (!enabled || level == null || chunk == null) {
            return;
        }
        String dimKey = level.dimension().location().toString();
        if (lastCaptureDimKey.isEmpty()) {
            lastCaptureDimKey = dimKey;
        } else if (!dimKey.equals(lastCaptureDimKey)) {
            worldSampler.resetWorld(dimKey, Long.MIN_VALUE);
            matCache.clear();
            lastCaptureDimKey = dimKey;
        }
        worldSampler.captureLoadedChunk(level, chunk);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int getDistanceBlocks() {
        return distanceBlocks;
    }

    public int getLodLevels() {
        return lodLevels;
    }

    /**
     * Resets all cached tiles, chunk captures, learned biome surfaces, and GPU BLASes on world/dimension change.
     */
    public synchronized void resetWorld() {
        pendingGpuJob = null;
        inFlightGpuReadback = null;
        readyGpuPayload.set(null);
        completedMeshUpload.set(null);
        discardStagedUpload();
        hasMoreProgressiveTiles = false;
        lastUploadedTileCount = 0;
        lastUploadedOpVerts = 0;
        lastUploadedOpIndices = 0;
        releaseLodBlases();
        worldSampler.resetWorld("", Long.MIN_VALUE);
        matCache.clear();
        lastCenterSnapX = Integer.MIN_VALUE;
        lastCenterSnapZ = Integer.MIN_VALUE;
        lastSeed = Long.MIN_VALUE;
        lastDimKey = "";
        lastCaptureDimKey = "";
        lastMaskHash = 0;
    }

    // -------------------------------------------------------------------------
    // Per-Vertex KTX2 + Palette+Noise Mod-Compatible Material Resolution
    // -------------------------------------------------------------------------

    public int getLodTransitionThreshold() {
        return lodTransitionThreshold;
    }

    public int getLodTextureMode() {
        return lodTextureMode;
    }

    public int getLodGeometryMode() {
        return lodGeometryMode;
    }

    public int getVolumetricFlowMode() {
        return volumetricFlowMode;
    }

    // -------------------------------------------------------------------------
    // Mesh Construction (BOTH Voxel SVO and Smooth Real Terrain!)
    // -------------------------------------------------------------------------

    public boolean isVolumetricFlowSeamless() {
        return volumetricFlowMode == 1;
    }

    private ResolvedMat resolveMaterial(int stateId, boolean isWater, boolean isLava, int textureMode) {
        int cacheKey = (stateId << 3) | (isWater ? 4 : 0) | (isLava ? 2 : 0) | (textureMode & 1);
        ResolvedMat cached = matCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        ResolvedMat created = computeMaterial(stateId, isWater, isLava, textureMode);
        matCache.put(cacheKey, created);
        return created;
    }

    private static void appendSmoothTreeSilhouette(
            MeshAccum op, float cx, float groundY, float cz, float trunkTop,
            float radius, float totalH, int leafCol, int trunkCol,
            int light, int slice, int phys, int flags,
            int lodLevels, int resScale, float cellStep) {
        // LOD-scaled organic multi-tier tree crown with alpha-cutout leaves (scales with lodLevels 1..16 & resScale 1..8)
        int qualityScore = Math.max(1, (lodLevels / 4) + (resScale / 2) + (cellStep <= 3.0f ? 3 : (cellStep <= 6.0f ? 2 : 0)));
        int sides = Math.max(6, Math.min(12, 6 + qualityScore));
        int tiers = (cellStep <= 4.0f) ? 3 : ((cellStep <= 8.0f) ? 2 : 1);
        int leafFlags = flags | VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT;

        float apexY = groundY + totalH;
        float trunkR = Math.max(0.24f, radius * 0.14f);
        // Tapered smooth multi-sided trunk
        for (int i = 0; i < sides; i++) {
            double a0 = (i * Math.PI * 2.0) / sides;
            double a1 = ((i + 1) * Math.PI * 2.0) / sides;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            float nx = 0.5f * (c0 + c1), nz = 0.5f * (s0 + s1);
            op.appendQuad(
                    cx + c0 * trunkR, trunkTop, cz + s0 * trunkR, 0f, 0f,
                    cx + c1 * trunkR, trunkTop, cz + s1 * trunkR, 1f, 0f,
                    cx + c1 * trunkR * 1.18f, groundY - 0.5f, cz + s1 * trunkR * 1.18f, 1f, 1f,
                    cx + c0 * trunkR * 1.18f, groundY - 0.5f, cz + s0 * trunkR * 1.18f, 0f, 1f,
                    nx, 0.0f, nz, trunkCol, light, slice, phys, flags);
        }
        // Layered rounded organic bough canopy tiers (alpha cutout leaf cards -> lush see-through foliage silhouettes!)
        float crownSpan = Math.max(1.8f, apexY - (trunkTop - 0.35f));
        for (int t = 0; t < tiers; t++) {
            float tf = t / (float) Math.max(1, tiers);
            float tNext = (t + 1) / (float) Math.max(1, tiers);
            float yBot = (trunkTop - 0.40f) + crownSpan * (tf * 0.72f);
            float yTop = (trunkTop - 0.40f) + crownSpan * (tNext * 0.78f + 0.22f);
            float rBot = radius * (1.0f - tf * 0.30f);
            float rTop = (t == tiers - 1) ? 0.0f : radius * (0.68f - tf * 0.28f);
            double phase = t * (Math.PI / sides);
            for (int i = 0; i < sides; i++) {
                double a0 = phase + (i * Math.PI * 2.0) / sides;
                double a1 = phase + ((i + 1) * Math.PI * 2.0) / sides;
                float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
                float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
                float nx = 0.5f * (c0 + c1), nz = 0.5f * (s0 + s1);
                float nLen = (float) Math.sqrt(nx * nx + 0.36f + nz * nz);
                // Organic scallop radius wobble so crowns look natural instead of rigid cones
                float w0 = 0.90f + 0.16f * (float) Math.sin(a0 * 3.0 + t * 1.7);
                float w1 = 0.90f + 0.16f * (float) Math.sin(a1 * 3.0 + t * 1.7);
                if (rTop <= 0.01f) {
                    op.appendTri(
                            cx, yTop, cz, 0.5f, 0f,
                            cx + c1 * rBot * w1, yBot, cz + s1 * rBot * w1, 1f, 1f,
                            cx + c0 * rBot * w0, yBot, cz + s0 * rBot * w0, 0f, 1f,
                            nx / nLen, 0.62f / nLen, nz / nLen, leafCol, light, slice, phys, leafFlags);
                } else {
                    op.appendQuad(
                            cx + c0 * rTop * w0, yTop, cz + s0 * rTop * w0, 0f, 0f,
                            cx + c1 * rTop * w1, yTop, cz + s1 * rTop * w1, 1f, 0f,
                            cx + c1 * rBot * w1, yBot, cz + s1 * rBot * w1, 1f, 1f,
                            cx + c0 * rBot * w0, yBot, cz + s0 * rBot * w0, 0f, 1f,
                            nx / nLen, 0.45f / nLen, nz / nLen, leafCol, light, slice, phys, leafFlags);
                }
            }
        }
    }

    private DhMeshCpuData buildMeshFromTiles(
            DhWorldSampler.WorldGenContext ctx,
            int originX, int originZ,
            int textureMode, int geometryMode,
            int maskMinCx, int maskMinCz, int[] loadedMaskBits,
            List<LeafTilePair> leafTiles) {
        return buildMeshFromTiles(ctx, originX, originZ, textureMode, geometryMode,
                maskMinCx, maskMinCz, loadedMaskBits, leafTiles, TileSpatialLookup.build(leafTiles));
    }

    public int getLodResolutionScale() {
        return lodResolutionScale;
    }

    // -------------------------------------------------------------------------
    // Real-Sample GPU Async Compute Integration (lod_svo_gen.comp)
    // -------------------------------------------------------------------------

    private DhMeshCpuData buildMeshFromTiles(
            DhWorldSampler.WorldGenContext ctx,
            int originX, int originZ,
            int textureMode, int geometryMode,
            int maskMinCx, int maskMinCz, int[] loadedMaskBits,
            List<LeafTilePair> leafTiles,
            TileSpatialLookup tileLookup) {
        final int fullDayLight = (240 << 16);
        final int fullLavaLight = 240 | (240 << 16);

        int cliffStateId = resolveCliffStateId(ctx);
        int cliffRgba = resolveCliffRgba(cliffStateId);
        ResolvedMat cliffMat = resolveMaterial(cliffStateId, false, false, textureMode);

        int effMaxQuads = resolveEffectiveMaxQuads(this.lodResolutionScale);
        // Parallelize DH mesh construction across TBB shards (eliminates 1-3s single-core valleys in CPU graph!)
        int nTiles = leafTiles.size();
        if (nTiles >= 24) {
            int numSlices = Math.min(8, Math.max(2, nTiles / 16));
            MeshAccum[] opParts = new MeshAccum[numSlices];
            MeshAccum[] watParts = new MeshAccum[numSlices];
            // Distribute tiles round-robin across slices instead of contiguous Chebyshev distance bands!
            // Previously each slice held one full distance ring and stopped early on sliceBudgetQuads,
            // carving concentric hollow square stripes across the DH horizon!
            int sliceBudgetQuads = Math.max(4096, effMaxQuads / numSlices);
            net.chiretallyn.jing_zero.threading.TbbParallel.parallelFor(0, numSlices, sIdx -> {
                int s = (int) sIdx;
                List<LeafTilePair> sub = new ArrayList<>((nTiles + numSlices - 1) / numSlices);
                for (int ti = s; ti < nTiles; ti += numSlices) {
                    sub.add(leafTiles.get(ti));
                }
                MeshAccum lo = new MeshAccum(4096, 6144);
                MeshAccum lw = new MeshAccum(1024, 1536);
                if (geometryMode == 0) {
                    buildVoxelMeshFromTiles(ctx, originX, originZ, textureMode, maskMinCx, maskMinCz, loadedMaskBits,
                            sub, tileLookup, cliffStateId, cliffRgba, cliffMat, fullDayLight, fullLavaLight, lo, lw, sliceBudgetQuads);
                } else {
                    buildSmoothMeshFromTiles(ctx, originX, originZ, textureMode, maskMinCx, maskMinCz, loadedMaskBits,
                            sub, tileLookup, cliffStateId, cliffRgba, cliffMat, fullDayLight, fullLavaLight, lo, lw, sliceBudgetQuads);
                }
                opParts[s] = lo;
                watParts[s] = lw;
            });
            int[] opVertOff = new int[numSlices];
            int[] opIdxOff = new int[numSlices];
            int[] watVertOff = new int[numSlices];
            int[] watIdxOff = new int[numSlices];
            int totOpV = 0, totOpI = 0, totWatV = 0, totWatI = 0;
            for (int s = 0; s < numSlices; s++) {
                opVertOff[s] = totOpV;
                opIdxOff[s] = totOpI;
                watVertOff[s] = totWatV;
                watIdxOff[s] = totWatI;
                if (opParts[s] != null) {
                    totOpV += opParts[s].vCount;
                    totOpI += opParts[s].iCount;
                }
                if (watParts[s] != null) {
                    totWatV += watParts[s].vCount;
                    totWatI += watParts[s].iCount;
                }
            }
            // Parallelized prefix-sum merge across TBB workers (eliminates single-thread 115MB copy cliff!)
            final MeshAccum op = new MeshAccum(Math.max(1024, totOpV), Math.max(1536, totOpI));
            final MeshAccum wat = new MeshAccum(Math.max(256, totWatV), Math.max(384, totWatI));
            op.vCount = totOpV;
            op.iCount = totOpI;
            wat.vCount = totWatV;
            wat.iCount = totWatI;
            net.chiretallyn.jing_zero.threading.TbbParallel.parallelFor(0, numSlices, sIdx -> {
                int s = (int) sIdx;
                if (opParts[s] != null) {
                    op.copySliceInto(opParts[s], opVertOff[s], opIdxOff[s]);
                }
                if (watParts[s] != null) {
                    wat.copySliceInto(watParts[s], watVertOff[s], watIdxOff[s]);
                }
            });
            var gPipe = net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance();
            boolean buildMeshlets = this.rasterShadingOnly && gPipe.isHybridMeshletGbufferPipelineReady();
            net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.CachedChunkMeshlets builtMeshlets = null;
            if (buildMeshlets && op.vCount > 0 && op.iCount > 0) {
                builtMeshlets = net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.buildCachedDhMeshlets(
                        op.pos, op.norm, op.uv, op.rgba, op.light, op.slice, op.phys, op.flags, op.idx, op.vCount, op.iCount);
            }
            float holeHalf = Math.max(64.0f, (float) this.lodTransitionThreshold * 32.0f);
            boolean needOpaqueStrips = !buildMeshlets || !gPipe.fitsDhMeshletBudget(builtMeshlets);
            MeshAccum[] opStrips = (needOpaqueStrips && op.vCount > 0 && op.iCount >= 3)
                    ? splitIntoDisjointStrips(op.pos, op.norm, op.uv, op.rgba, op.light, op.slice, op.phys, op.flags, op.idx, op.vCount, op.iCount, holeHalf)
                    : null;
            MeshAccum[] watStrips = (wat.vCount > 0 && wat.iCount >= 3)
                    ? splitIntoDisjointStrips(wat.pos, wat.norm, wat.uv, wat.rgba, wat.light, wat.slice, wat.phys, wat.flags, wat.idx, wat.vCount, wat.iCount, holeHalf)
                    : null;
            return new DhMeshCpuData(
                    (float) originX, (float) originZ,
                    op.vCount, op.iCount, wat.vCount, wat.iCount,
                    opStrips, watStrips, builtMeshlets);
        }

        MeshAccum op = new MeshAccum(16384, 24576);
        MeshAccum wat = new MeshAccum(4096, 6144);

        if (geometryMode == 0) {
            buildVoxelMeshFromTiles(ctx, originX, originZ, textureMode, maskMinCx, maskMinCz, loadedMaskBits,
                    leafTiles, tileLookup, cliffStateId, cliffRgba, cliffMat, fullDayLight, fullLavaLight, op, wat, effMaxQuads);
        } else {
            buildSmoothMeshFromTiles(ctx, originX, originZ, textureMode, maskMinCx, maskMinCz, loadedMaskBits,
                    leafTiles, tileLookup, cliffStateId, cliffRgba, cliffMat, fullDayLight, fullLavaLight, op, wat, effMaxQuads);
        }
        var gPipe = net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance();
        boolean buildMeshlets = this.rasterShadingOnly && gPipe.isHybridMeshletGbufferPipelineReady();
        net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.CachedChunkMeshlets builtMeshlets = null;
        if (buildMeshlets && op.vCount > 0 && op.iCount > 0) {
            builtMeshlets = net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.buildCachedDhMeshlets(
                    op.pos, op.norm, op.uv, op.rgba, op.light, op.slice, op.phys, op.flags, op.idx, op.vCount, op.iCount);
        }
        float holeHalf = Math.max(64.0f, (float) this.lodTransitionThreshold * 32.0f);
        boolean needOpaqueStrips = !buildMeshlets || !gPipe.fitsDhMeshletBudget(builtMeshlets);
        MeshAccum[] opStrips = (needOpaqueStrips && op.vCount > 0 && op.iCount >= 3)
                ? splitIntoDisjointStrips(op.pos, op.norm, op.uv, op.rgba, op.light, op.slice, op.phys, op.flags, op.idx, op.vCount, op.iCount, holeHalf)
                : null;
        MeshAccum[] watStrips = (wat.vCount > 0 && wat.iCount >= 3)
                ? splitIntoDisjointStrips(wat.pos, wat.norm, wat.uv, wat.rgba, wat.light, wat.slice, wat.phys, wat.flags, wat.idx, wat.vCount, wat.iCount, holeHalf)
                : null;

        return new DhMeshCpuData(
                (float) originX, (float) originZ,
                op.vCount, op.iCount, wat.vCount, wat.iCount,
                opStrips, watStrips, builtMeshlets);
    }

    private static boolean isArchitecturalStateId(int stateId) {
        if (stateId <= 0) return false;
        try {
            var st = net.minecraft.world.level.block.Block.stateById(stateId);
            if (st == null || st.isAir()) return false;
            var blk = st.getBlock();
            String key = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(blk).getPath();
            return key.contains("planks") || key.contains("cobblestone") || key.contains("stone_bricks")
                    || key.contains("terracotta") || key.contains("bricks") || key.contains("hay_block")
                    || key.contains("stairs") || key.contains("slab") || key.contains("stripped_")
                    || key.contains("wool") || key.contains("glass") || key.contains("door")
                    || key.contains("cut_sandstone") || key.contains("smooth_sandstone") || key.contains("concrete")
                    || key.contains("wall") || key.contains("fence") || key.contains("roof");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void appendSmoothGabledHouse(
            MeshAccum op, float cx, float groundY, float cz, float hw, float wallH, float roofH,
            int wallCol, int roofCol, int light, int slice, int phys, int flags) {
        float y0 = groundY - 1.2f;
        float y1 = groundY + wallH;
        float yRidge = y1 + roofH;
        float x0 = cx - hw, x1 = cx + hw;
        float z0 = cz - hw * 0.85f, z1 = cz + hw * 0.85f;
        // 4 smooth walls
        op.appendQuad(x0, y1, z0, 0f, 0f, x1, y1, z0, 1f, 0f, x1, y0, z0, 1f, 1f, x0, y0, z0, 0f, 1f, 0f, 0f, -1f, wallCol, light, slice, phys, flags);
        op.appendQuad(x1, y1, z1, 0f, 0f, x0, y1, z1, 1f, 0f, x0, y0, z1, 1f, 1f, x1, y0, z1, 0f, 1f, 0f, 0f, 1f, wallCol, light, slice, phys, flags);
        op.appendQuad(x0, y1, z1, 0f, 0f, x0, y1, z0, 1f, 0f, x0, y0, z0, 1f, 1f, x0, y0, z1, 0f, 1f, -1f, 0f, 0f, wallCol, light, slice, phys, flags);
        op.appendQuad(x1, y1, z0, 0f, 0f, x1, y1, z1, 1f, 0f, x1, y0, z1, 1f, 1f, x1, y0, z0, 0f, 1f, 1f, 0f, 0f, wallCol, light, slice, phys, flags);
        // Pitched sloped gable roof (smooth angled slopes, non-voxel!)
        float eave = 0.55f;
        op.appendQuad(x0 - eave, yRidge, cz, 0f, 0f, x1 + eave, yRidge, cz, 1f, 0f, x1 + eave, y1 - 0.1f, z0 - eave, 1f, 1f, x0 - eave, y1 - 0.1f, z0 - eave, 0f, 1f, 0f, 0.7f, -0.7f, roofCol, light, slice, phys, flags);
        op.appendQuad(x1 + eave, yRidge, cz, 0f, 0f, x0 - eave, yRidge, cz, 1f, 0f, x0 - eave, y1 - 0.1f, z1 + eave, 1f, 1f, x1 + eave, y1 - 0.1f, z1 + eave, 0f, 1f, 0f, 0.7f, 0.7f, roofCol, light, slice, phys, flags);
    }

    private void buildVoxelMeshFromTiles(
            DhWorldSampler.WorldGenContext ctx,
            int originX, int originZ, int textureMode,
            int maskMinCx, int maskMinCz, int[] loadedMaskBits,
            List<LeafTilePair> leafTiles,
            TileSpatialLookup tileLookup,
            int cliffStateId, int cliffRgba, ResolvedMat cliffMat,
            int fullDayLight, int fullLavaLight,
            MeshAccum op, MeshAccum wat, int maxQuadsBudget) {
        int capCells = 64 * 64;
        int[] greedySlice = new int[capCells];
        int[] greedyPhys = new int[capCells];
        int[] greedyFlags = new int[capCells];
        int[] greedyRgba = new int[capCells];
        int[] greedyLight = new int[capCells];
        float[] greedyY = new float[capCells];
        byte[] greedyKind = new byte[capCells]; // 0=skip, 1=opaque/lava, 2=water
        byte[] greedySnow = new byte[capCells];
        byte[] greedyCanopy = new byte[capCells];
        float[] effTopY = new float[capCells];
        boolean[] cellActive = new boolean[capCells];

        for (LeafTilePair pair : leafTiles) {
            if ((op.iCount + wat.iCount) / 6 >= maxQuadsBudget) {
                break;
            }
            QuadLeaf leaf = pair.leaf();
            DhWorldSampler.DhTile tile = pair.tile();
            if (tile == null || tile.validCells() <= 0) {
                continue;
            }
            int subN = tile.subN();
            int count = subN * subN;
            if (count > capCells) {
                capCells = count;
                greedySlice = new int[capCells];
                greedyPhys = new int[capCells];
                greedyFlags = new int[capCells];
                greedyRgba = new int[capCells];
                greedyLight = new int[capCells];
                greedyY = new float[capCells];
                greedyKind = new byte[capCells];
                greedySnow = new byte[capCells];
                greedyCanopy = new byte[capCells];
                effTopY = new float[capCells];
                cellActive = new boolean[capCells];
            }
            int nodeX = leaf.x();
            int nodeZ = leaf.z();
            int nodeSize = leaf.size();
            float baseMinY = ctx.minY();

            // 1. Classify every sub-column inside this macro-chunk (exact integer bounds!)
            for (int gz = 0; gz < subN; gz++) {
                int z0 = nodeZ + (gz * nodeSize) / subN;
                int z1 = nodeZ + ((gz + 1) * nodeSize) / subN;
                for (int gx = 0; gx < subN; gx++) {
                    int x0 = nodeX + (gx * nodeSize) / subN;
                    int x1 = nodeX + ((gx + 1) * nodeSize) / subN;
                    int i = gz * subN + gx;
                    byte cf = tile.cellFlags()[i];
                    if ((cf & DhWorldSampler.FLAG_VALID) == 0
                            || shouldSkipSubCellForLoadedChunks(x0, z0, x1, z1, maskMinCx, maskMinCz, loadedMaskBits)) {
                        greedyKind[i] = 0;
                        cellActive[i] = false;
                        continue;
                    }
                    boolean hasWater = (cf & DhWorldSampler.FLAG_HAS_WATER) != 0 && !Float.isNaN(tile.cellWaterY()[i]);
                    boolean hasLava = (cf & DhWorldSampler.FLAG_HAS_LAVA) != 0 && !Float.isNaN(tile.cellWaterY()[i]);
                    cellActive[i] = true;

                    if (hasWater) {
                        ResolvedMat m = resolveMaterial(tile.cellFluidId()[i], true, false, textureMode);
                        greedyKind[i] = 2;
                        greedyY[i] = tile.cellWaterY()[i];
                        effTopY[i] = tile.cellWaterY()[i];
                        greedySlice[i] = m.slice();
                        greedyPhys[i] = m.phys();
                        greedyFlags[i] = m.flags();
                        greedyRgba[i] = DhWorldSampler.argbToPackedRgba8(tile.cellWaterRgba()[i]);
                        greedyLight[i] = fullDayLight;
                        greedySnow[i] = 0;
                        greedyCanopy[i] = 0;
                    } else if (hasLava) {
                        ResolvedMat m = resolveMaterial(tile.cellFluidId()[i], false, true, textureMode);
                        greedyKind[i] = 1;
                        greedyY[i] = tile.cellWaterY()[i];
                        effTopY[i] = tile.cellWaterY()[i];
                        greedySlice[i] = m.slice();
                        greedyPhys[i] = m.phys();
                        greedyFlags[i] = m.flags();
                        greedyRgba[i] = DhWorldSampler.argbToPackedRgba8(tile.cellWaterRgba()[i]);
                        greedyLight[i] = fullLavaLight;
                        greedySnow[i] = 0;
                        greedyCanopy[i] = 0;
                    } else {
                        int canopy = tile.cellCanopy()[i] & 0xFF;
                        // Snap to exact integer block heights in Voxel Mode so greedy 2D merging collapses
                        // flat plains cleanly and zero fractional slits appear between adjacent voxel faces!
                        float topY = (float) Math.round(tile.cellTopY()[i]) + canopy;
                        ResolvedMat m = resolveMaterial(tile.cellSolidId()[i], false, false, textureMode);
                        greedyKind[i] = 1;
                        greedyY[i] = topY;
                        effTopY[i] = topY;
                        greedySlice[i] = m.slice();
                        greedyPhys[i] = m.phys();
                        greedyFlags[i] = m.flags();
                        greedyRgba[i] = DhWorldSampler.argbToPackedRgba8(tile.cellColorRgba()[i]);
                        greedyLight[i] = fullDayLight;
                        greedySnow[i] = ((cf & DhWorldSampler.FLAG_SNOWY) != 0) ? (byte) 1 : 0;
                        greedyCanopy[i] = (byte) canopy;
                    }
                }
            }

            // 2. Greedy 2D merge for top faces (flat worlds/oceans merge into 1 quad, mountains keep crisp 1-block steps!)
            byte[] visited = new byte[count];
            for (int gz = 0; gz < subN; gz++) {
                for (int gx = 0; gx < subN; gx++) {
                    int idx = gz * subN + gx;
                    byte kind = greedyKind[idx];
                    if (kind == 0 || visited[idx] != 0) continue;
                    float y = greedyY[idx];
                    int sl = greedySlice[idx];
                    int ph = greedyPhys[idx];
                    int fl = greedyFlags[idx];
                    int col = greedyRgba[idx];
                    int lgt = greedyLight[idx];

                    int w = 1;
                    while (gx + w < subN) {
                        int ni = gz * subN + gx + w;
                        if (visited[ni] != 0 || greedyKind[ni] != kind || Math.abs(greedyY[ni] - y) > 0.01f
                                || greedySlice[ni] != sl || greedyRgba[ni] != col || greedyFlags[ni] != fl || greedyLight[ni] != lgt) {
                            break;
                        }
                        w++;
                    }
                    int h = 1;
                    outer:
                    while (gz + h < subN) {
                        int row = (gz + h) * subN;
                        for (int dx = 0; dx < w; dx++) {
                            int ni = row + gx + dx;
                            if (visited[ni] != 0 || greedyKind[ni] != kind || Math.abs(greedyY[ni] - y) > 0.01f
                                    || greedySlice[ni] != sl || greedyRgba[ni] != col || greedyFlags[ni] != fl || greedyLight[ni] != lgt) {
                                break outer;
                            }
                        }
                        h++;
                    }
                    for (int dz = 0; dz < h; dz++) {
                        int row = (gz + dz) * subN;
                        for (int dx = 0; dx < w; dx++) {
                            visited[row + gx + dx] = 1;
                        }
                    }

                    float x0 = (nodeX - originX) + ((gx * nodeSize) / (float) subN);
                    float x1 = (nodeX - originX) + (((gx + w) * nodeSize) / (float) subN);
                    float z0 = (nodeZ - originZ) + ((gz * nodeSize) / (float) subN);
                    float z1 = (nodeZ - originZ) + (((gz + h) * nodeSize) / (float) subN);
                    float uRep = (x1 - x0) * 0.25f;
                    float vRep = (z1 - z0) * 0.25f;

                    MeshAccum dst = (kind == 2) ? wat : op;
                    dst.appendQuad(
                            x0, y, z0, 0f, 0f,
                            x1, y, z0, uRep, 0f,
                            x1, y, z1, uRep, vRep,
                            x0, y, z1, 0f, vRep,
                            0f, 1f, 0f, col, lgt, sl, ph, fl);
                }
            }

            // 3. Emit neighbor-culled vertical cliff skirts (exact 1-block steps inside tile + real neighbor lookup across leaf boundaries!)
            float step = nodeSize / (float) subN;
            float seamSkirtDrop = ctx.isFlat() ? 0f : Math.max(12.0f, step * 1.5f);
            float outerFallbackDrop = ctx.isFlat() ? 0f : Math.max(24.0f, Math.min(128.0f, step * 3.0f));
            for (int gz = 0; gz < subN; gz++) {
                int wz0 = nodeZ + (gz * nodeSize) / subN;
                int wz1 = nodeZ + ((gz + 1) * nodeSize) / subN;
                int wcz = (wz0 + wz1) >> 1;
                float z0 = (nodeZ - originZ) + ((gz * nodeSize) / (float) subN);
                float z1 = (nodeZ - originZ) + (((gz + 1) * nodeSize) / (float) subN);
                float zLen = (z1 - z0) * 0.25f;
                for (int gx = 0; gx < subN; gx++) {
                    int idx = gz * subN + gx;
                    if (greedyKind[idx] != 1) continue; // Only solid/lava columns emit side cliffs
                    int wx0 = nodeX + (gx * nodeSize) / subN;
                    int wx1 = nodeX + ((gx + 1) * nodeSize) / subN;
                    int wcx = (wx0 + wx1) >> 1;
                    float topY = effTopY[idx];
                    float x0 = (nodeX - originX) + ((gx * nodeSize) / (float) subN);
                    float x1 = (nodeX - originX) + (((gx + 1) * nodeSize) / (float) subN);
                    float xLen = (x1 - x0) * 0.25f;
                    boolean isSnowTop = greedySnow[idx] != 0;
                    boolean isCanopy = greedyCanopy[idx] > 0;
                    int selfCol = greedyRgba[idx];
                    int selfSlice = greedySlice[idx];
                    int selfPhys = greedyPhys[idx];
                    int selfFlags = greedyFlags[idx];
                    int selfLight = greedyLight[idx];

                    // +Z (South)
                    float nS;
                    if (gz + 1 < subN) {
                        nS = cellActive[(gz + 1) * subN + gx]
                                ? effTopY[(gz + 1) * subN + gx]
                                : Math.max(baseMinY, topY - seamSkirtDrop);
                    } else if (ctx.isFlat()) {
                        nS = topY;
                    } else {
                        nS = resolveVoxelNeighborBottomY(tileLookup, wcx, wz1 + 1, topY, baseMinY, outerFallbackDrop, true);
                    }
                    if (topY - nS > 0.01f) {
                        float drop = topY - nS;
                        boolean useSelf = isCanopy || (isSnowTop && drop <= 3.5f) || drop <= 2.5f || (selfFlags & VulkanPbrMaterialManager.PBR_FLAG_LAVA) != 0;
                        int sCol = useSelf ? selfCol : cliffRgba;
                        int sSl = useSelf ? selfSlice : cliffMat.slice();
                        int sPh = useSelf ? selfPhys : cliffMat.phys();
                        int sFl = useSelf ? selfFlags : cliffMat.flags();
                        op.appendQuad(x0, topY, z1, 0f, 0f, x1, topY, z1, xLen, 0f, x1, nS, z1, xLen, drop * 0.25f, x0, nS, z1, 0f, drop * 0.25f,
                                0f, 0f, 1f, sCol, selfLight, sSl, sPh, sFl);
                    }
                    // -Z (North)
                    float nN;
                    if (gz > 0) {
                        nN = cellActive[(gz - 1) * subN + gx]
                                ? effTopY[(gz - 1) * subN + gx]
                                : Math.max(baseMinY, topY - seamSkirtDrop);
                    } else if (ctx.isFlat()) {
                        nN = topY;
                    } else {
                        nN = resolveVoxelNeighborBottomY(tileLookup, wcx, wz0 - 1, topY, baseMinY, outerFallbackDrop, true);
                    }
                    if (topY - nN > 0.01f) {
                        float drop = topY - nN;
                        boolean useSelf = isCanopy || (isSnowTop && drop <= 3.5f) || drop <= 2.5f || (selfFlags & VulkanPbrMaterialManager.PBR_FLAG_LAVA) != 0;
                        int sCol = useSelf ? selfCol : cliffRgba;
                        int sSl = useSelf ? selfSlice : cliffMat.slice();
                        int sPh = useSelf ? selfPhys : cliffMat.phys();
                        int sFl = useSelf ? selfFlags : cliffMat.flags();
                        op.appendQuad(x1, topY, z0, 0f, 0f, x0, topY, z0, xLen, 0f, x0, nN, z0, xLen, drop * 0.25f, x1, nN, z0, 0f, drop * 0.25f,
                                0f, 0f, -1f, sCol, selfLight, sSl, sPh, sFl);
                    }
                    // +X (East)
                    float nE;
                    if (gx + 1 < subN) {
                        nE = cellActive[gz * subN + gx + 1]
                                ? effTopY[gz * subN + gx + 1]
                                : Math.max(baseMinY, topY - seamSkirtDrop);
                    } else if (ctx.isFlat()) {
                        nE = topY;
                    } else {
                        nE = resolveVoxelNeighborBottomY(tileLookup, wx1 + 1, wcz, topY, baseMinY, outerFallbackDrop, true);
                    }
                    if (topY - nE > 0.01f) {
                        float drop = topY - nE;
                        boolean useSelf = isCanopy || (isSnowTop && drop <= 3.5f) || drop <= 2.5f || (selfFlags & VulkanPbrMaterialManager.PBR_FLAG_LAVA) != 0;
                        int sCol = useSelf ? selfCol : cliffRgba;
                        int sSl = useSelf ? selfSlice : cliffMat.slice();
                        int sPh = useSelf ? selfPhys : cliffMat.phys();
                        int sFl = useSelf ? selfFlags : cliffMat.flags();
                        op.appendQuad(x1, topY, z1, 0f, 0f, x1, topY, z0, zLen, 0f, x1, nE, z0, zLen, drop * 0.25f, x1, nE, z1, 0f, drop * 0.25f,
                                1f, 0f, 0f, sCol, selfLight, sSl, sPh, sFl);
                    }
                    // -X (West)
                    float nW;
                    if (gx > 0) {
                        nW = cellActive[gz * subN + gx - 1]
                                ? effTopY[gz * subN + gx - 1]
                                : Math.max(baseMinY, topY - seamSkirtDrop);
                    } else if (ctx.isFlat()) {
                        nW = topY;
                    } else {
                        nW = resolveVoxelNeighborBottomY(tileLookup, wx0 - 1, wcz, topY, baseMinY, outerFallbackDrop, true);
                    }
                    if (topY - nW > 0.01f) {
                        float drop = topY - nW;
                        boolean useSelf = isCanopy || (isSnowTop && drop <= 3.5f) || drop <= 2.5f || (selfFlags & VulkanPbrMaterialManager.PBR_FLAG_LAVA) != 0;
                        int sCol = useSelf ? selfCol : cliffRgba;
                        int sSl = useSelf ? selfSlice : cliffMat.slice();
                        int sPh = useSelf ? selfPhys : cliffMat.phys();
                        int sFl = useSelf ? selfFlags : cliffMat.flags();
                        op.appendQuad(x0, topY, z0, 0f, 0f, x0, topY, z1, zLen, 0f, x0, nW, z1, zLen, drop * 0.25f, x0, nW, z0, 0f, drop * 0.25f,
                                -1f, 0f, 0f, sCol, selfLight, sSl, sPh, sFl);
                    }
                }
            }
        }
    }

    private void buildSmoothMeshFromTiles(
            DhWorldSampler.WorldGenContext ctx,
            int originX, int originZ, int textureMode,
            int maskMinCx, int maskMinCz, int[] loadedMaskBits,
            List<LeafTilePair> leafTiles,
            TileSpatialLookup tileLookup,
            int cliffStateId, int cliffRgba, ResolvedMat cliffMat,
            int fullDayLight, int fullLavaLight,
            MeshAccum op, MeshAccum wat, int maxQuadsBudget) {
        float baseMinY = ctx.minY();

        int totalLeafCount = leafTiles.size();
        for (int tileIdx = 0; tileIdx < totalLeafCount; tileIdx++) {
            LeafTilePair pair = leafTiles.get(tileIdx);
            QuadLeaf leaf = pair.leaf();
            DhWorldSampler.DhTile tile = pair.tile();
            if (tile == null || tile.validCells() <= 0) {
                continue;
            }
            int subN = tile.subN();
            int stride = subN + 1;
            int nodeX = leaf.x();
            int nodeZ = leaf.z();
            int nodeSize = leaf.size();
            float step = nodeSize / (float) subN;

            // Adaptive outer-ring budget preservation: NEVER silently `break;` leaving giant empty voids!
            // If remaining quad budget is tight for the remaining outer tiles, stride `cellStep` so 100%
            // of rings all the way out to 10,048m are ALWAYS emitted completely.
            long usedQuads = (long) (op.iCount + wat.iCount) / 6L;
            long remQuads = Math.max(1L, (long) maxQuadsBudget - usedQuads);
            long remTiles = Math.max(1L, totalLeafCount - tileIdx);
            long budgetPerTile = Math.max(1L, remQuads / remTiles);
            int cellStep = 1;
            if (!tile.allFlatUniform()) {
                while (cellStep < subN) {
                    long cellsAtStep = ((long) (subN + cellStep - 1) / cellStep);
                    if (cellsAtStep * cellsAtStep <= budgetPerTile * 2L || (usedQuads < (long) maxQuadsBudget * 7L / 10L && cellStep == 1)) {
                        break;
                    }
                    cellStep <<= 1;
                }
            }
            if (usedQuads >= (long) maxQuadsBudget + 128_000L && cellStep >= subN) {
                cellStep = subN;
            }

            // Fast-path: completely uniform flat tile (Superflat / open ocean) -> 1 single crisp quad!
            if (tile.allFlatUniform() && !leaf.touchesLoadedBorder()) {
                byte cf0 = tile.cellFlags()[0];
                if ((cf0 & DhWorldSampler.FLAG_VALID) == 0) continue;
                float x0 = nodeX - originX;
                float x1 = x0 + nodeSize;
                float z0 = nodeZ - originZ;
                float z1 = z0 + nodeSize;
                float uRep = nodeSize * 0.25f;
                boolean hasWater = (cf0 & DhWorldSampler.FLAG_HAS_WATER) != 0 && !Float.isNaN(tile.cellWaterY()[0]);
                boolean hasLava = (cf0 & DhWorldSampler.FLAG_HAS_LAVA) != 0 && !Float.isNaN(tile.cellWaterY()[0]);
                if (hasWater) {
                    ResolvedMat m = resolveMaterial(tile.cellFluidId()[0], true, false, textureMode);
                    wat.appendQuad(x0, tile.cellWaterY()[0], z0, 0f, 0f, x1, tile.cellWaterY()[0], z0, uRep, 0f,
                            x1, tile.cellWaterY()[0], z1, uRep, uRep, x0, tile.cellWaterY()[0], z1, 0f, uRep,
                            0f, 1f, 0f, DhWorldSampler.argbToPackedRgba8(tile.cellWaterRgba()[0]),
                            fullDayLight, m.slice(), m.phys(), m.flags());
                } else if (hasLava) {
                    ResolvedMat m = resolveMaterial(tile.cellFluidId()[0], false, true, textureMode);
                    op.appendQuad(x0, tile.cellWaterY()[0], z0, 0f, 0f, x1, tile.cellWaterY()[0], z0, uRep, 0f,
                            x1, tile.cellWaterY()[0], z1, uRep, uRep, x0, tile.cellWaterY()[0], z1, 0f, uRep,
                            0f, 1f, 0f, DhWorldSampler.argbToPackedRgba8(tile.cellWaterRgba()[0]),
                            fullLavaLight, m.slice(), m.phys(), m.flags());
                } else {
                    ResolvedMat m = resolveMaterial(tile.cellSolidId()[0], false, false, textureMode);
                    float y = tile.cellTopY()[0];
                    op.appendQuad(x0, y, z0, 0f, 0f, x1, y, z0, uRep, 0f,
                            x1, y, z1, uRep, uRep, x0, y, z1, 0f, uRep,
                            0f, 1f, 0f, DhWorldSampler.argbToPackedRgba8(tile.cellColorRgba()[0]),
                            fullDayLight, m.slice(), m.phys(), m.flags());
                }
                continue;
            }

            // Compute smooth vertex normals from REAL corner heights using Java Vector API SIMD (AVX2+FMA / AVX-512)!
            float[] vNx = new float[stride * stride];
            float[] vNy = new float[stride * stride];
            float[] vNz = new float[stride * stride];
            computeSmoothNormalsSimd(tile.cornerY(), subN, step, vNx, vNy, vNz);

            float seamSkirtDrop = ctx.isFlat() ? 0f : Math.max(12.0f, step * 1.5f);
            float outerFallbackDrop = ctx.isFlat() ? 0f : Math.max(24.0f, Math.min(128.0f, step * 3.0f));
            boolean[] smoothDrawn = new boolean[subN * subN];
            boolean[] smoothSolid = new boolean[subN * subN];
            for (int gz = 0; gz < subN; gz++) {
                int wz0 = nodeZ + (gz * nodeSize) / subN;
                int wz1 = nodeZ + ((gz + 1) * nodeSize) / subN;
                for (int gx = 0; gx < subN; gx++) {
                    int wx0 = nodeX + (gx * nodeSize) / subN;
                    int wx1 = nodeX + ((gx + 1) * nodeSize) / subN;
                    int idx = gz * subN + gx;
                    byte cf = tile.cellFlags()[idx];
                    if ((cf & DhWorldSampler.FLAG_VALID) == 0
                            || shouldSkipSubCellForLoadedChunks(wx0, wz0, wx1, wz1, maskMinCx, maskMinCz, loadedMaskBits)) {
                        continue;
                    }
                    // Always draw valid cells (fallback missing corners to cellTopY below -> ZERO triangle holes!)
                    smoothDrawn[idx] = true;
                    boolean isFluidCell = ((cf & (DhWorldSampler.FLAG_HAS_WATER | DhWorldSampler.FLAG_HAS_LAVA)) != 0)
                            && !Float.isNaN(tile.cellWaterY()[idx]);
                    smoothSolid[idx] = !isFluidCell;
                }
            }
            for (int gz = 0; gz < subN; gz += cellStep) {
                int gzEnd = Math.min(subN, gz + cellStep);
                int wz0 = nodeZ + (gz * nodeSize) / subN;
                int wz1 = nodeZ + (gzEnd * nodeSize) / subN;
                int wcz = (wz0 + wz1) >> 1;
                // Use float sub-block coordinates so subN > nodeSize (e.g. 128x128 on 64x64 macro-chunk)
                // emits non-degenerate 0.5m quads instead of collapsing 75% of cells to zero area.
                float fz0 = (gz * nodeSize) / (float) subN;
                float fz1 = (gzEnd * nodeSize) / (float) subN;
                float z0 = (nodeZ - originZ) + fz0;
                float z1 = (nodeZ - originZ) + fz1;
                float v0 = (nodeZ + fz0) * 0.25f;
                float v1 = (nodeZ + fz1) * 0.25f;
                float vRep = (z1 - z0) * 0.25f;

                for (int gx = 0; gx < subN; gx += cellStep) {
                    int gxEnd = Math.min(subN, gx + cellStep);
                    int wx0 = nodeX + (gx * nodeSize) / subN;
                    int wx1 = nodeX + (gxEnd * nodeSize) / subN;
                    int wcx = (wx0 + wx1) >> 1;
                    int idx = gz * subN + gx;
                    if (!smoothDrawn[idx]) {
                        continue;
                    }
                    byte cf = tile.cellFlags()[idx];
                    int c00 = gz * stride + gx;
                    int c10 = gz * stride + gxEnd;
                    int c01 = gzEnd * stride + gx;
                    int c11 = gzEnd * stride + gxEnd;

                    float fx0 = (gx * nodeSize) / (float) subN;
                    float fx1 = (gxEnd * nodeSize) / (float) subN;
                    float x0 = (nodeX - originX) + fx0;
                    float x1 = (nodeX - originX) + fx1;
                    // Continuous world-space UVs (eliminates per-cell repeating half-tile UV stamping!)
                    float u0 = (nodeX + fx0) * 0.25f;
                    float u1 = (nodeX + fx1) * 0.25f;
                    float uRep = (x1 - x0) * 0.25f;

                    boolean hasWater = (cf & DhWorldSampler.FLAG_HAS_WATER) != 0 && !Float.isNaN(tile.cellWaterY()[idx]);
                    boolean hasLava = (cf & DhWorldSampler.FLAG_HAS_LAVA) != 0 && !Float.isNaN(tile.cellWaterY()[idx]);

                    if (hasWater) {
                        ResolvedMat m = resolveMaterial(tile.cellFluidId()[idx], true, false, textureMode);
                        float wy = tile.cellWaterY()[idx];
                        wat.appendQuad(x0, wy, z0, u0, v0, x1, wy, z0, u1, v0, x1, wy, z1, u1, v1, x0, wy, z1, u0, v1,
                                0f, 1f, 0f, DhWorldSampler.argbToPackedRgba8(tile.cellWaterRgba()[idx]),
                                fullDayLight, m.slice(), m.phys(), m.flags());
                        continue;
                    }
                    if (hasLava) {
                        ResolvedMat m = resolveMaterial(tile.cellFluidId()[idx], false, true, textureMode);
                        float ly = tile.cellWaterY()[idx];
                        op.appendQuad(x0, ly, z0, u0, v0, x1, ly, z0, u1, v0, x1, ly, z1, u1, v1, x0, ly, z1, u0, v1,
                                0f, 1f, 0f, DhWorldSampler.argbToPackedRgba8(tile.cellWaterRgba()[idx]),
                                fullLavaLight, m.slice(), m.phys(), m.flags());
                        continue;
                    }

                    float cellFallbackY = tile.cellTopY()[idx];
                    // Detect REAL village/architectural structures (planks, cobble, bricks, terracotta, hay, logs, wool, doors, glass)
                    // -> render crisp non-voxel flat/stepped roofs & vertical walls in their real colors instead of smoothed gray mounds!
                    int solidStateId = tile.cellSolidId()[idx];
                    boolean isArchBlock = isArchitecturalStateId(solidStateId);
                    float y00 = (tile.cornerValid()[c00] != 0) ? tile.cornerY()[c00] : cellFallbackY;
                    float y10 = (tile.cornerValid()[c10] != 0) ? tile.cornerY()[c10] : cellFallbackY;
                    float y01 = (tile.cornerValid()[c01] != 0) ? tile.cornerY()[c01] : cellFallbackY;
                    float y11 = (tile.cornerValid()[c11] != 0) ? tile.cornerY()[c11] : cellFallbackY;
                    if (isArchBlock) {
                        // Keep crisp flat roofline/wall plateau height -> player can recognize village houses from kilometers away!
                        y00 = cellFallbackY;
                        y10 = cellFallbackY;
                        y01 = cellFallbackY;
                        y11 = cellFallbackY;
                    } else if (!ctx.isFlat()) {
                        // Clamp wild/corrupted corner spikes that cause jagged vertical triangle tears on terrain slopes!
                        float maxDelta = Math.max(8.0f, step * 2.25f);
                        y00 = Math.max(cellFallbackY - maxDelta, Math.min(cellFallbackY + maxDelta, y00));
                        y10 = Math.max(cellFallbackY - maxDelta, Math.min(cellFallbackY + maxDelta, y10));
                        y01 = Math.max(cellFallbackY - maxDelta, Math.min(cellFallbackY + maxDelta, y01));
                        y11 = Math.max(cellFallbackY - maxDelta, Math.min(cellFallbackY + maxDelta, y11));
                    }
                    float avgNy = isArchBlock ? 1.0f : 0.25f * (vNy[c00] + vNy[c10] + vNy[c01] + vNy[c11]);
                    boolean isSnowy = (cf & DhWorldSampler.FLAG_SNOWY) != 0;
                    boolean steepImmune = isArchBlock || (cf & DhWorldSampler.FLAG_STEEP_IMMUNE) != 0;
                    boolean steepCliff = !steepImmune && avgNy < (isSnowy ? 0.50f : 0.68f);

                    ResolvedMat surfaceMat = resolveMaterial(solidStateId, false, false, textureMode);
                    ResolvedMat m = steepCliff ? cliffMat : surfaceMat;
                    int col = steepCliff
                            ? cliffRgba
                            : DhWorldSampler.argbToPackedRgba8(tile.cellColorRgba()[idx]);

                    int baseV = op.vCount;
                    op.ensureVerts(4, 6);
                    float n0x = isArchBlock ? 0f : vNx[c00], n0y = isArchBlock ? 1f : vNy[c00], n0z = isArchBlock ? 0f : vNz[c00];
                    float n1x = isArchBlock ? 0f : vNx[c10], n1y = isArchBlock ? 1f : vNy[c10], n1z = isArchBlock ? 0f : vNz[c10];
                    float n2x = isArchBlock ? 0f : vNx[c11], n2y = isArchBlock ? 1f : vNy[c11], n2z = isArchBlock ? 0f : vNz[c11];
                    float n3x = isArchBlock ? 0f : vNx[c01], n3y = isArchBlock ? 1f : vNy[c01], n3z = isArchBlock ? 0f : vNz[c01];
                    op.putVert(baseV, x0, y00, z0, u0, v0, n0x, n0y, n0z, col, fullDayLight, m.slice(), m.phys(), m.flags());
                    op.putVert(baseV + 1, x1, y10, z0, u1, v0, n1x, n1y, n1z, col, fullDayLight, m.slice(), m.phys(), m.flags());
                    op.putVert(baseV + 2, x1, y11, z1, u1, v1, n2x, n2y, n2z, col, fullDayLight, m.slice(), m.phys(), m.flags());
                    op.putVert(baseV + 3, x0, y01, z1, u0, v1, n3x, n3y, n3z, col, fullDayLight, m.slice(), m.phys(), m.flags());
                    op.idx[op.iCount++] = baseV;
                    op.idx[op.iCount++] = baseV + 3;
                    op.idx[op.iCount++] = baseV + 2;
                    op.idx[op.iCount++] = baseV;
                    op.idx[op.iCount++] = baseV + 2;
                    op.idx[op.iCount++] = baseV + 1;
                    op.vCount += 4;

                    // Emit crisp architectural side walls when a real building sits above surrounding ground!
                    if (isArchBlock && !ctx.isFlat()) {
                        int wallCol = DhWorldSampler.argbToPackedRgba8(0xFFCDB996);
                        if (gz > 0) {
                            float ny = tile.cellTopY()[(gz - 1) * subN + gx];
                            if (cellFallbackY - ny > 0.75f) {
                                op.appendQuad(x1, cellFallbackY, z0, 0f, 0f, x0, cellFallbackY, z0, uRep, 0f,
                                        x0, ny, z0, uRep, (cellFallbackY - ny) * 0.25f, x1, ny, z0, 0f, (cellFallbackY - ny) * 0.25f,
                                        0f, 0f, -1f, wallCol, fullDayLight, surfaceMat.slice(), surfaceMat.phys(), surfaceMat.flags());
                            }
                        }
                        if (gz + 1 < subN) {
                            float ny = tile.cellTopY()[(gz + 1) * subN + gx];
                            if (cellFallbackY - ny > 0.75f) {
                                op.appendQuad(x0, cellFallbackY, z1, 0f, 0f, x1, cellFallbackY, z1, uRep, 0f,
                                        x1, ny, z1, uRep, (cellFallbackY - ny) * 0.25f, x0, ny, z1, 0f, (cellFallbackY - ny) * 0.25f,
                                        0f, 0f, 1f, wallCol, fullDayLight, surfaceMat.slice(), surfaceMat.phys(), surfaceMat.flags());
                            }
                        }
                        if (gx > 0) {
                            float ny = tile.cellTopY()[gz * subN + gx - 1];
                            if (cellFallbackY - ny > 0.75f) {
                                op.appendQuad(x0, cellFallbackY, z0, 0f, 0f, x0, cellFallbackY, z1, vRep, 0f,
                                        x0, ny, z1, vRep, (cellFallbackY - ny) * 0.25f, x0, ny, z0, 0f, (cellFallbackY - ny) * 0.25f,
                                        -1f, 0f, 0f, wallCol, fullDayLight, surfaceMat.slice(), surfaceMat.phys(), surfaceMat.flags());
                            }
                        }
                        if (gx + 1 < subN) {
                            float ny = tile.cellTopY()[gz * subN + gx + 1];
                            if (cellFallbackY - ny > 0.75f) {
                                op.appendQuad(x1, cellFallbackY, z1, 0f, 0f, x1, cellFallbackY, z0, vRep, 0f,
                                        x1, ny, z0, vRep, (cellFallbackY - ny) * 0.25f, x1, ny, z1, 0f, (cellFallbackY - ny) * 0.25f,
                                        1f, 0f, 0f, wallCol, fullDayLight, surfaceMat.slice(), surfaceMat.phys(), surfaceMat.flags());
                            }
                        }
                    }

                    // Non-voxel smooth-shaded organic LOD-scaled trees with alpha-cutout foliage on real terrain!
                    if (cellStep == 1 && !isArchBlock && !ctx.isFlat() && !ctx.isNether() && !ctx.isEnd() && !steepCliff && avgNy > 0.72f
                            && (op.iCount / 6) < (maxQuadsBudget - 128)) {
                        int canopyH = tile.cellCanopy()[idx] & 0xFF;
                        int cellHash = DhWorldSampler.hashXZ(wcx, wcz);
                        int treeDensityMask = (step <= 2.5f) ? 7 : ((step <= 5.0f) ? 3 : 1);
                        if (canopyH >= 3 && nodeSize <= 256 && (cellHash & treeDensityMask) == 0) {
                            float groundY = 0.25f * (y00 + y10 + y01 + y11);
                            float jitterX = (((cellHash >>> 4) & 7) - 3.5f) * (step * 0.08f);
                            float jitterZ = (((cellHash >>> 8) & 7) - 3.5f) * (step * 0.08f);
                            float cxTree = 0.5f * (x0 + x1) + jitterX;
                            float czTree = 0.5f * (z0 + z1) + jitterZ;
                            float crownRadius = Math.max(1.8f, Math.min(Math.max(3.8f, step * 0.75f), 2.3f + (canopyH * 0.30f)));
                            float crownHeight = Math.max(3.2f, canopyH * 1.18f);
                            float trunkTop = groundY + Math.max(1.4f, crownHeight * 0.32f);
                            int gShift = Math.max(0x42, Math.min(0x6E, 0x56 + ((cellHash & 0x1F) - 16)));
                            int leafTint = DhWorldSampler.argbToPackedRgba8(0xFF2E0024 | (gShift << 8));
                            int trunkTint = DhWorldSampler.argbToPackedRgba8(0xFF5A3E28);
                            appendSmoothTreeSilhouette(op, cxTree, groundY, czTree, trunkTop, crownRadius, crownHeight,
                                    leafTint, trunkTint, fullDayLight, surfaceMat.slice(), surfaceMat.phys(), surfaceMat.flags(),
                                    this.lodLevels, this.lodResolutionScale, step);
                        }
                    }

                    // Watertight downward skirts on ALL exposed edges (outer leaf borders, interior loaded-chunk seams,
                    // sunken water/lava pit banks, and End void rims -> ZERO pit/bank triangle holes!)
                    if (!ctx.isFlat()) {
                        if (gz == 0 || !smoothSolid[(gz - 1) * subN + gx]) {
                            float topEdge = Math.max(y00, y10);
                            float bot = (gz == 0)
                                    ? Math.min(Math.min(y00, y10) - 2.0f, resolveVoxelNeighborBottomY(tileLookup, wcx, wz0 - 1, topEdge, baseMinY, outerFallbackDrop, false))
                                    : (smoothDrawn[(gz - 1) * subN + gx]
                                    ? Math.min(Math.min(y00, y10), tile.cellWaterY()[(gz - 1) * subN + gx] - 1.0f)
                                    : Math.max(baseMinY, Math.min(y00, y10) - seamSkirtDrop));
                            bot = Math.max(baseMinY, bot);
                            float d = Math.max(0f, topEdge - bot);
                            if (d > 0.25f) {
                                op.appendQuad(x1, y10, z0, 0f, 0f, x0, y00, z0, uRep, 0f,
                                        x0, bot, z0, uRep, d * 0.25f, x1, bot, z0, 0f, d * 0.25f,
                                        0f, 0f, -1f, cliffRgba, fullDayLight, cliffMat.slice(), cliffMat.phys(), cliffMat.flags());
                            }
                        }
                        if (gz == subN - 1 || !smoothSolid[(gz + 1) * subN + gx]) {
                            float topEdge = Math.max(y01, y11);
                            float bot = (gz == subN - 1)
                                    ? Math.min(Math.min(y01, y11) - 2.0f, resolveVoxelNeighborBottomY(tileLookup, wcx, wz1 + 1, topEdge, baseMinY, outerFallbackDrop, false))
                                    : (smoothDrawn[(gz + 1) * subN + gx]
                                    ? Math.min(Math.min(y01, y11), tile.cellWaterY()[(gz + 1) * subN + gx] - 1.0f)
                                    : Math.max(baseMinY, Math.min(y01, y11) - seamSkirtDrop));
                            bot = Math.max(baseMinY, bot);
                            float d = Math.max(0f, topEdge - bot);
                            if (d > 0.25f) {
                                op.appendQuad(x0, y01, z1, 0f, 0f, x1, y11, z1, uRep, 0f,
                                        x1, bot, z1, uRep, d * 0.25f, x0, bot, z1, 0f, d * 0.25f,
                                        0f, 0f, 1f, cliffRgba, fullDayLight, cliffMat.slice(), cliffMat.phys(), cliffMat.flags());
                            }
                        }
                        if (gx == 0 || !smoothSolid[gz * subN + gx - 1]) {
                            float topEdge = Math.max(y00, y01);
                            float bot = (gx == 0)
                                    ? Math.min(Math.min(y00, y01) - 2.0f, resolveVoxelNeighborBottomY(tileLookup, wx0 - 1, wcz, topEdge, baseMinY, outerFallbackDrop, false))
                                    : (smoothDrawn[gz * subN + gx - 1]
                                    ? Math.min(Math.min(y00, y01), tile.cellWaterY()[gz * subN + gx - 1] - 1.0f)
                                    : Math.max(baseMinY, Math.min(y00, y01) - seamSkirtDrop));
                            bot = Math.max(baseMinY, bot);
                            float d = Math.max(0f, topEdge - bot);
                            if (d > 0.25f) {
                                op.appendQuad(x0, y00, z0, 0f, 0f, x0, y01, z1, vRep, 0f,
                                        x0, bot, z1, vRep, d * 0.25f, x0, bot, z0, 0f, d * 0.25f,
                                        -1f, 0f, 0f, cliffRgba, fullDayLight, cliffMat.slice(), cliffMat.phys(), cliffMat.flags());
                            }
                        }
                        if (gx == subN - 1 || !smoothSolid[gz * subN + gx + 1]) {
                            float topEdge = Math.max(y10, y11);
                            float bot = (gx == subN - 1)
                                    ? Math.min(Math.min(y10, y11) - 2.0f, resolveVoxelNeighborBottomY(tileLookup, wx1 + 1, wcz, topEdge, baseMinY, outerFallbackDrop, false))
                                    : (smoothDrawn[gz * subN + gx + 1]
                                    ? Math.min(Math.min(y10, y11), tile.cellWaterY()[gz * subN + gx + 1] - 1.0f)
                                    : Math.max(baseMinY, Math.min(y10, y11) - seamSkirtDrop));
                            bot = Math.max(baseMinY, bot);
                            float d = Math.max(0f, topEdge - bot);
                            if (d > 0.25f) {
                                op.appendQuad(x1, y11, z1, 0f, 0f, x1, y10, z0, vRep, 0f,
                                        x1, bot, z0, vRep, d * 0.25f, x1, bot, z1, 0f, d * 0.25f,
                                        1f, 0f, 0f, cliffRgba, fullDayLight, cliffMat.slice(), cliffMat.phys(), cliffMat.flags());
                            }
                        }
                    }
                }
            }
        }
    }

    private int[] packRealGpuOverviewSamples(
            DhWorldSampler.WorldGenContext ctx,
            int gpuOriginX, int gpuOriginZ, int gpuCellSize,
            TileSpatialLookup tileLookup) {
        // Fill 64x64 overview SSBO strictly from REAL sampled world tiles (ZERO fake FBM, minimal extra ChunkGenerator calls!)
        int[] buf = new int[GPU_GRID_SIDE * GPU_GRID_SIDE * 4];
        DhWorldSampler.ColumnSample cs = new DhWorldSampler.ColumnSample();
        for (int gz = 0; gz < GPU_GRID_SIDE; gz++) {
            int wz = gpuOriginZ + gz * gpuCellSize + (gpuCellSize >> 1);
            for (int gx = 0; gx < GPU_GRID_SIDE; gx++) {
                int wx = gpuOriginX + gx * gpuCellSize + (gpuCellSize >> 1);
                int off = (gz * GPU_GRID_SIDE + gx) * 4;
                if (tileLookup != null && tileLookup.tryPackOverviewSample(wx, wz, gpuCellSize, buf, off)) {
                    continue;
                }
                worldSampler.sampleColumn(ctx, wx, wz, cs);
                if (!cs.valid) {
                    continue;
                }
                float surfY = cs.hasFluid ? cs.fluidY : cs.solidY;
                int matTag = (cs.flags & DhWorldSampler.FLAG_HAS_WATER) != 0 ? 0
                        : ((cs.flags & DhWorldSampler.FLAG_HAS_LAVA) != 0 ? 5
                        : ((cs.flags & DhWorldSampler.FLAG_SNOWY) != 0 ? 4 : 1));
                int rgba = DhWorldSampler.argbToPackedRgba8(cs.hasFluid ? cs.waterColorRgba : cs.topColorRgba);
                int floorI16 = Math.max(-2048, Math.min(2048, (int) Math.floor(cs.solidY)));
                buf[off] = Float.floatToRawIntBits(surfY);
                buf[off + 1] = rgba;
                buf[off + 2] = (matTag & 0xFF) | ((cs.flags & 0xFF) << 8) | ((floorI16 & 0xFFFF) << 16);
                buf[off + 3] = (cs.canopy & 0xFF) | ((gpuCellSize & 0xFFFF) << 8);
            }
        }
        return buf;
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
        if (mappedMasks[slot].equals(MemorySegment.NULL)
                || mappedRealSamples[slot].equals(MemorySegment.NULL)
                || descSets[slot].equals(MemorySegment.NULL)) {
            return false;
        }
        pendingGpuJob = null;

        // Upload exact 80x80 loaded 16x16 chunk bitmask
        MemorySegment mMask = mappedMasks[slot];
        mMask.set(ValueLayout.JAVA_INT, 0L, job.maskMinChunkX());
        mMask.set(ValueLayout.JAVA_INT, 4L, job.maskMinChunkZ());
        mMask.set(ValueLayout.JAVA_INT, 8L, LOADED_MASK_SIDE_CHUNKS);
        mMask.set(ValueLayout.JAVA_INT, 12L, (job.textureMode() & 1) | ((job.geometryMode() & 1) << 1));
        MemorySegment.copy(job.loadedMaskBits(), 0, mMask, ValueLayout.JAVA_INT, 16L, LOADED_MASK_WORDS);

        // Upload REAL sampled heights/colors/mats/flags/canopy (Binding 2 — ZERO fake FBM!)
        MemorySegment.copy(job.realSamples(), 0, mappedRealSamples[slot], ValueLayout.JAVA_INT, 0L, job.realSamples().length);

        Vulkan.vkCmdBindPipeline(cmd, 1 /* COMPUTE */, computePipeline);
        MemorySegment pSet = arena.allocateFrom(ValueLayout.JAVA_LONG, descSets[slot].address());
        Vulkan.vkCmdBindDescriptorSets(cmd, 1, pipeLayout, 0, 1, pSet, 0, MemorySegment.NULL);

        MemorySegment pushBuf = arena.allocate(64, 4);
        ByteBuffer bb = pushBuf.asByteBuffer().order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(job.gpuOriginX()).putInt(job.gpuOriginZ()).putInt(job.gpuCellSize()).putInt(GPU_GRID_SIDE);
        bb.putInt((int) job.seed()).putInt((int) (job.seed() >>> 32)).putInt(job.seaLevel()).putInt(job.dimFlags() | 4 /* hasRealSamples */);
        bb.putFloat(job.camX()).putFloat(job.camZ()).putFloat((float) job.minBuildY()).putFloat((float) job.distBlocks());
        bb.putInt(job.lodLevels()).putInt(job.transitionThreshold()).putInt(job.textureMode()).putInt(job.geometryMode());

        Vulkan.vkCmdPushConstants(cmd, pipeLayout, 0x00000020, 0, 64, pushBuf);
        int groups = (GPU_GRID_SIDE + 7) / 8;
        Vulkan.vkCmdDispatch(cmd, groups, groups, 1);

        MemorySegment barrier = VkMemoryBarrier.allocate(arena);
        VkMemoryBarrier.sType(barrier, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
        VkMemoryBarrier.pNext(barrier, MemorySegment.NULL);
        VkMemoryBarrier.srcAccessMask(barrier, 0x00000040 /* SHADER_WRITE */);
        VkMemoryBarrier.dstAccessMask(barrier, 0x00004000 /* HOST_READ */);
        Vulkan.vkCmdPipelineBarrier(cmd, 0x00000800 /* COMPUTE_SHADER */, 0x00004000 /* HOST */,
                0, 1, barrier, 0, MemorySegment.NULL, 0, MemorySegment.NULL);

        inFlightGpuReadback = new InFlightGpuReadback(slot, Long.MAX_VALUE, true);
        return true;
    }

    // -------------------------------------------------------------------------
    // Per-Frame Render Thread Update & Non-Blocking Async Scheduling
    // -------------------------------------------------------------------------

    public void markGpuComputeSubmitted(int frameSlot, long completionTarget, boolean usesComputeTimeline) {
        InFlightGpuReadback cur = inFlightGpuReadback;
        if (cur != null && cur.slot() == Math.floorMod(frameSlot, GPU_SLOTS)) {
            inFlightGpuReadback = new InFlightGpuReadback(cur.slot(), completionTarget, usesComputeTimeline);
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
        updateAndRegister(level, camX, camZ, loadedRadiusBlocks, tlas, blocksAtlasId, frameSyncId, null);
    }

    public synchronized void updateAndRegister(
            Level level,
            double camX,
            double camZ,
            int loadedRadiusBlocks,
            VulkanTLAS tlas,
            int blocksAtlasId,
            long frameSyncId,
            Set<Long> registeredChunkColumns) {
        if (!enabled || level == null || tlas == null) {
            return;
        }
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized()) {
            return;
        }
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long tDh = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TERRAIN_DH, "DH::UpdateAndRegister");
        try {
            updateAndRegisterInternal(level, camX, camZ, loadedRadiusBlocks, tlas, blocksAtlasId, frameSyncId, registeredChunkColumns, ctx);
        } finally {
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TERRAIN_DH, tDh, "DH::UpdateAndRegister");
        }
    }

    private void updateAndRegisterInternal(
            Level level,
            double camX,
            double camZ,
            int loadedRadiusBlocks,
            VulkanTLAS tlas,
            int blocksAtlasId,
            long frameSyncId,
            Set<Long> registeredChunkColumns,
            VulkanContext ctx) {

        // 1. Promote any staged double-buffered DH BLAS swap once all its BLAS strips finish building,
        //    then advance 1 strip per frame of any newly completed off-thread DH mesh (ZERO Render-Thread freeze!).
        tryPromotePendingDhSwap();
        DhMeshCpuData readyMesh = completedMeshUpload.getAndSet(null);
        if (readyMesh != null) {
            beginStagedMeshUpload(readyMesh);
        }
        stepStagedMeshUpload(ctx);
        tryPromotePendingDhSwap();

        // 2. Non-blocking poll for completed Queue 2 Async Compute pass
        InFlightGpuReadback rb = inFlightGpuReadback;
        if (rb != null && rb.completionTarget() != Long.MAX_VALUE) {
            boolean done = rb.usesComputeTimeline()
                    ? ctx.isComputeTimelineCompleted(rb.completionTarget())
                    : (ctx.getSubmittedFrameCounter() >= rb.completionTarget() + 2L);
            if (done) {
                inFlightGpuReadback = null;
            }
        }

        // 3. Dispatch any GPU compute summary payload prepared by background worker
        PendingGpuPayload gpuPayload = readyGpuPayload.getAndSet(null);
        if (gpuPayload != null && pendingGpuJob == null && inFlightGpuReadback == null && ensureGpuPipeline(ctx)) {
            pendingGpuJob = new PendingGpuJob(
                    gpuPayload.gpuOriginX(), gpuPayload.gpuOriginZ(), gpuPayload.gpuCellSize(),
                    gpuPayload.seed(), gpuPayload.seaLevel(), gpuPayload.dimFlags(), gpuPayload.minBuildY(),
                    gpuPayload.camX(), gpuPayload.camZ(), gpuPayload.distBlocks(),
                    gpuPayload.lodLevels(), gpuPayload.transitionThreshold(),
                    gpuPayload.textureMode(), gpuPayload.geometryMode(),
                    gpuPayload.maskMinChunkX(), gpuPayload.maskMinChunkZ(),
                    gpuPayload.loadedMaskBits(), gpuPayload.realSamples());
        }

        // 4. Capture immutable real-world WorldGenContext (zero worldgen cost on Render Thread!)
        DhWorldSampler.WorldGenContext wCtx = worldSampler.captureContext(level);
        if (wCtx == null) {
            return;
        }
        if (!wCtx.dimensionKey().equals(lastDimKey) || wCtx.seed() != lastSeed) {
            releaseLodBlases();
            matCache.clear();
            hasMoreProgressiveTiles = false;
            lastUploadedTileCount = 0;
            lastUploadedOpVerts = 0;
            lastUploadedOpIndices = 0;
            discardStagedUpload();
            lastDimKey = wCtx.dimensionKey();
            lastSeed = wCtx.seed();
            lastCaptureDimKey = wCtx.dimensionKey();
            lastCenterSnapX = Integer.MIN_VALUE;
        }

        // 5. Incrementally capture loaded chunks near camera (1:1 exact Tier A + live modded biome learning!)
        captureLoadedChunksIncremental(level, (int) Math.floor(camX) >> 4, (int) Math.floor(camZ) >> 4, 8);

        // 6. Build exact 80x80 rendered-chunk occupancy bitmask from ACTUALLY GPU-RESIDENT chunk columns!
        //    Previously unioning level.getChunkSource().hasChunk() cut giant void holes around unmeshed chunks
        //    that the client had received over the network but had NOT yet uploaded to the GPU!
        //    Fallback to hasChunk() ONLY before the first chunk column finishes GPU upload.
        int camChunkX = ((int) Math.floor(camX)) >> 4;
        int camChunkZ = ((int) Math.floor(camZ)) >> 4;
        int maskMinChunkX = camChunkX - (LOADED_MASK_SIDE_CHUNKS / 2);
        int maskMinChunkZ = camChunkZ - (LOADED_MASK_SIDE_CHUNKS / 2);
        int[] loadedMaskBits = new int[LOADED_MASK_WORDS];
        int registeredInMask = 0;
        if (registeredChunkColumns != null && !registeredChunkColumns.isEmpty()) {
            for (Long colKey : registeredChunkColumns) {
                if (colKey == null) continue;
                int rx = ((int) (colKey >>> 32)) - maskMinChunkX;
                int rz = ((int) colKey.longValue()) - maskMinChunkZ;
                if (rx >= 0 && rz >= 0 && rx < LOADED_MASK_SIDE_CHUNKS && rz < LOADED_MASK_SIDE_CHUNKS) {
                    int bitIdx = rz * LOADED_MASK_SIDE_CHUNKS + rx;
                    loadedMaskBits[bitIdx >>> 5] |= (1 << (bitIdx & 31));
                    registeredInMask++;
                }
            }
        }
        if (registeredInMask == 0) {
            var chunkSrc = level.getChunkSource();
            for (int rz = 0; rz < LOADED_MASK_SIDE_CHUNKS; rz++) {
                int cz = maskMinChunkZ + rz;
                int rowBase = rz * LOADED_MASK_SIDE_CHUNKS;
                for (int rx = 0; rx < LOADED_MASK_SIDE_CHUNKS; rx++) {
                    int cx = maskMinChunkX + rx;
                    if (chunkSrc.hasChunk(cx, cz)) {
                        int bitIdx = rowBase + rx;
                        loadedMaskBits[bitIdx >>> 5] |= (1 << (bitIdx & 31));
                    }
                }
            }
        }
        int maskHash = Arrays.hashCode(loadedMaskBits) ^ (maskMinChunkX * 31) ^ (maskMinChunkZ * 131);

        int effDistBlocks = Math.max(
                Math.max(MIN_DH_DISTANCE_BLOCKS, loadedRadiusBlocks + DH_MACRO_CHUNK_BLOCKS),
                Math.min(MAX_DH_DISTANCE_BLOCKS, distanceBlocks));
        int centerSnapX = ((int) Math.floor(camX / DH_MACRO_CHUNK_BLOCKS)) * DH_MACRO_CHUNK_BLOCKS;
        int centerSnapZ = ((int) Math.floor(camZ / DH_MACRO_CHUNK_BLOCKS)) * DH_MACRO_CHUNK_BLOCKS;

        boolean offloadToCpu = (lodDevice == 0)
                || HybridWorkloadScheduler.getInstance().shouldOffloadDhToCpu();
        int effectiveDeviceMode = offloadToCpu ? 0 : 1;

        boolean hardConfigChanged = (centerSnapX != lastCenterSnapX || centerSnapZ != lastCenterSnapZ
                || effectiveDeviceMode != lastDeviceMode
                || effDistBlocks != lastDistanceBlocks
                || lodLevels != lastLodLevels
                || lodResolutionScale != lastResolutionScale
                || lodGenAlgorithm != lastGenAlgorithm
                || lodTransitionThreshold != lastTransitionThreshold
                || lodTextureMode != lastTextureMode
                || lodGeometryMode != lastGeometryMode);

        // Debounce loaded-chunk mask rebuilds so 1-chunk border oscillation can NEVER trigger
        // continuous 2.85M-vertex full-horizon rebuilds twice per second (A<->B ping-pong sawtooth)!
        boolean maskRebuildDue = false;
        if (!hardConfigChanged && !hasMoreProgressiveTiles && maskHash != lastMaskHash) {
            if (!hasLastBuiltMask) {
                maskRebuildDue = true;
            } else if (!Arrays.equals(loadedMaskBits, lastBuiltMaskBits)
                    && !Arrays.equals(loadedMaskBits, prevBuiltMaskBits)) {
                int changedBits = 0;
                for (int i = 0; i < LOADED_MASK_WORDS; i++) {
                    changedBits += Integer.bitCount(loadedMaskBits[i] ^ lastBuiltMaskBits[i]);
                }
                long elapsedNs = System.nanoTime() - lastMaskRebuildNs;
                maskRebuildDue = (changedBits >= 16 && elapsedNs >= 2_500_000_000L)
                        || (changedBits > 0 && elapsedNs >= 6_000_000_000L);
            }
        }
        boolean configChanged = hardConfigChanged || maskRebuildDue;

        boolean shouldStepProgressive = hasMoreProgressiveTiles && (--progressiveTickCooldown <= 0);
        if ((configChanged || shouldStepProgressive) && !buildInFlight.get()) {
            lastCenterSnapX = centerSnapX;
            lastCenterSnapZ = centerSnapZ;
            if (hasLastBuiltMask) {
                System.arraycopy(lastBuiltMaskBits, 0, prevBuiltMaskBits, 0, LOADED_MASK_WORDS);
            }
            System.arraycopy(loadedMaskBits, 0, lastBuiltMaskBits, 0, LOADED_MASK_WORDS);
            hasLastBuiltMask = true;
            lastMaskRebuildNs = System.nanoTime();
            lastMaskHash = maskHash;
            lastDeviceMode = effectiveDeviceMode;
            lastDistanceBlocks = effDistBlocks;
            lastLodLevels = lodLevels;
            lastResolutionScale = lodResolutionScale;
            lastGenAlgorithm = lodGenAlgorithm;
            lastTransitionThreshold = lodTransitionThreshold;
            lastTextureMode = lodTextureMode;
            lastGeometryMode = lodGeometryMode;
            progressiveTickCooldown = 0; // Continuous smooth streaming (no idle sawtooth valleys!)

            final int fSnapX = centerSnapX, fSnapZ = centerSnapZ;
            final int fDist = effDistBlocks, fLevels = lodLevels, fResScale = lodResolutionScale, fThresh = lodTransitionThreshold;
            final int fGenAlgo = lodGenAlgorithm;
            final int fTexMode = lodTextureMode, fGeomMode = lodGeometryMode;
            final int fDevMode = effectiveDeviceMode;
            final int fMaskX = maskMinChunkX, fMaskZ = maskMinChunkZ;
            final float fCamX = (float) camX, fCamZ = (float) camZ;
            final int fDimFlags = (wCtx.isNether() ? 1 : 0) | (wCtx.isEnd() ? 2 : 0);

            buildInFlight.set(true);
            resolveDhExecutor().execute(() -> {
                try {
                    List<QuadLeaf> leaves = buildQuadtreeLeaves(
                            fSnapX, fSnapZ, fDist, fLevels, fThresh, fMaskX, fMaskZ, loadedMaskBits, fResScale);

                    long deadline = System.nanoTime() + PROGRESSIVE_SAMPLE_BUDGET_NANOS;
                    boolean incomplete = false;
                    List<LeafTilePair> readyPairs = new ArrayList<>(leaves.size());
                    List<QuadLeaf> uncachedLeaves = new ArrayList<>(Math.min(leaves.size(), 128));

                    for (QuadLeaf leaf : leaves) {
                        DhWorldSampler.DhTile tile = worldSampler.getFreshCachedTile(
                                wCtx, leaf.x(), leaf.z(), leaf.size(), leaf.subN());
                        if (tile != null) {
                            if (tile.validCells() > 0) {
                                readyPairs.add(new LeafTilePair(leaf, tile));
                            }
                        } else {
                            uncachedLeaves.add(leaf);
                        }
                    }

                    if (!uncachedLeaves.isEmpty()) {
                        // Continuous small TBB streaming batch (48 leaves / ~36ms) keeps CPU load smooth & flat!
                        int batchCap = wCtx.isFlat() ? uncachedLeaves.size() : Math.min(uncachedLeaves.size(), PROGRESSIVE_MAX_NEW_TILES_PER_PASS);
                        if (batchCap < uncachedLeaves.size()) {
                            incomplete = true;
                        }
                        DhWorldSampler.DhTile[] sampledBatch = new DhWorldSampler.DhTile[batchCap];
                        if (fGenAlgo == 1) {
                            // Sequential / SIMD-lane-capped mode: avoids saturating all CPU cores when DH runs on CPU,
                            // processing batches smoothly in lane-width chunks for zero stutter & crisp interactivity.
                            int simdLaneChunk = Math.max(1, FLOAT_SPECIES.length());
                            int seqCap = Math.min(batchCap, Math.max(32, simdLaneChunk * 8));
                            for (int i = 0; i < seqCap; i++) {
                                if (!wCtx.isFlat() && i >= simdLaneChunk && System.nanoTime() > deadline) {
                                    break;
                                }
                                QuadLeaf leaf = uncachedLeaves.get(i);
                                sampledBatch[i] = worldSampler.sampleOrGetTile(wCtx, leaf.x(), leaf.z(), leaf.size(), leaf.subN());
                            }
                            if (seqCap < batchCap) {
                                incomplete = true;
                            }
                        } else {
                            net.chiretallyn.jing_zero.threading.TbbParallel.parallelFor(0, batchCap, idx -> {
                                int i = (int) idx;
                                if (!wCtx.isFlat() && i >= 12 && System.nanoTime() > deadline) {
                                    return;
                                }
                                QuadLeaf leaf = uncachedLeaves.get(i);
                                sampledBatch[i] = worldSampler.sampleOrGetTile(wCtx, leaf.x(), leaf.z(), leaf.size(), leaf.subN());
                            });
                        }
                        for (int i = 0; i < batchCap; i++) {
                            DhWorldSampler.DhTile t = sampledBatch[i];
                            if (t == null) {
                                incomplete = true;
                            } else if (t.validCells() > 0) {
                                readyPairs.add(new LeafTilePair(uncachedLeaves.get(i), t));
                            }
                        }
                    }

                    hasMoreProgressiveTiles = incomplete;
                    TileSpatialLookup tileLookup = TileSpatialLookup.build(readyPairs);

                    if ((fDevMode == 1 || fDevMode == 2) && !wCtx.isVoidFlat() && (configChanged || !incomplete)) {
                        int gpuCell = Math.max(16, ((fDist * 2 + GPU_GRID_SIDE - 1) / GPU_GRID_SIDE + 15) & ~15);
                        int gpuHalf = (GPU_GRID_SIDE * gpuCell) / 2;
                        int gpuOrigX = fSnapX - gpuHalf;
                        int gpuOrigZ = fSnapZ - gpuHalf;
                        int[] realSamples = packRealGpuOverviewSamples(wCtx, gpuOrigX, gpuOrigZ, gpuCell, tileLookup);
                        boolean ranOnIgpu = false;
                        if (fDevMode == 2) {
                            long cellBytes = (long) GPU_GRID_SIDE * GPU_GRID_SIDE * 16L;
                            var igpu = net.chiretallyn.jing_zero.vulkan.VulkanSecondaryIgpuCompute.getInstance();
                            if (igpu.ensureInitialized(cellBytes, LOADED_MASK_BUFFER_BYTES)) {
                                ranOnIgpu = igpu.dispatchDhLodCompute(
                                        fMaskX, fMaskZ, LOADED_MASK_SIDE_CHUNKS,
                                        (fTexMode & 1) | ((fGeomMode & 1) << 1), loadedMaskBits,
                                        realSamples,
                                        gpuOrigX, gpuOrigZ, gpuCell, GPU_GRID_SIDE,
                                        wCtx.seed(), wCtx.seaLevel(), fDimFlags,
                                        fCamX, fCamZ, (float) wCtx.minY(), (float) fDist,
                                        fLevels, fThresh, fTexMode, fGeomMode);
                            }
                        }
                        if (!ranOnIgpu) {
                            readyGpuPayload.set(new PendingGpuPayload(
                                    gpuOrigX, gpuOrigZ, gpuCell, wCtx.seed(), wCtx.seaLevel(), fDimFlags,
                                    wCtx.minY(), fCamX, fCamZ, fDist, fLevels, fThresh, fTexMode, fGeomMode,
                                    fMaskX, fMaskZ, loadedMaskBits, realSamples));
                        }
                    }

                    // Upload full horizon immediately once complete, OR whenever progressive sampling adds >= 24 new tiles
                    // (never shrinks an already-resident horizon, and never stalls forever on the first 8-tile stub!).
                    boolean residentExists = (this.opaqueLodMeshlets != null);
                    if (!residentExists) {
                        for (int s = 0; s < DH_BVH_STRIP_COUNT; s++) {
                            if (this.opaqueLodBlas[s] != null) {
                                residentExists = true;
                                break;
                            }
                        }
                    }
                    int tileCountNow = readyPairs.size();
                    // Smooth exponential progressive ramp: rapid visible updates early (+48 -> +128 -> +256)
                    // so the horizon expands visibly every 2-4s instead of waiting silently for 384 tiles!
                    int growthStep = (this.lastUploadedTileCount < 192) ? 48
                            : ((this.lastUploadedTileCount < 640) ? 128 : 256);
                    boolean meaningfulGrowth = (!residentExists && tileCountNow > 0)
                            || (tileCountNow >= this.lastUploadedTileCount + growthStep);
                    if ((!incomplete || meaningfulGrowth) && tileCountNow > 0) {
                        DhMeshCpuData built = buildMeshFromTiles(
                                wCtx, fSnapX, fSnapZ, fTexMode, fGeomMode,
                                fMaskX, fMaskZ, loadedMaskBits, readyPairs, tileLookup);
                        this.lastUploadedTileCount = incomplete ? tileCountNow : 0;
                        // Skip redundant identical uploads when MAX_TOTAL_QUADS is already saturated during progressive scans!
                        boolean unchangedSaturated = incomplete && residentExists && !hardConfigChanged
                                && built.opV() == this.lastUploadedOpVerts && built.opI() == this.lastUploadedOpIndices;
                        if (!unchangedSaturated) {
                            this.lastUploadedOpVerts = built.opV();
                            this.lastUploadedOpIndices = built.opI();
                            DhMeshCpuData discarded = completedMeshUpload.getAndSet(built);
                            if (discarded != null && discarded.opaqueMeshlets() != null) {
                                try {
                                    discarded.opaqueMeshlets().close();
                                } catch (Throwable ignored) {
                                }
                            }
                        } else if (built.opaqueMeshlets() != null) {
                            try {
                                built.opaqueMeshlets().close();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                } catch (Throwable t) {
                    LOGGER.warn("[DistantHorizonsEngine] Async DH build warning: {}", t.getMessage());
                } finally {
                    buildInFlight.set(false);
                }
            });
        }

        // 7. Register currently resident opaque & water DH geometry:
        //    - When rasterShadingOnly is ON and Hybrid Meshlet G-Buffer is active: rasterize DH opaque meshlets
        //      directly on hardware Mesh Shaders (w=2.0) and SKIP adding DH opaque BLAS to HWRT TLAS (saves huge BVH traversal!).
        //    - When rasterShadingOnly is OFF (or Mesh Shaders unavailable): register opaqueLodBlas into HWRT TLAS.
        var gPipe = net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance();
        boolean dhQueuedOnRaster = false;
        if (rasterShadingOnly && opaqueLodMeshlets != null && gPipe.isHybridMeshletGbufferPipelineReady()) {
            float camY = 64.0f;
            try {
                var mc = net.minecraft.client.Minecraft.getInstance();
                if (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null) {
                    camY = (float) mc.gameRenderer.getMainCamera().getPosition().y;
                }
            } catch (Throwable ignored) {
            }
            int added = gPipe.queueCachedChunkMeshlets(
                    opaqueLodMeshlets, null, blocksAtlasId,
                    builtOriginX - (float) camX, -camY, builtOriginZ - (float) camZ, true);
            dhQueuedOnRaster = (added > 0);
            if (!dhQueuedOnRaster) {
                LOGGER.warn("[DistantHorizonsEngine] DH meshlet queue returned 0 (meshlets={}, verts={}, prims={}); falling back to BLAS if available.",
                        opaqueLodMeshlets.meshletCount, opaqueLodMeshlets.vertCount, opaqueLodMeshlets.primCount);
            }
        }
        if (!dhQueuedOnRaster) {
            int dhOpFlags = net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.PBR_FLAG_DH_INSTANCE
                    | ((lodTextureMode == 1) ? PBR_FLAG_DH_PALETTE_NOISE : 0)
                    | (rasterShadingOnly ? net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.PBR_FLAG_DH_RASTER_SHADED : 0);
            for (int s = 0; s < DH_BVH_STRIP_COUNT; s++) {
                VulkanBLAS stripBlas = opaqueLodBlas[s];
                if (stripBlas != null && stripBlas.isBuilt() && !stripBlas.getHandle().equals(MemorySegment.NULL)) {
                    tlas.touchStaticChunkInstance(
                            LOD_STATIC_KEY_OPAQUE_BASE | s, stripBlas,
                            builtOriginX, 0f, builtOriginZ,
                            0, blocksAtlasId, VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE,
                            dhOpFlags,
                            frameSyncId,
                            true);
                }
            }
        }
        int dhWaterFlags = net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.PBR_FLAG_DH_INSTANCE
                | VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT | PBR_FLAG_DH_PALETTE_NOISE
                | (rasterShadingOnly ? net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.PBR_FLAG_DH_RASTER_SHADED : 0);
        for (int s = 0; s < DH_BVH_STRIP_COUNT; s++) {
            VulkanBLAS wStrip = waterLodBlas[s];
            if (wStrip != null && wStrip.isBuilt() && !wStrip.getHandle().equals(MemorySegment.NULL)) {
                tlas.touchStaticChunkInstance(
                        LOD_STATIC_KEY_WATER_BASE | s, wStrip,
                        builtOriginX, 0f, builtOriginZ,
                        4, blocksAtlasId, VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS,
                        dhWaterFlags,
                        frameSyncId,
                        true);
            }
        }
    }

    private void captureLoadedChunksIncremental(Level level, int camCx, int camCz, int budget) {
        var chunkSrc = level.getChunkSource();
        int captured = 0;
        final int ring = 10;
        final int side = ring * 2 + 1;
        final int total = side * side;
        for (int tries = 0; tries < total && captured < budget; tries++) {
            int idx = Math.floorMod(borderCaptureCursor++, total);
            int dx = (idx % side) - ring;
            int dz = (idx / side) - ring;
            int cx = camCx + dx;
            int cz = camCz + dz;
            if (worldSampler.hasCapturedChunk(cx, cz)) {
                continue;
            }
            LevelChunk ch = chunkSrc.getChunkNow(cx, cz);
            if (ch != null) {
                worldSampler.captureLoadedChunk(level, ch);
                captured++;
            }
        }
    }

    private void discardStagedUpload() {
        if (stagedUploadData != null && stagedUploadData.opaqueMeshlets() != null) {
            try {
                stagedUploadData.opaqueMeshlets().close();
            } catch (Throwable ignored) {
            }
        }
        stagedUploadData = null;
        if (stagedOpBlas != null) {
            for (VulkanBLAS b : stagedOpBlas) {
                if (b != null) try {
                    b.destroy();
                } catch (Throwable ignored) {
                }
            }
            stagedOpBlas = null;
        }
        if (stagedWatBlas != null) {
            for (VulkanBLAS b : stagedWatBlas) {
                if (b != null) try {
                    b.destroy();
                } catch (Throwable ignored) {
                }
            }
            stagedWatBlas = null;
        }
        stagedStripStep = 0;
    }

    private void beginStagedMeshUpload(DhMeshCpuData data) {
        discardStagedUpload();
        this.stagedUploadData = data;
        this.stagedOpBlas = (data.opStrips() != null) ? new VulkanBLAS[DH_BVH_STRIP_COUNT] : null;
        this.stagedWatBlas = (data.watStrips() != null) ? new VulkanBLAS[DH_BVH_STRIP_COUNT] : null;
        this.stagedStripStep = 0;
    }

    /**
     * Uploads at most ONE pre-split DH BLAS strip per Render-Thread frame so massive 10km horizon
     * updates NEVER spike frame time (old horizon stays 100% resident until all strips complete!).
     */
    private void stepStagedMeshUpload(VulkanContext ctx) {
        DhMeshCpuData data = this.stagedUploadData;
        if (data == null) return;
        MemorySegment dev = ctx.getDevice();
        while (stagedStripStep < DH_BVH_STRIP_COUNT * 2) {
            int step = stagedStripStep++;
            if (step < DH_BVH_STRIP_COUNT) {
                if (stagedOpBlas != null && data.opStrips() != null) {
                    MeshAccum acc = data.opStrips()[step];
                    if (acc != null && acc.vCount > 0 && acc.iCount >= 3) {
                        stagedOpBlas[step] = uploadLodBlas(dev, acc.pos, acc.norm, acc.uv, acc.rgba, acc.light,
                                acc.slice, acc.phys, acc.flags, acc.idx, acc.vCount, acc.iCount);
                        return; // Budget: 1 BLAS strip per frame!
                    }
                }
            } else {
                int ws = step - DH_BVH_STRIP_COUNT;
                if (stagedWatBlas != null && data.watStrips() != null) {
                    MeshAccum acc = data.watStrips()[ws];
                    if (acc != null && acc.vCount > 0 && acc.iCount >= 3) {
                        stagedWatBlas[ws] = uploadLodBlas(dev, acc.pos, acc.norm, acc.uv, acc.rgba, acc.light,
                                acc.slice, acc.phys, acc.flags, acc.idx, acc.vCount, acc.iCount);
                        return; // Budget: 1 BLAS strip per frame!
                    }
                }
            }
        }
        // All strips uploaded -> hand off into double-buffered pending swap!
        VulkanBLAS[] newOpaque = this.stagedOpBlas;
        VulkanBLAS[] newWater = this.stagedWatBlas;
        net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.CachedChunkMeshlets newOpaqueMeshlets = data.opaqueMeshlets();
        this.stagedUploadData = null;
        this.stagedOpBlas = null;
        this.stagedWatBlas = null;
        this.stagedStripStep = 0;

        if (data.opV() > 0 && data.opI() > 0) {
            discardPendingDhSwap();
            this.pendingOpaqueLodBlas = newOpaque;
            this.pendingWaterLodBlas = newWater;
            this.pendingOpaqueLodMeshlets = newOpaqueMeshlets;
            this.pendingBuiltOriginX = data.originX();
            this.pendingBuiltOriginZ = data.originZ();
            this.hasPendingDhSwap = true;
            if (!loggedFirstBuildOnce || data.opI() / 3 >= 24_000) {
                if (!loggedFirstBuildOnce) {
                    loggedFirstBuildOnce = true;
                }
                LOGGER.info("[DistantHorizonsEngine] Horizon ready/expanded (4 disjoint BVH strips, dist={}m): opVerts={}, opTris={}, dhMeshlets={}, waterVerts={}, origin=({},{}), rasterOnly={}, morePending={}.",
                        this.distanceBlocks, data.opV(), data.opI() / 3,
                        newOpaqueMeshlets != null ? newOpaqueMeshlets.meshletCount : 0,
                        data.wV(), (int) data.originX(), (int) data.originZ(), this.rasterShadingOnly, hasMoreProgressiveTiles);
            }
        } else if (newWater != null) {
            if (!this.hasPendingDhSwap) {
                for (int s = 0; s < DH_BVH_STRIP_COUNT; s++) {
                    if (this.waterLodBlas[s] != null) {
                        try {
                            this.waterLodBlas[s].destroy();
                        } catch (Throwable ignored) {
                        }
                    }
                    this.waterLodBlas[s] = newWater[s];
                }
            } else {
                if (this.pendingWaterLodBlas != null) {
                    for (VulkanBLAS b : this.pendingWaterLodBlas) {
                        if (b != null) try {
                            b.destroy();
                        } catch (Throwable ignored) {
                        }
                    }
                }
                this.pendingWaterLodBlas = newWater;
            }
        }
    }

    private void discardPendingDhSwap() {
        if (!hasPendingDhSwap) return;
        hasPendingDhSwap = false;
        if (pendingOpaqueLodBlas != null) {
            for (VulkanBLAS b : pendingOpaqueLodBlas) {
                if (b != null) try {
                    b.destroy();
                } catch (Throwable ignored) {
                }
            }
            pendingOpaqueLodBlas = null;
        }
        if (pendingWaterLodBlas != null) {
            for (VulkanBLAS b : pendingWaterLodBlas) {
                if (b != null) try {
                    b.destroy();
                } catch (Throwable ignored) {
                }
            }
            pendingWaterLodBlas = null;
        }
        if (pendingOpaqueLodMeshlets != null) {
            try {
                pendingOpaqueLodMeshlets.close();
            } catch (Throwable ignored) {
            }
            pendingOpaqueLodMeshlets = null;
        }
    }

    private void tryPromotePendingDhSwap() {
        if (!hasPendingDhSwap) return;
        if (pendingOpaqueLodBlas != null) {
            for (int s = 0; s < DH_BVH_STRIP_COUNT; s++) {
                VulkanBLAS b = pendingOpaqueLodBlas[s];
                if (b != null && !b.isBuilt()) {
                    if (b.isDestroyed() || !b.isPendingGpuBuild()) {
                        pendingOpaqueLodBlas[s] = null; // Unstick cancelled/aborted strip
                    } else {
                        return; // Wait until GPU finishes building all opaque strips -> zero DH blink-out!
                    }
                }
            }
        }
        if (pendingWaterLodBlas != null) {
            for (int s = 0; s < DH_BVH_STRIP_COUNT; s++) {
                VulkanBLAS b = pendingWaterLodBlas[s];
                if (b != null && !b.isBuilt()) {
                    if (b.isDestroyed() || !b.isPendingGpuBuild()) {
                        pendingWaterLodBlas[s] = null;
                    } else {
                        return;
                    }
                }
            }
        }
        releaseLodBlases();
        if (pendingOpaqueLodBlas != null) {
            System.arraycopy(pendingOpaqueLodBlas, 0, this.opaqueLodBlas, 0, DH_BVH_STRIP_COUNT);
        }
        if (pendingWaterLodBlas != null) {
            System.arraycopy(pendingWaterLodBlas, 0, this.waterLodBlas, 0, DH_BVH_STRIP_COUNT);
        }
        this.opaqueLodMeshlets = pendingOpaqueLodMeshlets;
        this.builtOriginX = pendingBuiltOriginX;
        this.builtOriginZ = pendingBuiltOriginZ;
        this.pendingOpaqueLodBlas = null;
        this.pendingWaterLodBlas = null;
        this.pendingOpaqueLodMeshlets = null;
        this.hasPendingDhSwap = false;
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
            long cellBufBytes = (long) GPU_GRID_SIDE * GPU_GRID_SIDE * 16L;
            for (int s = 0; s < GPU_SLOTS; s++) {
                cellsBuffers[s] = ctx.allocateBuffer(cellBufBytes, 0x20 /* STORAGE_BUFFER */, 2 | 4);
                mappedCells[s] = cellsBuffers[s].mapPersistent(device, cellBufBytes, arena);

                maskBuffers[s] = ctx.allocateBuffer(LOADED_MASK_BUFFER_BYTES, 0x20 /* STORAGE_BUFFER */, 2 | 4);
                mappedMasks[s] = maskBuffers[s].mapPersistent(device, LOADED_MASK_BUFFER_BYTES, arena);

                realSampleBuffers[s] = ctx.allocateBuffer(cellBufBytes, 0x20 /* STORAGE_BUFFER */, 2 | 4);
                mappedRealSamples[s] = realSampleBuffers[s].mapPersistent(device, cellBufBytes, arena);
            }

            MemorySegment bindings = VkDescriptorSetLayoutBinding.allocateArray(3, arena);
            for (int bi = 0; bi < 3; bi++) {
                MemorySegment b = VkDescriptorSetLayoutBinding.asSlice(bindings, bi);
                VkDescriptorSetLayoutBinding.binding(b, bi);
                VkDescriptorSetLayoutBinding.descriptorType(b, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
                VkDescriptorSetLayoutBinding.descriptorCount(b, 1);
                VkDescriptorSetLayoutBinding.stageFlags(b, 0x00000020 /* COMPUTE */);
                VkDescriptorSetLayoutBinding.pImmutableSamplers(b, MemorySegment.NULL);
            }

            MemorySegment setInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
            VkDescriptorSetLayoutCreateInfo.sType(setInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
            VkDescriptorSetLayoutCreateInfo.pNext(setInfo, MemorySegment.NULL);
            VkDescriptorSetLayoutCreateInfo.flags(setInfo, 0);
            VkDescriptorSetLayoutCreateInfo.bindingCount(setInfo, 3);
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
            VkDescriptorPoolSize.descriptorCount(poolSize, GPU_SLOTS * 3);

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

                MemorySegment bufInfos = VkDescriptorBufferInfo.allocateArray(3, arena);
                MemorySegment bi0 = VkDescriptorBufferInfo.asSlice(bufInfos, 0);
                VkDescriptorBufferInfo.buffer(bi0, cellsBuffers[s].buffer());
                VkDescriptorBufferInfo.offset(bi0, 0L);
                VkDescriptorBufferInfo.range(bi0, cellBufBytes);

                MemorySegment bi1 = VkDescriptorBufferInfo.asSlice(bufInfos, 1);
                VkDescriptorBufferInfo.buffer(bi1, maskBuffers[s].buffer());
                VkDescriptorBufferInfo.offset(bi1, 0L);
                VkDescriptorBufferInfo.range(bi1, LOADED_MASK_BUFFER_BYTES);

                MemorySegment bi2 = VkDescriptorBufferInfo.asSlice(bufInfos, 2);
                VkDescriptorBufferInfo.buffer(bi2, realSampleBuffers[s].buffer());
                VkDescriptorBufferInfo.offset(bi2, 0L);
                VkDescriptorBufferInfo.range(bi2, cellBufBytes);

                MemorySegment writes = VkWriteDescriptorSet.allocateArray(3, arena);
                for (int wi = 0; wi < 3; wi++) {
                    MemorySegment w = VkWriteDescriptorSet.asSlice(writes, wi);
                    VkWriteDescriptorSet.sType(w, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                    VkWriteDescriptorSet.pNext(w, MemorySegment.NULL);
                    VkWriteDescriptorSet.dstSet(w, descSets[s]);
                    VkWriteDescriptorSet.dstBinding(w, wi);
                    VkWriteDescriptorSet.dstArrayElement(w, 0);
                    VkWriteDescriptorSet.descriptorCount(w, 1);
                    VkWriteDescriptorSet.descriptorType(w, Vulkan.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER());
                    VkWriteDescriptorSet.pImageInfo(w, MemorySegment.NULL);
                    VkWriteDescriptorSet.pBufferInfo(w, VkDescriptorBufferInfo.asSlice(bufInfos, wi));
                    VkWriteDescriptorSet.pTexelBufferView(w, MemorySegment.NULL);
                }
                Vulkan.vkUpdateDescriptorSets(device, 3, writes, 0, MemorySegment.NULL);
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
                    LOGGER.info("[DistantHorizonsEngine] Real-World 64x64 Hierarchical Quadtree + Async Compute initialized (maxDist={}m, linearLODs=1..16).",
                            MAX_DH_DISTANCE_BLOCKS);
                    return true;
                }
            } finally {
                Vulkan.vkDestroyShaderModule(device, compMod, vkAlloc);
            }
        } catch (Throwable t) {
            LOGGER.warn("[DistantHorizonsEngine] GPU compute init unavailable ({}); using async CPU quadtree builder.", t.getMessage());
        }
        return false;
    }

    private void releaseLodBlases() {
        VulkanContext ctx = VulkanContext.getInstance();
        for (int s = 0; s < DH_BVH_STRIP_COUNT; s++) {
            if (opaqueLodBlas[s] != null) {
                VulkanBLAS old = opaqueLodBlas[s];
                opaqueLodBlas[s] = null;
                if (ctx.isInitialized()) ctx.deferCleanup(old::destroy);
                else old.destroy();
            }
            if (waterLodBlas[s] != null) {
                VulkanBLAS oldW = waterLodBlas[s];
                waterLodBlas[s] = null;
                if (ctx.isInitialized()) ctx.deferCleanup(oldW::destroy);
                else oldW.destroy();
            }
        }
        if (opaqueLodMeshlets != null) {
            var oldM = opaqueLodMeshlets;
            opaqueLodMeshlets = null;
            if (ctx.isInitialized()) ctx.deferCleanup(oldM::close);
            else oldM.close();
        }
    }

    public synchronized void destroy() {
        pendingGpuJob = null;
        inFlightGpuReadback = null;
        readyGpuPayload.set(null);
        DhMeshCpuData leftover = completedMeshUpload.getAndSet(null);
        if (leftover != null && leftover.opaqueMeshlets() != null) {
            try {
                leftover.opaqueMeshlets().close();
            } catch (Throwable ignored) {
            }
        }
        discardStagedUpload();
        hasLastBuiltMask = false;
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
                        cellsBuffers[s].unmapIfNeeded(device);
                        mappedCells[s] = MemorySegment.NULL;
                    }
                    cellsBuffers[s].close();
                    cellsBuffers[s] = null;
                }
                if (maskBuffers[s] != null) {
                    if (!mappedMasks[s].equals(MemorySegment.NULL)) {
                        maskBuffers[s].unmapIfNeeded(device);
                        mappedMasks[s] = MemorySegment.NULL;
                    }
                    maskBuffers[s].close();
                    maskBuffers[s] = null;
                }
                if (realSampleBuffers[s] != null) {
                    if (!mappedRealSamples[s].equals(MemorySegment.NULL)) {
                        realSampleBuffers[s].unmapIfNeeded(device);
                        mappedRealSamples[s] = MemorySegment.NULL;
                    }
                    realSampleBuffers[s].close();
                    realSampleBuffers[s] = null;
                }
            }
        }
        device = MemorySegment.NULL;
        gpuInitAttempted = false;
        lastCenterSnapX = Integer.MIN_VALUE;
    }

    // -------------------------------------------------------------------------
    // Dynamic Resizable Geometry Buffer Accumulator
    // -------------------------------------------------------------------------

    private static final class MeshAccum {
        float[] pos;
        float[] norm;
        float[] uv;
        int[] rgba;
        int[] light;
        int[] slice;
        int[] phys;
        int[] flags;
        int[] idx;
        int vCount = 0;
        int iCount = 0;

        MeshAccum(int initVerts, int initIndices) {
            this.pos = new float[initVerts * 3];
            this.norm = new float[initVerts * 3];
            this.uv = new float[initVerts * 2];
            this.rgba = new int[initVerts];
            this.light = new int[initVerts];
            this.slice = new int[initVerts];
            this.phys = new int[initVerts];
            this.flags = new int[initVerts];
            this.idx = new int[initIndices];
        }

        void ensureVerts(int addV, int addI) {
            if (vCount + addV > rgba.length) {
                int cap = Math.max(rgba.length * 2, vCount + addV + 1024);
                pos = Arrays.copyOf(pos, cap * 3);
                norm = Arrays.copyOf(norm, cap * 3);
                uv = Arrays.copyOf(uv, cap * 2);
                rgba = Arrays.copyOf(rgba, cap);
                light = Arrays.copyOf(light, cap);
                slice = Arrays.copyOf(slice, cap);
                phys = Arrays.copyOf(phys, cap);
                flags = Arrays.copyOf(flags, cap);
            }
            if (iCount + addI > idx.length) {
                int cap = Math.max(idx.length * 2, iCount + addI + 1536);
                idx = Arrays.copyOf(idx, cap);
            }
        }

        void putVert(int vi, float x, float y, float z, float u, float v,
                     float nx, float ny, float nz, int col, int lgt, int slc, int phy, int flg) {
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

        void appendQuad(
                float x0, float y0, float z0, float u0, float v0,
                float x1, float y1, float z1, float u1, float v1,
                float x2, float y2, float z2, float u2, float v2,
                float x3, float y3, float z3, float u3, float v3,
                float nx, float ny, float nz,
                int col, int lgt, int slc, int phy, int flg) {
            ensureVerts(4, 6);
            int base = vCount;
            putVert(base, x0, y0, z0, u0, v0, nx, ny, nz, col, lgt, slc, phy, flg);
            putVert(base + 1, x1, y1, z1, u1, v1, nx, ny, nz, col, lgt, slc, phy, flg);
            putVert(base + 2, x2, y2, z2, u2, v2, nx, ny, nz, col, lgt, slc, phy, flg);
            putVert(base + 3, x3, y3, z3, u3, v3, nx, ny, nz, col, lgt, slc, phy, flg);
            idx[iCount++] = base;
            idx[iCount++] = base + 3;
            idx[iCount++] = base + 2;
            idx[iCount++] = base;
            idx[iCount++] = base + 2;
            idx[iCount++] = base + 1;
            vCount += 4;
        }

        void appendTri(
                float x0, float y0, float z0, float u0, float v0,
                float x1, float y1, float z1, float u1, float v1,
                float x2, float y2, float z2, float u2, float v2,
                float nx, float ny, float nz,
                int col, int lgt, int slc, int phy, int flg) {
            ensureVerts(3, 3);
            int base = vCount;
            putVert(base, x0, y0, z0, u0, v0, nx, ny, nz, col, lgt, slc, phy, flg);
            putVert(base + 1, x1, y1, z1, u1, v1, nx, ny, nz, col, lgt, slc, phy, flg);
            putVert(base + 2, x2, y2, z2, u2, v2, nx, ny, nz, col, lgt, slc, phy, flg);
            idx[iCount++] = base;
            idx[iCount++] = base + 2;
            idx[iCount++] = base + 1;
            vCount += 3;
        }

        void copySliceInto(MeshAccum src, int dstBaseV, int dstBaseI) {
            if (src == null || src.vCount <= 0 || src.iCount <= 0) return;
            System.arraycopy(src.pos, 0, this.pos, dstBaseV * 3, src.vCount * 3);
            System.arraycopy(src.norm, 0, this.norm, dstBaseV * 3, src.vCount * 3);
            System.arraycopy(src.uv, 0, this.uv, dstBaseV * 2, src.vCount * 2);
            System.arraycopy(src.rgba, 0, this.rgba, dstBaseV, src.vCount);
            System.arraycopy(src.light, 0, this.light, dstBaseV, src.vCount);
            System.arraycopy(src.slice, 0, this.slice, dstBaseV, src.vCount);
            System.arraycopy(src.phys, 0, this.phys, dstBaseV, src.vCount);
            System.arraycopy(src.flags, 0, this.flags, dstBaseV, src.vCount);
            int[] sIdx = src.idx;
            int[] dIdx = this.idx;
            int n = src.iCount;
            for (int k = 0; k < n; k++) {
                dIdx[dstBaseI + k] = sIdx[k] + dstBaseV;
            }
        }

        void appendFrom(MeshAccum src) {
            if (src == null || src.vCount <= 0 || src.iCount <= 0) return;
            ensureVerts(src.vCount, src.iCount);
            int baseV = this.vCount;
            System.arraycopy(src.pos, 0, this.pos, baseV * 3, src.vCount * 3);
            System.arraycopy(src.norm, 0, this.norm, baseV * 3, src.vCount * 3);
            System.arraycopy(src.uv, 0, this.uv, baseV * 2, src.vCount * 2);
            System.arraycopy(src.rgba, 0, this.rgba, baseV, src.vCount);
            System.arraycopy(src.light, 0, this.light, baseV, src.vCount);
            System.arraycopy(src.slice, 0, this.slice, baseV, src.vCount);
            System.arraycopy(src.phys, 0, this.phys, baseV, src.vCount);
            System.arraycopy(src.flags, 0, this.flags, baseV, src.vCount);
            int baseI = this.iCount;
            for (int k = 0; k < src.iCount; k++) {
                this.idx[baseI + k] = src.idx[k] + baseV;
            }
            this.vCount += src.vCount;
            this.iCount += src.iCount;
        }
    }

    record QuadLeaf(int x, int z, int size, int subN, double distMacro, boolean touchesLoadedBorder) {
    }

    private record LeafTilePair(QuadLeaf leaf, DhWorldSampler.DhTile tile) {
    }

    /**
         * Spatial lookup indexing active quadtree tiles by 64x64 macro-chunk key (and coarse outer list for 1024m leaves)
         * so cliff skirts across leaf boundaries and the 64x64 GPU compute overview reuse already-sampled real world data.
         */
        private record TileSpatialLookup(Map<Long, LeafTilePair> macroMap, List<LeafTilePair> coarseLeaves) {

        static TileSpatialLookup build(List<LeafTilePair> pairs) {
                Map<Long, LeafTilePair> map = new HashMap<>(Math.max(64, pairs.size() * 2));
                List<LeafTilePair> coarse = new ArrayList<>();
                for (LeafTilePair p : pairs) {
                    QuadLeaf leaf = p.leaf();
                    if (leaf.size() <= 256) {
                        int span = leaf.size() / DH_MACRO_CHUNK_BLOCKS;
                        int baseMx = leaf.x() >> 6;
                        int baseMz = leaf.z() >> 6;
                        for (int mz = 0; mz < span; mz++) {
                            for (int mx = 0; mx < span; mx++) {
                                map.put(packMacroKey(baseMx + mx, baseMz + mz), p);
                            }
                        }
                    } else {
                        coarse.add(p);
                    }
                }
                return new TileSpatialLookup(map, coarse);
            }

            private static long packMacroKey(int mx, int mz) {
                return (((long) mx) << 32) | (mz & 0xFFFFFFFFL);
            }

            LeafTilePair find(int wx, int wz) {
                LeafTilePair p = macroMap.get(packMacroKey(wx >> 6, wz >> 6));
                if (p != null) {
                    return p;
                }
                for (LeafTilePair cp : coarseLeaves) {
                    QuadLeaf lf = cp.leaf();
                    if (wx >= lf.x() && wz >= lf.z() && wx < lf.x() + lf.size() && wz < lf.z() + lf.size()) {
                        return cp;
                    }
                }
                return null;
            }

            float sampleTopHeight(int wx, int wz, boolean includeCanopy) {
                LeafTilePair p = find(wx, wz);
                if (p == null) {
                    return Float.NaN;
                }
                DhWorldSampler.DhTile t = p.tile();
                int gx = Math.max(0, Math.min(t.subN() - 1, ((wx - t.originX()) * t.subN()) / Math.max(1, t.sizeBlocks())));
                int gz = Math.max(0, Math.min(t.subN() - 1, ((wz - t.originZ()) * t.subN()) / Math.max(1, t.sizeBlocks())));
                int idx = gz * t.subN() + gx;
                byte cf = t.cellFlags()[idx];
                if ((cf & DhWorldSampler.FLAG_VALID) == 0) {
                    return Float.NaN;
                }
                if ((cf & (DhWorldSampler.FLAG_HAS_WATER | DhWorldSampler.FLAG_HAS_LAVA)) != 0 && !Float.isNaN(t.cellWaterY()[idx])) {
                    return t.cellWaterY()[idx];
                }
                return t.cellTopY()[idx] + (includeCanopy ? (t.cellCanopy()[idx] & 0xFF) : 0);
            }

            boolean tryPackOverviewSample(int wx, int wz, int gpuCellSize, int[] buf, int off) {
                LeafTilePair p = find(wx, wz);
                if (p == null) {
                    return false;
                }
                DhWorldSampler.DhTile t = p.tile();
                int gx = Math.max(0, Math.min(t.subN() - 1, ((wx - t.originX()) * t.subN()) / Math.max(1, t.sizeBlocks())));
                int gz = Math.max(0, Math.min(t.subN() - 1, ((wz - t.originZ()) * t.subN()) / Math.max(1, t.sizeBlocks())));
                int idx = gz * t.subN() + gx;
                byte cf = t.cellFlags()[idx];
                if ((cf & DhWorldSampler.FLAG_VALID) == 0) {
                    return true; // Known real void cell -> leave buf[off..off+3] zeroed without re-sampling!
                }
                boolean hasFluid = (cf & (DhWorldSampler.FLAG_HAS_WATER | DhWorldSampler.FLAG_HAS_LAVA)) != 0
                        && !Float.isNaN(t.cellWaterY()[idx]);
                float surfY = hasFluid ? t.cellWaterY()[idx] : t.cellTopY()[idx];
                int matTag = (cf & DhWorldSampler.FLAG_HAS_WATER) != 0 ? 0
                        : ((cf & DhWorldSampler.FLAG_HAS_LAVA) != 0 ? 5
                        : ((cf & DhWorldSampler.FLAG_SNOWY) != 0 ? 4 : 1));
                int rgba = DhWorldSampler.argbToPackedRgba8(hasFluid ? t.cellWaterRgba()[idx] : t.cellColorRgba()[idx]);
                int floorI16 = Math.max(-2048, Math.min(2048, (int) Math.floor(t.cellTopY()[idx])));
                buf[off] = Float.floatToRawIntBits(surfY);
                buf[off + 1] = rgba;
                buf[off + 2] = (matTag & 0xFF) | ((cf & 0xFF) << 8) | ((floorI16 & 0xFFFF) << 16);
                buf[off + 3] = (t.cellCanopy()[idx] & 0xFF) | ((gpuCellSize & 0xFFFF) << 8);
                return true;
            }
        }

    private record ResolvedMat(int slice, int phys, int flags, boolean isWater, boolean isLava, boolean isLeaves) {
    }

    private record PendingGpuPayload(
            int gpuOriginX, int gpuOriginZ, int gpuCellSize, long seed,
            int seaLevel, int dimFlags, int minBuildY,
            float camX, float camZ, int distBlocks,
            int lodLevels, int transitionThreshold, int textureMode, int geometryMode,
            int maskMinChunkX, int maskMinChunkZ, int[] loadedMaskBits, int[] realSamples) {
    }

    private record PendingGpuJob(
            int gpuOriginX, int gpuOriginZ, int gpuCellSize, long seed,
            int seaLevel, int dimFlags, int minBuildY,
            float camX, float camZ, int distBlocks,
            int lodLevels, int transitionThreshold, int textureMode, int geometryMode,
            int maskMinChunkX, int maskMinChunkZ, int[] loadedMaskBits, int[] realSamples) {
    }

    private record InFlightGpuReadback(int slot, long completionTarget, boolean usesComputeTimeline) {
    }

    private record DhMeshCpuData(
            float originX, float originZ,
            int opV, int opI, int wV, int wI,
            MeshAccum[] opStrips,
            MeshAccum[] watStrips,
            net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.CachedChunkMeshlets opaqueMeshlets) {
    }
}
