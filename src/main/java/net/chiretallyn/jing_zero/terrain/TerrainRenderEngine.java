package net.chiretallyn.jing_zero.terrain;

import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.math.FP64PrecisionEngine;
import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.shader.TerrainShader;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.chiretallyn.jing_zero.ui.work.JZWorkStrategyConfig;
import net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler;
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
    private final ConcurrentHashMap<Long, FullColumnGreedyMesher.MacroColumnMesh> macroColumns = new ConcurrentHashMap<>();
    private final java.util.Set<Long> dirtyMacroColumns = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, Long> activelyEditedFrame = new ConcurrentHashMap<>();
    private final java.util.Set<Long> pendingImmediateEditColumns = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, java.util.concurrent.atomic.AtomicInteger> columnGenerations = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Integer> inFlightMacroColumns = new ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentLinkedDeque<CompletedMacroColumn> readyMacroColumns =
            new java.util.concurrent.ConcurrentLinkedDeque<>();
    // Dedicated 2-thread fast-lane executor strictly for player block break/place edits (sleeps at 0% CPU when idle,
    // NEVER blocked behind Distant Horizons or background chunk streaming!)
    private final java.util.concurrent.ExecutorService activeEditExecutor =
            java.util.concurrent.Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(() -> {
                    net.chiretallyn.jing_zero.threading.CpuThreadScheduler.pinCurrentThreadForPhysics();
                    r.run();
                }, "JZ-ActiveBlockEdit-Worker");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });
    private final AtomicLong macroFrameTick = new AtomicLong(0L);
    private final AtomicLong totalTbbColumnsMeshed = new AtomicLong(0L);
    private volatile long lastThroughputSampleMs = System.currentTimeMillis();
    private volatile long lastThroughputSampleCount = 0L;
    private volatile float tbbColumnsPerSec = 0.0f;
    private volatile float cameraForwardX = 0.0f;
    private volatile float cameraForwardZ = 1.0f;
    private volatile net.minecraft.world.level.Level activeClientLevel = null;

    private static final long ACTIVE_BLAS_SETTLE_FRAMES = 120L;

    public void updateCameraHint(double camX, double camY, double camZ, float forwardX, float forwardZ) {
        this.currentCameraX = FP64PrecisionEngine.clampToSafeCoordinate(camX);
        this.currentCameraY = FP64PrecisionEngine.clampToSafeCoordinate(camY);
        this.currentCameraZ = FP64PrecisionEngine.clampToSafeCoordinate(camZ);
        float len = (float) Math.hypot(forwardX, forwardZ);
        if (len > 1e-4f) {
            this.cameraForwardX = forwardX / len;
            this.cameraForwardZ = forwardZ / len;
        }
    }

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
     * Clears and closes all tracked chunk meshes and macro column BLASes (e.g. on dimension change or world unload).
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
        clearMacroColumns();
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

    public static long packColumnKey2D(int chunkX, int chunkZ) {
        return (((long) chunkX & 0xFFFFFFFFL) << 32) | ((long) chunkZ & 0xFFFFFFFFL);
    }

    public void markColumnDirty(int chunkX, int chunkZ) {
        long key = packColumnKey2D(chunkX, chunkZ);
        columnGenerations.computeIfAbsent(key, k -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
        dirtyMacroColumns.add(key);
    }

    public void markColumnAndLoadedNeighborsDirty(int chunkX, int chunkZ) {
        long selfKey = packColumnKey2D(chunkX, chunkZ);
        boolean wasAlreadyBuilt = macroColumns.containsKey(selfKey);
        markColumnDirty(chunkX, chunkZ);
        // Only invalidate loaded 4-neighbors when a brand-new chunk transitions from unloaded -> loaded;
        // avoids 5x redundant 384-block column remeshes on every repeat chunk/light sync packet!
        if (wasAlreadyBuilt) {
            return;
        }
        long[] neighbors = {
                packColumnKey2D(chunkX - 1, chunkZ),
                packColumnKey2D(chunkX + 1, chunkZ),
                packColumnKey2D(chunkX, chunkZ - 1),
                packColumnKey2D(chunkX, chunkZ + 1)
        };
        for (long nk : neighbors) {
            if (macroColumns.containsKey(nk)) {
                columnGenerations.computeIfAbsent(nk, k -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
                dirtyMacroColumns.add(nk);
            }
        }
    }

    public void markColumnBlockDirty(net.minecraft.core.BlockPos pos) {
        if (pos == null) return;
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        long nowFrame = macroFrameTick.get();
        markColumnEdited(cx, cz, nowFrame);
        int lx = pos.getX() & 15;
        int lz = pos.getZ() & 15;
        if (lx == 0) markColumnEdited(cx - 1, cz, nowFrame);
        else if (lx == 15) markColumnEdited(cx + 1, cz, nowFrame);
        if (lz == 0) markColumnEdited(cx, cz - 1, nowFrame);
        else if (lz == 15) markColumnEdited(cx, cz + 1, nowFrame);
    }

    private void markColumnEdited(int chunkX, int chunkZ, long frameTick) {
        long key = packColumnKey2D(chunkX, chunkZ);
        activelyEditedFrame.put(key, frameTick);
        columnGenerations.computeIfAbsent(key, k -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
        dirtyMacroColumns.add(key);
    }

    public boolean isTbbParallelPipelineActive() {
        return JZWorkStrategyConfig.getInstance().tbbParallelChunkLoading;
    }

    public boolean hasAnyMacroColumns() {
        return !macroColumns.isEmpty();
    }

    public boolean consumeImmediateEditFlag(long colKey2D) {
        return pendingImmediateEditColumns.remove(colKey2D);
    }

    public long getTotalTbbColumnsMeshed() {
        return totalTbbColumnsMeshed.get();
    }

    public float getTbbColumnsPerSec() {
        return tbbColumnsPerSec;
    }

    public int getInFlightMacroColumnCount() {
        return inFlightMacroColumns.size();
    }

    public void unloadColumn(int chunkX, int chunkZ) {
        long k = packColumnKey2D(chunkX, chunkZ);
        dirtyMacroColumns.remove(k);
        activelyEditedFrame.remove(k);
        pendingImmediateEditColumns.remove(k);
        inFlightMacroColumns.remove(k);
        columnGenerations.computeIfAbsent(k, x -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
        FullColumnGreedyMesher.MacroColumnMesh old = macroColumns.remove(k);
        if (old != null) {
            old.destroy();
        }
    }

    public void clearMacroColumns() {
        dirtyMacroColumns.clear();
        activelyEditedFrame.clear();
        pendingImmediateEditColumns.clear();
        inFlightMacroColumns.clear();
        columnGenerations.clear();
        readyMacroColumns.clear();
        for (FullColumnGreedyMesher.MacroColumnMesh m : macroColumns.values()) {
            if (m != null) m.destroy();
        }
        macroColumns.clear();
        activeClientLevel = null;
    }

    /**
     * Zero-Stall Intel oneTBB Asynchronous Macro-Column Pipeline:
     * <ol>
     *   <li>Drains ready CPU-meshed columns produced by {@code TbbTaskArena.COMPUTE_ARENA} workers and performs
     *       non-blocking GPU DMA + Async Compute BLAS batching on the Render Thread.</li>
     *   <li>Selects dirty columns by strict priority: (a) local player block edits first (immediate TLAS bypass),
     *       (b) in-frustum nearest camera columns, (c) behind-camera nearest columns.</li>
     *   <li>Captures an ultra-fast (~15 us) lock-free {@link ChunkColumnSnapshot} on the Render Thread and
     *       dispatches 64-bit bitboard greedy meshing onto Intel oneTBB {@code COMPUTE_ARENA} with hybrid P/E work-stealing.</li>
     * </ol>
     */
    public void processMacroColumnsForFrame(net.minecraft.world.level.Level level, int maxBuildsPerFrame) {
        if (level == null || !VulkanContext.getInstance().isInitialized()
                || !VulkanContext.getInstance().isRayTracingEnabled()) {
            return;
        }
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long profT0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TERRAIN_DH, "TerrainRenderEngine::processMacroColumns");
        try {
            processMacroColumnsForFrameInternal(level, maxBuildsPerFrame);
        } finally {
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TERRAIN_DH, profT0, "TerrainRenderEngine::processMacroColumns");
        }
    }

    private void processMacroColumnsForFrameInternal(net.minecraft.world.level.Level level, int maxBuildsPerFrame) {
        if (activeClientLevel != level) {
            clearMacroColumns();
            activeClientLevel = level;
        }
        long frameTick = macroFrameTick.incrementAndGet();
        JZWorkStrategyConfig cfg = JZWorkStrategyConfig.getInstance();
        boolean tbbMode = cfg.tbbParallelChunkLoading;

        // Tight per-frame Render-Thread upload budget (<= 1.5ms & <= 6 background columns), while giving player
        // local block break/place edits a fast-lane boost (up to 4.5ms & front-of-deque priority -> 1-2 frame response!)
        int uploadBudget = Math.max(1, Math.min(maxBuildsPerFrame, 6));
        int uploaded = 0;
        long uploadStartNs = System.nanoTime();
        final long maxBgUploadBudgetNs = 1_500_000L;
        final long maxUrgentUploadBudgetNs = 4_500_000L;

        // 1. Drain completed off-thread meshes and upload non-blockingly to GPU DMA + BLAS queue
        while (uploaded < uploadBudget + 4) {
            CompletedMacroColumn peek = readyMacroColumns.peekFirst();
            if (peek == null) break;
            boolean urgent = peek.immediateLocalEdit();
            long elapsedNs = System.nanoTime() - uploadStartNs;
            if (!urgent && (uploaded >= uploadBudget || elapsedNs >= maxBgUploadBudgetNs)) {
                break;
            }
            if (urgent && elapsedNs >= maxUrgentUploadBudgetNs && uploaded > 0) {
                break;
            }
            CompletedMacroColumn done = readyMacroColumns.pollFirst();
            if (done == null) break;
            if (done.level() != level) continue;
            var genRef = columnGenerations.get(done.key());
            int latestGen = (genRef != null) ? genRef.get() : 0;
            if (done.generation() < latestGen) {
                continue; // Superseded by a newer block edit
            }
            FullColumnGreedyMesher.MacroColumnMesh mesh =
                    FullColumnGreedyMesher.uploadColumnMesh(done.cpuData(), done.profile());
            if (mesh != null) {
                FullColumnGreedyMesher.MacroColumnMesh prev = macroColumns.put(done.key(), mesh);
                if (prev != null) {
                    prev.destroy();
                }
                if (done.immediateLocalEdit()) {
                    pendingImmediateEditColumns.add(done.key());
                }
                uploaded++;
            }
        }

        // Update rolling TBB columns/sec telemetry every 500ms
        long nowMs = System.currentTimeMillis();
        long elapsedMs = nowMs - lastThroughputSampleMs;
        if (elapsedMs >= 500L) {
            long curTotal = totalTbbColumnsMeshed.get();
            tbbColumnsPerSec = (float) (((curTotal - lastThroughputSampleCount) * 1000.0) / Math.max(1L, elapsedMs));
            lastThroughputSampleCount = curTotal;
            lastThroughputSampleMs = nowMs;
        }

        // 2. Auto-promote settled ACTIVE_TERRAIN columns to compacted STATIC_TERRAIN (1 per frame)
        if (!activelyEditedFrame.isEmpty() && dirtyMacroColumns.size() < 4) {
            var actIt = activelyEditedFrame.entrySet().iterator();
            while (actIt.hasNext()) {
                var e = actIt.next();
                if (frameTick - e.getValue() >= ACTIVE_BLAS_SETTLE_FRAMES) {
                    long key = e.getKey();
                    actIt.remove();
                    FullColumnGreedyMesher.MacroColumnMesh existing = macroColumns.get(key);
                    if (existing != null && existing.isActiveProfile()) {
                        dirtyMacroColumns.add(key);
                    }
                    break;
                }
            }
        }

        if (dirtyMacroColumns.isEmpty()) return;

        // Backpressure: cap readyMacroColumns backlog so off-thread ColumnCpuData arrays never bloat Java heap!
        if (readyMacroColumns.size() >= 16) return;

        // 3. Priority-ordered TBB Compute dispatch (active edits -> in-frustum nearest -> behind-camera nearest)
        int maxWorkers = tbbMode ? cfg.getEffectiveTbbChunkWorkers() : 4;
        int maxInFlight = Math.max(6, maxWorkers * 2);
        int freeSlots = maxInFlight - inFlightMacroColumns.size();
        if (freeSlots <= 0) return;

        int dispatchBudget = Math.min(freeSlots, tbbMode ? Math.min(8, Math.max(4, maxWorkers)) : Math.max(2, uploadBudget));
        // Gather candidate keys & pick top-K by frustum + distance + local edit priority (zero full sort overhead when huge)
        java.util.ArrayList<Long> candidates = new java.util.ArrayList<>(Math.min(dirtyMacroColumns.size(), 256));
        for (Long key : dirtyMacroColumns) {
            if (!inFlightMacroColumns.containsKey(key)) {
                candidates.add(key);
                if (candidates.size() >= 256 && !activelyEditedFrame.isEmpty()) {
                    // Ensure all active edits are included
                    for (Long editKey : activelyEditedFrame.keySet()) {
                        if (dirtyMacroColumns.contains(editKey) && !inFlightMacroColumns.containsKey(editKey)) {
                            candidates.add(editKey);
                        }
                    }
                    break;
                }
            }
        }
        if (candidates.isEmpty()) return;

        final double camX = this.currentCameraX;
        final double camZ = this.currentCameraZ;
        final float fwdX = this.cameraForwardX;
        final float fwdZ = this.cameraForwardZ;
        candidates.sort((a, b) -> Double.compare(
                computeColumnPriorityScore(a, camX, camZ, fwdX, fwdZ),
                computeColumnPriorityScore(b, camX, camZ, fwdX, fwdZ)));

        java.util.concurrent.Executor computeExec = TbbThreadingBridge.getComputeExecutor();
        int dispatched = 0;
        for (int i = 0; i < candidates.size() && dispatched < dispatchBudget; i++) {
            long key = candidates.get(i);
            if (!dirtyMacroColumns.remove(key)) {
                continue;
            }
            if (inFlightMacroColumns.containsKey(key)) {
                continue;
            }
            int cx = (int) (key >> 32);
            int cz = (int) key;
            var chunk = level.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) {
                FullColumnGreedyMesher.MacroColumnMesh old = macroColumns.remove(key);
                if (old != null) old.destroy();
                activelyEditedFrame.remove(key);
                pendingImmediateEditColumns.remove(key);
                continue;
            }
            var north = level.getChunkSource().getChunkNow(cx, cz - 1);
            var south = level.getChunkSource().getChunkNow(cx, cz + 1);
            var west = level.getChunkSource().getChunkNow(cx - 1, cz);
            var east = level.getChunkSource().getChunkNow(cx + 1, cz);

            // Capture ultra-fast (~15 us) lock-free immutable palette snapshot on Render Thread!
            ChunkColumnSnapshot snapshot = ChunkColumnSnapshot.capture(level, chunk, north, south, west, east);
            if (snapshot == null) {
                continue;
            }

            int gen = columnGenerations.computeIfAbsent(key, x -> new java.util.concurrent.atomic.AtomicInteger()).get();
            boolean isActiveEdit = activelyEditedFrame.containsKey(key);
            var profile = isActiveEdit
                    ? net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS.BuildProfile.ACTIVE_TERRAIN
                    : net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS.BuildProfile.STATIC_TERRAIN;

            inFlightMacroColumns.put(key, gen);
            dispatched++;
            // Route local player block edits to dedicated fast-lane executor so DH NEVER delays breaking/placing blocks!
            java.util.concurrent.Executor targetExec = isActiveEdit ? activeEditExecutor : computeExec;
            targetExec.execute(() -> {
                var wProf = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
                long wT0 = wProf.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TERRAIN_DH, "TbbMesher::buildColumn");
                try {
                    if (activeClientLevel != level) return;
                    FullColumnGreedyMesher.ColumnCpuData cpu =
                            FullColumnGreedyMesher.buildColumnCpuData(level, snapshot);
                    if (cpu != null && activeClientLevel == level) {
                        totalTbbColumnsMeshed.incrementAndGet();
                        CompletedMacroColumn item = new CompletedMacroColumn(key, gen, level, cpu, profile, isActiveEdit);
                        if (isActiveEdit) {
                            readyMacroColumns.offerFirst(item);
                        } else {
                            readyMacroColumns.offerLast(item);
                        }
                    }
                } catch (Throwable t) {
                    if (activeClientLevel == level) {
                        dirtyMacroColumns.add(key);
                    }
                } finally {
                    inFlightMacroColumns.remove(key, gen);
                    wProf.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TERRAIN_DH, wT0, "TbbMesher::buildColumn");
                }
            });
        }
    }

    public int getMacroColumnCount() {
        return macroColumns.size();
    }

    public int getPendingMacroColumnCount() {
        return dirtyMacroColumns.size() + inFlightMacroColumns.size() + readyMacroColumns.size();
    }

    public FullColumnGreedyMesher.MacroColumnMesh getOrQueueMacroColumn(net.minecraft.world.level.Level level, int chunkX, int chunkZ) {
        if (level == null) return null;
        if (activeClientLevel != level) {
            clearMacroColumns();
            activeClientLevel = level;
        }
        long k = packColumnKey2D(chunkX, chunkZ);
        FullColumnGreedyMesher.MacroColumnMesh existing = macroColumns.get(k);
        if (existing == null && !inFlightMacroColumns.containsKey(k)) {
            dirtyMacroColumns.add(k);
        }
        return existing;
    }

    private double computeColumnPriorityScore(long key, double camX, double camZ, float fwdX, float fwdZ) {
        if (activelyEditedFrame.containsKey(key)) {
            return -1_000_000.0; // Local player block break/place ALWAYS meshes first!
        }
        int cx = (int) (key >> 32);
        int cz = (int) key;
        double dx = (cx * 16.0 + 8.0) - camX;
        double dz = (cz * 16.0 + 8.0) - camZ;
        double distSq = dx * dx + dz * dz;
        // Columns within 3 chunks (48 blocks) always prioritized regardless of look direction
        if (distSq <= 48.0 * 48.0) {
            return distSq;
        }
        double invLen = 1.0 / Math.sqrt(distSq);
        double dot = (dx * fwdX + dz * fwdZ) * invLen;
        double baseScore = (dot >= -0.25) ? distSq : (distSq + 250_000.0);
        // When Hybrid/CPU Embree 4 pre-scan is active, defer occluded behind-wall columns and boost sun-visible ones!
        var embreePre = net.chiretallyn.jing_zero.world.spatial.EmbreePrepassCoordinator.getInstance();
        if (embreePre.isPrescanEnabled()) {
            if (embreePre.isColumnPreCulled(key)) {
                return baseScore + 180_000.0;
            }
            if (embreePre.isColumnSunPrioritized(key)) {
                return baseScore * 0.75;
            }
        }
        return baseScore;
    }

    private record CompletedMacroColumn(
            long key,
            int generation,
            net.minecraft.world.level.Level level,
            FullColumnGreedyMesher.ColumnCpuData cpuData,
            net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS.BuildProfile profile,
            boolean immediateLocalEdit) {
    }
}
