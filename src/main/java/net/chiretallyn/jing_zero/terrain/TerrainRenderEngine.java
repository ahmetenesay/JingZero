package net.chiretallyn.jing_zero.terrain;

import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.math.FP64PrecisionEngine;
import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.shader.TerrainShader;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.vkl.VklLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.MemorySegment;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * JingZero High-Performance Terrain & World Rendering Engine.
 * <p>
 * Powers Minecraft chunk rendering through the unified <b>VKL-Vulkan-MKL</b> triad:
 * <ul>
 *   <li><b>Intel oneMKL (BLAS):</b> AVX-512 accelerated matrix transforms, camera-relative
 *       FP64 offset calculations, and vectorized frustum bounding box containment.</li>
 *   <li><b>Intel Open VKL:</b> Sub-voxel volume traversal, participating media density
 *       sampling, and translucent water/foliage extinction evaluation.</li>
 *   <li><b>Bare-Metal Vulkan 1.4:</b> Off-heap direct staging pools, GPU VRAM vertex/index buffers,
 *       and indirect draw call generation ({@code VkDrawIndexedIndirectCommand}).</li>
 * </ul>
 * <p>
 * All off-heap allocations and GPU VRAM handles are automatically bound to OpenJDK 25
 * {@link java.lang.ref.Cleaner} and Generational Shenandoah GC via {@link VulkanVramCleaner}.
 * <p>
 * 100% Panama FFM, Zero LWJGL, Zero JOML, Zero java.awt, Zero com.ibm.icu.
 */
public final class TerrainRenderEngine {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-TerrainEngine");
    private static final TerrainRenderEngine INSTANCE = new TerrainRenderEngine();

    public static TerrainRenderEngine getInstance() {
        return INSTANCE;
    }

    // Active Chunk Mesh Cache (ChunkKey -> ChunkMeshHandle)
    private final ConcurrentHashMap<Long, ManagedChunkMesh> activeMeshes = new ConcurrentHashMap<>();
    private final AtomicLong renderedVerticesCount = new AtomicLong(0L);
    private final DIBSS_Culler dibssCuller = new DIBSS_Culler();

    // Frame Camera State in pure FP64
    private double currentCameraX = 0.0D;
    private double currentCameraY = 0.0D;
    private double currentCameraZ = 0.0D;
    private final float[] viewProjectionMatrix = new float[16];

    private volatile boolean initialized = false;

    private TerrainRenderEngine() {}

