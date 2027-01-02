package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bare-Metal Vulkan 1.4 UI & World Graphics Pipeline & RenderPass Subsystem (Zero LWJGL / Zero OpenGL).
 * <p>
 * Manages the native VkRenderPass (Color + D32_SFLOAT Depth), swapchain VkFramebuffers,
 * 96-byte push-constant pipeline layout, and state-variant graphics pipelines compiled from
 * basic_ui_vert.spv and basic_ui_frag.spv (None / Alpha / Additive blend + Depth Test/Write modes).
 */
public final class VulkanGraphicsPipeline {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");
    private static final VulkanGraphicsPipeline INSTANCE = new VulkanGraphicsPipeline();

    public static VulkanGraphicsPipeline getInstance() {
        return INSTANCE;
    }

    public static final int BLEND_NONE     = 0;
    public static final int BLEND_ALPHA    = 1;
    public static final int BLEND_ADDITIVE = 2;
    public static final int BLEND_PREMUL   = 3;

    public static int makeStateKey(int blendMode, boolean depthTest, boolean depthWrite, int depthCompareOp) {
        return makeStateKey(blendMode, depthTest, depthWrite, depthCompareOp, false);
    }

    public static int makeStateKey(int blendMode, boolean depthTest, boolean depthWrite, int depthCompareOp, boolean depthBias) {
        return (blendMode & 0x3)
                | (depthTest ? 4 : 0)
                | (depthWrite ? 8 : 0)
                | ((depthCompareOp & 0x7) << 4)
                | (depthBias ? 128 : 0);
    }

    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment physicalDevice = MemorySegment.NULL;
    private MemorySegment renderPass = MemorySegment.NULL;
    private MemorySegment pipelineLayout = MemorySegment.NULL;
    private MemorySegment vertModule = MemorySegment.NULL;
    private MemorySegment fragModule = MemorySegment.NULL;
    private MemorySegment pipeline = MemorySegment.NULL;
    private final Map<Integer, MemorySegment> pipelineVariants = new ConcurrentHashMap<>();

    public static final int PBR_FLAG_DH_INSTANCE = 0x20000000;
    public static final int PBR_FLAG_DH_RASTER_SHADED = 0x40000000;
    private static final int MESHLET_MAX_MESHLETS = 131072;
    // Persistent GPU-Resident Meshlet Arena (sized for dense forests at RD 8-16 with zero dropped sections:
    // 8M verts * 64B = 512 MB + 12M prims * 4B = 48 MB out of 12 GB VRAM)
    private static final int MESHLET_ARENA_MAX_VERTICES = 8_388_608;
    private static final int MESHLET_ARENA_MAX_PRIMITIVES = 12_582_912;
    private static final int MESHLET_SCRATCH_VERTS_PER_SLOT = 32_768;
    private static final int MESHLET_SCRATCH_PRIMS_PER_SLOT = 65_536;
    private static final int MESHLET_MAX_VERTICES = MESHLET_ARENA_MAX_VERTICES;
    private static final int MESHLET_MAX_PRIMITIVES = MESHLET_ARENA_MAX_PRIMITIVES;
    // Dedicated pool reserve so standard chunks can NEVER starve or blink out Distant Horizons LODs.
    // Meshes exceeding DH_RESERVED_* (e.g. max 65535m radius @ Q16/8x) safely fall back to BLAS strips
    // via fitsDhMeshletBudget() without overflowing the 512 MB persistent meshlet vertex arena.
    private static final int DH_RESERVED_MESHLETS = 65536;
    private static final int DH_RESERVED_VERTICES = 4_194_304;
    private static final int DH_RESERVED_PRIMITIVES = 4_194_304;
    private static final long MESHLET_DESC_STRIDE = 64L;
    private static final long MESHLET_SCENE_UBO_BYTES = 608L; // 288B base+shadow + 32B heldLight + 32B vklFireLight + 256B dynLights[8]
    private static final int MESHLET_STAGE_BITS = 0x40 /* TASK_BIT_EXT */ | 0x80 /* MESH_BIT_EXT */;
    // Mesh Shader Terrain Pipeline (08_terrain_meshlet_task/mesh + 09_terrain_meshlet_frag & 09_terrain_meshlet_gbuf)
    // Per-frame descriptor & SceneUBO buffers are ring-buffered (MAX_FRAMES_IN_FLIGHT + 1 = 4 slots) so CPU
    // queuing before beginFrame can NEVER overwrite an in-flight GPU slot, while vertex & primitive geometry
    // lives in ONE persistent GPU-resident arena with deferred free-list reclamation on chunk unload/remesh.
    private static final int MESHLET_FRAME_SLOTS = VulkanContext.MAX_FRAMES_IN_FLIGHT + 1;
    private static final int MESHLET_PERSISTENT_VERT_CAP = MESHLET_ARENA_MAX_VERTICES - (MESHLET_FRAME_SLOTS * MESHLET_SCRATCH_VERTS_PER_SLOT);
    private static final int MESHLET_PERSISTENT_PRIM_CAP = MESHLET_ARENA_MAX_PRIMITIVES - (MESHLET_FRAME_SLOTS * MESHLET_SCRATCH_PRIMS_PER_SLOT);
    private final float[] queuedMeshletViewProj16 = new float[16];
    private final float[] prevMeshletViewProj16 = new float[16];
    private final float[] prevMeshletCamPos = new float[3];
    private boolean hasPrevMeshletCamera = false;
    private long lastCommittedMeshletFrameId = Long.MIN_VALUE;
    private boolean loggedVertArenaOverflow = false;
    private boolean loggedPrimArenaOverflow = false;
    private MemorySegment meshletDescriptorSetLayout = MemorySegment.NULL;
    private MemorySegment meshletPipelineLayout = MemorySegment.NULL;
    private final MemorySegment[] meshletForwardShadowSets = newNullArray(MESHLET_FRAME_SLOTS);
    private final int[] boundForwardShadowGen = new int[MESHLET_FRAME_SLOTS];
    private MemorySegment meshletDescriptorPool = MemorySegment.NULL;
    private final MemorySegment[] meshletDescriptorSets = newNullArray(MESHLET_FRAME_SLOTS);
    private MemorySegment meshletForwardShadowSetLayout = MemorySegment.NULL;
    private MemorySegment meshletForwardPipelineLayout = MemorySegment.NULL;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier forwardShadowDummyDepth = null;
    private MemorySegment forwardShadowDummySampler = MemorySegment.NULL;
    private MemorySegment meshletTaskModule = MemorySegment.NULL;
    private MemorySegment meshletMeshModule = MemorySegment.NULL;
    private MemorySegment meshletFragModule = MemorySegment.NULL;
    private MemorySegment meshletGbufFragModule = MemorySegment.NULL;
    // Hardware Meshlet 2048x2048 D32F Sun Shadow Map (offloads primary/bounce sun shadows from RT Cores -> Raster + ROP + TMU PCF!)
    public static final int SUN_SHADOW_SIZE = 2048;
    public static final float SUN_SHADOW_RADIUS = 72.0f;
    public static final float SUN_SHADOW_HALF_DEPTH = 160.0f;
    private MemorySegment meshletPipeline = MemorySegment.NULL;
    private MemorySegment meshletGbufferPipeline = MemorySegment.NULL;
    private final float[] sunShadowViewProj16 = new float[16];
    private final net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[] meshletDescCarriers = new net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[MESHLET_FRAME_SLOTS];
    private final SpanFreeList persistentVertFreeList = new SpanFreeList(MESHLET_PERSISTENT_VERT_CAP);
    private final SpanFreeList persistentPrimFreeList = new SpanFreeList(MESHLET_PERSISTENT_PRIM_CAP);
    private final net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[] meshletSceneUboCarriers = new net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[MESHLET_FRAME_SLOTS];
    private final MemorySegment[] meshletDescMapped = newNullArray(MESHLET_FRAME_SLOTS);
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier meshletVertArenaCarrier = null;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier meshletPrimArenaCarrier = null;
    private final MemorySegment[] meshletSceneUboMapped = newNullArray(MESHLET_FRAME_SLOTS);
    private MemorySegment meshletVertArenaMapped = MemorySegment.NULL;
    private MemorySegment meshletPrimArenaMapped = MemorySegment.NULL;
    private int meshletArenaGeneration = 1;
    private final int[] boundHizViewGen = new int[MESHLET_FRAME_SLOTS];
    private final long[] meshletSetBoundFrame = {-1L, -1L, -1L, -1L};
    private boolean meshletBuffersAllocated = false;
    private int queuedMeshletCount = 0;
    private int queuedScratchVertCount = 0;
    private int queuedScratchPrimCount = 0;
    private int queuedMeshletTextureId = 0;
    private final Arena meshletDescStageArena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
    private boolean queuedMeshletViewProjSet = false;
    // L1-cached CPU staging buffer for sequential WC/ReBAR descriptor bursts (eliminates random PCIe WC stalls!)
    private MemorySegment meshletDescStageBuf = MemorySegment.NULL;
    private int meshletDescStageCap = 0;

    public synchronized void clearQueuedMeshlets() {
        queuedMeshletCount = 0;
        queuedScratchVertCount = 0;
        queuedScratchPrimCount = 0;
        queuedMeshletTextureId = 0;
        queuedMeshletViewProjSet = false;
    }

    private static MemorySegment[] newNullArray(int n) {
        MemorySegment[] arr = new MemorySegment[n];
        java.util.Arrays.fill(arr, MemorySegment.NULL);
        return arr;
    }