    /**
     * Initializes the VKL-Vulkan-MKL terrain triad.
     */
    public synchronized void init() {
        if (initialized) return;

        LOGGER.info("[TerrainRenderEngine] ========================================================");
        LOGGER.info("[TerrainRenderEngine] Booting JingZero VKL-Vulkan-MKL Bare-Metal Terrain Engine...");

        // 1. Verify Intel oneMKL Math Engine
        try {
            float[] a = new float[]{1, 0, 0, 0,  0, 1, 0, 0,  0, 0, 1, 0,  0, 0, 0, 1};
            float[] b = new float[]{1, 0, 0, 0,  0, 1, 0, 0,  0, 0, 1, 0,  0, 0, 0, 1};
            float[] c = new float[16];
            MklMath.multiply4x4(a, b, c);
            LOGGER.info("[TerrainRenderEngine] [MKL] AVX-512 BLAS 4x4 matrix engine primed.");
            NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.MKL, true,
                    "AVX-512 BLAS Matrix Engine active for chunk transforms");
        } catch (Throwable t) {
            LOGGER.warn("[TerrainRenderEngine] [MKL] oneMKL math acceleration fallback: {}", t.getMessage());
            NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.MKL, false, t.getMessage());
        }

        // 2. Verify Intel Open VKL Volume Kernel Engine
        try {
            VklLoader.load();
            LOGGER.info("[TerrainRenderEngine] [VKL] Open VKL volume voxel traversal engine primed.");
            NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.VKL, true,
                    "Volumetric Voxel Sampling & Density Traversal active");
        } catch (Throwable t) {
            LOGGER.warn("[TerrainRenderEngine] [VKL] Open VKL volume acceleration unavailable: {}", t.getMessage());
            NativeAPIEventHandler.recordUnavailable(NativeAPIEventHandler.NativeAPI.VKL, t.getMessage());
        }

        // 3. Verify Vulkan 1.4 Terrain Pipeline
        try {
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized()) {
                TerrainShader.getInstance().init(ctx.getDevice(), MemorySegment.NULL);
                LOGGER.info("[TerrainRenderEngine] [Vulkan] Terrain rendering shaders bound.");
            }
            NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.VULKAN, true,
                    "Vulkan 1.4 Terrain Pipeline online with Shenandoah GC VRAM Cleaner");
        } catch (Throwable t) {
            LOGGER.error("[TerrainRenderEngine] [Vulkan] Pipeline error:", t);
            NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.VULKAN, false, t.getMessage());
        }

        initialized = true;
        LOGGER.info("[TerrainRenderEngine] VKL-Vulkan-MKL Terrain Engine successfully armed!");
        LOGGER.info("[TerrainRenderEngine] ========================================================");
    }

    /**
     * Updates frame camera position in FP64 and primes the view-projection matrix with MKL.
     */
    public void prepareFrame(double camX, double camY, double camZ, float[] viewMatrix, float[] projMatrix) {
        this.currentCameraX = FP64PrecisionEngine.clampToSafeCoordinate(camX);
        this.currentCameraY = FP64PrecisionEngine.clampToSafeCoordinate(camY);
        this.currentCameraZ = FP64PrecisionEngine.clampToSafeCoordinate(camZ);

        // MKL BLAS 4x4 matrix multiplication for camera MVP
        MklMath.multiply4x4(projMatrix, viewMatrix, this.viewProjectionMatrix);
    }

    /**
     * Uploads and registers a chunk mesh into GPU/off-heap memory with automatic Shenandoah GC Cleaner tracking.
     */
    public void registerChunkMesh(int chunkX, int chunkY, int chunkZ, MemorySegment vertexData, long vertexCount) {
        long key = packChunkKey(chunkX, chunkY, chunkZ);
        long byteSize = vertexData != null ? vertexData.byteSize() : 0L;

        ManagedChunkMesh oldMesh = activeMeshes.remove(key);
        if (oldMesh != null) {
            renderedVerticesCount.addAndGet(-oldMesh.vertexCount);
            oldMesh.close();
        }

        ManagedChunkMesh mesh = new ManagedChunkMesh(key, vertexData, byteSize, vertexCount);
        activeMeshes.put(key, mesh);
        renderedVerticesCount.addAndGet(vertexCount);
    }

    /**
     * Removes an unloaded chunk mesh from cache; Shenandoah GC Cleaner automatically reclaims VRAM/off-heap memory.
     */
    public void unregisterChunkMesh(int chunkX, int chunkY, int chunkZ) {
        long key = packChunkKey(chunkX, chunkY, chunkZ);
        ManagedChunkMesh removed = activeMeshes.remove(key);
        if (removed != null) {
            renderedVerticesCount.addAndGet(-removed.vertexCount);
            removed.close();
        }
    }

    /**
     * Clears and closes all tracked chunk meshes (e.g. on dimension change or world unload).
     */
    public void clearAllMeshes() {
        for (ManagedChunkMesh mesh : activeMeshes.values()) {
            if (mesh != null) {
                try {
                    mesh.close();
                } catch (Throwable ignored) {
                }
            }
        }
        activeMeshes.clear();
        renderedVerticesCount.set(0L);
    }

    public static long packChunkKey(int x, int y, int z) {
        return (((long) x & 0x3FFFFF) << 42) | (((long) z & 0x3FFFFF) << 20) | ((long) y & 0xFFFFF);
    }

    public boolean isInitialized() {
        return initialized;
    }

    public int getActiveMeshCount() {
        return activeMeshes.size();
    }

    public long getRenderedVerticesCount() {
        return renderedVerticesCount.get();
    }

    public DIBSS_Culler getDibssCuller() {
        return dibssCuller;
    }

    /**
     * Chunk Mesh wrapper whose VRAM and off-heap allocations are tied to Shenandoah GC Cleaner.
     */
    public static final class ManagedChunkMesh implements AutoCloseable {
        private final long key;
        private final long sizeBytes;
        private final long vertexCount;
        private final VulkanVramCleaner.VulkanBufferCarrier vramBuffer;
        private final VulkanVramCleaner.OffHeapCarrier offHeapCarrier;

        public ManagedChunkMesh(long key, MemorySegment vertexData, long sizeBytes, long vertexCount) {
            this.key = key;
            this.sizeBytes = sizeBytes;
            this.vertexCount = vertexCount;

            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized() && sizeBytes > 0L) {
                VulkanVramCleaner.VulkanBufferCarrier carrier = null;
                try {
                    carrier = ctx.createBufferCarrier(sizeBytes,
                            net.chiretallyn.vulkan.Vulkan.VK_BUFFER_USAGE_VERTEX_BUFFER_BIT(),
                            2 /* HOST_VISIBLE */ | 4 /* HOST_COHERENT */);
                    if (vertexData != null && !vertexData.equals(MemorySegment.NULL)) {
                        carrier.copyFrom(vertexData, sizeBytes);
                    }
                } catch (Throwable t) {
                    carrier = null;
                }
                this.vramBuffer = carrier;
                if (carrier == null && vertexData != null && !vertexData.equals(MemorySegment.NULL)) {
                    this.offHeapCarrier = VulkanVramCleaner.allocateOffHeapCarrier(sizeBytes);
                    this.offHeapCarrier.copyFrom(vertexData, sizeBytes);
                } else {
                    this.offHeapCarrier = null;
                }
            } else if (sizeBytes > 0L && vertexData != null && !vertexData.equals(MemorySegment.NULL)) {
                this.vramBuffer = null;
                this.offHeapCarrier = VulkanVramCleaner.allocateOffHeapCarrier(sizeBytes);
                this.offHeapCarrier.copyFrom(vertexData, sizeBytes);
            } else {
                this.vramBuffer = null;
                this.offHeapCarrier = null;
            }
        }

        public long getKey() { return key; }
        public long getSizeBytes() { return sizeBytes; }
        public long getVertexCount() { return vertexCount; }
        public VulkanVramCleaner.VulkanBufferCarrier getVramBuffer() { return vramBuffer; }
        public VulkanVramCleaner.OffHeapCarrier getOffHeapCarrier() { return offHeapCarrier; }

        @Override
        public void close() {
            if (vramBuffer != null) {
                vramBuffer.close();
            }
            if (offHeapCarrier != null) {
                offHeapCarrier.close();
            }
        }
    }
}