    public static CachedChunkMeshlets buildCachedDhMeshlets(
            float[] pos3,
            float[] norm3,
            float[] uv2,
            int[] rgba,
            int[] light,
            int[] slice,
            int[] phys,
            int[] flags,
            int[] indices,
            int vertexCount,
            int indexCount) {
        if (pos3 == null || norm3 == null || uv2 == null || rgba == null || indices == null
                || vertexCount <= 0 || indexCount < 3) {
            return null;
        }
        int triCount = indexCount / 3;
        // Worst-case 64-vertex meshlet holds 21 unshared triangles (32 quad triangles); allocate
        // (triCount + 20) / 21 + 16 so large DH meshes are NEVER silently truncated!
        int estMaxMeshlets = Math.min(MESHLET_MAX_MESHLETS, Math.max(1, (triCount + 20) / 21 + 16));
        int estMaxVerts = Math.min(MESHLET_MAX_VERTICES, triCount * 3);
        int estMaxPrims = Math.min(MESHLET_MAX_PRIMITIVES, triCount);

        Arena scratchArena = net.chiretallyn.jing_zero.memory.TbbArena.ofSlabConfined(256L * 1024L);
        try {
            MemorySegment tmpDesc = scratchArena.allocate((long) estMaxMeshlets * MESHLET_DESC_STRIDE, 16L);
            MemorySegment tmpVert = scratchArena.allocate((long) estMaxVerts * 64L, 16L);
            MemorySegment tmpPrim = scratchArena.allocate((long) estMaxPrims * 4L, 16L);

            int mCount = 0;
            int vTotal = 0;
            int pTotal = 0;
            int triCursor = 0;
            int[] localVertRemap = new int[64];
            int[] globalPair = new int[3];
            int[] localOut = new int[3];
            float[] triNormalsX = new float[124];
            float[] triNormalsY = new float[124];
            float[] triNormalsZ = new float[124];

            while (triCursor < triCount && mCount < estMaxMeshlets) {
                int mVertCount = 0;
                int mPrimCount = 0;
                float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
                float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
                float sumNx = 0f, sumNy = 0f, sumNz = 0f;
                int vStart = vTotal;
                int pStart = pTotal;

                while (triCursor < triCount && mPrimCount < 124) {
                    int i0 = indices[triCursor * 3];
                    int i1 = indices[triCursor * 3 + 1];
                    int i2 = indices[triCursor * 3 + 2];
                    if (i0 < 0 || i0 >= vertexCount || i1 < 0 || i1 >= vertexCount || i2 < 0 || i2 >= vertexCount) {
                        triCursor++;
                        continue;
                    }
                    int l0 = -1, l1 = -1, l2 = -1;
                    for (int k = 0; k < mVertCount; k++) {
                        int g = localVertRemap[k];
                        if (g == i0) l0 = k;
                        if (g == i1) l1 = k;
                        if (g == i2) l2 = k;
                    }
                    int needed = (l0 < 0 ? 1 : 0) + (l1 < 0 && i1 != i0 ? 1 : 0)
                            + (l2 < 0 && i2 != i0 && i2 != i1 ? 1 : 0);
                    if (mVertCount + needed > 64 || (vStart + mVertCount + needed) > estMaxVerts
                            || (pStart + mPrimCount + 1) > estMaxPrims) {
                        break;
                    }
                    globalPair[0] = i0;
                    globalPair[1] = i1;
                    globalPair[2] = i2;
                    for (int t = 0; t < 3; t++) {
                        int gIdx = globalPair[t];
                        int found = -1;
                        for (int k = 0; k < mVertCount; k++) {
                            if (localVertRemap[k] == gIdx) {
                                found = k;
                                break;
                            }
                        }
                        if (found < 0) {
                            found = mVertCount;
                            localVertRemap[mVertCount++] = gIdx;
                            int p3 = gIdx * 3;
                            int u2 = gIdx * 2;
                            float px = pos3[p3];
                            float py = pos3[p3 + 1];
                            float pz = pos3[p3 + 2];
                            float nx = norm3[p3];
                            float ny = norm3[p3 + 1];
                            float nz = norm3[p3 + 2];
                            float u = uv2[u2];
                            float v = uv2[u2 + 1];
                            int col = rgba[gIdx];
                            float r = (col & 0xFF) / 255.0f;
                            float g = ((col >>> 8) & 0xFF) / 255.0f;
                            float b = ((col >>> 16) & 0xFF) / 255.0f;
                            float a = ((col >>> 24) & 0xFF) / 255.0f;
                            int sl = (slice != null && gIdx < slice.length) ? slice[gIdx] : 0;
                            int ph = (phys != null && gIdx < phys.length) ? phys[gIdx] : sl;
                            int fl = ((flags != null && gIdx < flags.length) ? flags[gIdx] : 0) | PBR_FLAG_DH_RASTER_SHADED;
                            int lgt = (light != null && gIdx < light.length) ? light[gIdx] : (240 << 16);

                            if (px < minX) minX = px;
                            if (px > maxX) maxX = px;
                            if (py < minY) minY = py;
                            if (py > maxY) maxY = py;
                            if (pz < minZ) minZ = pz;
                            if (pz > maxZ) maxZ = pz;

                            long dstOff = (long) (vStart + found) * 64L;
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff, px);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 4L, py);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 8L, pz);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 12L, u);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 16L, nx);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 20L, ny);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 24L, nz);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 28L, v);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 32L, r);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 36L, g);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 40L, b);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 44L, a);
                            tmpVert.set(ValueLayout.JAVA_INT, dstOff + 48L, (sl & 0xFFFF) | ((ph & 0xFFFF) << 16));
                            tmpVert.set(ValueLayout.JAVA_INT, dstOff + 52L, fl);
                            tmpVert.set(ValueLayout.JAVA_INT, dstOff + 56L, lgt);
                            tmpVert.set(ValueLayout.JAVA_INT, dstOff + 60L, 1);
                        }
                        localOut[t] = found;
                    }
                    int packed = (localOut[0] & 0xFF) | ((localOut[1] & 0xFF) << 8) | ((localOut[2] & 0xFF) << 16);
                    tmpPrim.set(ValueLayout.JAVA_INT, (long) (pStart + mPrimCount) * 4L, packed);
                    int n3 = i0 * 3;
                    triNormalsX[mPrimCount] = norm3[n3];
                    triNormalsY[mPrimCount] = norm3[n3 + 1];
                    triNormalsZ[mPrimCount] = norm3[n3 + 2];
                    sumNx += norm3[n3];
                    sumNy += norm3[n3 + 1];
                    sumNz += norm3[n3 + 2];
                    mPrimCount++;
                    triCursor++;
                }
                if (mPrimCount == 0) break;

                float cx = 0.5f * (minX + maxX);
                float cy = 0.5f * (minY + maxY);
                float cz = 0.5f * (minZ + maxZ);
                float dx = maxX - cx, dy = maxY - cy, dz = maxZ - cz;
                float radius = (float) Math.sqrt(dx * dx + dy * dy + dz * dz) + 0.5f;

                long descOff = (long) mCount * MESHLET_DESC_STRIDE;
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff, cx);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 4L, cy);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 8L, cz);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 12L, radius);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 16L, 0.0f);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 20L, 1.0f);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 24L, 0.0f);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 28L, 1.0f); // Disable tight cone cull on large DH horizon meshlets
                tmpDesc.set(ValueLayout.JAVA_INT, descOff + 32L, vStart);
                tmpDesc.set(ValueLayout.JAVA_INT, descOff + 36L, mVertCount);
                tmpDesc.set(ValueLayout.JAVA_INT, descOff + 40L, pStart);
                tmpDesc.set(ValueLayout.JAVA_INT, descOff + 44L, mPrimCount);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 48L, 0.0f);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 52L, 0.0f);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 56L, 0.0f);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 60L, 1.0f); // w=1.0 marks DH meshlet (bypasses standard chunk distance cull!)

                vTotal += mVertCount;
                pTotal += mPrimCount;
                mCount++;
            }
            if (mCount == 0) return null;

            Arena descOwner = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
            Arena geomOwner = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
            MemorySegment outDesc = descOwner.allocate((long) mCount * MESHLET_DESC_STRIDE, 16L);
            MemorySegment outVert = geomOwner.allocate((long) vTotal * 64L, 16L);
            MemorySegment outPrim = geomOwner.allocate((long) pTotal * 4L, 16L);
            MemorySegment.copy(tmpDesc, 0L, outDesc, 0L, (long) mCount * MESHLET_DESC_STRIDE);
            MemorySegment.copy(tmpVert, 0L, outVert, 0L, (long) vTotal * 64L);
            MemorySegment.copy(tmpPrim, 0L, outPrim, 0L, (long) pTotal * 4L);
            return new CachedChunkMeshlets(descOwner, geomOwner, outDesc, outVert, outPrim, mCount, vTotal, pTotal, true);
        } finally {
            try {
                scratchArena.close();
            } catch (Throwable ignored) {
            }
        }
    }

    // Hybrid Meshlet Primary G-Buffer MRT targets (RGBA16F Albedo+AO, RGBA16F Normal+Rough, RGBA16F Motion+Metal, RGBA32F WorldPos+Valid, D32F Depth)
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier gbufAlbedoAo;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier gbufNormalRough;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier gbufMotionMetal;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier gbufWorldPosValid;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier gbufDepth;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier gbufDummyHiZ;
    private final float[] sunShadowOrigin3 = new float[3];
    private MemorySegment meshletShadowTaskModule = MemorySegment.NULL;
    private MemorySegment meshletShadowMeshModule = MemorySegment.NULL;
    private MemorySegment meshletShadowFragModule = MemorySegment.NULL;
    private MemorySegment meshletShadowPipeline = MemorySegment.NULL;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier sunShadowDepth;
    private MemorySegment sunShadowSampler = MemorySegment.NULL;
    private volatile int activeSunShadowSize = SUN_SHADOW_SIZE;
    private volatile int sunShadowGeneration = 0;
    private volatile boolean sunShadowPopulatedThisFrame = false;
    private volatile int sunShadowCasterMode = 0; // 0=off, 1=Sun (day), 2=Moon (night)
    private volatile float lastMeshletCasterX = 0.45f, lastMeshletCasterY = 0.82f, lastMeshletCasterZ = 0.35f;
    private volatile float lastMeshletCamX = 0f, lastMeshletCamY = 64f, lastMeshletCamZ = 0f;

    private MemorySegment gbufSampler = MemorySegment.NULL;
    private int gbufWidth = 0;
    private int gbufHeight = 0;
    private volatile int gbufGeneration = 0;
    private volatile boolean gbufPopulatedThisFrame = false;

    private MemorySegment depthImage = MemorySegment.NULL;
    private MemorySegment depthMemory = MemorySegment.NULL;
    private MemorySegment depthImageView = MemorySegment.NULL;
    private final List<MemorySegment> framebuffers = new ArrayList<>();
    private final List<MemorySegment> swapchainImageViews = new ArrayList<>();
    private final Arena persistentDynArena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
    private MemorySegment pDynColorAtt;
    private MemorySegment pDynDepthAtt;
    private MemorySegment pDynRenderInfo;

    private int colorFormat = 44; // VK_FORMAT_B8G8R8A8_UNORM
    private int currentWidth = 0;
    private int currentHeight = 0;
    private boolean initialized = false;
    private volatile int activeCompileMode = -1;
    private volatile String activeMacroSignature = "";

    private VulkanGraphicsPipeline() {}

    private static void extractFrustumPlanes(float[] m, MemorySegment dst, long offsetBytes) {
        // Gribb/Hartmann column-major clip-space frustum planes (L, R, B, T, N, F)
        float[] rows = {
                m[3] + m[0], m[7] + m[4], m[11] + m[8], m[15] + m[12],
                m[3] - m[0], m[7] - m[4], m[11] - m[8], m[15] - m[12],
                m[3] + m[1], m[7] + m[5], m[11] + m[9], m[15] + m[13],
                m[3] - m[1], m[7] - m[5], m[11] - m[9], m[15] - m[13],
                m[2], m[6], m[10], m[14],
                m[3] - m[2], m[7] - m[6], m[11] - m[10], m[15] - m[14]
        };
        for (int p = 0; p < 6; p++) {
            float a = rows[p * 4], b = rows[p * 4 + 1], c = rows[p * 4 + 2], d = rows[p * 4 + 3];
            float invLen = (float) (1.0 / Math.max(1e-6, Math.sqrt(a * a + b * b + c * c)));
            long pOff = offsetBytes + (long) p * 16L;
            dst.set(ValueLayout.JAVA_FLOAT, pOff, a * invLen);
            dst.set(ValueLayout.JAVA_FLOAT, pOff + 4L, b * invLen);
            dst.set(ValueLayout.JAVA_FLOAT, pOff + 8L, c * invLen);
            dst.set(ValueLayout.JAVA_FLOAT, pOff + 12L, d * invLen);
        }
    }

    public synchronized void init(MemorySegment device, int colorFormat, List<MemorySegment> imageViews, int width, int height) {
        this.device = device;
        this.colorFormat = colorFormat;
        VulkanContext ctx = VulkanContext.getInstance();
        if (ctx.getPhysicalDeviceInfo() != null) {
            this.physicalDevice = ctx.getPhysicalDeviceInfo().device();
        }
        this.currentWidth = width;
        this.currentHeight = height;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

            // 1. Use Vulkan 1.4 Core Dynamic Rendering (bypass legacy VkRenderPass / VkFramebuffer when supported)
            if (ctx.isDynamicRenderingEnabled()) {
                this.renderPass = MemorySegment.NULL;
            } else {
                createRenderPass(colorFormat, arena, vkAlloc);
            }

            // 2. Create VkPipelineLayout (96 bytes push constant: mat4 + vec4 colorMod + int hasTex + int mode + float time + float cutout)
            createPipelineLayout(arena, vkAlloc);

            // 3. Load shader modules (supporting precompiled .spv or runtime libshaderc JIT)
            int mode = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().shaderCompileType;
            byte[] vertBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/basic_ui_vert.spv", mode == 1);
            byte[] fragBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/basic_ui_frag.spv", mode == 1);
            this.vertModule = createShaderModule(device, vertBytes, arena, vkAlloc);
            this.fragModule = createShaderModule(device, fragBytes, arena, vkAlloc);
            this.activeCompileMode = mode;
            this.activeMacroSignature = net.chiretallyn.jing_zero.shader.JingZeroShaderSources.getActiveMacroSignature();

            int defaultKey = makeStateKey(BLEND_ALPHA, false, false, 3 /* VK_COMPARE_OP_LESS_OR_EQUAL */);
            this.pipeline = getOrCreatePipeline(defaultKey);

            // 4. Create Depth Buffer & Framebuffers
            createFramebuffers(imageViews, width, height);

            // 5. Initialize VK_EXT_mesh_shader terrain meshlet pipeline when supported
            initMeshletPipeline(mode, arena, vkAlloc);

            this.initialized = true;
            LOGGER.info("[VulkanGraphicsPipeline] Bare-metal graphics pipeline & depth render pass initialized successfully ({}x{}, shaderMode={}).",
                    width, height, mode == 1 ? "JIT" : "SPV");
        } catch (Throwable t) {
            LOGGER.error("[VulkanGraphicsPipeline] Failed to initialize graphics pipeline", t);
        }
    }

    private void createRenderPass(int colorFormat, Arena arena, MemorySegment vkAlloc) {
        MemorySegment attachments = VkAttachmentDescription.allocateArray(2, arena);

        // Attachment 0: Color Swapchain Image
        MemorySegment colorAtt = VkAttachmentDescription.asSlice(attachments, 0);
        VkAttachmentDescription.flags(colorAtt, 0);
        VkAttachmentDescription.format(colorAtt, colorFormat);
        VkAttachmentDescription.samples(colorAtt, 1 /* VK_SAMPLE_COUNT_1_BIT */);
        VkAttachmentDescription.loadOp(colorAtt, 1 /* VK_ATTACHMENT_LOAD_OP_CLEAR */);
        VkAttachmentDescription.storeOp(colorAtt, 0 /* VK_ATTACHMENT_STORE_OP_STORE */);
        VkAttachmentDescription.stencilLoadOp(colorAtt, 2 /* VK_ATTACHMENT_LOAD_OP_DONT_CARE */);
        VkAttachmentDescription.stencilStoreOp(colorAtt, 1 /* VK_ATTACHMENT_STORE_OP_DONT_CARE */);
        VkAttachmentDescription.initialLayout(colorAtt, 0 /* VK_IMAGE_LAYOUT_UNDEFINED */);
        VkAttachmentDescription.finalLayout(colorAtt, 1000001002 /* VK_IMAGE_LAYOUT_PRESENT_SRC_KHR */);

        // Attachment 1: Depth D32_SFLOAT
        MemorySegment depthAtt = VkAttachmentDescription.asSlice(attachments, 1);
        VkAttachmentDescription.flags(depthAtt, 0);
        VkAttachmentDescription.format(depthAtt, 126 /* VK_FORMAT_D32_SFLOAT */);
        VkAttachmentDescription.samples(depthAtt, 1 /* VK_SAMPLE_COUNT_1_BIT */);
        VkAttachmentDescription.loadOp(depthAtt, 1 /* VK_ATTACHMENT_LOAD_OP_CLEAR */);
        VkAttachmentDescription.storeOp(depthAtt, 1 /* VK_ATTACHMENT_STORE_OP_DONT_CARE */);
        VkAttachmentDescription.stencilLoadOp(depthAtt, 2 /* VK_ATTACHMENT_LOAD_OP_DONT_CARE */);
        VkAttachmentDescription.stencilStoreOp(depthAtt, 1 /* VK_ATTACHMENT_STORE_OP_DONT_CARE */);
        VkAttachmentDescription.initialLayout(depthAtt, 0 /* VK_IMAGE_LAYOUT_UNDEFINED */);
        VkAttachmentDescription.finalLayout(depthAtt, 3 /* VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL */);

        // Attachment References
        MemorySegment colorRef = VkAttachmentReference.allocate(arena);
        VkAttachmentReference.attachment(colorRef, 0);
        VkAttachmentReference.layout(colorRef, 2 /* VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL */);

        MemorySegment depthRef = VkAttachmentReference.allocate(arena);
        VkAttachmentReference.attachment(depthRef, 1);
        VkAttachmentReference.layout(depthRef, 3 /* VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL */);

        // Subpass Description
        MemorySegment subpassDesc = VkSubpassDescription.allocate(arena);
        VkSubpassDescription.flags(subpassDesc, 0);
        VkSubpassDescription.pipelineBindPoint(subpassDesc, 0 /* VK_PIPELINE_BIND_POINT_GRAPHICS */);
        VkSubpassDescription.colorAttachmentCount(subpassDesc, 1);
        VkSubpassDescription.pColorAttachments(subpassDesc, colorRef);
        VkSubpassDescription.inputAttachmentCount(subpassDesc, 0);
        VkSubpassDescription.pInputAttachments(subpassDesc, MemorySegment.NULL);
        VkSubpassDescription.pResolveAttachments(subpassDesc, MemorySegment.NULL);
        VkSubpassDescription.pDepthStencilAttachment(subpassDesc, depthRef);
        VkSubpassDescription.preserveAttachmentCount(subpassDesc, 0);
        VkSubpassDescription.pPreserveAttachments(subpassDesc, MemorySegment.NULL);

        // Subpass Dependency (Color Attachment Output + Early Fragment Depth Tests)
        MemorySegment subpassDep = VkSubpassDependency.allocate(arena);
        VkSubpassDependency.srcSubpass(subpassDep, -1 /* VK_SUBPASS_EXTERNAL */);
        VkSubpassDependency.dstSubpass(subpassDep, 0);
        int attachmentStages = Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT()
                | Vulkan.VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT();
        VkSubpassDependency.srcStageMask(subpassDep, attachmentStages);
        VkSubpassDependency.dstStageMask(subpassDep, attachmentStages);
        VkSubpassDependency.srcAccessMask(subpassDep, 0);
        VkSubpassDependency.dstAccessMask(subpassDep,
                Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT()
                        | Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT());
        VkSubpassDependency.dependencyFlags(subpassDep, 0);

        // RenderPass Create Info
        MemorySegment rpInfo = VkRenderPassCreateInfo.allocate(arena);
        VkRenderPassCreateInfo.sType(rpInfo, Vulkan.VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO());
        VkRenderPassCreateInfo.pNext(rpInfo, MemorySegment.NULL);
        VkRenderPassCreateInfo.flags(rpInfo, 0);
        VkRenderPassCreateInfo.attachmentCount(rpInfo, 2);
        VkRenderPassCreateInfo.pAttachments(rpInfo, attachments);
        VkRenderPassCreateInfo.subpassCount(rpInfo, 1);
        VkRenderPassCreateInfo.pSubpasses(rpInfo, subpassDesc);
        VkRenderPassCreateInfo.dependencyCount(rpInfo, 1);
        VkRenderPassCreateInfo.pDependencies(rpInfo, subpassDep);

        MemorySegment pRp = arena.allocate(Vulkan.C_POINTER);
        int res = Vulkan.vkCreateRenderPass(device, rpInfo, vkAlloc, pRp);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreateRenderPass failed: " + res);
        }
        this.renderPass = MemorySegment.ofAddress(pRp.get(ValueLayout.JAVA_LONG, 0));
    }

    private void createPipelineLayout(Arena arena, MemorySegment vkAlloc) {
        MemorySegment descLayout = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getDescriptorSetLayout();
        MemorySegment pSetLayouts = arena.allocate(ValueLayout.JAVA_LONG);
        pSetLayouts.set(ValueLayout.JAVA_LONG, 0, descLayout.address());

        MemorySegment pushRange = VkPushConstantRange.allocate(arena);
        VkPushConstantRange.stageFlags(pushRange, 1 /* VK_SHADER_STAGE_VERTEX_BIT */ | 16 /* VK_SHADER_STAGE_FRAGMENT_BIT */);
        VkPushConstantRange.offset(pushRange, 0);
        VkPushConstantRange.size(pushRange, 96); // 64 MVP + 16 colorMod + 4 hasTex + 4 mode + 4 time + 4 cutout

        MemorySegment layoutInfo = VkPipelineLayoutCreateInfo.allocate(arena);
        VkPipelineLayoutCreateInfo.sType(layoutInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
        VkPipelineLayoutCreateInfo.pNext(layoutInfo, MemorySegment.NULL);
        VkPipelineLayoutCreateInfo.flags(layoutInfo, 0);
        VkPipelineLayoutCreateInfo.setLayoutCount(layoutInfo, 1);
        VkPipelineLayoutCreateInfo.pSetLayouts(layoutInfo, pSetLayouts);
        VkPipelineLayoutCreateInfo.pushConstantRangeCount(layoutInfo, 1);
        VkPipelineLayoutCreateInfo.pPushConstantRanges(layoutInfo, pushRange);

        MemorySegment pLayout = arena.allocate(Vulkan.C_POINTER);
        int res = Vulkan.vkCreatePipelineLayout(device, layoutInfo, vkAlloc, pLayout);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreatePipelineLayout failed: " + res);
        }
        this.pipelineLayout = MemorySegment.ofAddress(pLayout.get(ValueLayout.JAVA_LONG, 0));
    }

    public MemorySegment getOrCreatePipeline(int stateKey) {
        MemorySegment existing = pipelineVariants.get(stateKey);
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            existing = pipelineVariants.get(stateKey);
            if (existing != null) {
                return existing;
            }
            if (device.equals(MemorySegment.NULL) || vertModule.equals(MemorySegment.NULL) || fragModule.equals(MemorySegment.NULL)) {
                return pipeline;
            }
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
                MemorySegment created = buildPipelineVariant(stateKey, arena, vkAlloc);
                pipelineVariants.put(stateKey, created);
                return created;
            }
        }
    }

    private MemorySegment buildPipelineVariant(int stateKey, Arena arena, MemorySegment vkAlloc) {
        int blendMode = stateKey & 0x3;
        boolean depthTest = (stateKey & 4) != 0;
        boolean depthWrite = (stateKey & 8) != 0;
        int depthOp = (stateKey >>> 4) & 0x7;
        boolean depthBias = (stateKey & 128) != 0;

        MemorySegment stages = VkPipelineShaderStageCreateInfo.allocateArray(2, arena);

        MemorySegment vertStage = VkPipelineShaderStageCreateInfo.asSlice(stages, 0);
        VkPipelineShaderStageCreateInfo.sType(vertStage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
        VkPipelineShaderStageCreateInfo.pNext(vertStage, MemorySegment.NULL);
        VkPipelineShaderStageCreateInfo.flags(vertStage, 0);
        VkPipelineShaderStageCreateInfo.stage(vertStage, 1 /* VK_SHADER_STAGE_VERTEX_BIT */);
        VkPipelineShaderStageCreateInfo.module(vertStage, vertModule);
        VkPipelineShaderStageCreateInfo.pName(vertStage, arena.allocateFrom("main"));

        MemorySegment fragStage = VkPipelineShaderStageCreateInfo.asSlice(stages, 1);
        VkPipelineShaderStageCreateInfo.sType(fragStage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
        VkPipelineShaderStageCreateInfo.pNext(fragStage, MemorySegment.NULL);
        VkPipelineShaderStageCreateInfo.flags(fragStage, 0);
        VkPipelineShaderStageCreateInfo.stage(fragStage, 16 /* VK_SHADER_STAGE_FRAGMENT_BIT */);
        VkPipelineShaderStageCreateInfo.module(fragStage, fragModule);
        VkPipelineShaderStageCreateInfo.pName(fragStage, arena.allocateFrom("main"));

        // Vertex Input: stride = 36 bytes (pos:12 + color:16 + uv:8)
        MemorySegment bindingDesc = VkVertexInputBindingDescription.allocate(arena);
        VkVertexInputBindingDescription.binding(bindingDesc, 0);
        VkVertexInputBindingDescription.stride(bindingDesc, 36);
        VkVertexInputBindingDescription.inputRate(bindingDesc, 0 /* VK_VERTEX_INPUT_RATE_VERTEX */);

        MemorySegment attrDescs = VkVertexInputAttributeDescription.allocateArray(3, arena);
        // Location 0: inPosition (vec3) -> VK_FORMAT_R32G32B32_SFLOAT (106)
        MemorySegment a0 = VkVertexInputAttributeDescription.asSlice(attrDescs, 0);
        VkVertexInputAttributeDescription.location(a0, 0);
        VkVertexInputAttributeDescription.binding(a0, 0);
        VkVertexInputAttributeDescription.format(a0, 106);
        VkVertexInputAttributeDescription.offset(a0, 0);

        // Location 1: inColor (vec4) -> VK_FORMAT_R32G32B32A32_SFLOAT (109)
        MemorySegment a1 = VkVertexInputAttributeDescription.asSlice(attrDescs, 1);
        VkVertexInputAttributeDescription.location(a1, 1);
        VkVertexInputAttributeDescription.binding(a1, 0);
        VkVertexInputAttributeDescription.format(a1, 109);
        VkVertexInputAttributeDescription.offset(a1, 12);

        // Location 2: inUV (vec2) -> VK_FORMAT_R32G32_SFLOAT (103)
        MemorySegment a2 = VkVertexInputAttributeDescription.asSlice(attrDescs, 2);
        VkVertexInputAttributeDescription.location(a2, 2);
        VkVertexInputAttributeDescription.binding(a2, 0);
        VkVertexInputAttributeDescription.format(a2, 103);
        VkVertexInputAttributeDescription.offset(a2, 28);

        MemorySegment vertexInputInfo = VkPipelineVertexInputStateCreateInfo.allocate(arena);
        VkPipelineVertexInputStateCreateInfo.sType(vertexInputInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO());
        VkPipelineVertexInputStateCreateInfo.pNext(vertexInputInfo, MemorySegment.NULL);
        VkPipelineVertexInputStateCreateInfo.flags(vertexInputInfo, 0);
        VkPipelineVertexInputStateCreateInfo.vertexBindingDescriptionCount(vertexInputInfo, 1);
        VkPipelineVertexInputStateCreateInfo.pVertexBindingDescriptions(vertexInputInfo, bindingDesc);
        VkPipelineVertexInputStateCreateInfo.vertexAttributeDescriptionCount(vertexInputInfo, 3);
        VkPipelineVertexInputStateCreateInfo.pVertexAttributeDescriptions(vertexInputInfo, attrDescs);

        // Input Assembly: Triangles
        MemorySegment inputAssembly = VkPipelineInputAssemblyStateCreateInfo.allocate(arena);
        VkPipelineInputAssemblyStateCreateInfo.sType(inputAssembly, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO());
        VkPipelineInputAssemblyStateCreateInfo.pNext(inputAssembly, MemorySegment.NULL);
        VkPipelineInputAssemblyStateCreateInfo.flags(inputAssembly, 0);
        VkPipelineInputAssemblyStateCreateInfo.topology(inputAssembly, 3 /* VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST */);
        VkPipelineInputAssemblyStateCreateInfo.primitiveRestartEnable(inputAssembly, 0);

        // Viewport State: dynamic viewport & scissor
        MemorySegment viewportState = VkPipelineViewportStateCreateInfo.allocate(arena);
        VkPipelineViewportStateCreateInfo.sType(viewportState, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO());
        VkPipelineViewportStateCreateInfo.pNext(viewportState, MemorySegment.NULL);
        VkPipelineViewportStateCreateInfo.flags(viewportState, 0);
        VkPipelineViewportStateCreateInfo.viewportCount(viewportState, 1);
        VkPipelineViewportStateCreateInfo.pViewports(viewportState, MemorySegment.NULL);
        VkPipelineViewportStateCreateInfo.scissorCount(viewportState, 1);
        VkPipelineViewportStateCreateInfo.pScissors(viewportState, MemorySegment.NULL);

        // Rasterization State: no face culling, fill (with optional polygon offset for breaking cracks / decals)
        MemorySegment rasterizer = VkPipelineRasterizationStateCreateInfo.allocate(arena);
        VkPipelineRasterizationStateCreateInfo.sType(rasterizer, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO());
        VkPipelineRasterizationStateCreateInfo.pNext(rasterizer, MemorySegment.NULL);
        VkPipelineRasterizationStateCreateInfo.flags(rasterizer, 0);
        VkPipelineRasterizationStateCreateInfo.depthClampEnable(rasterizer, 0);
        VkPipelineRasterizationStateCreateInfo.rasterizerDiscardEnable(rasterizer, 0);
        VkPipelineRasterizationStateCreateInfo.polygonMode(rasterizer, 0 /* VK_POLYGON_MODE_FILL */);
        VkPipelineRasterizationStateCreateInfo.cullMode(rasterizer, 0 /* VK_CULL_MODE_NONE */);
        VkPipelineRasterizationStateCreateInfo.frontFace(rasterizer, 0 /* VK_FRONT_FACE_COUNTER_CLOCKWISE */);
        VkPipelineRasterizationStateCreateInfo.depthBiasEnable(rasterizer, depthBias ? 1 : 0);
        VkPipelineRasterizationStateCreateInfo.depthBiasConstantFactor(rasterizer, depthBias ? -3.0f : 0.0f);
        VkPipelineRasterizationStateCreateInfo.depthBiasClamp(rasterizer, 0.0f);
        VkPipelineRasterizationStateCreateInfo.depthBiasSlopeFactor(rasterizer, depthBias ? -3.0f : 0.0f);
        VkPipelineRasterizationStateCreateInfo.lineWidth(rasterizer, 1.0f);

        // Multisample State
        MemorySegment multisampling = VkPipelineMultisampleStateCreateInfo.allocate(arena);
        VkPipelineMultisampleStateCreateInfo.sType(multisampling, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO());
        VkPipelineMultisampleStateCreateInfo.pNext(multisampling, MemorySegment.NULL);
        VkPipelineMultisampleStateCreateInfo.flags(multisampling, 0);
        VkPipelineMultisampleStateCreateInfo.rasterizationSamples(multisampling, 1 /* VK_SAMPLE_COUNT_1_BIT */);

        // Depth Stencil State
        MemorySegment depthStencil = VkPipelineDepthStencilStateCreateInfo.allocate(arena);
        VkPipelineDepthStencilStateCreateInfo.sType(depthStencil, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO());
        VkPipelineDepthStencilStateCreateInfo.pNext(depthStencil, MemorySegment.NULL);
        VkPipelineDepthStencilStateCreateInfo.flags(depthStencil, 0);
        VkPipelineDepthStencilStateCreateInfo.depthTestEnable(depthStencil, depthTest ? 1 : 0);
        VkPipelineDepthStencilStateCreateInfo.depthWriteEnable(depthStencil, depthWrite ? 1 : 0);
        VkPipelineDepthStencilStateCreateInfo.depthCompareOp(depthStencil, depthOp);
        VkPipelineDepthStencilStateCreateInfo.depthBoundsTestEnable(depthStencil, 0);
        VkPipelineDepthStencilStateCreateInfo.stencilTestEnable(depthStencil, 0);
        VkPipelineDepthStencilStateCreateInfo.minDepthBounds(depthStencil, 0.0f);
        VkPipelineDepthStencilStateCreateInfo.maxDepthBounds(depthStencil, 1.0f);

        // Color Blend State (0=None, 1=Standard Alpha, 2=Additive Glow, 3=Premultiplied Alpha for Skia Ganesh)
        MemorySegment colorBlendAttachment = VkPipelineColorBlendAttachmentState.allocate(arena);
        if (blendMode == BLEND_NONE) {
            VkPipelineColorBlendAttachmentState.blendEnable(colorBlendAttachment, 0);
        } else if (blendMode == BLEND_ADDITIVE) {
            VkPipelineColorBlendAttachmentState.blendEnable(colorBlendAttachment, 1);
            VkPipelineColorBlendAttachmentState.srcColorBlendFactor(colorBlendAttachment, 6 /* VK_BLEND_FACTOR_SRC_ALPHA */);
            VkPipelineColorBlendAttachmentState.dstColorBlendFactor(colorBlendAttachment, 1 /* VK_BLEND_FACTOR_ONE */);
            VkPipelineColorBlendAttachmentState.colorBlendOp(colorBlendAttachment, 0 /* VK_BLEND_OP_ADD */);
            VkPipelineColorBlendAttachmentState.srcAlphaBlendFactor(colorBlendAttachment, 1 /* VK_BLEND_FACTOR_ONE */);
            VkPipelineColorBlendAttachmentState.dstAlphaBlendFactor(colorBlendAttachment, 0 /* VK_BLEND_FACTOR_ZERO */);
            VkPipelineColorBlendAttachmentState.alphaBlendOp(colorBlendAttachment, 0 /* VK_BLEND_OP_ADD */);
        } else if (blendMode == BLEND_PREMUL) {
            VkPipelineColorBlendAttachmentState.blendEnable(colorBlendAttachment, 1);
            VkPipelineColorBlendAttachmentState.srcColorBlendFactor(colorBlendAttachment, 1 /* VK_BLEND_FACTOR_ONE */);
            VkPipelineColorBlendAttachmentState.dstColorBlendFactor(colorBlendAttachment, 7 /* VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA */);
            VkPipelineColorBlendAttachmentState.colorBlendOp(colorBlendAttachment, 0 /* VK_BLEND_OP_ADD */);
            VkPipelineColorBlendAttachmentState.srcAlphaBlendFactor(colorBlendAttachment, 1 /* VK_BLEND_FACTOR_ONE */);
            VkPipelineColorBlendAttachmentState.dstAlphaBlendFactor(colorBlendAttachment, 7 /* VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA */);
            VkPipelineColorBlendAttachmentState.alphaBlendOp(colorBlendAttachment, 0 /* VK_BLEND_OP_ADD */);
        } else {
            VkPipelineColorBlendAttachmentState.blendEnable(colorBlendAttachment, 1);
            VkPipelineColorBlendAttachmentState.srcColorBlendFactor(colorBlendAttachment, 6 /* VK_BLEND_FACTOR_SRC_ALPHA */);
            VkPipelineColorBlendAttachmentState.dstColorBlendFactor(colorBlendAttachment, 7 /* VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA */);
            VkPipelineColorBlendAttachmentState.colorBlendOp(colorBlendAttachment, 0 /* VK_BLEND_OP_ADD */);
            VkPipelineColorBlendAttachmentState.srcAlphaBlendFactor(colorBlendAttachment, 1 /* VK_BLEND_FACTOR_ONE */);
            VkPipelineColorBlendAttachmentState.dstAlphaBlendFactor(colorBlendAttachment, 7 /* VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA */);
            VkPipelineColorBlendAttachmentState.alphaBlendOp(colorBlendAttachment, 0 /* VK_BLEND_OP_ADD */);
        }
        VkPipelineColorBlendAttachmentState.colorWriteMask(colorBlendAttachment, 15 /* R | G | B | A */);

        MemorySegment colorBlending = VkPipelineColorBlendStateCreateInfo.allocate(arena);
        VkPipelineColorBlendStateCreateInfo.sType(colorBlending, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO());
        VkPipelineColorBlendStateCreateInfo.pNext(colorBlending, MemorySegment.NULL);
        VkPipelineColorBlendStateCreateInfo.flags(colorBlending, 0);
        VkPipelineColorBlendStateCreateInfo.logicOpEnable(colorBlending, 0);
        VkPipelineColorBlendStateCreateInfo.attachmentCount(colorBlending, 1);
        VkPipelineColorBlendStateCreateInfo.pAttachments(colorBlending, colorBlendAttachment);

        // Dynamic State: Viewport & Scissor
        MemorySegment pDynStates = arena.allocate(MemoryLayout.sequenceLayout(2, Vulkan.C_INT));
        pDynStates.setAtIndex(ValueLayout.JAVA_INT, 0, 0 /* VK_DYNAMIC_STATE_VIEWPORT */);
        pDynStates.setAtIndex(ValueLayout.JAVA_INT, 1, 1 /* VK_DYNAMIC_STATE_SCISSOR */);

        MemorySegment dynamicState = VkPipelineDynamicStateCreateInfo.allocate(arena);
        VkPipelineDynamicStateCreateInfo.sType(dynamicState, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO());
        VkPipelineDynamicStateCreateInfo.pNext(dynamicState, MemorySegment.NULL);
        VkPipelineDynamicStateCreateInfo.flags(dynamicState, 0);
        VkPipelineDynamicStateCreateInfo.dynamicStateCount(dynamicState, 2);
        VkPipelineDynamicStateCreateInfo.pDynamicStates(dynamicState, pDynStates);

        // Create Graphics Pipeline (Dynamic Rendering via VkPipelineRenderingCreateInfo when renderPass == NULL)
        MemorySegment pipePNext = MemorySegment.NULL;
        if (renderPass.equals(MemorySegment.NULL)) {
            MemorySegment pColorFmt = arena.allocateFrom(ValueLayout.JAVA_INT, this.colorFormat);
            MemorySegment dynRenderInfo = VkPipelineRenderingCreateInfo.allocate(arena);
            dynRenderInfo.fill((byte) 0);
            VkPipelineRenderingCreateInfo.sType(dynRenderInfo, 1000044002 /* VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO */);
            VkPipelineRenderingCreateInfo.pNext(dynRenderInfo, MemorySegment.NULL);
            VkPipelineRenderingCreateInfo.viewMask(dynRenderInfo, 0);
            VkPipelineRenderingCreateInfo.colorAttachmentCount(dynRenderInfo, 1);
            VkPipelineRenderingCreateInfo.pColorAttachmentFormats(dynRenderInfo, pColorFmt);
            VkPipelineRenderingCreateInfo.depthAttachmentFormat(dynRenderInfo, 126 /* VK_FORMAT_D32_SFLOAT */);
            VkPipelineRenderingCreateInfo.stencilAttachmentFormat(dynRenderInfo, 0);
            pipePNext = dynRenderInfo;
        }

        MemorySegment pipelineInfo = VkGraphicsPipelineCreateInfo.allocate(arena);
        VkGraphicsPipelineCreateInfo.sType(pipelineInfo, Vulkan.VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO());
        VkGraphicsPipelineCreateInfo.pNext(pipelineInfo, pipePNext);
        VkGraphicsPipelineCreateInfo.flags(pipelineInfo, 0);
        VkGraphicsPipelineCreateInfo.stageCount(pipelineInfo, 2);
        VkGraphicsPipelineCreateInfo.pStages(pipelineInfo, stages);
        VkGraphicsPipelineCreateInfo.pVertexInputState(pipelineInfo, vertexInputInfo);
        VkGraphicsPipelineCreateInfo.pInputAssemblyState(pipelineInfo, inputAssembly);
        VkGraphicsPipelineCreateInfo.pTessellationState(pipelineInfo, MemorySegment.NULL);
        VkGraphicsPipelineCreateInfo.pViewportState(pipelineInfo, viewportState);
        VkGraphicsPipelineCreateInfo.pRasterizationState(pipelineInfo, rasterizer);
        VkGraphicsPipelineCreateInfo.pMultisampleState(pipelineInfo, multisampling);
        VkGraphicsPipelineCreateInfo.pDepthStencilState(pipelineInfo, depthStencil);
        VkGraphicsPipelineCreateInfo.pColorBlendState(pipelineInfo, colorBlending);
        VkGraphicsPipelineCreateInfo.pDynamicState(pipelineInfo, dynamicState);
        VkGraphicsPipelineCreateInfo.layout(pipelineInfo, pipelineLayout);
        VkGraphicsPipelineCreateInfo.renderPass(pipelineInfo, renderPass);
        VkGraphicsPipelineCreateInfo.subpass(pipelineInfo, 0);
        VkGraphicsPipelineCreateInfo.basePipelineHandle(pipelineInfo, MemorySegment.NULL);
        VkGraphicsPipelineCreateInfo.basePipelineIndex(pipelineInfo, -1);

        MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
        MemorySegment pipeCache = VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
        int res = Vulkan.vkCreateGraphicsPipelines(device, pipeCache, 1, pipelineInfo, vkAlloc, pPipe);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreateGraphicsPipelines failed: " + res);
        }
        return MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
    }

    private void createDepthResources(int width, int height, Arena arena, MemorySegment vkAlloc) {
        if (this.physicalDevice.equals(MemorySegment.NULL)) {
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.getPhysicalDeviceInfo() != null) {
                this.physicalDevice = ctx.getPhysicalDeviceInfo().device();
            }
        }
        MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
        VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
        VkImageCreateInfo.pNext(imgInfo, MemorySegment.NULL);
        VkImageCreateInfo.flags(imgInfo, 0);
        VkImageCreateInfo.imageType(imgInfo, 1 /* VK_IMAGE_TYPE_2D */);
        VkImageCreateInfo.format(imgInfo, 126 /* VK_FORMAT_D32_SFLOAT */);

        MemorySegment extent = VkImageCreateInfo.extent(imgInfo);
        VkExtent3D.width(extent, Math.max(width, 1));
        VkExtent3D.height(extent, Math.max(height, 1));
        VkExtent3D.depth(extent, 1);

        VkImageCreateInfo.mipLevels(imgInfo, 1);
        VkImageCreateInfo.arrayLayers(imgInfo, 1);
        VkImageCreateInfo.samples(imgInfo, 1);
        VkImageCreateInfo.tiling(imgInfo, 0 /* VK_IMAGE_TILING_OPTIMAL */);
        VkImageCreateInfo.usage(imgInfo, 32 /* VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT */);
        VkImageCreateInfo.sharingMode(imgInfo, 0);
        VkImageCreateInfo.initialLayout(imgInfo, 0);

        MemorySegment pImg = arena.allocate(Vulkan.C_POINTER);
        int res = Vulkan.vkCreateImage(device, imgInfo, vkAlloc, pImg);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreateImage depth failed: " + res);
        }
        this.depthImage = MemorySegment.ofAddress(pImg.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
        Vulkan.vkGetImageMemoryRequirements(device, this.depthImage, memReqs);
        int memType = findMemoryType(VkMemoryRequirements.memoryTypeBits(memReqs), 1 /* DEVICE_LOCAL */, arena);
        if (memType < 0) memType = findMemoryType(VkMemoryRequirements.memoryTypeBits(memReqs), 0, arena);

        MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
        VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
        VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
        VkMemoryAllocateInfo.allocationSize(allocInfo, VkMemoryRequirements.size(memReqs));
        VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memType);

        MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
        res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkAllocateMemory depth failed: " + res);
        }
        this.depthMemory = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));
        Vulkan.vkBindImageMemory(device, this.depthImage, this.depthMemory, 0L);

        MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
        VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
        VkImageViewCreateInfo.pNext(viewInfo, MemorySegment.NULL);
        VkImageViewCreateInfo.flags(viewInfo, 0);
        VkImageViewCreateInfo.image(viewInfo, this.depthImage);
        VkImageViewCreateInfo.viewType(viewInfo, 1 /* VK_IMAGE_VIEW_TYPE_2D */);
        VkImageViewCreateInfo.format(viewInfo, 126 /* VK_FORMAT_D32_SFLOAT */);

        MemorySegment subres = VkImageViewCreateInfo.subresourceRange(viewInfo);
        VkImageSubresourceRange.aspectMask(subres, 2 /* VK_IMAGE_ASPECT_DEPTH_BIT */);
        VkImageSubresourceRange.baseMipLevel(subres, 0);
        VkImageSubresourceRange.levelCount(subres, 1);
        VkImageSubresourceRange.baseArrayLayer(subres, 0);
        VkImageSubresourceRange.layerCount(subres, 1);

        MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
        res = Vulkan.vkCreateImageView(device, viewInfo, vkAlloc, pView);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreateImageView depth failed: " + res);
        }
        this.depthImageView = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0));
    }

    private int findMemoryType(int typeFilter, int properties, Arena arena) {
        if (physicalDevice.equals(MemorySegment.NULL)) return 0;
        MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(arena);
        Vulkan.vkGetPhysicalDeviceMemoryProperties(physicalDevice, memProps);
        int typeCount = VkPhysicalDeviceMemoryProperties.memoryTypeCount(memProps);
        MemorySegment memTypes = VkPhysicalDeviceMemoryProperties.memoryTypes(memProps);
        for (int i = 0; i < typeCount; i++) {
            if ((typeFilter & (1 << i)) != 0) {
                MemorySegment slice = VkMemoryType.asSlice(memTypes, i);
                if ((VkMemoryType.propertyFlags(slice) & properties) == properties) {
                    return i;
                }
            }
        }
        return -1;
    }

    private void destroyDepthResources(MemorySegment vkAlloc) {
        if (!device.equals(MemorySegment.NULL)) {
            if (!depthImageView.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyImageView(device, depthImageView, vkAlloc);
                depthImageView = MemorySegment.NULL;
            }
            if (!depthImage.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyImage(device, depthImage, vkAlloc);
                Vulkan.vkFreeMemory(device, depthMemory, vkAlloc);
                depthImage = MemorySegment.NULL;
                depthMemory = MemorySegment.NULL;
            }
        }
    }

    public synchronized void createFramebuffers(List<MemorySegment> imageViews, int width, int height) {
        if (width <= 0 || height <= 0 || imageViews == null || imageViews.isEmpty()) {
            return;
        }
        if (VulkanContext.getInstance().isDeviceLost() || device.equals(MemorySegment.NULL)) {
            return;
        }
        destroyFramebuffers();
        this.swapchainImageViews.clear();
        this.swapchainImageViews.addAll(imageViews);
        this.currentWidth = width;
        this.currentHeight = height;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            destroyDepthResources(vkAlloc);
            createDepthResources(width, height, arena, vkAlloc);

            if (renderPass.equals(MemorySegment.NULL)) {
                return; // Dynamic Rendering renders directly to VkImageView without VkFramebuffer objects
            }

            for (MemorySegment view : imageViews) {
                MemorySegment pAttachments = arena.allocate(MemoryLayout.sequenceLayout(2, Vulkan.C_POINTER));
                pAttachments.setAtIndex(ValueLayout.JAVA_LONG, 0, view.address());
                pAttachments.setAtIndex(ValueLayout.JAVA_LONG, 1, depthImageView.address());

                MemorySegment fbInfo = VkFramebufferCreateInfo.allocate(arena);
                VkFramebufferCreateInfo.sType(fbInfo, Vulkan.VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO());
                VkFramebufferCreateInfo.pNext(fbInfo, MemorySegment.NULL);
                VkFramebufferCreateInfo.flags(fbInfo, 0);
                VkFramebufferCreateInfo.renderPass(fbInfo, renderPass);
                VkFramebufferCreateInfo.attachmentCount(fbInfo, 2);
                VkFramebufferCreateInfo.pAttachments(fbInfo, pAttachments);
                VkFramebufferCreateInfo.width(fbInfo, width);
                VkFramebufferCreateInfo.height(fbInfo, height);
                VkFramebufferCreateInfo.layers(fbInfo, 1);

                MemorySegment pFb = arena.allocate(Vulkan.C_POINTER);
                int res = Vulkan.vkCreateFramebuffer(device, fbInfo, vkAlloc, pFb);
                if (res != Vulkan.VK_SUCCESS()) {
                    throw new IllegalStateException("vkCreateFramebuffer failed: " + res);
                }
                framebuffers.add(MemorySegment.ofAddress(pFb.get(ValueLayout.JAVA_LONG, 0)));
            }
        }
    }

    private void destroyFramebuffers() {
        if (!device.equals(MemorySegment.NULL) && !framebuffers.isEmpty()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            for (MemorySegment fb : framebuffers) {
                if (!fb.equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroyFramebuffer(device, fb, vkAlloc);
                }
            }
            framebuffers.clear();
        }
    }

    private MemorySegment createShaderModule(MemorySegment device, byte[] spvBytes, Arena arena, MemorySegment vkAlloc) {
        MemorySegment pCode = arena.allocate(spvBytes.length, 4);
        MemorySegment.copy(MemorySegment.ofArray(spvBytes), 0L, pCode, 0L, spvBytes.length);

        MemorySegment info = VkShaderModuleCreateInfo.allocate(arena);
        VkShaderModuleCreateInfo.sType(info, Vulkan.VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO());
        VkShaderModuleCreateInfo.pNext(info, MemorySegment.NULL);
        VkShaderModuleCreateInfo.flags(info, 0);
        VkShaderModuleCreateInfo.codeSize(info, spvBytes.length);
        VkShaderModuleCreateInfo.pCode(info, pCode);

        MemorySegment pMod = arena.allocate(Vulkan.C_POINTER);
        int res = Vulkan.vkCreateShaderModule(device, info, vkAlloc, pMod);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreateShaderModule failed: " + res);
        }
        return MemorySegment.ofAddress(pMod.get(ValueLayout.JAVA_LONG, 0));
    }

    public boolean isInitialized() { return initialized; }
    public MemorySegment getRenderPass() { return renderPass; }
    public MemorySegment getPipelineLayout() { return pipelineLayout; }
    public MemorySegment getPipeline() { return pipeline; }
    public MemorySegment getFramebuffer(int imageIndex) {
        if (imageIndex >= 0 && imageIndex < framebuffers.size()) {
            return framebuffers.get(imageIndex);
        }
        return MemorySegment.NULL;
    }

    public MemorySegment getColorImageView(int imageIndex) {
        if (imageIndex >= 0 && imageIndex < swapchainImageViews.size()) {
            return swapchainImageViews.get(imageIndex);
        }
        return MemorySegment.NULL;
    }

    public MemorySegment getDepthImage() {
        return depthImage;
    }

    public MemorySegment getDepthImageView() {
        return depthImageView;
    }
    public int getWidth() { return currentWidth; }
    public int getHeight() { return currentHeight; }

    public int getColorFormat() {
        return colorFormat;
    }

    /**
     * Zero-allocation overload of {@link #beginDynamicRendering} using persistent TBBMalloc structs.
     */
    public void beginDynamicRendering(
            MemorySegment cmd,
            MemorySegment colorImageView,
            MemorySegment depthImageView,
            int width,
            int height,
            boolean clearColor,
            float r, float g, float b, float a,
            boolean clearDepth) {
        if (!VulkanContext.getInstance().isDynamicRenderingEnabled()
                || cmd == null || cmd.equals(MemorySegment.NULL)
                || colorImageView == null || colorImageView.equals(MemorySegment.NULL)) {
            return;
        }
        if (pDynColorAtt == null) {
            pDynColorAtt = VkRenderingAttachmentInfo.allocate(persistentDynArena);
            pDynColorAtt.fill((byte) 0);
            VkRenderingAttachmentInfo.sType(pDynColorAtt, 1000044001);
            VkRenderingAttachmentInfo.imageLayout(pDynColorAtt, 2);
            VkRenderingAttachmentInfo.storeOp(pDynColorAtt, 0);

            pDynDepthAtt = VkRenderingAttachmentInfo.allocate(persistentDynArena);
            pDynDepthAtt.fill((byte) 0);
            VkRenderingAttachmentInfo.sType(pDynDepthAtt, 1000044001);
            VkRenderingAttachmentInfo.imageLayout(pDynDepthAtt, 3);
            VkRenderingAttachmentInfo.storeOp(pDynDepthAtt, 0);

            pDynRenderInfo = VkRenderingInfo.allocate(persistentDynArena);
            pDynRenderInfo.fill((byte) 0);
            VkRenderingInfo.sType(pDynRenderInfo, 1000044000);
            VkRenderingInfo.layerCount(pDynRenderInfo, 1);
            VkRenderingInfo.colorAttachmentCount(pDynRenderInfo, 1);
        }
        VkRenderingAttachmentInfo.imageView(pDynColorAtt, colorImageView);
        VkRenderingAttachmentInfo.loadOp(pDynColorAtt, clearColor ? 1 : 0);
        if (clearColor) {
            MemorySegment cf = VkClearColorValue.float32(VkClearValue.color(VkRenderingAttachmentInfo.clearValue(pDynColorAtt)));
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 0, r);
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 1, g);
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 2, b);
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 3, a);
        }
        boolean hasDepth = depthImageView != null && !depthImageView.equals(MemorySegment.NULL);
        if (hasDepth) {
            VkRenderingAttachmentInfo.imageView(pDynDepthAtt, depthImageView);
            VkRenderingAttachmentInfo.loadOp(pDynDepthAtt, clearDepth ? 1 : 0);
            if (clearDepth) {
                MemorySegment dcv = VkRenderingAttachmentInfo.clearValue(pDynDepthAtt);
                VkClearDepthStencilValue.depth(VkClearValue.depthStencil(dcv), 1.0f);
                VkClearDepthStencilValue.stencil(VkClearValue.depthStencil(dcv), 0);
            }
        }
        MemorySegment area = VkRenderingInfo.renderArea(pDynRenderInfo);
        VkOffset2D.x(VkRect2D.offset(area), 0);
        VkOffset2D.y(VkRect2D.offset(area), 0);
        VkExtent2D.width(VkRect2D.extent(area), Math.max(1, width));
        VkExtent2D.height(VkRect2D.extent(area), Math.max(1, height));
        VkRenderingInfo.pColorAttachments(pDynRenderInfo, pDynColorAtt);
        VkRenderingInfo.pDepthAttachment(pDynRenderInfo, hasDepth ? pDynDepthAtt : MemorySegment.NULL);
        Vulkan.vkCmdBeginRendering(cmd, pDynRenderInfo);
    }

    /**
     * Begins Vulkan 1.3 Dynamic Rendering ({@code vkCmdBeginRendering}) bypassing legacy {@code VkRenderPass}/{@code VkFramebuffer}
     * overhead when {@link VulkanContext#isDynamicRenderingEnabled()} is active.
     */
    public void beginDynamicRendering(
            MemorySegment cmd,
            MemorySegment colorImageView,
            MemorySegment depthImageView,
            int width,
            int height,
            boolean clearColor,
            float r, float g, float b, float a,
            boolean clearDepth,
            Arena arena) {
        if (!VulkanContext.getInstance().isDynamicRenderingEnabled()
                || cmd == null || cmd.equals(MemorySegment.NULL)
                || colorImageView == null || colorImageView.equals(MemorySegment.NULL)) {
            return;
        }
        MemorySegment colorAtt = VkRenderingAttachmentInfo.allocate(arena);
        colorAtt.fill((byte) 0);
        VkRenderingAttachmentInfo.sType(colorAtt, 1000044001 /* VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO */);
        VkRenderingAttachmentInfo.imageView(colorAtt, colorImageView);
        VkRenderingAttachmentInfo.imageLayout(colorAtt, 2 /* VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL */);
        VkRenderingAttachmentInfo.loadOp(colorAtt, clearColor ? 1 /* CLEAR */ : 0 /* LOAD */);
        VkRenderingAttachmentInfo.storeOp(colorAtt, 0 /* STORE */);
        if (clearColor) {
            MemorySegment cv = VkRenderingAttachmentInfo.clearValue(colorAtt);
            MemorySegment cf = VkClearColorValue.float32(VkClearValue.color(cv));
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 0, r);
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 1, g);
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 2, b);
            cf.setAtIndex(ValueLayout.JAVA_FLOAT, 3, a);
        }

        MemorySegment depthAtt = MemorySegment.NULL;
        if (depthImageView != null && !depthImageView.equals(MemorySegment.NULL)) {
            depthAtt = VkRenderingAttachmentInfo.allocate(arena);
            depthAtt.fill((byte) 0);
            VkRenderingAttachmentInfo.sType(depthAtt, 1000044001 /* VK_STRUCTURE_TYPE_RENDERING_ATTACHMENT_INFO */);
            VkRenderingAttachmentInfo.imageView(depthAtt, depthImageView);
            VkRenderingAttachmentInfo.imageLayout(depthAtt, 3 /* VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL */);
            VkRenderingAttachmentInfo.loadOp(depthAtt, clearDepth ? 1 /* CLEAR */ : 0 /* LOAD */);
            VkRenderingAttachmentInfo.storeOp(depthAtt, 0 /* STORE */);
            if (clearDepth) {
                MemorySegment dcv = VkRenderingAttachmentInfo.clearValue(depthAtt);
                VkClearDepthStencilValue.depth(VkClearValue.depthStencil(dcv), 1.0f);
                VkClearDepthStencilValue.stencil(VkClearValue.depthStencil(dcv), 0);
            }
        }

        MemorySegment rInfo = VkRenderingInfo.allocate(arena);
        rInfo.fill((byte) 0);
        VkRenderingInfo.sType(rInfo, 1000044000 /* VK_STRUCTURE_TYPE_RENDERING_INFO */);
        MemorySegment area = VkRenderingInfo.renderArea(rInfo);
        VkOffset2D.x(VkRect2D.offset(area), 0);
        VkOffset2D.y(VkRect2D.offset(area), 0);
        VkExtent2D.width(VkRect2D.extent(area), Math.max(1, width));
        VkExtent2D.height(VkRect2D.extent(area), Math.max(1, height));
        VkRenderingInfo.layerCount(rInfo, 1);
        VkRenderingInfo.colorAttachmentCount(rInfo, 1);
        VkRenderingInfo.pColorAttachments(rInfo, colorAtt);
        VkRenderingInfo.pDepthAttachment(rInfo, depthAtt);
        if (VulkanFastCmd.isDynamicRenderingBound()) {
            VulkanFastCmd.cmdBeginRendering(cmd.address(), rInfo.address());
        } else {
            Vulkan.vkCmdBeginRendering(cmd, rInfo);
        }
    }

    public void endDynamicRendering(MemorySegment cmd) {
        if (VulkanContext.getInstance().isDynamicRenderingEnabled()
                && cmd != null && !cmd.equals(MemorySegment.NULL)) {
            if (VulkanFastCmd.isDynamicRenderingBound()) {
                VulkanFastCmd.cmdEndRendering(cmd.address());
            } else {
                Vulkan.vkCmdEndRendering(cmd);
            }
        }
    }

    /**
     * Live-reloads UI/composite shader modules and graphics pipeline variants when
     * {@code JZVideoConfig.shaderCompileType} switches between precompiled {@code .spv} and runtime JIT.
     */
    public synchronized void reloadShaders(int compileMode) {
        String currentMacroSig = net.chiretallyn.jing_zero.shader.JingZeroShaderSources.getActiveMacroSignature();
        boolean macroChangedInJit = (compileMode == 1) && !currentMacroSig.equals(activeMacroSignature);
        if (!initialized || device.equals(MemorySegment.NULL)
                || (compileMode == activeCompileMode && !macroChangedInJit)) {
            return;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            Vulkan.vkDeviceWaitIdle(device);
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

            for (MemorySegment pipe : pipelineVariants.values()) {
                if (pipe != null && !pipe.equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroyPipeline(device, pipe, vkAlloc);
                }
            }
            pipelineVariants.clear();
            pipeline = MemorySegment.NULL;
            if (!vertModule.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyShaderModule(device, vertModule, vkAlloc);
                vertModule = MemorySegment.NULL;
            }
            if (!fragModule.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyShaderModule(device, fragModule, vkAlloc);
                fragModule = MemorySegment.NULL;
            }

            boolean preferJit = (compileMode == 1);
            byte[] vertBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/basic_ui_vert.spv", preferJit);
            byte[] fragBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/basic_ui_frag.spv", preferJit);
            this.vertModule = createShaderModule(device, vertBytes, arena, vkAlloc);
            this.fragModule = createShaderModule(device, fragBytes, arena, vkAlloc);
            this.activeCompileMode = compileMode;
            this.activeMacroSignature = currentMacroSig;
            this.pipeline = getOrCreatePipeline(makeStateKey(BLEND_ALPHA, false, false, 3));
            destroyMeshletPipelineAndModules(vkAlloc);
            initMeshletPipeline(compileMode, arena, vkAlloc);
            LOGGER.info("[VulkanGraphicsPipeline] Live-reloaded graphics shaders (mode={}).", preferJit ? "JIT" : "SPV");
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGraphicsPipeline] Live shader reload skipped: {}", t.getMessage());
        }
    }

    public synchronized void dispatchMeshTasks(MemorySegment cmd, int groupCountX, int groupCountY, int groupCountZ) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isMeshShaderEnabled()
                || cmd == null || cmd.equals(MemorySegment.NULL)
                || groupCountX <= 0 || groupCountY <= 0 || groupCountZ <= 0) {
            return;
        }
        if (VulkanFastCmd.isMeshTasksBound()) {
            VulkanFastCmd.cmdDrawMeshTasksEXT(cmd.address(), groupCountX, groupCountY, groupCountZ);
            return;
        }
        MemorySegment pfn = ctx.getDeviceProc("vkCmdDrawMeshTasksEXT");
        if (pfn != null && !pfn.equals(MemorySegment.NULL) && pfn.address() != 0L) {
            VulkanFastCmd.cmdDrawMeshTasksEXT(pfn, cmd.address(), groupCountX, groupCountY, groupCountZ);
        }
    }

    public synchronized void dispatchMeshTasksIndirectCount(
            MemorySegment cmd,
            MemorySegment taskBuffer,
            long offset,
            MemorySegment countBuffer,
            long countOffset,
            int maxDrawCount,
            int stride) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isMeshShaderEnabled() || cmd == null || cmd.equals(MemorySegment.NULL)
                || taskBuffer == null || taskBuffer.equals(MemorySegment.NULL)
                || countBuffer == null || countBuffer.equals(MemorySegment.NULL)
                || maxDrawCount <= 0) {
            return;
        }
        if (VulkanFastCmd.isMeshTasksIndirectCountBound()) {
            VulkanFastCmd.cmdDrawMeshTasksIndirectCountEXT(
                    cmd.address(), taskBuffer.address(), offset, countBuffer.address(), countOffset, maxDrawCount, stride);
            return;
        }
        MemorySegment pfn = ctx.getDeviceProc("vkCmdDrawMeshTasksIndirectCountEXT");
        if (pfn != null && !pfn.equals(MemorySegment.NULL) && pfn.address() != 0L) {
            PFN_vkCmdDrawMeshTasksIndirectCountEXT.invoke(
                    pfn, cmd, taskBuffer, offset, countBuffer, countOffset, maxDrawCount, stride);
        } else {
            dispatchMeshTasks(cmd, maxDrawCount, 1, 1);
        }
    }

    public boolean isMeshletPipelineReady() {
        return VulkanContext.getInstance().isMeshShaderEnabled()
                && !meshletPipeline.equals(MemorySegment.NULL)
                && !meshletPipelineLayout.equals(MemorySegment.NULL);
    }

    public boolean isHybridMeshletGbufferPipelineReady() {
        return VulkanContext.getInstance().isMeshShaderEnabled()
                && VulkanContext.getInstance().isDynamicRenderingEnabled()
                && !meshletGbufferPipeline.equals(MemorySegment.NULL)
                && !meshletPipelineLayout.equals(MemorySegment.NULL);
    }

    public boolean isHybridGbufferReady() {
        return gbufAlbedoAo != null && gbufNormalRough != null
                && gbufMotionMetal != null && gbufWorldPosValid != null
                && !gbufSampler.equals(MemorySegment.NULL);
    }

    public boolean isHybridGbufferPopulatedThisFrame() {
        return gbufPopulatedThisFrame && isHybridGbufferReady();
    }

    public int getGbufGeneration() { return gbufGeneration; }
    public MemorySegment getGbufAlbedoView() { return gbufAlbedoAo != null ? gbufAlbedoAo.imageView() : MemorySegment.NULL; }
    public MemorySegment getGbufNormalRoughView() { return gbufNormalRough != null ? gbufNormalRough.imageView() : MemorySegment.NULL; }
    public MemorySegment getGbufMotionMetalView() { return gbufMotionMetal != null ? gbufMotionMetal.imageView() : MemorySegment.NULL; }
    public MemorySegment getGbufWorldPosView() { return gbufWorldPosValid != null ? gbufWorldPosValid.imageView() : MemorySegment.NULL; }
    public MemorySegment getGbufSampler() { return gbufSampler; }

    private static void buildSunShadowViewProj(
            float sunX, float sunY, float sunZ,
            float camX, float camY, float camZ,
            int shadowMapSize,
            float[] outMat16) {
        float lLen = (float) Math.sqrt(sunX * sunX + sunY * sunY + sunZ * sunZ);
        float lx = sunX / Math.max(1e-5f, lLen);
        float ly = sunY / Math.max(1e-5f, lLen);
        float lz = sunZ / Math.max(1e-5f, lLen);

        // Right-handed light orthonormal basis (R, U, L) where L points TOWARD the celestial caster (Sun or Moon)
        float upX = 0.0f, upY = (Math.abs(ly) > 0.98f) ? 0.0f : 1.0f, upZ = (Math.abs(ly) > 0.98f) ? 1.0f : 0.0f;
        float rx = upY * lz - upZ * ly;
        float ry = upZ * lx - upX * lz;
        float rz = upX * ly - upY * lx;
        float rInv = 1.0f / Math.max(1e-5f, (float) Math.sqrt(rx * rx + ry * ry + rz * rz));
        rx *= rInv;
        ry *= rInv;
        rz *= rInv;

        float ux = ly * rz - lz * ry;
        float uy = lz * rx - lx * rz;
        float uz = lx * ry - ly * rx;

        // World-grid texel snapping at active 1K..8K resolution eliminates shadow shimmering during camera movement
        double texelWorld = (2.0 * SUN_SHADOW_RADIUS) / (double) Math.max(1024, shadowMapSize);
        double camLX = (double) camX * rx + (double) camY * ry + (double) camZ * rz;
        double camLY = (double) camX * ux + (double) camY * uy + (double) camZ * uz;
        float snapOffX = (float) (camLX - Math.floor(camLX / texelWorld) * texelWorld);
        float snapOffY = (float) (camLY - Math.floor(camLY / texelWorld) * texelWorld);

        float invR = 1.0f / SUN_SHADOW_RADIUS;
        float invD = 1.0f / (2.0f * SUN_SHADOW_HALF_DEPTH);

        // Column-major Vulkan [0,1] orthographic projection (closer-to-light => smaller depth z -> 0)
        outMat16[0] = rx * invR;
        outMat16[4] = ry * invR;
        outMat16[8] = rz * invR;
        outMat16[12] = snapOffX * invR;
        outMat16[1] = ux * invR;
        outMat16[5] = uy * invR;
        outMat16[9] = uz * invR;
        outMat16[13] = snapOffY * invR;
        outMat16[2] = -lx * invD;
        outMat16[6] = -ly * invD;
        outMat16[10] = -lz * invD;
        outMat16[14] = 0.5f;
        outMat16[3] = 0.0f;
        outMat16[7] = 0.0f;
        outMat16[11] = 0.0f;
        outMat16[15] = 1.0f;
    }

    public boolean isSunShadowReady() {
        return sunShadowDepth != null && !sunShadowSampler.equals(MemorySegment.NULL);
    }

    public boolean isSunShadowPopulatedThisFrame() {
        return sunShadowPopulatedThisFrame && isSunShadowReady();
    }

    public int getSunShadowGeneration() {
        return sunShadowGeneration;
    }

    public int getActiveSunShadowSize() {
        return activeSunShadowSize;
    }

    public int getSunShadowCasterMode() {
        return sunShadowPopulatedThisFrame ? sunShadowCasterMode : 0;
    }

    public MemorySegment getSunShadowView() {
        return sunShadowDepth != null ? sunShadowDepth.imageView() : MemorySegment.NULL;
    }

    public MemorySegment getSunShadowSampler() {
        return sunShadowSampler;
    }

    public float[] getSunShadowViewProj16() {
        return sunShadowViewProj16;
    }

    public MemorySegment getMeshletDescriptorSetLayout() {
        return meshletDescriptorSetLayout;
    }

    public MemorySegment getMeshletPipelineLayout() {
        return meshletPipelineLayout;
    }

    public synchronized boolean hasQueuedMeshlets() {
        return queuedMeshletCount > 0;
    }

    public synchronized boolean isQueuedMeshletViewProjSet() {
        return queuedMeshletViewProjSet;
    }

    /**
     * Defers freeing a chunk's persistent vertex & primitive slots in the shared GPU meshlet arena
     * until all in-flight GPU frames referencing them have completed.
     */
    void deferReleasePersistentMeshletSlots(int arenaGen, int vertOff, int vertCnt, int primOff, int primCnt) {
        if (vertOff < 0 || primOff < 0) return;
        VulkanContext.getInstance().deferCleanup(() -> {
            synchronized (VulkanGraphicsPipeline.this) {
                if (arenaGen == meshletArenaGeneration) {
                    persistentVertFreeList.free(vertOff, vertCnt);
                    persistentPrimFreeList.free(primOff, primCnt);
                }
            }
        });
    }

    private MemorySegment mapMeshletBuffer(net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier carrier,
                                           long sizeBytes, Arena arena) {
        MemorySegment mapped = carrier.mapPersistent(device, sizeBytes, arena);
        if (mapped.equals(MemorySegment.NULL)) {
            throw new IllegalStateException("mapPersistent(meshlet) failed");
        }
        return mapped;
    }

    public boolean fitsDhMeshletBudget(CachedChunkMeshlets dhMeshlets) {
        if (dhMeshlets == null) return false;
        return dhMeshlets.meshletCount <= DH_RESERVED_MESHLETS
                && dhMeshlets.vertCount <= DH_RESERVED_VERTICES
                && dhMeshlets.primCount <= DH_RESERVED_PRIMITIVES;
    }

    public float[] getSunShadowOrigin3() {
        return sunShadowOrigin3;
    }

    private int activeMeshletSlot() {
        return Math.floorMod((int) VulkanContext.getInstance().getSubmittedFrameCounter(), MESHLET_FRAME_SLOTS);
    }

    private synchronized boolean ensureMeshletStorageBuffers() {
        if (meshletBuffersAllocated) {
            return !meshletDescriptorSets[0].equals(MemorySegment.NULL);
        }
        if (!isMeshletPipelineReady()) {
            return false;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            VulkanContext ctx = VulkanContext.getInstance();
            long descBytes = (long) MESHLET_MAX_MESHLETS * MESHLET_DESC_STRIDE;
            long vertBytes = (long) MESHLET_ARENA_MAX_VERTICES * 64L;
            long primBytes = (long) MESHLET_ARENA_MAX_PRIMITIVES * 4L;
            long sceneUboBytes = MESHLET_SCENE_UBO_BYTES;

            meshletVertArenaCarrier = ctx.allocateStreamingBuffer(vertBytes, 32 /* STORAGE_BUFFER */).carrier();
            meshletPrimArenaCarrier = ctx.allocateStreamingBuffer(primBytes, 32 /* STORAGE_BUFFER */).carrier();
            meshletVertArenaMapped = mapMeshletBuffer(meshletVertArenaCarrier, vertBytes, arena);
            meshletPrimArenaMapped = mapMeshletBuffer(meshletPrimArenaCarrier, primBytes, arena);
            persistentVertFreeList.reset(MESHLET_PERSISTENT_VERT_CAP);
            persistentPrimFreeList.reset(MESHLET_PERSISTENT_PRIM_CAP);

            for (int s = 0; s < MESHLET_FRAME_SLOTS; s++) {
                meshletDescCarriers[s] = ctx.allocateStreamingBuffer(descBytes, 32 /* STORAGE_BUFFER */).carrier();
                meshletSceneUboCarriers[s] = ctx.allocateStreamingBuffer(sceneUboBytes, 16 /* UNIFORM_BUFFER */).carrier();

                meshletDescMapped[s] = mapMeshletBuffer(meshletDescCarriers[s], descBytes, arena);
                meshletSceneUboMapped[s] = mapMeshletBuffer(meshletSceneUboCarriers[s], sceneUboBytes, arena);
            }

            ensureGbufSamplerAndDummyHiZ(ctx, arena);

            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            MemorySegment poolSizes = VkDescriptorPoolSize.allocateArray(3, arena);
            MemorySegment ps0 = VkDescriptorPoolSize.asSlice(poolSizes, 0);
            VkDescriptorPoolSize.type(ps0, 7 /* VK_DESCRIPTOR_TYPE_STORAGE_BUFFER */);
            VkDescriptorPoolSize.descriptorCount(ps0, 3 * MESHLET_FRAME_SLOTS);
            MemorySegment ps1 = VkDescriptorPoolSize.asSlice(poolSizes, 1);
            VkDescriptorPoolSize.type(ps1, 6 /* VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER */);
            VkDescriptorPoolSize.descriptorCount(ps1, MESHLET_FRAME_SLOTS);
            MemorySegment ps2 = VkDescriptorPoolSize.asSlice(poolSizes, 2);
            VkDescriptorPoolSize.type(ps2, 1 /* VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER */);
            VkDescriptorPoolSize.descriptorCount(ps2, 2 * MESHLET_FRAME_SLOTS);

            MemorySegment poolInfo = VkDescriptorPoolCreateInfo.allocate(arena);
            VkDescriptorPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO());
            VkDescriptorPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
            VkDescriptorPoolCreateInfo.flags(poolInfo, 0);
            VkDescriptorPoolCreateInfo.maxSets(poolInfo, 2 * MESHLET_FRAME_SLOTS);
            VkDescriptorPoolCreateInfo.poolSizeCount(poolInfo, 3);
            VkDescriptorPoolCreateInfo.pPoolSizes(poolInfo, poolSizes);

            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateDescriptorPool(device, poolInfo, vkAlloc, pPool) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            meshletDescriptorPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment pSetLayouts = arena.allocate(ValueLayout.JAVA_LONG, MESHLET_FRAME_SLOTS);
            for (int s = 0; s < MESHLET_FRAME_SLOTS; s++) {
                pSetLayouts.setAtIndex(ValueLayout.JAVA_LONG, s, meshletDescriptorSetLayout.address());
            }
            MemorySegment allocInfo = VkDescriptorSetAllocateInfo.allocate(arena);
            VkDescriptorSetAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO());
            VkDescriptorSetAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkDescriptorSetAllocateInfo.descriptorPool(allocInfo, meshletDescriptorPool);
            VkDescriptorSetAllocateInfo.descriptorSetCount(allocInfo, MESHLET_FRAME_SLOTS);
            VkDescriptorSetAllocateInfo.pSetLayouts(allocInfo, pSetLayouts);

            MemorySegment pSets = arena.allocate(ValueLayout.JAVA_LONG, MESHLET_FRAME_SLOTS);
            if (Vulkan.vkAllocateDescriptorSets(device, allocInfo, pSets) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            for (int s = 0; s < MESHLET_FRAME_SLOTS; s++) {
                meshletDescriptorSets[s] = MemorySegment.ofAddress(pSets.getAtIndex(ValueLayout.JAVA_LONG, s));
            }

            MemorySegment hizImgInfo = VkDescriptorImageInfo.allocate(arena);
            VkDescriptorImageInfo.sampler(hizImgInfo, gbufSampler);
            VkDescriptorImageInfo.imageView(hizImgInfo, gbufDummyHiZ != null ? gbufDummyHiZ.imageView() : MemorySegment.NULL);
            VkDescriptorImageInfo.imageLayout(hizImgInfo, 5 /* SHADER_READ_ONLY_OPTIMAL */);

            MemorySegment bufInfos = VkDescriptorBufferInfo.allocateArray(4 * MESHLET_FRAME_SLOTS, arena);
            MemorySegment writes = VkWriteDescriptorSet.allocateArray(5 * MESHLET_FRAME_SLOTS, arena);
            long[] sizes = {descBytes, vertBytes, primBytes, sceneUboBytes};
            int[] dTypes = {7, 7, 7, 6};
            int biIdx = 0;
            int wIdx = 0;
            for (int s = 0; s < MESHLET_FRAME_SLOTS; s++) {
                MemorySegment[] bufs = {
                        meshletDescCarriers[s].buffer(),
                        meshletVertArenaCarrier.buffer(),
                        meshletPrimArenaCarrier.buffer(),
                        meshletSceneUboCarriers[s].buffer()
                };
                for (int i = 0; i < 4; i++) {
                    MemorySegment bi = VkDescriptorBufferInfo.asSlice(bufInfos, biIdx++);
                    VkDescriptorBufferInfo.buffer(bi, bufs[i]);
                    VkDescriptorBufferInfo.offset(bi, 0L);
                    VkDescriptorBufferInfo.range(bi, sizes[i]);

                    MemorySegment w = VkWriteDescriptorSet.asSlice(writes, wIdx++);
                    VkWriteDescriptorSet.sType(w, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                    VkWriteDescriptorSet.pNext(w, MemorySegment.NULL);
                    VkWriteDescriptorSet.dstSet(w, meshletDescriptorSets[s]);
                    VkWriteDescriptorSet.dstBinding(w, i);
                    VkWriteDescriptorSet.dstArrayElement(w, 0);
                    VkWriteDescriptorSet.descriptorCount(w, 1);
                    VkWriteDescriptorSet.descriptorType(w, dTypes[i]);
                    VkWriteDescriptorSet.pImageInfo(w, MemorySegment.NULL);
                    VkWriteDescriptorSet.pBufferInfo(w, bi);
                    VkWriteDescriptorSet.pTexelBufferView(w, MemorySegment.NULL);
                }
                MemorySegment w4 = VkWriteDescriptorSet.asSlice(writes, wIdx++);
                VkWriteDescriptorSet.sType(w4, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                VkWriteDescriptorSet.pNext(w4, MemorySegment.NULL);
                VkWriteDescriptorSet.dstSet(w4, meshletDescriptorSets[s]);
                VkWriteDescriptorSet.dstBinding(w4, 4);
                VkWriteDescriptorSet.dstArrayElement(w4, 0);
                VkWriteDescriptorSet.descriptorCount(w4, 1);
                VkWriteDescriptorSet.descriptorType(w4, 1 /* COMBINED_IMAGE_SAMPLER */);
                VkWriteDescriptorSet.pImageInfo(w4, hizImgInfo);
                VkWriteDescriptorSet.pBufferInfo(w4, MemorySegment.NULL);
                VkWriteDescriptorSet.pTexelBufferView(w4, MemorySegment.NULL);
                boundHizViewGen[s] = -1;
            }

            Vulkan.vkUpdateDescriptorSets(device, wIdx, writes, 0, MemorySegment.NULL);

            // Allocate & initialize dedicated Set 3 forward-shadow descriptor sets (zero layout alias with meshletShadowPipeline!)
            if (!meshletForwardShadowSetLayout.equals(MemorySegment.NULL)) {
                ensureForwardShadowDummy(ctx, arena);
                MemorySegment pShLayouts = arena.allocate(ValueLayout.JAVA_LONG, MESHLET_FRAME_SLOTS);
                for (int s = 0; s < MESHLET_FRAME_SLOTS; s++) {
                    pShLayouts.setAtIndex(ValueLayout.JAVA_LONG, s, meshletForwardShadowSetLayout.address());
                }
                VkDescriptorSetAllocateInfo.descriptorSetCount(allocInfo, MESHLET_FRAME_SLOTS);
                VkDescriptorSetAllocateInfo.pSetLayouts(allocInfo, pShLayouts);
                MemorySegment pShSets = arena.allocate(ValueLayout.JAVA_LONG, MESHLET_FRAME_SLOTS);
                if (Vulkan.vkAllocateDescriptorSets(device, allocInfo, pShSets) == Vulkan.VK_SUCCESS()) {
                    MemorySegment shImgInfo = VkDescriptorImageInfo.allocate(arena);
                    VkDescriptorImageInfo.sampler(shImgInfo, forwardShadowDummySampler);
                    VkDescriptorImageInfo.imageView(shImgInfo, forwardShadowDummyDepth != null ? forwardShadowDummyDepth.imageView() : MemorySegment.NULL);
                    VkDescriptorImageInfo.imageLayout(shImgInfo, 5 /* SHADER_READ_ONLY_OPTIMAL */);
                    MemorySegment shWrites = VkWriteDescriptorSet.allocateArray(MESHLET_FRAME_SLOTS, arena);
                    for (int s = 0; s < MESHLET_FRAME_SLOTS; s++) {
                        meshletForwardShadowSets[s] = MemorySegment.ofAddress(pShSets.getAtIndex(ValueLayout.JAVA_LONG, s));
                        boundForwardShadowGen[s] = -1;
                        MemorySegment sw = VkWriteDescriptorSet.asSlice(shWrites, s);
                        VkWriteDescriptorSet.sType(sw, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                        VkWriteDescriptorSet.pNext(sw, MemorySegment.NULL);
                        VkWriteDescriptorSet.dstSet(sw, meshletForwardShadowSets[s]);
                        VkWriteDescriptorSet.dstBinding(sw, 0);
                        VkWriteDescriptorSet.dstArrayElement(sw, 0);
                        VkWriteDescriptorSet.descriptorCount(sw, 1);
                        VkWriteDescriptorSet.descriptorType(sw, 1 /* COMBINED_IMAGE_SAMPLER */);
                        VkWriteDescriptorSet.pImageInfo(sw, shImgInfo);
                        VkWriteDescriptorSet.pBufferInfo(sw, MemorySegment.NULL);
                        VkWriteDescriptorSet.pTexelBufferView(sw, MemorySegment.NULL);
                    }
                    if (forwardShadowDummyDepth != null && !forwardShadowDummySampler.equals(MemorySegment.NULL)) {
                        Vulkan.vkUpdateDescriptorSets(device, MESHLET_FRAME_SLOTS, shWrites, 0, MemorySegment.NULL);
                    }
                }
            }
            meshletBuffersAllocated = true;
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGraphicsPipeline] Failed creating meshlet SSBOs: {}", t.getMessage());
            return false;
        }
    }

    public static CachedChunkMeshlets buildCachedChunkMeshlets(
            MemorySegment srcVertices36B,
            int vertexCount,
            MemorySegment srcIndices32,
            int indexCount) {
        return buildCachedChunkMeshlets(srcVertices36B, MemorySegment.NULL, vertexCount, srcIndices32, indexCount);
    }

    public static CachedChunkMeshlets buildCachedChunkMeshlets(
            MemorySegment srcVertices36B,
            MemorySegment srcLights32,
            int vertexCount,
            MemorySegment srcIndices32,
            int indexCount) {
        if (srcVertices36B == null || srcIndices32 == null || vertexCount <= 0 || indexCount < 3) {
            return null;
        }
        var pbrMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance();
        MemorySegment set1 = pbrMgr.getSet1DescriptorSet();
        boolean has5ChPbr = (set1 != null && !set1.equals(MemorySegment.NULL));

        int triCount = indexCount / 3;
        // Worst-case 3 unique vertices per triangle -> max 21 triangles per 64-vertex meshlet.
        // Previously (triCount + 63) / 64 + 8 was 3x too small, silently truncating 40-60% of
        // every chunk section and producing 16-block-periodic stripes & missing tree canopies!
        int estMaxMeshlets = Math.max(1, (triCount + 20) / 21 + 16);
        int estMaxVerts = Math.min(MESHLET_MAX_VERTICES, triCount * 3);
        int estMaxPrims = Math.min(MESHLET_MAX_PRIMITIVES, triCount);

        long _jzProfMeshStart = net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance()
                .begin(net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_MESHLET_BUILD);
        Arena scratchArena = net.chiretallyn.jing_zero.memory.TbbArena.ofSlabConfined(256L * 1024L);
        try {
            MemorySegment tmpDesc = scratchArena.allocate((long) estMaxMeshlets * MESHLET_DESC_STRIDE, 16L);
            MemorySegment tmpVert = scratchArena.allocate((long) estMaxVerts * 64L, 16L);
            MemorySegment tmpPrim = scratchArena.allocate((long) estMaxPrims * 4L, 16L);

            int mCount = 0;
            int vTotal = 0;
            int pTotal = 0;
            int triCursor = 0;
            int[] localVertRemap = new int[64];
            int[] localVertSlice = new int[64];
            int[] globalPair = new int[3];
            int[] localOut = new int[3];
            float[] triNormalsX = new float[124];
            float[] triNormalsY = new float[124];
            float[] triNormalsZ = new float[124];

            while (triCursor < triCount && mCount < estMaxMeshlets) {
                int mVertCount = 0;
                int mPrimCount = 0;
                float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
                float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
                float sumNx = 0f, sumNy = 0f, sumNz = 0f;
                int vStart = vTotal;
                int pStart = pTotal;

                while (triCursor < triCount && mPrimCount < 124) {
                    int i0 = srcIndices32.get(ValueLayout.JAVA_INT_UNALIGNED, triCursor * 3L * 4L);
                    int i1 = srcIndices32.get(ValueLayout.JAVA_INT_UNALIGNED, (triCursor * 3L + 1) * 4L);
                    int i2 = srcIndices32.get(ValueLayout.JAVA_INT_UNALIGNED, (triCursor * 3L + 2) * 4L);
                    if (i0 < 0 || i0 >= vertexCount || i1 < 0 || i1 >= vertexCount || i2 < 0 || i2 >= vertexCount) {
                        triCursor++;
                        continue;
                    }

                    long o0 = (long) i0 * 36L, o1 = (long) i1 * 36L, o2 = (long) i2 * 36L;
                    float x0 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0);
                    float y0 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0 + 4L);
                    float z0 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0 + 8L);
                    float x1 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1);
                    float y1 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1 + 4L);
                    float z1 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1 + 8L);
                    float x2 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2);
                    float y2 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2 + 4L);
                    float z2 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2 + 8L);
                    float e1x = x1 - x0, e1y = y1 - y0, e1z = z1 - z0;
                    float e2x = x2 - x0, e2y = y2 - y0, e2z = z2 - z0;
                    float tnx = e1y * e2z - e1z * e2y;
                    float tny = e1z * e2x - e1x * e2z;
                    float tnz = e1x * e2y - e1y * e2x;
                    float nLen = (float) Math.sqrt(tnx * tnx + tny * tny + tnz * tnz);
                    if (nLen > 1e-6f) {
                        tnx /= nLen;
                        tny /= nLen;
                        tnz /= nLen;
                    } else {
                        tnx = 0f;
                        tny = 1f;
                        tnz = 0f;
                    }

                    float uMid = (srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0 + 28L)
                            + srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1 + 28L)
                            + srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2 + 28L)) / 3.0f;
                    float vMid = (srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0 + 32L)
                            + srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1 + 32L)
                            + srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2 + 32L)) / 3.0f;
                    var ktx2 = pbrMgr.resolveAtlasTriangleMaterial(uMid, vMid);
                    int triSlice = 0, triPhys = 0, triFlags = 0;
                    if (ktx2 != null && ktx2.binding() != null && ktx2.binding().has5ChannelArray()) {
                        triSlice = ktx2.resolveFaceSlice(tnx, tny, tnz);
                        triPhys = ktx2.binding().sharedPhysicsSlice();
                        triFlags = ktx2.binding().pbrFlags();
                    }

                    int l0 = -1, l1 = -1, l2 = -1;
                    for (int k = 0; k < mVertCount; k++) {
                        int g = localVertRemap[k];
                        int sl = localVertSlice[k];
                        if (g == i0 && sl == triSlice) l0 = k;
                        if (g == i1 && sl == triSlice) l1 = k;
                        if (g == i2 && sl == triSlice) l2 = k;
                    }
                    int needed = (l0 < 0 ? 1 : 0) + (l1 < 0 && i1 != i0 ? 1 : 0)
                            + (l2 < 0 && i2 != i0 && i2 != i1 ? 1 : 0);
                    if (mVertCount + needed > 64 || (vStart + mVertCount + needed) > estMaxVerts
                            || (pStart + mPrimCount + 1) > estMaxPrims) {
                        break;
                    }

                    globalPair[0] = i0;
                    globalPair[1] = i1;
                    globalPair[2] = i2;
                    for (int t = 0; t < 3; t++) {
                        int gIdx = globalPair[t];
                        int found = -1;
                        for (int k = 0; k < mVertCount; k++) {
                            if (localVertRemap[k] == gIdx && localVertSlice[k] == triSlice) {
                                found = k;
                                break;
                            }
                        }
                        if (found < 0) {
                            found = mVertCount;
                            localVertSlice[mVertCount] = triSlice;
                            localVertRemap[mVertCount++] = gIdx;
                            long srcOff = (long) gIdx * 36L;
                            float px = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff);
                            float py = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 4L);
                            float pz = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 8L);
                            float r = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 12L);
                            float g = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 16L);
                            float b = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 20L);
                            float a = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 24L);
                            float u = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 28L);
                            float v = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 32L);
                            if (triSlice > 0 && ktx2 != null) {
                                u = ktx2.normalizeU(u);
                                v = ktx2.normalizeV(v);
                            }

                            if (px < minX) minX = px;
                            if (px > maxX) maxX = px;
                            if (py < minY) minY = py;
                            if (py > maxY) maxY = py;
                            if (pz < minZ) minZ = pz;
                            if (pz > maxZ) maxZ = pz;

                            long dstOff = (long) (vStart + found) * 64L;
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff, px);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 4L, py);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 8L, pz);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 12L, u);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 16L, tnx);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 20L, tny);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 24L, tnz);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 28L, v);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 32L, r);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 36L, g);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 40L, b);
                            tmpVert.set(ValueLayout.JAVA_FLOAT, dstOff + 44L, a);
                            int packedLight = 0x00F00000;
                            if (srcLights32 != null && !srcLights32.equals(MemorySegment.NULL)
                                    && ((long) gIdx * 4L + 4L) <= srcLights32.byteSize()) {
                                packedLight = srcLights32.get(ValueLayout.JAVA_INT_UNALIGNED, (long) gIdx * 4L);
                            }
                            tmpVert.set(ValueLayout.JAVA_INT, dstOff + 48L, (triSlice & 0xFFFF) | ((triPhys & 0xFFFF) << 16));
                            tmpVert.set(ValueLayout.JAVA_INT, dstOff + 52L, triFlags);
                            tmpVert.set(ValueLayout.JAVA_INT, dstOff + 56L, packedLight);
                            tmpVert.set(ValueLayout.JAVA_INT, dstOff + 60L, 0);
                        }
                        localOut[t] = found;
                    }

                    int packed = (localOut[0] & 0xFF) | ((localOut[1] & 0xFF) << 8) | ((localOut[2] & 0xFF) << 16);
                    tmpPrim.set(ValueLayout.JAVA_INT, (long) (pStart + mPrimCount) * 4L, packed);
                    triNormalsX[mPrimCount] = tnx;
                    triNormalsY[mPrimCount] = tny;
                    triNormalsZ[mPrimCount] = tnz;
                    sumNx += tnx;
                    sumNy += tny;
                    sumNz += tnz;
                    mPrimCount++;
                    triCursor++;
                }

                if (mPrimCount == 0) {
                    break;
                }
                float cx = 0.5f * (minX + maxX);
                float cy = 0.5f * (minY + maxY);
                float cz = 0.5f * (minZ + maxZ);
                float dx = maxX - cx, dy = maxY - cy, dz = maxZ - cz;
                float radius = (float) Math.sqrt(dx * dx + dy * dy + dz * dz) + 0.05f;

                float coneAx = 0f, coneAy = 1f, coneAz = 0f, coneCutoff = 1.0f;
                float cLen = (float) Math.sqrt(sumNx * sumNx + sumNy * sumNy + sumNz * sumNz);
                if (cLen > 1e-4f) {
                    coneAx = sumNx / cLen;
                    coneAy = sumNy / cLen;
                    coneAz = sumNz / cLen;
                    float minDot = 1.0f;
                    for (int p = 0; p < mPrimCount; p++) {
                        float d = triNormalsX[p] * coneAx + triNormalsY[p] * coneAy + triNormalsZ[p] * coneAz;
                        if (d < minDot) minDot = d;
                    }
                    if (minDot > 0.12f) {
                        float sinHalf = (float) Math.sqrt(Math.max(0.0, 1.0 - (double) minDot * minDot));
                        coneCutoff = Math.min(0.98f, sinHalf + 0.025f);
                    }
                }

                long descOff = (long) mCount * MESHLET_DESC_STRIDE;
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff, cx);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 4L, cy);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 8L, cz);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 12L, radius);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 16L, coneAx);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 20L, coneAy);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 24L, coneAz);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 28L, coneCutoff);
                tmpDesc.set(ValueLayout.JAVA_INT, descOff + 32L, vStart);
                tmpDesc.set(ValueLayout.JAVA_INT, descOff + 36L, mVertCount);
                tmpDesc.set(ValueLayout.JAVA_INT, descOff + 40L, pStart);
                tmpDesc.set(ValueLayout.JAVA_INT, descOff + 44L, mPrimCount);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 48L, 0.0f);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 52L, 0.0f);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 56L, 0.0f);
                tmpDesc.set(ValueLayout.JAVA_FLOAT, descOff + 60L, 0.0f);

                vTotal += mVertCount;
                pTotal += mPrimCount;
                mCount++;
            }

            if (mCount == 0 || vTotal == 0 || pTotal == 0) {
                return null;
            }
            Arena descOwner = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
            Arena geomOwner = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
            MemorySegment outDesc = descOwner.allocate((long) mCount * MESHLET_DESC_STRIDE, 16L);
            MemorySegment outVert = geomOwner.allocate((long) vTotal * 64L, 16L);
            MemorySegment outPrim = geomOwner.allocate((long) pTotal * 4L, 16L);
            MemorySegment.copy(tmpDesc, 0L, outDesc, 0L, (long) mCount * MESHLET_DESC_STRIDE);
            MemorySegment.copy(tmpVert, 0L, outVert, 0L, (long) vTotal * 64L);
            MemorySegment.copy(tmpPrim, 0L, outPrim, 0L, (long) pTotal * 4L);
            return new CachedChunkMeshlets(descOwner, geomOwner, outDesc, outVert, outPrim, mCount, vTotal, pTotal, has5ChPbr);
        } finally {
            try {
                scratchArena.close();
            } catch (Throwable ignored) {
            }
            net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance()
                    .end(net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_MESHLET_BUILD, _jzProfMeshStart);
        }
    }

    public synchronized int queueCachedChunkMeshlets(
            CachedChunkMeshlets cached,
            float[] viewProj16,
            int textureId,
            float relOffX,
            float relOffY,
            float relOffZ,
            boolean isDhHorizon) {
        if (cached == null || !isMeshletPipelineReady() || !ensureMeshletStorageBuffers()) {
            return 0;
        }
        int slot = activeMeshletSlot();
        MemorySegment descMap = meshletDescMapped[slot];
        MemorySegment vertMap = meshletVertArenaMapped;
        MemorySegment primMap = meshletPrimArenaMapped;
        if (descMap.equals(MemorySegment.NULL) || vertMap.equals(MemorySegment.NULL) || primMap.equals(MemorySegment.NULL)) {
            return 0;
        }
        int capMeshlets = isDhHorizon ? MESHLET_MAX_MESHLETS : (MESHLET_MAX_MESHLETS - DH_RESERVED_MESHLETS);
        if (queuedMeshletCount + cached.meshletCount > capMeshlets) {
            return 0;
        }
        if (viewProj16 != null && viewProj16.length >= 16) {
            System.arraycopy(viewProj16, 0, queuedMeshletViewProj16, 0, 16);
            queuedMeshletViewProjSet = true;
        }
        if (textureId > 0) {
            queuedMeshletTextureId = textureId;
        }

        int mStart = queuedMeshletCount;
        float dhFlagW = isDhHorizon ? 1.0f : 0.0f;

        long _jzProfQueueStart = net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance()
                .begin(net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_MESHLET_QUEUE);
        try {
            // Upload static chunk vertex & primitive payload ONCE into the persistent GPU-resident arena!
            // Subsequent frames perform ZERO vertex/primitive memcpy (eliminates 71.7 MiB/frame stall!).
            int vStart = cached.gpuVertOffset;
            int pStart = cached.gpuPrimOffset;
            if (vStart < 0 || pStart < 0 || cached.gpuArenaGen != meshletArenaGeneration) {
                if (cached.geomReleased || cached.vertSeg.equals(MemorySegment.NULL) || cached.primSeg.equals(MemorySegment.NULL)) {
                    return 0;
                }
                int newV = persistentVertFreeList.allocate(cached.vertCount);
                if (newV < 0) {
                    if (!loggedVertArenaOverflow) {
                        loggedVertArenaOverflow = true;
                        LOGGER.warn("[VulkanGraphicsPipeline] Persistent meshlet vertex arena exhausted (req={} verts, cap={})",
                                cached.vertCount, MESHLET_PERSISTENT_VERT_CAP);
                    }
                    return 0;
                }
                int newP = persistentPrimFreeList.allocate(cached.primCount);
                if (newP < 0) {
                    persistentVertFreeList.free(newV, cached.vertCount);
                    if (!loggedPrimArenaOverflow) {
                        loggedPrimArenaOverflow = true;
                        LOGGER.warn("[VulkanGraphicsPipeline] Persistent meshlet primitive arena exhausted (req={} prims, cap={})",
                                cached.primCount, MESHLET_PERSISTENT_PRIM_CAP);
                    }
                    return 0;
                }
                MemorySegment.copy(cached.primSeg, 0L, primMap, (long) newP * 4L, (long) cached.primCount * 4L);
                MemorySegment.copy(cached.vertSeg, 0L, vertMap, (long) newV * 64L, (long) cached.vertCount * 64L);
                cached.gpuVertOffset = newV;
                cached.gpuPrimOffset = newP;
                cached.gpuArenaGen = meshletArenaGeneration;
                // Release duplicate CPU off-heap vertex+primitive RAM immediately now that geometry is GPU-resident!
                cached.releaseCpuGeometryPayload();
                vStart = newV;
                pStart = newP;
            }

            int mCnt = cached.meshletCount;
            if (mCnt > meshletDescStageCap) {
                meshletDescStageCap = Math.max(mCnt, Math.max(256, meshletDescStageCap * 2));
                meshletDescStageBuf = meshletDescStageArena.allocate((long) meshletDescStageCap * MESHLET_DESC_STRIDE, 64L);
            }
            long descBytes = (long) mCnt * MESHLET_DESC_STRIDE;
            MemorySegment stage = meshletDescStageBuf;
            MemorySegment.copy(cached.descSeg, 0L, stage, 0L, descBytes);
            // Patch ONLY the tiny 64B descriptors in L1-cached RAM, then stream ONE contiguous burst!
            for (int m = 0; m < mCnt; m++) {
                long off = (long) m * MESHLET_DESC_STRIDE;
                stage.set(ValueLayout.JAVA_FLOAT, off, stage.get(ValueLayout.JAVA_FLOAT, off) + relOffX);
                stage.set(ValueLayout.JAVA_FLOAT, off + 4L, stage.get(ValueLayout.JAVA_FLOAT, off + 4L) + relOffY);
                stage.set(ValueLayout.JAVA_FLOAT, off + 8L, stage.get(ValueLayout.JAVA_FLOAT, off + 8L) + relOffZ);
                stage.set(ValueLayout.JAVA_INT, off + 32L, stage.get(ValueLayout.JAVA_INT, off + 32L) + vStart);
                stage.set(ValueLayout.JAVA_INT, off + 40L, stage.get(ValueLayout.JAVA_INT, off + 40L) + pStart);
                stage.set(ValueLayout.JAVA_FLOAT, off + 48L, relOffX);
                stage.set(ValueLayout.JAVA_FLOAT, off + 52L, relOffY);
                stage.set(ValueLayout.JAVA_FLOAT, off + 56L, relOffZ);
                stage.set(ValueLayout.JAVA_FLOAT, off + 60L, dhFlagW);
            }
            MemorySegment.copy(stage, 0L, descMap, (long) mStart * MESHLET_DESC_STRIDE, descBytes);

            queuedMeshletCount += cached.meshletCount;
            return cached.meshletCount;
        } finally {
            net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance()
                    .end(net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_MESHLET_QUEUE, _jzProfQueueStart);
        }
    }

    public synchronized void setQueuedMeshletViewProjIfValid(float[] viewProj16) {
        if (viewProj16 != null && viewProj16.length >= 16
                && Float.isFinite(viewProj16[0]) && Float.isFinite(viewProj16[5])
                && Float.isFinite(viewProj16[10]) && Float.isFinite(viewProj16[15])) {
            System.arraycopy(viewProj16, 0, queuedMeshletViewProj16, 0, 16);
            queuedMeshletViewProjSet = true;
        }
    }

    public synchronized void setQueuedMeshletViewProjIfUnset(float[] viewProj16) {
        if (!queuedMeshletViewProjSet) {
            setQueuedMeshletViewProjIfValid(viewProj16);
        }
    }

    public synchronized int queueCachedChunkMeshlets(
            CachedChunkMeshlets cached,
            float[] viewProj16,
            int textureId,
            float relOffX,
            float relOffY,
            float relOffZ) {
        return queueCachedChunkMeshlets(cached, viewProj16, textureId, relOffX, relOffY, relOffZ, false);
    }

    public synchronized int queueTerrainMeshlets(
            MemorySegment srcVertices36B,
            int vertexCount,
            MemorySegment srcIndices32,
            int indexCount,
            float[] viewProj16,
            int textureId,
            float relOffX,
            float relOffY,
            float relOffZ) {
        if (!isMeshletPipelineReady() || srcVertices36B == null || srcIndices32 == null
                || vertexCount <= 0 || indexCount < 3 || !ensureMeshletStorageBuffers()) {
            return 0;
        }
        int slot = activeMeshletSlot();
        MemorySegment descMap = meshletDescMapped[slot];
        MemorySegment vertMap = meshletVertArenaMapped;
        MemorySegment primMap = meshletPrimArenaMapped;
        if (descMap.equals(MemorySegment.NULL) || vertMap.equals(MemorySegment.NULL) || primMap.equals(MemorySegment.NULL)) {
            return 0;
        }
        final int scratchVertBase = MESHLET_PERSISTENT_VERT_CAP + slot * MESHLET_SCRATCH_VERTS_PER_SLOT;
        final int scratchVertLimit = scratchVertBase + MESHLET_SCRATCH_VERTS_PER_SLOT;
        final int scratchPrimBase = MESHLET_PERSISTENT_PRIM_CAP + slot * MESHLET_SCRATCH_PRIMS_PER_SLOT;
        final int scratchPrimLimit = scratchPrimBase + MESHLET_SCRATCH_PRIMS_PER_SLOT;
        if (viewProj16 != null && viewProj16.length >= 16) {
            System.arraycopy(viewProj16, 0, queuedMeshletViewProj16, 0, 16);
        }
        if (textureId > 0) {
            queuedMeshletTextureId = textureId;
        }

        var pbrMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance();
        int triCount = indexCount / 3;
        int triCursor = 0;
        int addedMeshlets = 0;
        int[] localVertRemap = new int[64];
        int[] localVertSlice = new int[64];
        float[] triNormalsX = new float[124];
        float[] triNormalsY = new float[124];
        float[] triNormalsZ = new float[124];

        while (triCursor < triCount && queuedMeshletCount < MESHLET_MAX_MESHLETS) {
            int mVertCount = 0;
            int mPrimCount = 0;
            float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
            float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
            float sumNx = 0f, sumNy = 0f, sumNz = 0f;

            int vStart = scratchVertBase + queuedScratchVertCount;
            int pStart = scratchPrimBase + queuedScratchPrimCount;

            while (triCursor < triCount && mPrimCount < 124) {
                int i0 = srcIndices32.get(ValueLayout.JAVA_INT_UNALIGNED, triCursor * 3L * 4L);
                int i1 = srcIndices32.get(ValueLayout.JAVA_INT_UNALIGNED, (triCursor * 3L + 1) * 4L);
                int i2 = srcIndices32.get(ValueLayout.JAVA_INT_UNALIGNED, (triCursor * 3L + 2) * 4L);
                if (i0 < 0 || i0 >= vertexCount || i1 < 0 || i1 >= vertexCount || i2 < 0 || i2 >= vertexCount) {
                    triCursor++;
                    continue;
                }

                // Compute real triangle geometric normal & resolve KTX2 5-channel PBR slice
                long o0 = (long) i0 * 36L, o1 = (long) i1 * 36L, o2 = (long) i2 * 36L;
                float x0 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0);
                float y0 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0 + 4L);
                float z0 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0 + 8L);
                float x1 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1);
                float y1 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1 + 4L);
                float z1 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1 + 8L);
                float x2 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2);
                float y2 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2 + 4L);
                float z2 = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2 + 8L);
                float e1x = x1 - x0, e1y = y1 - y0, e1z = z1 - z0;
                float e2x = x2 - x0, e2y = y2 - y0, e2z = z2 - z0;
                float tnx = e1y * e2z - e1z * e2y;
                float tny = e1z * e2x - e1x * e2z;
                float tnz = e1x * e2y - e1y * e2x;
                float nLen = (float) Math.sqrt(tnx * tnx + tny * tny + tnz * tnz);
                if (nLen > 1e-6f) {
                    tnx /= nLen;
                    tny /= nLen;
                    tnz /= nLen;
                } else {
                    tnx = 0f;
                    tny = 1f;
                    tnz = 0f;
                }

                float uMid = (srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0 + 28L)
                        + srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1 + 28L)
                        + srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2 + 28L)) / 3.0f;
                float vMid = (srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o0 + 32L)
                        + srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o1 + 32L)
                        + srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, o2 + 32L)) / 3.0f;
                var ktx2 = pbrMgr.resolveAtlasTriangleMaterial(uMid, vMid);
                int triSlice = 0, triPhys = 0, triFlags = 0;
                if (ktx2 != null && ktx2.binding() != null && ktx2.binding().has5ChannelArray()) {
                    triSlice = ktx2.resolveFaceSlice(tnx, tny, tnz);
                    triPhys = ktx2.binding().sharedPhysicsSlice();
                    triFlags = ktx2.binding().pbrFlags();
                }

                int l0 = -1, l1 = -1, l2 = -1;
                for (int k = 0; k < mVertCount; k++) {
                    if (localVertSlice[k] != triSlice) continue;
                    int g = localVertRemap[k];
                    if (g == i0) l0 = k;
                    if (g == i1) l1 = k;
                    if (g == i2) l2 = k;
                }
                int needed = (l0 < 0 ? 1 : 0) + (l1 < 0 && i1 != i0 ? 1 : 0)
                        + (l2 < 0 && i2 != i0 && i2 != i1 ? 1 : 0);
                if (mVertCount + needed > 64 || (vStart + mVertCount + needed) > scratchVertLimit
                        || (pStart + mPrimCount + 1) > scratchPrimLimit) {
                    break;
                }

                int[] globalPair = {i0, i1, i2};
                int[] localOut = new int[3];
                for (int t = 0; t < 3; t++) {
                    int gIdx = globalPair[t];
                    int found = -1;
                    for (int k = 0; k < mVertCount; k++) {
                        if (localVertRemap[k] == gIdx && localVertSlice[k] == triSlice) {
                            found = k;
                            break;
                        }
                    }
                    if (found < 0) {
                        found = mVertCount;
                        localVertSlice[mVertCount] = triSlice;
                        localVertRemap[mVertCount++] = gIdx;
                        long srcOff = (long) gIdx * 36L;
                        float px = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff) + relOffX;
                        float py = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 4L) + relOffY;
                        float pz = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 8L) + relOffZ;
                        float r = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 12L);
                        float g = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 16L);
                        float b = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 20L);
                        float a = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 24L);
                        float u = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 28L);
                        float v = srcVertices36B.get(ValueLayout.JAVA_FLOAT_UNALIGNED, srcOff + 32L);
                        if (triSlice > 0 && ktx2 != null) {
                            u = ktx2.normalizeU(u);
                            v = ktx2.normalizeV(v);
                        }

                        if (px < minX) minX = px;
                        if (px > maxX) maxX = px;
                        if (py < minY) minY = py;
                        if (py > maxY) maxY = py;
                        if (pz < minZ) minZ = pz;
                        if (pz > maxZ) maxZ = pz;

                        long dstOff = (long) (vStart + found) * 64L;
                        vertMap.set(ValueLayout.JAVA_FLOAT, dstOff, px);
                        vertMap.set(ValueLayout.JAVA_FLOAT, dstOff + 4L, py);
                        vertMap.set(ValueLayout.JAVA_FLOAT, dstOff + 8L, pz);
                        vertMap.set(ValueLayout.JAVA_FLOAT, dstOff + 12L, u);
                        vertMap.set(ValueLayout.JAVA_FLOAT, dstOff + 16L, tnx);
                        vertMap.set(ValueLayout.JAVA_FLOAT, dstOff + 20L, tny);
                        vertMap.set(ValueLayout.JAVA_FLOAT, dstOff + 24L, tnz);
                        vertMap.set(ValueLayout.JAVA_FLOAT, dstOff + 28L, v);
                        vertMap.set(ValueLayout.JAVA_FLOAT, dstOff + 32L, r);
                        vertMap.set(ValueLayout.JAVA_FLOAT, dstOff + 36L, g);
                        vertMap.set(ValueLayout.JAVA_FLOAT, dstOff + 40L, b);
                        vertMap.set(ValueLayout.JAVA_FLOAT, dstOff + 44L, a);
                        vertMap.set(ValueLayout.JAVA_INT, dstOff + 48L, (triSlice & 0xFFFF) | ((triPhys & 0xFFFF) << 16));
                        vertMap.set(ValueLayout.JAVA_INT, dstOff + 52L, triFlags);
                        vertMap.set(ValueLayout.JAVA_INT, dstOff + 56L, 0);
                        vertMap.set(ValueLayout.JAVA_INT, dstOff + 60L, 0);
                    }
                    localOut[t] = found;
                }

                int packed = (localOut[0] & 0xFF) | ((localOut[1] & 0xFF) << 8) | ((localOut[2] & 0xFF) << 16);
                primMap.set(ValueLayout.JAVA_INT, (long) (pStart + mPrimCount) * 4L, packed);
                triNormalsX[mPrimCount] = tnx;
                triNormalsY[mPrimCount] = tny;
                triNormalsZ[mPrimCount] = tnz;
                sumNx += tnx;
                sumNy += tny;
                sumNz += tnz;
                mPrimCount++;
                triCursor++;
            }

            if (mPrimCount == 0) {
                break;
            }
            float cx = 0.5f * (minX + maxX);
            float cy = 0.5f * (minY + maxY);
            float cz = 0.5f * (minZ + maxZ);
            float dx = maxX - cx, dy = maxY - cy, dz = maxZ - cz;
            float radius = (float) Math.sqrt(dx * dx + dy * dy + dz * dz) + 0.05f;

            // Compute tight backface normal cone (coneAxis, coneCutoff = sin(halfAngle) + margin)
            float coneAx = 0f, coneAy = 1f, coneAz = 0f, coneCutoff = 1.0f;
            float cLen = (float) Math.sqrt(sumNx * sumNx + sumNy * sumNy + sumNz * sumNz);
            if (cLen > 1e-4f) {
                coneAx = sumNx / cLen;
                coneAy = sumNy / cLen;
                coneAz = sumNz / cLen;
                float minDot = 1.0f;
                for (int p = 0; p < mPrimCount; p++) {
                    float d = triNormalsX[p] * coneAx + triNormalsY[p] * coneAy + triNormalsZ[p] * coneAz;
                    if (d < minDot) minDot = d;
                }
                if (minDot > 0.12f) {
                    float sinHalf = (float) Math.sqrt(Math.max(0.0, 1.0 - (double) minDot * minDot));
                    coneCutoff = Math.min(0.98f, sinHalf + 0.025f);
                }
            }

            long descOff = (long) queuedMeshletCount * MESHLET_DESC_STRIDE;
            descMap.set(ValueLayout.JAVA_FLOAT, descOff, cx);
            descMap.set(ValueLayout.JAVA_FLOAT, descOff + 4L, cy);
            descMap.set(ValueLayout.JAVA_FLOAT, descOff + 8L, cz);
            descMap.set(ValueLayout.JAVA_FLOAT, descOff + 12L, radius);
            descMap.set(ValueLayout.JAVA_FLOAT, descOff + 16L, coneAx);
            descMap.set(ValueLayout.JAVA_FLOAT, descOff + 20L, coneAy);
            descMap.set(ValueLayout.JAVA_FLOAT, descOff + 24L, coneAz);
            descMap.set(ValueLayout.JAVA_FLOAT, descOff + 28L, coneCutoff);
            descMap.set(ValueLayout.JAVA_INT, descOff + 32L, vStart);
            descMap.set(ValueLayout.JAVA_INT, descOff + 36L, mVertCount);
            descMap.set(ValueLayout.JAVA_INT, descOff + 40L, pStart);
            descMap.set(ValueLayout.JAVA_INT, descOff + 44L, mPrimCount);
            descMap.set(ValueLayout.JAVA_FLOAT, descOff + 48L, 0.0f);
            descMap.set(ValueLayout.JAVA_FLOAT, descOff + 52L, 0.0f);
            descMap.set(ValueLayout.JAVA_FLOAT, descOff + 56L, 0.0f);
            descMap.set(ValueLayout.JAVA_FLOAT, descOff + 60L, 0.0f);

            queuedScratchVertCount += mVertCount;
            queuedScratchPrimCount += mPrimCount;
            queuedMeshletCount++;
            addedMeshlets++;
        }
        return addedMeshlets;
    }

    private void initMeshletPipeline(int compileMode, Arena arena, MemorySegment vkAlloc) {
        if (!VulkanContext.getInstance().isMeshShaderEnabled()
                || (!VulkanContext.getInstance().isDynamicRenderingEnabled() && renderPass.equals(MemorySegment.NULL))) {
            return;
        }
        try {
            boolean preferJit = (compileMode == 1);
            byte[] taskBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/08_terrain_meshlet_task.spv", preferJit);
            byte[] meshBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/08_terrain_meshlet_mesh.spv", preferJit);
            byte[] mFragBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                    "/shaders/vulkan/compiled/09_terrain_meshlet_frag.spv", preferJit);

            this.meshletTaskModule = createShaderModule(device, taskBytes, arena, vkAlloc);
            this.meshletMeshModule = createShaderModule(device, meshBytes, arena, vkAlloc);
            this.meshletFragModule = createShaderModule(device, mFragBytes, arena, vkAlloc);

            if (meshletDescriptorSetLayout.equals(MemorySegment.NULL)) {
                MemorySegment bindings = VkDescriptorSetLayoutBinding.allocateArray(5, arena);
                int[] stages = {
                        MESHLET_STAGE_BITS,
                        0x80 /* MESH_BIT_EXT */,
                        0x80 /* MESH_BIT_EXT */,
                        MESHLET_STAGE_BITS | 0x10 /* FRAGMENT_BIT */,
                        0x40 /* TASK_BIT_EXT */
                };
                int[] types = {7, 7, 7, 6 /* UNIFORM_BUFFER */, 1 /* COMBINED_IMAGE_SAMPLER (Hi-Z) */};
                for (int i = 0; i < 5; i++) {
                    MemorySegment b = VkDescriptorSetLayoutBinding.asSlice(bindings, i);
                    VkDescriptorSetLayoutBinding.binding(b, i);
                    VkDescriptorSetLayoutBinding.descriptorType(b, types[i]);
                    VkDescriptorSetLayoutBinding.descriptorCount(b, 1);
                    VkDescriptorSetLayoutBinding.stageFlags(b, stages[i]);
                    VkDescriptorSetLayoutBinding.pImmutableSamplers(b, MemorySegment.NULL);
                }
                MemorySegment setInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
                VkDescriptorSetLayoutCreateInfo.sType(setInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
                VkDescriptorSetLayoutCreateInfo.pNext(setInfo, MemorySegment.NULL);
                VkDescriptorSetLayoutCreateInfo.flags(setInfo, 0);
                VkDescriptorSetLayoutCreateInfo.bindingCount(setInfo, 5);
                VkDescriptorSetLayoutCreateInfo.pBindings(setInfo, bindings);
                MemorySegment pSetLayout = arena.allocate(Vulkan.C_POINTER);
                int res = Vulkan.vkCreateDescriptorSetLayout(device, setInfo, vkAlloc, pSetLayout);
                if (res != Vulkan.VK_SUCCESS()) {
                    throw new IllegalStateException("vkCreateDescriptorSetLayout(meshlet) failed: " + res);
                }
                this.meshletDescriptorSetLayout = MemorySegment.ofAddress(pSetLayout.get(ValueLayout.JAVA_LONG, 0));
            }

            if (meshletPipelineLayout.equals(MemorySegment.NULL)) {
                MemorySegment texSetLayout = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager
                        .getInstance().getDescriptorSetLayout();
                MemorySegment pbrSetLayout = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager
                        .getInstance().getSet1DescriptorSetLayout();
                boolean hasTexSet = texSetLayout != null && !texSetLayout.equals(MemorySegment.NULL);
                boolean hasPbrSet = hasTexSet && pbrSetLayout != null && !pbrSetLayout.equals(MemorySegment.NULL);
                MemorySegment pSetLayouts = hasPbrSet
                        ? arena.allocateFrom(ValueLayout.JAVA_LONG, meshletDescriptorSetLayout.address(), texSetLayout.address(), pbrSetLayout.address())
                        : (hasTexSet
                        ? arena.allocateFrom(ValueLayout.JAVA_LONG, meshletDescriptorSetLayout.address(), texSetLayout.address())
                        : arena.allocateFrom(ValueLayout.JAVA_LONG, meshletDescriptorSetLayout.address()));
                MemorySegment pushRange = VkPushConstantRange.allocate(arena);
                VkPushConstantRange.stageFlags(pushRange, MESHLET_STAGE_BITS);
                VkPushConstantRange.offset(pushRange, 0);
                VkPushConstantRange.size(pushRange, 164); // mat4 viewProj (64) + vec4 frustumPlanes[6] (96) + uint meshletCount (4)

                MemorySegment layoutInfo = VkPipelineLayoutCreateInfo.allocate(arena);
                VkPipelineLayoutCreateInfo.sType(layoutInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
                VkPipelineLayoutCreateInfo.pNext(layoutInfo, MemorySegment.NULL);
                VkPipelineLayoutCreateInfo.flags(layoutInfo, 0);
                VkPipelineLayoutCreateInfo.setLayoutCount(layoutInfo, hasPbrSet ? 3 : (hasTexSet ? 2 : 1));
                VkPipelineLayoutCreateInfo.pSetLayouts(layoutInfo, pSetLayouts);
                VkPipelineLayoutCreateInfo.pushConstantRangeCount(layoutInfo, 1);
                VkPipelineLayoutCreateInfo.pPushConstantRanges(layoutInfo, pushRange);

                MemorySegment pLayout = arena.allocate(Vulkan.C_POINTER);
                int res = Vulkan.vkCreatePipelineLayout(device, layoutInfo, vkAlloc, pLayout);
                if (res != Vulkan.VK_SUCCESS()) {
                    throw new IllegalStateException("vkCreatePipelineLayout(meshlet) failed: " + res);
                }
                this.meshletPipelineLayout = MemorySegment.ofAddress(pLayout.get(ValueLayout.JAVA_LONG, 0));

                // Dedicated Set 3 shadow layout + 4-set pipeline layout strictly for Mode 2 forward rasterization (09_terrain_meshlet_frag)
                if (meshletForwardShadowSetLayout.equals(MemorySegment.NULL)) {
                    MemorySegment shBind = VkDescriptorSetLayoutBinding.allocate(arena);
                    VkDescriptorSetLayoutBinding.binding(shBind, 0);
                    VkDescriptorSetLayoutBinding.descriptorType(shBind, 1 /* COMBINED_IMAGE_SAMPLER */);
                    VkDescriptorSetLayoutBinding.descriptorCount(shBind, 1);
                    VkDescriptorSetLayoutBinding.stageFlags(shBind, 0x10 /* FRAGMENT_BIT */);
                    VkDescriptorSetLayoutBinding.pImmutableSamplers(shBind, MemorySegment.NULL);
                    MemorySegment shSetInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
                    VkDescriptorSetLayoutCreateInfo.sType(shSetInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
                    VkDescriptorSetLayoutCreateInfo.pNext(shSetInfo, MemorySegment.NULL);
                    VkDescriptorSetLayoutCreateInfo.flags(shSetInfo, 0);
                    VkDescriptorSetLayoutCreateInfo.bindingCount(shSetInfo, 1);
                    VkDescriptorSetLayoutCreateInfo.pBindings(shSetInfo, shBind);
                    MemorySegment pShSetLayout = arena.allocate(Vulkan.C_POINTER);
                    if (Vulkan.vkCreateDescriptorSetLayout(device, shSetInfo, vkAlloc, pShSetLayout) == Vulkan.VK_SUCCESS()) {
                        this.meshletForwardShadowSetLayout = MemorySegment.ofAddress(pShSetLayout.get(ValueLayout.JAVA_LONG, 0));
                    }
                }
                if (!meshletForwardShadowSetLayout.equals(MemorySegment.NULL) && hasPbrSet) {
                    MemorySegment pFwdLayouts = arena.allocateFrom(ValueLayout.JAVA_LONG,
                            meshletDescriptorSetLayout.address(), texSetLayout.address(),
                            pbrSetLayout.address(), meshletForwardShadowSetLayout.address());
                    VkPipelineLayoutCreateInfo.setLayoutCount(layoutInfo, 4);
                    VkPipelineLayoutCreateInfo.pSetLayouts(layoutInfo, pFwdLayouts);
                    MemorySegment pFwdLayout = arena.allocate(Vulkan.C_POINTER);
                    if (Vulkan.vkCreatePipelineLayout(device, layoutInfo, vkAlloc, pFwdLayout) == Vulkan.VK_SUCCESS()) {
                        this.meshletForwardPipelineLayout = MemorySegment.ofAddress(pFwdLayout.get(ValueLayout.JAVA_LONG, 0));
                    }
                }
            }

            MemorySegment stages = VkPipelineShaderStageCreateInfo.allocateArray(3, arena);
            int[] stageFlags = {0x40 /* TASK_BIT_EXT */, 0x80 /* MESH_BIT_EXT */, 0x10 /* FRAGMENT_BIT */};
            MemorySegment[] mods = {meshletTaskModule, meshletMeshModule, meshletFragModule};
            MemorySegment entryName = arena.allocateFrom("main");
            for (int i = 0; i < 3; i++) {
                MemorySegment st = VkPipelineShaderStageCreateInfo.asSlice(stages, i);
                VkPipelineShaderStageCreateInfo.sType(st, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
                VkPipelineShaderStageCreateInfo.pNext(st, MemorySegment.NULL);
                VkPipelineShaderStageCreateInfo.flags(st, 0);
                VkPipelineShaderStageCreateInfo.stage(st, stageFlags[i]);
                VkPipelineShaderStageCreateInfo.module(st, mods[i]);
                VkPipelineShaderStageCreateInfo.pName(st, entryName);
                VkPipelineShaderStageCreateInfo.pSpecializationInfo(st, MemorySegment.NULL);
            }

            MemorySegment viewportState = VkPipelineViewportStateCreateInfo.allocate(arena);
            VkPipelineViewportStateCreateInfo.sType(viewportState, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO());
            VkPipelineViewportStateCreateInfo.pNext(viewportState, MemorySegment.NULL);
            VkPipelineViewportStateCreateInfo.flags(viewportState, 0);
            VkPipelineViewportStateCreateInfo.viewportCount(viewportState, 1);
            VkPipelineViewportStateCreateInfo.pViewports(viewportState, MemorySegment.NULL);
            VkPipelineViewportStateCreateInfo.scissorCount(viewportState, 1);
            VkPipelineViewportStateCreateInfo.pScissors(viewportState, MemorySegment.NULL);

            MemorySegment rasterizer = VkPipelineRasterizationStateCreateInfo.allocate(arena);
            VkPipelineRasterizationStateCreateInfo.sType(rasterizer, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO());
            VkPipelineRasterizationStateCreateInfo.pNext(rasterizer, MemorySegment.NULL);
            VkPipelineRasterizationStateCreateInfo.flags(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.depthClampEnable(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.rasterizerDiscardEnable(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.polygonMode(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.cullMode(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.frontFace(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.depthBiasEnable(rasterizer, 0);
            VkPipelineRasterizationStateCreateInfo.lineWidth(rasterizer, 1.0f);

            MemorySegment multisampling = VkPipelineMultisampleStateCreateInfo.allocate(arena);
            VkPipelineMultisampleStateCreateInfo.sType(multisampling, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO());
            VkPipelineMultisampleStateCreateInfo.pNext(multisampling, MemorySegment.NULL);
            VkPipelineMultisampleStateCreateInfo.flags(multisampling, 0);
            VkPipelineMultisampleStateCreateInfo.rasterizationSamples(multisampling, 1);

            MemorySegment depthStencil = VkPipelineDepthStencilStateCreateInfo.allocate(arena);
            VkPipelineDepthStencilStateCreateInfo.sType(depthStencil, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO());
            VkPipelineDepthStencilStateCreateInfo.pNext(depthStencil, MemorySegment.NULL);
            VkPipelineDepthStencilStateCreateInfo.flags(depthStencil, 0);
            VkPipelineDepthStencilStateCreateInfo.depthTestEnable(depthStencil, 1);
            VkPipelineDepthStencilStateCreateInfo.depthWriteEnable(depthStencil, 1);
            VkPipelineDepthStencilStateCreateInfo.depthCompareOp(depthStencil, 3 /* VK_COMPARE_OP_LESS_OR_EQUAL */);
            VkPipelineDepthStencilStateCreateInfo.depthBoundsTestEnable(depthStencil, 0);
            VkPipelineDepthStencilStateCreateInfo.stencilTestEnable(depthStencil, 0);
            VkPipelineDepthStencilStateCreateInfo.minDepthBounds(depthStencil, 0.0f);
            VkPipelineDepthStencilStateCreateInfo.maxDepthBounds(depthStencil, 1.0f);

            MemorySegment colorAtt = VkPipelineColorBlendAttachmentState.allocate(arena);
            VkPipelineColorBlendAttachmentState.blendEnable(colorAtt, 0);
            VkPipelineColorBlendAttachmentState.colorWriteMask(colorAtt, 15);

            MemorySegment colorBlending = VkPipelineColorBlendStateCreateInfo.allocate(arena);
            VkPipelineColorBlendStateCreateInfo.sType(colorBlending, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO());
            VkPipelineColorBlendStateCreateInfo.pNext(colorBlending, MemorySegment.NULL);
            VkPipelineColorBlendStateCreateInfo.flags(colorBlending, 0);
            VkPipelineColorBlendStateCreateInfo.logicOpEnable(colorBlending, 0);
            VkPipelineColorBlendStateCreateInfo.attachmentCount(colorBlending, 1);
            VkPipelineColorBlendStateCreateInfo.pAttachments(colorBlending, colorAtt);

            MemorySegment pDynStates = arena.allocateFrom(ValueLayout.JAVA_INT, 0 /* VIEWPORT */, 1 /* SCISSOR */);
            MemorySegment dynamicState = VkPipelineDynamicStateCreateInfo.allocate(arena);
            VkPipelineDynamicStateCreateInfo.sType(dynamicState, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO());
            VkPipelineDynamicStateCreateInfo.pNext(dynamicState, MemorySegment.NULL);
            VkPipelineDynamicStateCreateInfo.flags(dynamicState, 0);
            VkPipelineDynamicStateCreateInfo.dynamicStateCount(dynamicState, 2);
            VkPipelineDynamicStateCreateInfo.pDynamicStates(dynamicState, pDynStates);

            MemorySegment meshletPNext = MemorySegment.NULL;
            if (renderPass.equals(MemorySegment.NULL)) {
                MemorySegment pColorFmt = arena.allocateFrom(ValueLayout.JAVA_INT, this.colorFormat);
                MemorySegment dynRenderInfo = VkPipelineRenderingCreateInfo.allocate(arena);
                dynRenderInfo.fill((byte) 0);
                VkPipelineRenderingCreateInfo.sType(dynRenderInfo, 1000044002 /* VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO */);
                VkPipelineRenderingCreateInfo.pNext(dynRenderInfo, MemorySegment.NULL);
                VkPipelineRenderingCreateInfo.viewMask(dynRenderInfo, 0);
                VkPipelineRenderingCreateInfo.colorAttachmentCount(dynRenderInfo, 1);
                VkPipelineRenderingCreateInfo.pColorAttachmentFormats(dynRenderInfo, pColorFmt);
                VkPipelineRenderingCreateInfo.depthAttachmentFormat(dynRenderInfo, 126 /* VK_FORMAT_D32_SFLOAT */);
                VkPipelineRenderingCreateInfo.stencilAttachmentFormat(dynRenderInfo, 0);
                meshletPNext = dynRenderInfo;
            }

            MemorySegment pInfo = VkGraphicsPipelineCreateInfo.allocate(arena);
            VkGraphicsPipelineCreateInfo.sType(pInfo, Vulkan.VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO());
            VkGraphicsPipelineCreateInfo.pNext(pInfo, meshletPNext);
            VkGraphicsPipelineCreateInfo.flags(pInfo, 0);
            VkGraphicsPipelineCreateInfo.stageCount(pInfo, 3);
            VkGraphicsPipelineCreateInfo.pStages(pInfo, stages);
            VkGraphicsPipelineCreateInfo.pVertexInputState(pInfo, MemorySegment.NULL);
            VkGraphicsPipelineCreateInfo.pInputAssemblyState(pInfo, MemorySegment.NULL);
            VkGraphicsPipelineCreateInfo.pTessellationState(pInfo, MemorySegment.NULL);
            VkGraphicsPipelineCreateInfo.pViewportState(pInfo, viewportState);
            VkGraphicsPipelineCreateInfo.pRasterizationState(pInfo, rasterizer);
            VkGraphicsPipelineCreateInfo.pMultisampleState(pInfo, multisampling);
            VkGraphicsPipelineCreateInfo.pDepthStencilState(pInfo, depthStencil);
            VkGraphicsPipelineCreateInfo.pColorBlendState(pInfo, colorBlending);
            VkGraphicsPipelineCreateInfo.pDynamicState(pInfo, dynamicState);
            VkGraphicsPipelineCreateInfo.layout(pInfo, !meshletForwardPipelineLayout.equals(MemorySegment.NULL) ? meshletForwardPipelineLayout : meshletPipelineLayout);
            VkGraphicsPipelineCreateInfo.renderPass(pInfo, renderPass);
            VkGraphicsPipelineCreateInfo.subpass(pInfo, 0);
            VkGraphicsPipelineCreateInfo.basePipelineHandle(pInfo, MemorySegment.NULL);
            VkGraphicsPipelineCreateInfo.basePipelineIndex(pInfo, -1);

            MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
            MemorySegment pipeCache = VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
            int res = Vulkan.vkCreateGraphicsPipelines(device, pipeCache, 1, pInfo, vkAlloc, pPipe);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("vkCreateGraphicsPipelines(meshlet) failed: " + res);
            }
            this.meshletPipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
            LOGGER.info("[VulkanGraphicsPipeline] VK_EXT_mesh_shader terrain pipeline initialized (08_terrain_meshlet_task/mesh + 09_terrain_meshlet_frag).");

            // Build 4-MRT Hybrid Meshlet Primary Visibility G-Buffer Pipeline (when Dynamic Rendering is active)
            if (VulkanContext.getInstance().isDynamicRenderingEnabled()) {
                try {
                    byte[] gbufFragBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                            "/shaders/vulkan/compiled/09_terrain_meshlet_gbuf.spv", preferJit);
                    this.meshletGbufFragModule = createShaderModule(device, gbufFragBytes, arena, vkAlloc);

                    MemorySegment gStages = VkPipelineShaderStageCreateInfo.allocateArray(3, arena);
                    MemorySegment[] gMods = {meshletTaskModule, meshletMeshModule, meshletGbufFragModule};
                    for (int i = 0; i < 3; i++) {
                        MemorySegment st = VkPipelineShaderStageCreateInfo.asSlice(gStages, i);
                        VkPipelineShaderStageCreateInfo.sType(st, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
                        VkPipelineShaderStageCreateInfo.pNext(st, MemorySegment.NULL);
                        VkPipelineShaderStageCreateInfo.flags(st, 0);
                        VkPipelineShaderStageCreateInfo.stage(st, stageFlags[i]);
                        VkPipelineShaderStageCreateInfo.module(st, gMods[i]);
                        VkPipelineShaderStageCreateInfo.pName(st, entryName);
                        VkPipelineShaderStageCreateInfo.pSpecializationInfo(st, MemorySegment.NULL);
                    }

                    MemorySegment gColorAtts = VkPipelineColorBlendAttachmentState.allocateArray(4, arena);
                    for (int i = 0; i < 4; i++) {
                        MemorySegment att = VkPipelineColorBlendAttachmentState.asSlice(gColorAtts, i);
                        att.fill((byte) 0);
                        VkPipelineColorBlendAttachmentState.blendEnable(att, 0);
                        VkPipelineColorBlendAttachmentState.colorWriteMask(att, 15);
                    }
                    MemorySegment gColorBlend = VkPipelineColorBlendStateCreateInfo.allocate(arena);
                    VkPipelineColorBlendStateCreateInfo.sType(gColorBlend, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO());
                    VkPipelineColorBlendStateCreateInfo.pNext(gColorBlend, MemorySegment.NULL);
                    VkPipelineColorBlendStateCreateInfo.flags(gColorBlend, 0);
                    VkPipelineColorBlendStateCreateInfo.logicOpEnable(gColorBlend, 0);
                    VkPipelineColorBlendStateCreateInfo.attachmentCount(gColorBlend, 4);
                    VkPipelineColorBlendStateCreateInfo.pAttachments(gColorBlend, gColorAtts);

                    // 4 MRT formats: RGBA16F (97), RGBA16F (97), RGBA16F (97), RGBA32F (109) + D32_SFLOAT (126)
                    MemorySegment gFmts = arena.allocateFrom(ValueLayout.JAVA_INT, 97, 97, 97, 109);
                    MemorySegment gDynInfo = VkPipelineRenderingCreateInfo.allocate(arena);
                    gDynInfo.fill((byte) 0);
                    VkPipelineRenderingCreateInfo.sType(gDynInfo, 1000044002);
                    VkPipelineRenderingCreateInfo.pNext(gDynInfo, MemorySegment.NULL);
                    VkPipelineRenderingCreateInfo.colorAttachmentCount(gDynInfo, 4);
                    VkPipelineRenderingCreateInfo.pColorAttachmentFormats(gDynInfo, gFmts);
                    VkPipelineRenderingCreateInfo.depthAttachmentFormat(gDynInfo, 126 /* D32_SFLOAT */);

                    MemorySegment gpInfo = VkGraphicsPipelineCreateInfo.allocate(arena);
                    VkGraphicsPipelineCreateInfo.sType(gpInfo, Vulkan.VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO());
                    VkGraphicsPipelineCreateInfo.pNext(gpInfo, gDynInfo);
                    VkGraphicsPipelineCreateInfo.flags(gpInfo, 0);
                    VkGraphicsPipelineCreateInfo.stageCount(gpInfo, 3);
                    VkGraphicsPipelineCreateInfo.pStages(gpInfo, gStages);
                    VkGraphicsPipelineCreateInfo.pVertexInputState(gpInfo, MemorySegment.NULL);
                    VkGraphicsPipelineCreateInfo.pInputAssemblyState(gpInfo, MemorySegment.NULL);
                    VkGraphicsPipelineCreateInfo.pTessellationState(gpInfo, MemorySegment.NULL);
                    VkGraphicsPipelineCreateInfo.pViewportState(gpInfo, viewportState);
                    VkGraphicsPipelineCreateInfo.pRasterizationState(gpInfo, rasterizer);
                    VkGraphicsPipelineCreateInfo.pMultisampleState(gpInfo, multisampling);
                    VkGraphicsPipelineCreateInfo.pDepthStencilState(gpInfo, depthStencil);
                    VkGraphicsPipelineCreateInfo.pColorBlendState(gpInfo, gColorBlend);
                    VkGraphicsPipelineCreateInfo.pDynamicState(gpInfo, dynamicState);
                    VkGraphicsPipelineCreateInfo.layout(gpInfo, meshletPipelineLayout);
                    VkGraphicsPipelineCreateInfo.renderPass(gpInfo, MemorySegment.NULL);
                    VkGraphicsPipelineCreateInfo.subpass(gpInfo, 0);
                    VkGraphicsPipelineCreateInfo.basePipelineHandle(gpInfo, MemorySegment.NULL);
                    VkGraphicsPipelineCreateInfo.basePipelineIndex(gpInfo, -1);

                    MemorySegment pGPipe = arena.allocate(Vulkan.C_POINTER);
                    if (Vulkan.vkCreateGraphicsPipelines(device, pipeCache, 1, gpInfo, vkAlloc, pGPipe) == Vulkan.VK_SUCCESS()) {
                        this.meshletGbufferPipeline = MemorySegment.ofAddress(pGPipe.get(ValueLayout.JAVA_LONG, 0));
                        LOGGER.info("[VulkanGraphicsPipeline] Hybrid 4-MRT Meshlet Primary G-Buffer pipeline initialized (09_terrain_meshlet_gbuf).");
                    }
                } catch (Throwable gt) {
                    LOGGER.warn("[VulkanGraphicsPipeline] Hybrid Meshlet G-Buffer pipeline skipped: {}", gt.getMessage());
                }

                // Build Depth-Only Hardware Meshlet Sun Shadow Map Pipeline (2048x2048 D32F + hardware slope depth bias)
                try {
                    byte[] shTaskBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                            "/shaders/vulkan/compiled/08_terrain_meshlet_shadow_task.spv", preferJit);
                    byte[] shMeshBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                            "/shaders/vulkan/compiled/08_terrain_meshlet_shadow_mesh.spv", preferJit);
                    byte[] shFragBytes = net.chiretallyn.jing_zero.shader.ShadercCompiler.loadOrCompileSpv(
                            "/shaders/vulkan/compiled/09_terrain_meshlet_shadow.spv", preferJit);
                    this.meshletShadowTaskModule = createShaderModule(device, shTaskBytes, arena, vkAlloc);
                    this.meshletShadowMeshModule = createShaderModule(device, shMeshBytes, arena, vkAlloc);
                    this.meshletShadowFragModule = createShaderModule(device, shFragBytes, arena, vkAlloc);

                    MemorySegment shStages = VkPipelineShaderStageCreateInfo.allocateArray(3, arena);
                    MemorySegment[] shMods = {meshletShadowTaskModule, meshletShadowMeshModule, meshletShadowFragModule};
                    for (int i = 0; i < 3; i++) {
                        MemorySegment st = VkPipelineShaderStageCreateInfo.asSlice(shStages, i);
                        VkPipelineShaderStageCreateInfo.sType(st, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
                        VkPipelineShaderStageCreateInfo.pNext(st, MemorySegment.NULL);
                        VkPipelineShaderStageCreateInfo.flags(st, 0);
                        VkPipelineShaderStageCreateInfo.stage(st, stageFlags[i]);
                        VkPipelineShaderStageCreateInfo.module(st, shMods[i]);
                        VkPipelineShaderStageCreateInfo.pName(st, entryName);
                        VkPipelineShaderStageCreateInfo.pSpecializationInfo(st, MemorySegment.NULL);
                    }

                    MemorySegment shRaster = VkPipelineRasterizationStateCreateInfo.allocate(arena);
                    VkPipelineRasterizationStateCreateInfo.sType(shRaster, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO());
                    VkPipelineRasterizationStateCreateInfo.pNext(shRaster, MemorySegment.NULL);
                    VkPipelineRasterizationStateCreateInfo.flags(shRaster, 0);
                    VkPipelineRasterizationStateCreateInfo.depthClampEnable(shRaster, 0);
                    VkPipelineRasterizationStateCreateInfo.rasterizerDiscardEnable(shRaster, 0);
                    VkPipelineRasterizationStateCreateInfo.polygonMode(shRaster, 0);
                    VkPipelineRasterizationStateCreateInfo.cullMode(shRaster, 0);
                    VkPipelineRasterizationStateCreateInfo.frontFace(shRaster, 0);
                    VkPipelineRasterizationStateCreateInfo.depthBiasEnable(shRaster, 1);
                    VkPipelineRasterizationStateCreateInfo.depthBiasConstantFactor(shRaster, 1.5f);
                    VkPipelineRasterizationStateCreateInfo.depthBiasClamp(shRaster, 0.0f);
                    VkPipelineRasterizationStateCreateInfo.depthBiasSlopeFactor(shRaster, 2.2f);
                    VkPipelineRasterizationStateCreateInfo.lineWidth(shRaster, 1.0f);

                    MemorySegment shColorBlend = VkPipelineColorBlendStateCreateInfo.allocate(arena);
                    shColorBlend.fill((byte) 0);
                    VkPipelineColorBlendStateCreateInfo.sType(shColorBlend, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO());
                    VkPipelineColorBlendStateCreateInfo.attachmentCount(shColorBlend, 0);

                    MemorySegment shDynInfo = VkPipelineRenderingCreateInfo.allocate(arena);
                    shDynInfo.fill((byte) 0);
                    VkPipelineRenderingCreateInfo.sType(shDynInfo, 1000044002);
                    VkPipelineRenderingCreateInfo.pNext(shDynInfo, MemorySegment.NULL);
                    VkPipelineRenderingCreateInfo.colorAttachmentCount(shDynInfo, 0);
                    VkPipelineRenderingCreateInfo.pColorAttachmentFormats(shDynInfo, MemorySegment.NULL);
                    VkPipelineRenderingCreateInfo.depthAttachmentFormat(shDynInfo, 126 /* D32_SFLOAT */);

                    MemorySegment shInfo = VkGraphicsPipelineCreateInfo.allocate(arena);
                    VkGraphicsPipelineCreateInfo.sType(shInfo, Vulkan.VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO());
                    VkGraphicsPipelineCreateInfo.pNext(shInfo, shDynInfo);
                    VkGraphicsPipelineCreateInfo.flags(shInfo, 0);
                    VkGraphicsPipelineCreateInfo.stageCount(shInfo, 3);
                    VkGraphicsPipelineCreateInfo.pStages(shInfo, shStages);
                    VkGraphicsPipelineCreateInfo.pVertexInputState(shInfo, MemorySegment.NULL);
                    VkGraphicsPipelineCreateInfo.pInputAssemblyState(shInfo, MemorySegment.NULL);
                    VkGraphicsPipelineCreateInfo.pTessellationState(shInfo, MemorySegment.NULL);
                    VkGraphicsPipelineCreateInfo.pViewportState(shInfo, viewportState);
                    VkGraphicsPipelineCreateInfo.pRasterizationState(shInfo, shRaster);
                    VkGraphicsPipelineCreateInfo.pMultisampleState(shInfo, multisampling);
                    VkGraphicsPipelineCreateInfo.pDepthStencilState(shInfo, depthStencil);
                    VkGraphicsPipelineCreateInfo.pColorBlendState(shInfo, shColorBlend);
                    VkGraphicsPipelineCreateInfo.pDynamicState(shInfo, dynamicState);
                    VkGraphicsPipelineCreateInfo.layout(shInfo, meshletPipelineLayout);
                    VkGraphicsPipelineCreateInfo.renderPass(shInfo, MemorySegment.NULL);
                    VkGraphicsPipelineCreateInfo.subpass(shInfo, 0);
                    VkGraphicsPipelineCreateInfo.basePipelineHandle(shInfo, MemorySegment.NULL);
                    VkGraphicsPipelineCreateInfo.basePipelineIndex(shInfo, -1);

                    MemorySegment pShPipe = arena.allocate(Vulkan.C_POINTER);
                    if (Vulkan.vkCreateGraphicsPipelines(device, pipeCache, 1, shInfo, vkAlloc, pShPipe) == Vulkan.VK_SUCCESS()) {
                        this.meshletShadowPipeline = MemorySegment.ofAddress(pShPipe.get(ValueLayout.JAVA_LONG, 0));
                        LOGGER.info("[VulkanGraphicsPipeline] Hardware Meshlet 2048x2048 Sun Shadow Map pipeline initialized (08_terrain_meshlet_shadow + Hardware PCF).");
                    }
                } catch (Throwable st) {
                    LOGGER.warn("[VulkanGraphicsPipeline] Hardware Meshlet Sun Shadow Map pipeline skipped: {}", st.getMessage());
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGraphicsPipeline] Meshlet pipeline init skipped: {}", t.getMessage());
            destroyMeshletPipelineAndModules(vkAlloc);
        }
    }

    /**
     * Executes the Faz 2 Hybrid Meshlet Primary Visibility G-Buffer Pass on RTX raster hardware
     * BEFORE HWRT RayGen: renders queued opaque terrain meshlets into 4 MRT targets + D32F Depth,
     * transitions them to {@code SHADER_READ_ONLY_OPTIMAL} for HWRT primary-ray skipping, and
     * builds next frame's conservative Hi-Z depth pyramid via {@link VulkanHiZPyramid}.
     */
    public synchronized boolean recordHybridMeshletGbufferPass(MemorySegment cmd, int swapWidth, int swapHeight) {
        return recordHybridMeshletGbufferPass(cmd, swapWidth, swapHeight, false);
    }

    public synchronized boolean recordHybridMeshletGbufferPass(MemorySegment cmd, int swapWidth, int swapHeight, boolean keepQueuedForShadow) {
        gbufPopulatedThisFrame = false;
        sunShadowPopulatedThisFrame = false;
        VulkanContext ctx = VulkanContext.getInstance();
        if (!isHybridMeshletGbufferPipelineReady() || cmd == null || cmd.equals(MemorySegment.NULL)) {
            if (!keepQueuedForShadow) clearQueuedMeshlets();
            return false;
        }
        var ss = net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance();
        int rtW = Math.max(1, ss.getRtRenderWidth() > 0 ? ss.getRtRenderWidth() : swapWidth);
        int rtH = Math.max(1, ss.getRtRenderHeight() > 0 ? ss.getRtRenderHeight() : swapHeight);
        if (!ensureHybridGbufferTargets(ctx, rtW, rtH)) {
            if (!keepQueuedForShadow) clearQueuedMeshlets();
            return false;
        }

        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long profT0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_MESHLET, "VulkanGraphicsPipeline::HybridMeshletGbufferPass");
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            long cmdAddr = cmd.address();
            var sched = VulkanBatchCallScheduler.getInstance();

            // 1. Transition 4 MRT color targets -> COLOR_ATTACHMENT_OPTIMAL and Depth -> DEPTH_STENCIL_ATTACHMENT_OPTIMAL
            //    SyncVal: wait for previous frame's RT/Compute/Fragment reads AND prior attachment writes before UNDEFINED->ATTACHMENT clear!
            int gbufPreSrcStage = Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT()
                    | Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT()
                    | Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT()
                    | Vulkan.VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT()
                    | Vulkan.VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT()
                    | (ctx.isRayTracingEnabled() ? Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR() : 0);
            MemorySegment preBars = sched.borrowImageBarrierArray(5);
            VulkanBatchCallScheduler.writeImageBarrier(preBars, 0, gbufAlbedoAo.image().address(),
                    0, 2, Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), 1, 0, 1, 0, 1);
            VulkanBatchCallScheduler.writeImageBarrier(preBars, 1, gbufNormalRough.image().address(),
                    0, 2, Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), 1, 0, 1, 0, 1);
            VulkanBatchCallScheduler.writeImageBarrier(preBars, 2, gbufMotionMetal.image().address(),
                    0, 2, Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), 1, 0, 1, 0, 1);
            VulkanBatchCallScheduler.writeImageBarrier(preBars, 3, gbufWorldPosValid.image().address(),
                    0, 2, Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), 1, 0, 1, 0, 1);
            VulkanBatchCallScheduler.writeImageBarrier(preBars, 4, gbufDepth.image().address(),
                    0, 3 /* DEPTH_STENCIL_ATTACHMENT_OPTIMAL */, Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT(),
                    Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT() | Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT(), 2 /* DEPTH_BIT */, 0, 1, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                    gbufPreSrcStage,
                    Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT()
                            | Vulkan.VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT()
                            | Vulkan.VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT(),
                    0, 0, 0L, 0, 0L, 5, preBars.address());

            // 2. Begin 4-MRT Vulkan 1.3 Dynamic Rendering (clear WorldPos.w = 0.0 so sky/uncovered falls through to RT!)
            MemorySegment colorAtts = VkRenderingAttachmentInfo.allocateArray(4, arena);
            MemorySegment[] views = {gbufAlbedoAo.imageView(), gbufNormalRough.imageView(),
                    gbufMotionMetal.imageView(), gbufWorldPosValid.imageView()};
            for (int i = 0; i < 4; i++) {
                MemorySegment att = VkRenderingAttachmentInfo.asSlice(colorAtts, i);
                att.fill((byte) 0);
                VkRenderingAttachmentInfo.sType(att, 1000044001);
                VkRenderingAttachmentInfo.imageView(att, views[i]);
                VkRenderingAttachmentInfo.imageLayout(att, 2 /* COLOR_ATTACHMENT_OPTIMAL */);
                VkRenderingAttachmentInfo.loadOp(att, 1 /* CLEAR */);
                VkRenderingAttachmentInfo.storeOp(att, 0 /* STORE */);
            }
            MemorySegment depthAtt = VkRenderingAttachmentInfo.allocate(arena);
            depthAtt.fill((byte) 0);
            VkRenderingAttachmentInfo.sType(depthAtt, 1000044001);
            VkRenderingAttachmentInfo.imageView(depthAtt, gbufDepth.imageView());
            VkRenderingAttachmentInfo.imageLayout(depthAtt, 3 /* DEPTH_STENCIL_ATTACHMENT_OPTIMAL */);
            VkRenderingAttachmentInfo.loadOp(depthAtt, 1 /* CLEAR */);
            VkRenderingAttachmentInfo.storeOp(depthAtt, 0 /* STORE */);
            VkClearDepthStencilValue.depth(VkClearValue.depthStencil(VkRenderingAttachmentInfo.clearValue(depthAtt)), 1.0f);

            MemorySegment rInfo = VkRenderingInfo.allocate(arena);
            rInfo.fill((byte) 0);
            VkRenderingInfo.sType(rInfo, 1000044000);
            MemorySegment area = VkRenderingInfo.renderArea(rInfo);
            VkOffset2D.x(VkRect2D.offset(area), 0);
            VkOffset2D.y(VkRect2D.offset(area), 0);
            VkExtent2D.width(VkRect2D.extent(area), rtW);
            VkExtent2D.height(VkRect2D.extent(area), rtH);
            VkRenderingInfo.layerCount(rInfo, 1);
            VkRenderingInfo.colorAttachmentCount(rInfo, 4);
            VkRenderingInfo.pColorAttachments(rInfo, colorAtts);
            VkRenderingInfo.pDepthAttachment(rInfo, depthAtt);

            if (VulkanFastCmd.isDynamicRenderingBound()) {
                VulkanFastCmd.cmdBeginRendering(cmdAddr, rInfo.address());
            } else {
                Vulkan.vkCmdBeginRendering(cmd, rInfo);
            }

            boolean drewMeshlets = false;
            try {
                int slot = activeMeshletSlot();
                MemorySegment activeSet = meshletDescriptorSets[slot];
                if (queuedMeshletCount > 0 && ensureMeshletStorageBuffers() && !activeSet.equals(MemorySegment.NULL)) {
                    // Match negative-height Vulkan viewport so OpenGL Y-up clip coordinates stay upright (no upside-down mirror G-Buffer!)
                    MemorySegment vp = VkViewport.allocate(arena);
                    VkViewport.x(vp, 0f);
                    VkViewport.y(vp, (float) rtH);
                    VkViewport.width(vp, (float) rtW);
                    VkViewport.height(vp, -(float) rtH);
                    VkViewport.minDepth(vp, 0f);
                    VkViewport.maxDepth(vp, 1f);
                    VulkanFastCmd.cmdSetViewport(cmdAddr, 0, 1, vp.address());

                    MemorySegment sc = VkRect2D.allocate(arena);
                    VkOffset2D.x(VkRect2D.offset(sc), 0);
                    VkOffset2D.y(VkRect2D.offset(sc), 0);
                    VkExtent2D.width(VkRect2D.extent(sc), rtW);
                    VkExtent2D.height(VkRect2D.extent(sc), rtH);
                    VulkanFastCmd.cmdSetScissor(cmdAddr, 0, 1, sc.address());

                    syncMeshletHiZDescriptor(slot, arena);
                    updateMeshletSceneUbo(slot);

                    MemorySegment push = arena.allocate(164L, 4L);
                    for (int i = 0; i < 16; i++) {
                        push.set(ValueLayout.JAVA_FLOAT, (long) i * 4L, queuedMeshletViewProj16[i]);
                    }
                    extractFrustumPlanes(queuedMeshletViewProj16, push, 64L);
                    push.set(ValueLayout.JAVA_INT, 160L, queuedMeshletCount);

                    VulkanFastCmd.cmdBindPipeline(cmdAddr, 0, meshletGbufferPipeline.address());
                    var texMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
                    var pbrMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance();
                    MemorySegment texSet = (queuedMeshletTextureId > 0 && texMgr.hasTexture(queuedMeshletTextureId))
                            ? texMgr.getDescriptorSet(queuedMeshletTextureId)
                            : texMgr.getDefaultDescriptorSet();
                    MemorySegment pbrSet = pbrMgr.getSet1DescriptorSet();
                    boolean bindTex = texSet != null && !texSet.equals(MemorySegment.NULL);
                    boolean bindPbr = bindTex && pbrSet != null && !pbrSet.equals(MemorySegment.NULL);
                    MemorySegment pSets = bindPbr
                            ? arena.allocateFrom(ValueLayout.JAVA_LONG, activeSet.address(), texSet.address(), pbrSet.address())
                            : (bindTex
                            ? arena.allocateFrom(ValueLayout.JAVA_LONG, activeSet.address(), texSet.address())
                            : arena.allocateFrom(ValueLayout.JAVA_LONG, activeSet.address()));
                    VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 0, meshletPipelineLayout.address(), 0,
                            bindPbr ? 3 : (bindTex ? 2 : 1), pSets.address(), 0, 0L);
                    meshletSetBoundFrame[slot] = ctx.getSubmittedFrameCounter();
                    VulkanFastCmd.cmdPushConstants(cmdAddr, meshletPipelineLayout.address(), MESHLET_STAGE_BITS, 0, 164, push.address());
                    dispatchMeshTasks(cmd, (queuedMeshletCount + 31) >>> 5, 1, 1);
                    drewMeshlets = true;
                }
            } finally {
                // ALWAYS close dynamic rendering even if any exception occurs so GPU command buffer stays 100% valid!
                if (VulkanFastCmd.isDynamicRenderingBound()) {
                    VulkanFastCmd.cmdEndRendering(cmdAddr);
                } else {
                    Vulkan.vkCmdEndRendering(cmd);
                }
            }
            if (!keepQueuedForShadow) {
                clearQueuedMeshlets();
            }

            // 3. Transition G-Buffer MRT targets + Depth -> SHADER_READ_ONLY_OPTIMAL for HWRT RayGen & Hi-Z Compute!
            MemorySegment postBars = sched.borrowImageBarrierArray(5);
            VulkanBatchCallScheduler.writeImageBarrier(postBars, 0, gbufAlbedoAo.image().address(),
                    2, 5, Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(), 1, 0, 1, 0, 1);
            VulkanBatchCallScheduler.writeImageBarrier(postBars, 1, gbufNormalRough.image().address(),
                    2, 5, Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(), 1, 0, 1, 0, 1);
            VulkanBatchCallScheduler.writeImageBarrier(postBars, 2, gbufMotionMetal.image().address(),
                    2, 5, Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(), 1, 0, 1, 0, 1);
            VulkanBatchCallScheduler.writeImageBarrier(postBars, 3, gbufWorldPosValid.image().address(),
                    2, 5, Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(), 1, 0, 1, 0, 1);
            VulkanBatchCallScheduler.writeImageBarrier(postBars, 4, gbufDepth.image().address(),
                    3, 5, Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(), 2, 0, 1, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                    Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT()
                            | Vulkan.VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT()
                            | Vulkan.VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT(),
                    (ctx.isRayTracingEnabled() ? Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR() : 0)
                            | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT()
                            | Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                    0, 0, 0L, 0, 0L, 5, postBars.address());

            // 4. Mark G-Buffer valid unconditionally whenever meshlets rendered; skip redundant Hi-Z
            //    downsample when HWRT is active because ShaderSystem builds Hi-Z from unified imgHwrtDepth!
            if (drewMeshlets) {
                gbufPopulatedThisFrame = true;
                if (!ctx.isRayTracingEnabled()
                        && net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().cullingEnabled) {
                    VulkanHiZPyramid.getInstance().dispatchDownsample(cmd, gbufDepth.image(), gbufDepth.imageView(), rtW, rtH, 0);
                }
            }
            return drewMeshlets;
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGraphicsPipeline] Hybrid Meshlet G-Buffer pass warning: {}", t.getMessage());
            if (!keepQueuedForShadow) clearQueuedMeshlets();
            return false;
        } finally {
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_MESHLET, profT0, "VulkanGraphicsPipeline::HybridMeshletGbufferPass");
        }
    }

    /**
     * Renders the active queued chunk meshlets into the 2048x2048 D32F Hardware Sun Shadow Map
     * using {@code meshletShadowPipeline}, offloading primary &amp; bounce sun shadow visibility
     * from RT Cores onto RTX Hardware Rasterizers + Early-Z + ROPs + Hardware PCF TMUs!
     */
    public synchronized boolean recordMeshletSunShadowPass(MemorySegment cmd) {
        sunShadowPopulatedThisFrame = false;
        if (cmd == null || cmd.equals(MemorySegment.NULL)
                || meshletShadowPipeline.equals(MemorySegment.NULL)
                || queuedMeshletCount <= 0
                || !net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().isShadowsEnabled()) {
            return false;
        }
        int slot = activeMeshletSlot();
        if (!gbufPopulatedThisFrame) {
            // Mode 2 Fast Rasterization runs sun shadow pass without prior hybrid G-Buffer pass:
            // update scene UBO & celestial caster direction first so ortho shadow frustum tracks camera!
            updateMeshletSceneUbo(slot);
        }
        if (sunShadowCasterMode == 0) {
            return false;
        }
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ensureSunShadowTarget(ctx)) {
            return false;
        }
        int shadowRes = activeSunShadowSize;
        MemorySegment activeSet = meshletDescriptorSets[slot];
        if (activeSet == null || activeSet.equals(MemorySegment.NULL)) {
            return false;
        }

        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long profT0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_MESHLET, "VulkanGraphicsPipeline::MeshletSunShadowPass");
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            long cmdAddr = cmd.address();
            var sched = VulkanBatchCallScheduler.getInstance();
            // CRITICAL (VUID-vkCmdBindPipeline-commandBuffer-recording): sync binding 4 (Hi-Z) BEFORE binding
            // meshletDescriptorSets[slot] in this shadow pass so flushQueuedMeshlets later in the SAME command
            // buffer never calls vkUpdateDescriptorSets on an already-bound non-UPDATE_AFTER_BIND descriptor set!
            syncMeshletHiZDescriptor(slot, arena);

            buildSunShadowViewProj(
                    lastMeshletCasterX, lastMeshletCasterY, lastMeshletCasterZ,
                    lastMeshletCamX, lastMeshletCamY, lastMeshletCamZ,
                    shadowRes,
                    sunShadowViewProj16);
            sunShadowOrigin3[0] = lastMeshletCamX;
            sunShadowOrigin3[1] = lastMeshletCamY;
            sunShadowOrigin3[2] = lastMeshletCamZ;

            // 1. Transition Celestial Shadow Map D32F -> DEPTH_STENCIL_ATTACHMENT_OPTIMAL
            //    SyncVal: wait for previous frame's RT/Compute/Fragment shadow reads before UNDEFINED->ATTACHMENT clear!
            int shadowPreSrcStage = Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT()
                    | Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT()
                    | Vulkan.VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT()
                    | Vulkan.VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT()
                    | (ctx.isRayTracingEnabled() ? Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR() : 0);
            MemorySegment preBar = sched.borrowImageBarrierArray(1);
            VulkanBatchCallScheduler.writeImageBarrier(preBar, 0, sunShadowDepth.image().address(),
                    0 /* UNDEFINED */, 3 /* DEPTH_STENCIL_ATTACHMENT_OPTIMAL */,
                    Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT(),
                    Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT() | Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT(),
                    2 /* DEPTH_BIT */, 0, 1, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                    shadowPreSrcStage,
                    Vulkan.VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT()
                            | Vulkan.VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT(),
                    0, 0, 0L, 0, 0L, 1, preBar.address());

            // 2. Depth-Only Dynamic Rendering (1K..8K D32F, clear depth = 1.0f)
            MemorySegment depthAtt = VkRenderingAttachmentInfo.allocate(arena);
            depthAtt.fill((byte) 0);
            VkRenderingAttachmentInfo.sType(depthAtt, 1000044001);
            VkRenderingAttachmentInfo.imageView(depthAtt, sunShadowDepth.imageView());
            VkRenderingAttachmentInfo.imageLayout(depthAtt, 3 /* DEPTH_STENCIL_ATTACHMENT_OPTIMAL */);
            VkRenderingAttachmentInfo.loadOp(depthAtt, 1 /* CLEAR */);
            VkRenderingAttachmentInfo.storeOp(depthAtt, 0 /* STORE */);
            VkClearDepthStencilValue.depth(VkClearValue.depthStencil(VkRenderingAttachmentInfo.clearValue(depthAtt)), 1.0f);

            MemorySegment rInfo = VkRenderingInfo.allocate(arena);
            rInfo.fill((byte) 0);
            VkRenderingInfo.sType(rInfo, 1000044000);
            MemorySegment area = VkRenderingInfo.renderArea(rInfo);
            VkOffset2D.x(VkRect2D.offset(area), 0);
            VkOffset2D.y(VkRect2D.offset(area), 0);
            VkExtent2D.width(VkRect2D.extent(area), shadowRes);
            VkExtent2D.height(VkRect2D.extent(area), shadowRes);
            VkRenderingInfo.layerCount(rInfo, 1);
            VkRenderingInfo.colorAttachmentCount(rInfo, 0);
            VkRenderingInfo.pColorAttachments(rInfo, MemorySegment.NULL);
            VkRenderingInfo.pDepthAttachment(rInfo, depthAtt);

            if (VulkanFastCmd.isDynamicRenderingBound()) {
                VulkanFastCmd.cmdBeginRendering(cmdAddr, rInfo.address());
            } else {
                Vulkan.vkCmdBeginRendering(cmd, rInfo);
            }
            try {
                // Positive viewport height so clipY [-1,+1] maps directly to uv.y = clipY * 0.5 + 0.5!
                MemorySegment vp = VkViewport.allocate(arena);
                VkViewport.x(vp, 0f);
                VkViewport.y(vp, 0f);
                VkViewport.width(vp, (float) shadowRes);
                VkViewport.height(vp, (float) shadowRes);
                VkViewport.minDepth(vp, 0f);
                VkViewport.maxDepth(vp, 1f);
                VulkanFastCmd.cmdSetViewport(cmdAddr, 0, 1, vp.address());

                MemorySegment sc = VkRect2D.allocate(arena);
                VkOffset2D.x(VkRect2D.offset(sc), 0);
                VkOffset2D.y(VkRect2D.offset(sc), 0);
                VkExtent2D.width(VkRect2D.extent(sc), shadowRes);
                VkExtent2D.height(VkRect2D.extent(sc), shadowRes);
                VulkanFastCmd.cmdSetScissor(cmdAddr, 0, 1, sc.address());

                MemorySegment push = arena.allocate(164L, 4L);
                for (int i = 0; i < 16; i++) {
                    push.set(ValueLayout.JAVA_FLOAT, (long) i * 4L, sunShadowViewProj16[i]);
                }
                extractFrustumPlanes(sunShadowViewProj16, push, 64L);
                push.set(ValueLayout.JAVA_INT, 160L, queuedMeshletCount);

                VulkanFastCmd.cmdBindPipeline(cmdAddr, 0, meshletShadowPipeline.address());
                var texMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
                var pbrMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance();
                MemorySegment texSet = (queuedMeshletTextureId > 0 && texMgr.hasTexture(queuedMeshletTextureId))
                        ? texMgr.getDescriptorSet(queuedMeshletTextureId)
                        : texMgr.getDefaultDescriptorSet();
                MemorySegment pbrSet = pbrMgr.getSet1DescriptorSet();
                boolean bindTex = texSet != null && !texSet.equals(MemorySegment.NULL);
                boolean bindPbr = bindTex && pbrSet != null && !pbrSet.equals(MemorySegment.NULL);
                MemorySegment pSets = bindPbr
                        ? arena.allocateFrom(ValueLayout.JAVA_LONG, activeSet.address(), texSet.address(), pbrSet.address())
                        : (bindTex
                        ? arena.allocateFrom(ValueLayout.JAVA_LONG, activeSet.address(), texSet.address())
                        : arena.allocateFrom(ValueLayout.JAVA_LONG, activeSet.address()));
                VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 0, meshletPipelineLayout.address(), 0,
                        bindPbr ? 3 : (bindTex ? 2 : 1), pSets.address(), 0, 0L);
                meshletSetBoundFrame[slot] = ctx.getSubmittedFrameCounter();
                VulkanFastCmd.cmdPushConstants(cmdAddr, meshletPipelineLayout.address(), MESHLET_STAGE_BITS, 0, 164, push.address());
                dispatchMeshTasks(cmd, (queuedMeshletCount + 31) >>> 5, 1, 1);
            } finally {
                if (VulkanFastCmd.isDynamicRenderingBound()) {
                    VulkanFastCmd.cmdEndRendering(cmdAddr);
                } else {
                    Vulkan.vkCmdEndRendering(cmd);
                }
            }

            // 3. Transition Celestial Shadow Map D32F -> SHADER_READ_ONLY_OPTIMAL for Hardware PCF in HWRT!
            MemorySegment postBar = sched.borrowImageBarrierArray(1);
            VulkanBatchCallScheduler.writeImageBarrier(postBar, 0, sunShadowDepth.image().address(),
                    3 /* DEPTH_STENCIL_ATTACHMENT_OPTIMAL */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                    Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                    2 /* DEPTH_BIT */, 0, 1, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                    Vulkan.VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT()
                            | Vulkan.VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT(),
                    (ctx.isRayTracingEnabled() ? Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR() : 0)
                            | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT()
                            | Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                    0, 0, 0L, 0, 0L, 1, postBar.address());

            sunShadowPopulatedThisFrame = true;
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGraphicsPipeline] Hardware Meshlet Celestial Shadow Map pass warning: {}", t.getMessage());
            return false;
        } finally {
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_MESHLET, profT0, "VulkanGraphicsPipeline::MeshletSunShadowPass");
        }
    }

    private boolean ensureSunShadowTarget(VulkanContext ctx) {
        int desiredSize = Math.max(1024, Math.min(8192,
                net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().resolveShadowMapResolution()));
        if (isSunShadowReady() && activeSunShadowSize == desiredSize) {
            return true;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            if (sunShadowSampler.equals(MemorySegment.NULL)) {
                MemorySegment sInfo = VkSamplerCreateInfo.allocate(arena);
                sInfo.fill((byte) 0);
                VkSamplerCreateInfo.sType(sInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
                VkSamplerCreateInfo.magFilter(sInfo, 1 /* VK_FILTER_LINEAR -> Hardware 2x2 PCF! */);
                VkSamplerCreateInfo.minFilter(sInfo, 1 /* VK_FILTER_LINEAR */);
                VkSamplerCreateInfo.mipmapMode(sInfo, 0 /* NEAREST */);
                VkSamplerCreateInfo.addressModeU(sInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER());
                VkSamplerCreateInfo.addressModeV(sInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER());
                VkSamplerCreateInfo.addressModeW(sInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER());
                VkSamplerCreateInfo.borderColor(sInfo, Vulkan.VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE());
                VkSamplerCreateInfo.compareEnable(sInfo, 1);
                VkSamplerCreateInfo.compareOp(sInfo, 3 /* VK_COMPARE_OP_LESS_OR_EQUAL */);
                VkSamplerCreateInfo.maxAnisotropy(sInfo, 1.0f);
                VkSamplerCreateInfo.maxLod(sInfo, 0.0f);
                MemorySegment pSamp = arena.allocate(Vulkan.C_POINTER);
                if (Vulkan.vkCreateSampler(device, sInfo, vkAlloc, pSamp) == Vulkan.VK_SUCCESS()) {
                    sunShadowSampler = MemorySegment.ofAddress(pSamp.get(ValueLayout.JAVA_LONG, 0));
                }
            }
            if (sunShadowDepth != null && activeSunShadowSize != desiredSize) {
                Vulkan.vkDeviceWaitIdle(device);
                sunShadowDepth.close();
                sunShadowDepth = null;
            }
            if (sunShadowDepth == null) {
                sunShadowDepth = ctx.createImageCarrier(
                        desiredSize, desiredSize,
                        126 /* VK_FORMAT_D32_SFLOAT */,
                        32 /* DEPTH_STENCIL_ATTACHMENT */ | 4 /* SAMPLED */,
                        1);
                if (sunShadowDepth != null) {
                    activeSunShadowSize = desiredSize;
                    sunShadowGeneration++;
                    LOGGER.info("[VulkanGraphicsPipeline] Allocated {}x{} D32F Celestial Shadow Map (gen={}).",
                            desiredSize, desiredSize, sunShadowGeneration);
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGraphicsPipeline] Celestial Shadow Map ({}x{}) allocation skipped: {}",
                    desiredSize, desiredSize, t.getMessage());
            return false;
        }
        return isSunShadowReady();
    }

    /**
     * Packs an indexed 36-byte terrain chunk mesh into GPU meshlets (max 64 vertices / 124 primitives per meshlet)
     * with world-space bounding spheres for {@code 08_terrain_meshlet_task.spv} frustum culling.
     */
    public synchronized int queueTerrainMeshlets(
            MemorySegment srcVertices36B,
            int vertexCount,
            MemorySegment srcIndices32,
            int indexCount,
            float[] viewProj16) {
        return queueTerrainMeshlets(srcVertices36B, vertexCount, srcIndices32, indexCount, viewProj16, 0);
    }

    public synchronized int queueTerrainMeshlets(
            MemorySegment srcVertices36B,
            int vertexCount,
            MemorySegment srcIndices32,
            int indexCount,
            float[] viewProj16,
            int textureId) {
        return queueTerrainMeshlets(srcVertices36B, vertexCount, srcIndices32, indexCount, viewProj16, textureId, 0f, 0f, 0f);
    }

    private void destroyMeshletAll(MemorySegment vkAlloc) {
        clearQueuedMeshlets();
        releaseHybridGbufferTargets();
        if (sunShadowDepth != null) {
            sunShadowDepth.close();
            sunShadowDepth = null;
        }
        if (!sunShadowSampler.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroySampler(device, sunShadowSampler, vkAlloc);
            sunShadowSampler = MemorySegment.NULL;
        }
        sunShadowPopulatedThisFrame = false;
        if (gbufDummyHiZ != null) {
            gbufDummyHiZ.close();
            gbufDummyHiZ = null;
        }
        if (!gbufSampler.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroySampler(device, gbufSampler, vkAlloc);
            gbufSampler = MemorySegment.NULL;
        }
        java.util.Arrays.fill(boundHizViewGen, -1);
        java.util.Arrays.fill(meshletSetBoundFrame, -1L);
        hasPrevMeshletCamera = false;
        destroyMeshletPipelineAndModules(vkAlloc);
        if (!meshletDescriptorPool.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyDescriptorPool(device, meshletDescriptorPool, vkAlloc);
            meshletDescriptorPool = MemorySegment.NULL;
            java.util.Arrays.fill(meshletDescriptorSets, MemorySegment.NULL);
            java.util.Arrays.fill(meshletForwardShadowSets, MemorySegment.NULL);
        }
        if (!meshletForwardPipelineLayout.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipelineLayout(device, meshletForwardPipelineLayout, vkAlloc);
            meshletForwardPipelineLayout = MemorySegment.NULL;
        }
        if (!meshletForwardShadowSetLayout.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyDescriptorSetLayout(device, meshletForwardShadowSetLayout, vkAlloc);
            meshletForwardShadowSetLayout = MemorySegment.NULL;
        }
        if (forwardShadowDummyDepth != null) {
            forwardShadowDummyDepth.close();
            forwardShadowDummyDepth = null;
        }
        if (!forwardShadowDummySampler.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroySampler(device, forwardShadowDummySampler, vkAlloc);
            forwardShadowDummySampler = MemorySegment.NULL;
        }
        java.util.Arrays.fill(boundForwardShadowGen, -1);
        if (!meshletPipelineLayout.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipelineLayout(device, meshletPipelineLayout, vkAlloc);
            meshletPipelineLayout = MemorySegment.NULL;
        }
        if (!meshletDescriptorSetLayout.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyDescriptorSetLayout(device, meshletDescriptorSetLayout, vkAlloc);
            meshletDescriptorSetLayout = MemorySegment.NULL;
        }
        meshletArenaGeneration++;
        persistentVertFreeList.reset(MESHLET_PERSISTENT_VERT_CAP);
        persistentPrimFreeList.reset(MESHLET_PERSISTENT_PRIM_CAP);
        if (meshletVertArenaCarrier != null) {
            if (!meshletVertArenaMapped.equals(MemorySegment.NULL)) {
                meshletVertArenaCarrier.unmapIfNeeded(device);
                meshletVertArenaMapped = MemorySegment.NULL;
            }
            meshletVertArenaCarrier.close();
            meshletVertArenaCarrier = null;
        }
        if (meshletPrimArenaCarrier != null) {
            if (!meshletPrimArenaMapped.equals(MemorySegment.NULL)) {
                meshletPrimArenaCarrier.unmapIfNeeded(device);
                meshletPrimArenaMapped = MemorySegment.NULL;
            }
            meshletPrimArenaCarrier.close();
            meshletPrimArenaCarrier = null;
        }
        for (int s = 0; s < MESHLET_FRAME_SLOTS; s++) {
            if (meshletDescCarriers[s] != null) {
                if (!meshletDescMapped[s].equals(MemorySegment.NULL)) {
                    meshletDescCarriers[s].unmapIfNeeded(device);
                }
                meshletDescCarriers[s].close();
                meshletDescCarriers[s] = null;
            }
            if (meshletSceneUboCarriers[s] != null) {
                if (!meshletSceneUboMapped[s].equals(MemorySegment.NULL)) {
                    meshletSceneUboCarriers[s].unmapIfNeeded(device);
                }
                meshletSceneUboCarriers[s].close();
                meshletSceneUboCarriers[s] = null;
            }
            meshletDescMapped[s] = MemorySegment.NULL;
            meshletSceneUboMapped[s] = MemorySegment.NULL;
        }
        meshletBuffersAllocated = false;
    }

    /**
     * Mode 2 (Fast Meshlet Rasterization) forward terrain pass: binds the compiled
     * {@code 08_terrain_meshlet_task/mesh} + {@code 09_terrain_meshlet_frag} pipeline together with
     * the Hardware PCF Sun Shadow Map (Set 3) and dispatches all queued terrain meshlets.
     */
    public synchronized int recordMeshletTerrainPass(MemorySegment cmd) {
        return flushQueuedMeshlets(cmd);
    }

    /**
     * Dispatches all queued terrain meshlets inside the currently active {@code VkRenderPass}
     * via {@code vkCmdDrawMeshTasksEXT}.
     */
    public synchronized int flushQueuedMeshlets(MemorySegment cmd) {
        int slot = activeMeshletSlot();
        MemorySegment activeSet = meshletDescriptorSets[slot];
        if (queuedMeshletCount <= 0 || !isMeshletPipelineReady()
                || cmd == null || cmd.equals(MemorySegment.NULL)
                || activeSet.equals(MemorySegment.NULL)) {
            clearQueuedMeshlets();
            return 0;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            syncMeshletHiZDescriptor(slot, arena);
            syncMeshletForwardShadowDescriptor(slot, arena);
            updateMeshletSceneUbo(slot);
            MemorySegment push = arena.allocate(164L, 4L);
            for (int i = 0; i < 16; i++) {
                push.set(ValueLayout.JAVA_FLOAT, (long) i * 4L, queuedMeshletViewProj16[i]);
            }
            extractFrustumPlanes(queuedMeshletViewProj16, push, 64L);
            push.set(ValueLayout.JAVA_INT, 160L, queuedMeshletCount);

            renderTerrainMeshlets(cmd, activeSet, push, queuedMeshletCount);
            return 1;
        } finally {
            clearQueuedMeshlets();
        }
    }

    private void updateMeshletSceneUbo(int slot) {
        MemorySegment sceneUboMap = meshletSceneUboMapped[slot];
        if (sceneUboMap == null || sceneUboMap.equals(MemorySegment.NULL)) return;
        float sunX = 0.45f, sunY = 0.82f, sunZ = 0.35f, sunInt = 1.0f;
        float zenR = 0.45f, zenG = 0.65f, zenB = 0.95f, fogD = 0.012f;
        float horR = 0.68f, horG = 0.78f, horB = 0.92f, amb = 0.28f;
        float camX = 0f, camY = 64f, camZ = 0f;
        int tbX = 0, tbY = 0, tbZ = 0, tbW = 0;
        float renderDist = 192.0f;
        try {
            var mc = net.minecraft.client.Minecraft.getInstance();
            if (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null) {
                var pos = mc.gameRenderer.getMainCamera().getPosition();
                camX = (float) pos.x;
                camY = (float) pos.y;
                camZ = (float) pos.z;
                var ssCam = net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance();
                if (ssCam != null && ssCam.hasActiveWorldCam()) {
                    // Use exact bobView-inclusive camera position synced with HWRT RayGen (zero walking chunk wobble!)
                    camX = ssCam.getActiveCamX();
                    camY = ssCam.getActiveCamY();
                    camZ = ssCam.getActiveCamZ();
                }
                if (mc.level != null) {
                    float pt = mc.getFrameTime();
                    float sa = mc.level.getSunAngle(pt);
                    float sx = (float) -Math.sin(sa), sy = (float) Math.cos(sa), sz = 0.25f;
                    float sl = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
                    if (sl > 1e-4f) {
                        sunX = sx / sl;
                        sunY = sy / sl;
                        sunZ = sz / sl;
                    }
                    sunInt = Math.max(0.0f, Math.min(1.2f, (sunY + 0.14f) * 2.15f));
                    var skyCol = mc.level.getSkyColor(pos, pt);
                    zenR = (float) skyCol.x;
                    zenG = (float) skyCol.y;
                    zenB = (float) skyCol.z;
                    horR = Math.min(1.0f, zenR * 1.25f + 0.15f);
                    horG = Math.min(1.0f, zenG * 1.25f + 0.15f);
                    horB = Math.min(1.0f, zenB * 1.15f + 0.20f);
                }
                if (mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult bhr
                        && bhr.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) {
                    var bp = bhr.getBlockPos();
                    tbX = bp.getX();
                    tbY = bp.getY();
                    tbZ = bp.getZ();
                    tbW = 1;
                }
                if (mc.options != null) {
                    renderDist = mc.options.renderDistance().get() * 16.0f;
                }
            }
        } catch (Throwable ignored) {
        }
        var cfg = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance();
        float mipBias = cfg.mipLodBias;
        boolean has5Ch = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance()
                .getSet1DescriptorSet() != null
                && !net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance()
                .getSet1DescriptorSet().equals(MemorySegment.NULL);

        var hiz = VulkanHiZPyramid.getInstance();
        boolean cullingOn = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().cullingEnabled;
        boolean hizReady = cullingOn && hiz.isPopulated();
        float dimHizFlag = !cullingOn ? -1.0f : (hizReady ? 1.0f : 0.0f);
        float hizMaxMip = Math.max(0f, (float) Math.max(0, hiz.getMipCount() - 1));
        float prevValid = hasPrevMeshletCamera ? 1.0f : 0.0f;
        float deltaCamX = hasPrevMeshletCamera ? (camX - prevMeshletCamPos[0]) : 0f;
        float deltaCamY = hasPrevMeshletCamera ? (camY - prevMeshletCamPos[1]) : 0f;
        float deltaCamZ = hasPrevMeshletCamera ? (camZ - prevMeshletCamPos[2]) : 0f;

        int effPomQ = cfg.pomEnabled ? Math.max(0, Math.min(3, cfg.pomQuality)) : 0;
        int effBaseMip = Math.max(0, Math.min(6, cfg.baseTextureMipLevel));
        int effPomDepthMm = Math.max(5, Math.min(180, Math.round(cfg.pomHeightDepth * 1000.0f)));
        tbW |= (effPomQ << 2) | (effBaseMip << 4) | (effPomDepthMm << 8);

        var bb = sceneUboMap.asByteBuffer().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        bb.putFloat(sunX).putFloat(sunY).putFloat(sunZ).putFloat(sunInt);
        bb.putFloat(zenR).putFloat(zenG).putFloat(zenB).putFloat(fogD * Math.max(0.05f, cfg.fogMultiplier));
        bb.putFloat(horR).putFloat(horG).putFloat(horB).putFloat(amb);
        bb.putFloat(camX).putFloat(camY).putFloat(camZ)
                .putFloat(net.chiretallyn.jing_zero.physics.WindFieldSystem.getInstance().getShaderTimeSec());
        bb.putInt(tbX).putInt(tbY).putInt(tbZ).putInt(tbW);
        int effGbufW = Math.max(1, gbufWidth > 0 ? gbufWidth : currentWidth);
        int effGbufH = Math.max(1, gbufHeight > 0 ? gbufHeight : currentHeight);
        int effDispH = Math.max(effGbufH, currentHeight);
        // VkSampler ALREADY applies minLod(baseTexMip) & mipLodBias; pass ONLY log2(renderH / displayH)
        // so upscaling sharpens mip selection to display-pixel footprint instead of double-blurring!
        float renderToDisplayLog2 = (float) (Math.log((double) effGbufH / (double) effDispH) / Math.log(2.0));
        bb.putFloat((float) effGbufW)
                .putFloat((float) effGbufH)
                .putFloat(renderDist).putFloat(renderToDisplayLog2);
        bb.putFloat(has5Ch ? 1.0f : 0.0f).putFloat(dimHizFlag).putFloat(hizMaxMip).putFloat(prevValid);
        float[] prevVp = hasPrevMeshletCamera ? prevMeshletViewProj16 : queuedMeshletViewProj16;
        for (int i = 0; i < 16; i++) {
            bb.putFloat(prevVp[i]);
        }
        bb.putFloat(deltaCamX).putFloat(deltaCamY).putFloat(deltaCamZ)
                .putFloat(net.chiretallyn.jing_zero.physics.WindFieldSystem.getInstance().getWeatherWindStrength());
        // Tail (bytes 192..287): Hardware PCF Sun Shadow Map matrix & params for Mode 2 Fast Rasterization (09_terrain_meshlet_frag)
        for (int i = 0; i < 16; i++) {
            bb.putFloat(sunShadowViewProj16[i]);
        }
        bb.putFloat(sunShadowOrigin3[0]).putFloat(sunShadowOrigin3[1]).putFloat(sunShadowOrigin3[2]).putFloat(SUN_SHADOW_RADIUS);
        boolean shadowValidNow = sunShadowPopulatedThisFrame && isSunShadowReady();
        bb.putFloat(shadowValidNow ? 1.0f : 0.0f)
                .putFloat(1.0f / Math.max(1024, activeSunShadowSize))
                .putFloat((float) cfg.shadowSoftness)
                .putFloat(SUN_SHADOW_HALF_DEPTH);
        // Tail (bytes 288..607): Held Light + VKL Explosion Fire Light + 8 RGB Colored Block Lights (parity with RT & PT!)
        var ssLight = net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance();
        float[] held8 = ssLight.getCachedHeldLight8();
        for (int i = 0; i < 8; i++) {
            bb.putFloat(held8[i]);
        }
        float[] vklFire8 = new float[8];
        net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine.getInstance().fillActiveFireLightUniforms(vklFire8);
        for (int i = 0; i < 8; i++) {
            bb.putFloat(vklFire8[i]);
        }
        float[] dynPos32 = ssLight.getCachedDynLightsPosRad32();
        float[] dynCol32 = ssLight.getCachedDynLightsColPow32();
        for (int i = 0; i < 32; i++) {
            bb.putFloat(dynPos32[i]);
        }
        for (int i = 0; i < 32; i++) {
            bb.putFloat(dynCol32[i]);
        }

        long curSubmittedFrame = VulkanContext.getInstance().getSubmittedFrameCounter();
        if (curSubmittedFrame != lastCommittedMeshletFrameId) {
            System.arraycopy(queuedMeshletViewProj16, 0, prevMeshletViewProj16, 0, 16);
            prevMeshletCamPos[0] = camX;
            prevMeshletCamPos[1] = camY;
            prevMeshletCamPos[2] = camZ;
            hasPrevMeshletCamera = true;
            lastCommittedMeshletFrameId = curSubmittedFrame;
        }
        lastMeshletCamX = camX;
        lastMeshletCamY = camY;
        lastMeshletCamZ = camZ;
        boolean overworld = true;
        try {
            var mcDim = net.minecraft.client.Minecraft.getInstance();
            if (mcDim != null && mcDim.level != null
                    && (mcDim.level.dimension() == net.minecraft.world.level.Level.NETHER
                    || mcDim.level.dimension() == net.minecraft.world.level.Level.END)) {
                overworld = false;
            }
        } catch (Throwable ignored) {
        }
        if (!overworld) {
            sunShadowCasterMode = 0;
        } else if (sunY > 0.02f && sunInt > 0.01f) {
            sunShadowCasterMode = 1; // Sun (daytime)
            lastMeshletCasterX = sunX;
            lastMeshletCasterY = sunY;
            lastMeshletCasterZ = sunZ;
        } else if (-sunY > 0.02f) {
            sunShadowCasterMode = 2; // Moon (nighttime)
            lastMeshletCasterX = -sunX;
            lastMeshletCasterY = -sunY;
            lastMeshletCasterZ = -sunZ;
        } else {
            sunShadowCasterMode = 0;
        }
    }

    private void ensureGbufSamplerAndDummyHiZ(VulkanContext ctx, Arena arena) {
        MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
        if (gbufSampler.equals(MemorySegment.NULL)) {
            MemorySegment sInfo = VkSamplerCreateInfo.allocate(arena);
            sInfo.fill((byte) 0);
            VkSamplerCreateInfo.sType(sInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
            VkSamplerCreateInfo.magFilter(sInfo, 0 /* NEAREST */);
            VkSamplerCreateInfo.minFilter(sInfo, 0 /* NEAREST */);
            VkSamplerCreateInfo.mipmapMode(sInfo, 0 /* NEAREST */);
            VkSamplerCreateInfo.addressModeU(sInfo, 2 /* CLAMP_TO_EDGE */);
            VkSamplerCreateInfo.addressModeV(sInfo, 2);
            VkSamplerCreateInfo.addressModeW(sInfo, 2);
            VkSamplerCreateInfo.maxAnisotropy(sInfo, 1.0f);
            VkSamplerCreateInfo.maxLod(sInfo, 12.0f);
            MemorySegment pSamp = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateSampler(device, sInfo, vkAlloc, pSamp) == Vulkan.VK_SUCCESS()) {
                gbufSampler = MemorySegment.ofAddress(pSamp.get(ValueLayout.JAVA_LONG, 0));
            }
        }
        if (gbufDummyHiZ == null) {
            gbufDummyHiZ = ctx.createImageCarrier(1, 1, 100 /* R32_SFLOAT */, 4 /* SAMPLED */ | 2 /* TRANSFER_DST */, 1);
            if (gbufDummyHiZ != null) {
                ctx.transitionSwapchainImage(gbufDummyHiZ.image(), 0, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                        0, Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                        Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(),
                        Vulkan.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT());
            }
        }
    }

    private boolean ensureHybridGbufferTargets(VulkanContext ctx, int targetW, int targetH) {
        int w = Math.max(1, targetW);
        int h = Math.max(1, targetH);
        if (isHybridGbufferReady() && gbufWidth == w && gbufHeight == h) {
            return true;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            ensureGbufSamplerAndDummyHiZ(ctx, arena);
        }
        releaseHybridGbufferTargets();
        int colUsage = 16 /* COLOR_ATTACHMENT */ | 4 /* SAMPLED */ | 1 /* TRANSFER_SRC */;
        int depUsage = 32 /* DEPTH_STENCIL_ATTACHMENT */ | 4 /* SAMPLED */;
        try {
            gbufAlbedoAo = ctx.createImageCarrier(w, h, 97 /* RGBA16F */, colUsage, 1);
            gbufNormalRough = ctx.createImageCarrier(w, h, 97 /* RGBA16F */, colUsage, 1);
            gbufMotionMetal = ctx.createImageCarrier(w, h, 97 /* RGBA16F */, colUsage, 1);
            gbufWorldPosValid = ctx.createImageCarrier(w, h, 109 /* RGBA32F */, colUsage, 1);
            gbufDepth = ctx.createImageCarrier(w, h, 126 /* D32_SFLOAT */, depUsage, 1);
            gbufWidth = w;
            gbufHeight = h;
            gbufGeneration++;
            return isHybridGbufferReady();
        } catch (Throwable t) {
            LOGGER.warn("[VulkanGraphicsPipeline] Hybrid G-Buffer allocation skipped: {}", t.getMessage());
            releaseHybridGbufferTargets();
            return false;
        }
    }

    private void syncMeshletHiZDescriptor(int slot, Arena arena) {
        MemorySegment activeSet = meshletDescriptorSets[slot];
        if (activeSet.equals(MemorySegment.NULL) || gbufSampler.equals(MemorySegment.NULL)) return;
        // CRITICAL (VUID-vkCmdBindPipeline-commandBuffer-recording): NEVER update meshletDescriptorSets[slot]
        // after it was already bound to the current frame's command buffer (e.g. G-Buffer pass -> Hi-Z downsample
        // -> Sun Shadow pass in the same cmd). Defer descriptor update to the next frame's fresh command buffer!
        long curFrame = VulkanContext.getInstance().getSubmittedFrameCounter();
        if (meshletSetBoundFrame[slot] == curFrame) return;
        var hiz = VulkanHiZPyramid.getInstance();
        int targetGen = hiz.isPopulated() ? hiz.getViewGeneration() : -2;
        if (targetGen == boundHizViewGen[slot]) return;
        MemorySegment view = hiz.isPopulated()
                ? hiz.getHiZImageView()
                : (gbufDummyHiZ != null ? gbufDummyHiZ.imageView() : MemorySegment.NULL);
        MemorySegment samp = (hiz.isPopulated() && !hiz.getSampler().equals(MemorySegment.NULL))
                ? hiz.getSampler()
                : gbufSampler;
        if (view.equals(MemorySegment.NULL)) return;

        MemorySegment imgInfo = VkDescriptorImageInfo.allocate(arena);
        VkDescriptorImageInfo.sampler(imgInfo, samp);
        VkDescriptorImageInfo.imageView(imgInfo, view);
        VkDescriptorImageInfo.imageLayout(imgInfo, 5 /* SHADER_READ_ONLY_OPTIMAL */);

        MemorySegment w = VkWriteDescriptorSet.allocate(arena);
        VkWriteDescriptorSet.sType(w, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
        VkWriteDescriptorSet.pNext(w, MemorySegment.NULL);
        VkWriteDescriptorSet.dstSet(w, activeSet);
        VkWriteDescriptorSet.dstBinding(w, 4);
        VkWriteDescriptorSet.dstArrayElement(w, 0);
        VkWriteDescriptorSet.descriptorCount(w, 1);
        VkWriteDescriptorSet.descriptorType(w, 1 /* COMBINED_IMAGE_SAMPLER */);
        VkWriteDescriptorSet.pImageInfo(w, imgInfo);
        VkWriteDescriptorSet.pBufferInfo(w, MemorySegment.NULL);
        VkWriteDescriptorSet.pTexelBufferView(w, MemorySegment.NULL);
        Vulkan.vkUpdateDescriptorSets(device, 1, w, 0, MemorySegment.NULL);
        boundHizViewGen[slot] = targetGen;
    }

    private void ensureForwardShadowDummy(VulkanContext ctx, Arena arena) {
        MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
        if (forwardShadowDummySampler.equals(MemorySegment.NULL)) {
            MemorySegment sInfo = VkSamplerCreateInfo.allocate(arena);
            sInfo.fill((byte) 0);
            VkSamplerCreateInfo.sType(sInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
            VkSamplerCreateInfo.magFilter(sInfo, 1 /* LINEAR */);
            VkSamplerCreateInfo.minFilter(sInfo, 1 /* LINEAR */);
            VkSamplerCreateInfo.mipmapMode(sInfo, 0 /* NEAREST */);
            VkSamplerCreateInfo.addressModeU(sInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER());
            VkSamplerCreateInfo.addressModeV(sInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER());
            VkSamplerCreateInfo.addressModeW(sInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER());
            VkSamplerCreateInfo.borderColor(sInfo, Vulkan.VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE());
            VkSamplerCreateInfo.compareEnable(sInfo, 1);
            VkSamplerCreateInfo.compareOp(sInfo, 3 /* LESS_OR_EQUAL */);
            VkSamplerCreateInfo.maxAnisotropy(sInfo, 1.0f);
            MemorySegment pSamp = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateSampler(device, sInfo, vkAlloc, pSamp) == Vulkan.VK_SUCCESS()) {
                forwardShadowDummySampler = MemorySegment.ofAddress(pSamp.get(ValueLayout.JAVA_LONG, 0));
            }
        }
        if (forwardShadowDummyDepth == null) {
            forwardShadowDummyDepth = ctx.createImageCarrier(
                    1, 1, 126 /* D32_SFLOAT */,
                    32 /* DEPTH_STENCIL_ATTACHMENT */ | 4 /* SAMPLED */, 1);
            if (forwardShadowDummyDepth != null) {
                ctx.submitOneShotCommand((cmd, cmdArena) -> {
                    MemorySegment dBar = VkImageMemoryBarrier.allocate(cmdArena);
                    VulkanBatchCallScheduler.writeImageBarrier(
                            dBar, 0, forwardShadowDummyDepth.image().address(),
                            0 /* UNDEFINED */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                            0, Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                            2 /* DEPTH_BIT */, 0, 1, 0, 1);
                    VulkanFastCmd.cmdPipelineBarrier(cmd.address(),
                            Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(),
                            Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                            0, 0, 0L, 0, 0L, 1, dBar.address());
                });
            }
        }
    }

    private void syncMeshletForwardShadowDescriptor(int slot, Arena arena) {
        MemorySegment fwdSet = meshletForwardShadowSets[slot];
        if (fwdSet == null || fwdSet.equals(MemorySegment.NULL)) return;
        boolean useReal = sunShadowPopulatedThisFrame && isSunShadowReady();
        int targetGen = useReal ? sunShadowGeneration : -2;
        if (targetGen == boundForwardShadowGen[slot]) return;
        MemorySegment view = useReal
                ? sunShadowDepth.imageView()
                : (forwardShadowDummyDepth != null ? forwardShadowDummyDepth.imageView() : MemorySegment.NULL);
        MemorySegment samp = useReal ? sunShadowSampler : forwardShadowDummySampler;
        if (view.equals(MemorySegment.NULL) || samp.equals(MemorySegment.NULL)) return;

        MemorySegment imgInfo = VkDescriptorImageInfo.allocate(arena);
        VkDescriptorImageInfo.sampler(imgInfo, samp);
        VkDescriptorImageInfo.imageView(imgInfo, view);
        VkDescriptorImageInfo.imageLayout(imgInfo, 5 /* SHADER_READ_ONLY_OPTIMAL */);

        MemorySegment w = VkWriteDescriptorSet.allocate(arena);
        VkWriteDescriptorSet.sType(w, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
        VkWriteDescriptorSet.pNext(w, MemorySegment.NULL);
        VkWriteDescriptorSet.dstSet(w, fwdSet);
        VkWriteDescriptorSet.dstBinding(w, 0);
        VkWriteDescriptorSet.dstArrayElement(w, 0);
        VkWriteDescriptorSet.descriptorCount(w, 1);
        VkWriteDescriptorSet.descriptorType(w, 1 /* COMBINED_IMAGE_SAMPLER */);
        VkWriteDescriptorSet.pImageInfo(w, imgInfo);
        VkWriteDescriptorSet.pBufferInfo(w, MemorySegment.NULL);
        VkWriteDescriptorSet.pTexelBufferView(w, MemorySegment.NULL);
        Vulkan.vkUpdateDescriptorSets(device, 1, w, 0, MemorySegment.NULL);
        boundForwardShadowGen[slot] = targetGen;
    }

    private static final class SpanFreeList {
        private int[] starts = new int[64];
        private int[] lengths = new int[64];
        private int count = 0;

        SpanFreeList(int initialCapacity) {
            reset(initialCapacity);
        }

        void reset(int capacity) {
            count = 0;
            if (capacity > 0) {
                starts[0] = 0;
                lengths[0] = capacity;
                count = 1;
            }
        }

        int allocate(int size) {
            if (size <= 0) return -1;
            for (int i = 0; i < count; i++) {
                int len = lengths[i];
                if (len >= size) {
                    int addr = starts[i];
                    if (len == size) {
                        int tail = count - i - 1;
                        if (tail > 0) {
                            System.arraycopy(starts, i + 1, starts, i, tail);
                            System.arraycopy(lengths, i + 1, lengths, i, tail);
                        }
                        count--;
                    } else {
                        starts[i] = addr + size;
                        lengths[i] = len - size;
                    }
                    return addr;
                }
            }
            return -1;
        }

        void free(int addr, int size) {
            if (addr < 0 || size <= 0) return;
            int idx = 0;
            while (idx < count && starts[idx] < addr) {
                idx++;
            }
            boolean mergePrev = (idx > 0 && starts[idx - 1] + lengths[idx - 1] == addr);
            boolean mergeNext = (idx < count && addr + size == starts[idx]);
            if (mergePrev && mergeNext) {
                lengths[idx - 1] += size + lengths[idx];
                int tail = count - idx - 1;
                if (tail > 0) {
                    System.arraycopy(starts, idx + 1, starts, idx, tail);
                    System.arraycopy(lengths, idx + 1, lengths, idx, tail);
                }
                count--;
            } else if (mergePrev) {
                lengths[idx - 1] += size;
            } else if (mergeNext) {
                starts[idx] = addr;
                lengths[idx] += size;
            } else {
                if (count == starts.length) {
                    int nextCap = starts.length * 2;
                    starts = java.util.Arrays.copyOf(starts, nextCap);
                    lengths = java.util.Arrays.copyOf(lengths, nextCap);
                }
                int tail = count - idx;
                if (tail > 0) {
                    System.arraycopy(starts, idx, starts, idx + 1, tail);
                    System.arraycopy(lengths, idx, lengths, idx + 1, tail);
                }
                starts[idx] = addr;
                lengths[idx] = size;
                count++;
            }
        }
    }

    private void releaseHybridGbufferTargets() {
        if (gbufAlbedoAo != null) { gbufAlbedoAo.close(); gbufAlbedoAo = null; }
        if (gbufNormalRough != null) { gbufNormalRough.close(); gbufNormalRough = null; }
        if (gbufMotionMetal != null) { gbufMotionMetal.close(); gbufMotionMetal = null; }
        if (gbufWorldPosValid != null) { gbufWorldPosValid.close(); gbufWorldPosValid = null; }
        if (gbufDepth != null) { gbufDepth.close(); gbufDepth = null; }
        gbufWidth = 0;
        gbufHeight = 0;
        gbufPopulatedThisFrame = false;
    }

    /**
     * Binds the compiled terrain meshlet graphics pipeline, descriptor sets, 164-byte push constants,
     * and dispatches {@code vkCmdDrawMeshTasksEXT}.
     */
    public void renderTerrainMeshlets(MemorySegment cmd, MemorySegment descriptorSet, MemorySegment pushConstants164, int meshletCount) {
        if (!isMeshletPipelineReady() || meshletCount <= 0
                || cmd == null || cmd.equals(MemorySegment.NULL)
                || descriptorSet == null || descriptorSet.equals(MemorySegment.NULL)) {
            return;
        }
        long cmdAddr = cmd.address();
        VulkanFastCmd.cmdBindPipeline(cmdAddr, 0 /* VK_PIPELINE_BIND_POINT_GRAPHICS */, meshletPipeline.address());
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            var texMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
            var pbrMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance();
            MemorySegment texSet = (queuedMeshletTextureId > 0 && texMgr.hasTexture(queuedMeshletTextureId))
                    ? texMgr.getDescriptorSet(queuedMeshletTextureId)
                    : texMgr.getDefaultDescriptorSet();
            MemorySegment pbrSet = pbrMgr.getSet1DescriptorSet();
            boolean bindTex = texSet != null && !texSet.equals(MemorySegment.NULL);
            boolean bindPbr = bindTex && pbrSet != null && !pbrSet.equals(MemorySegment.NULL);
            int slot = activeMeshletSlot();
            MemorySegment fwdShadowSet = meshletForwardShadowSets[slot];
            boolean useFwdLayout = !meshletForwardPipelineLayout.equals(MemorySegment.NULL)
                    && bindPbr && fwdShadowSet != null && !fwdShadowSet.equals(MemorySegment.NULL);
            MemorySegment activeLayout = useFwdLayout ? meshletForwardPipelineLayout : meshletPipelineLayout;
            MemorySegment pSets = useFwdLayout
                    ? arena.allocateFrom(ValueLayout.JAVA_LONG, descriptorSet.address(), texSet.address(), pbrSet.address(), fwdShadowSet.address())
                    : (bindPbr
                    ? arena.allocateFrom(ValueLayout.JAVA_LONG, descriptorSet.address(), texSet.address(), pbrSet.address())
                    : (bindTex
                    ? arena.allocateFrom(ValueLayout.JAVA_LONG, descriptorSet.address(), texSet.address())
                    : arena.allocateFrom(ValueLayout.JAVA_LONG, descriptorSet.address())));
            VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 0, activeLayout.address(), 0,
                    useFwdLayout ? 4 : (bindPbr ? 3 : (bindTex ? 2 : 1)), pSets.address(), 0, 0L);
            meshletSetBoundFrame[slot] = VulkanContext.getInstance().getSubmittedFrameCounter();
            if (pushConstants164 != null && !pushConstants164.equals(MemorySegment.NULL)) {
                VulkanFastCmd.cmdPushConstants(cmdAddr, activeLayout.address(), MESHLET_STAGE_BITS, 0, 164, pushConstants164.address());
            }
        }
        dispatchMeshTasks(cmd, (meshletCount + 31) >>> 5, 1, 1);
    }

    private void destroyMeshletPipelineAndModules(MemorySegment vkAlloc) {
        if (!meshletShadowPipeline.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipeline(device, meshletShadowPipeline, vkAlloc);
            meshletShadowPipeline = MemorySegment.NULL;
        }
        if (!meshletGbufferPipeline.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipeline(device, meshletGbufferPipeline, vkAlloc);
            meshletGbufferPipeline = MemorySegment.NULL;
        }
        if (!meshletPipeline.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipeline(device, meshletPipeline, vkAlloc);
            meshletPipeline = MemorySegment.NULL;
        }
        if (!meshletShadowTaskModule.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyShaderModule(device, meshletShadowTaskModule, vkAlloc);
            meshletShadowTaskModule = MemorySegment.NULL;
        }
        if (!meshletShadowMeshModule.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyShaderModule(device, meshletShadowMeshModule, vkAlloc);
            meshletShadowMeshModule = MemorySegment.NULL;
        }
        if (!meshletShadowFragModule.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyShaderModule(device, meshletShadowFragModule, vkAlloc);
            meshletShadowFragModule = MemorySegment.NULL;
        }
        if (!meshletTaskModule.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyShaderModule(device, meshletTaskModule, vkAlloc);
            meshletTaskModule = MemorySegment.NULL;
        }
        if (!meshletMeshModule.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyShaderModule(device, meshletMeshModule, vkAlloc);
            meshletMeshModule = MemorySegment.NULL;
        }
        if (!meshletFragModule.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyShaderModule(device, meshletFragModule, vkAlloc);
            meshletFragModule = MemorySegment.NULL;
        }
        if (!meshletGbufFragModule.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyShaderModule(device, meshletGbufFragModule, vkAlloc);
            meshletGbufFragModule = MemorySegment.NULL;
        }
    }

    /**
     * Pre-baked per-chunk meshlet topology & packed 64B vertex / 4B primitive off-heap blob
     * built ONCE on chunk upload to eliminate per-frame CPU triangle/dedup loops on the Render Thread.
     */
    public static final class CachedChunkMeshlets implements AutoCloseable {
        public final Arena arena;
        public MemorySegment vertSeg;
        public final MemorySegment descSeg;
        public MemorySegment primSeg;
        volatile boolean geomReleased = false;
        public final int meshletCount;
        public final int vertCount;
        public final int primCount;
        public final boolean builtWith5ChPbr;
        private Arena geomArena;
        int gpuVertOffset = -1;
        int gpuPrimOffset = -1;
        int gpuArenaGen = -1;

        CachedChunkMeshlets(Arena descArena, Arena geomArena, MemorySegment descSeg, MemorySegment vertSeg, MemorySegment primSeg,
                            int meshletCount, int vertCount, int primCount, boolean builtWith5ChPbr) {
            this.arena = descArena;
            this.geomArena = geomArena;
            this.descSeg = descSeg;
            this.vertSeg = vertSeg;
            this.primSeg = primSeg;
            this.meshletCount = meshletCount;
            this.vertCount = vertCount;
            this.primCount = primCount;
            this.builtWith5ChPbr = builtWith5ChPbr;
        }

        void releaseCpuGeometryPayload() {
            if (geomReleased) return;
            geomReleased = true;
            this.vertSeg = MemorySegment.NULL;
            this.primSeg = MemorySegment.NULL;
            Arena g = this.geomArena;
            this.geomArena = null;
            if (g != null && g != arena) {
                try {
                    g.close();
                } catch (Throwable ignored) {
                }
            }
        }

        @Override
        public void close() {
            int vOff = this.gpuVertOffset;
            int pOff = this.gpuPrimOffset;
            int gen = this.gpuArenaGen;
            this.gpuVertOffset = -1;
            this.gpuPrimOffset = -1;
            this.gpuArenaGen = -1;
            if (vOff >= 0 && pOff >= 0) {
                VulkanGraphicsPipeline.getInstance().deferReleasePersistentMeshletSlots(gen, vOff, vertCount, pOff, primCount);
            }
            releaseCpuGeometryPayload();
            try {
                arena.close();
            } catch (Throwable ignored) {
            }
        }
    }

    public synchronized void destroy() {
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            destroyFramebuffers();
            destroyDepthResources(vkAlloc);
            destroyMeshletAll(vkAlloc);
            for (MemorySegment pipe : pipelineVariants.values()) {
                if (pipe != null && !pipe.equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroyPipeline(device, pipe, vkAlloc);
                }
            }
            pipelineVariants.clear();
            pipeline = MemorySegment.NULL;
            if (!vertModule.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyShaderModule(device, vertModule, vkAlloc);
                vertModule = MemorySegment.NULL;
            }
            if (!fragModule.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyShaderModule(device, fragModule, vkAlloc);
                fragModule = MemorySegment.NULL;
            }
            if (!pipelineLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipelineLayout(device, pipelineLayout, vkAlloc);
                pipelineLayout = MemorySegment.NULL;
            }
            if (!renderPass.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyRenderPass(device, renderPass, vkAlloc);
                renderPass = MemorySegment.NULL;
            }
            initialized = false;
        }
    }
}
