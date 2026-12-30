package net.chiretallyn.jing_zero.vulkan.rt;

import net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.ui.work.JZWorkStrategyConfig;
import net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bare-Metal Vulkan 1.4 Open-World Two-Tier Top-Level Acceleration Structure (TLAS) Orchestrator.
 * <p>
 * <h3>Two-Tier Open-World Architecture:</h3>
 * <ul>
 *   <li><b>Tier 1 — Persistent Static Terrain Chunk Registry:</b> Keyed by packed {@code (chunkOrigin | layer)}.
 *       Avoids wiping and re-cloning thousands of {@code float[12]} chunk transforms every frame;
 *       automatically detects chunk load/unload, block-edit BLAS replacement, and async BLAS compaction via
 *       {@link VulkanBLAS#getGeneration()} &amp; frame-stamp pruning.</li>
 *   <li><b>Tier 2 — Dynamic Entity / Item / Viewmodel Region:</b> Refreshed every frame with moving transforms
 *       while keeping Tier 1 intact.</li>
 *   <li><b>Hardware TLAS Refit ({@code VK_BUILD_ACCELERATION_STRUCTURE_MODE_UPDATE_KHR}):</b> Built with
 *       {@code PREFER_FAST_TRACE | ALLOW_UPDATE_BIT_KHR}. Whenever static &amp; dynamic topology match the
 *       frame slot's last built state (only entity transforms moved!) and refit count is below the periodic
 *       quality refresh threshold, performs a fast in-place TLAS refit instead of full BVH rebuild!</li>
 *   <li><b>Zero Per-Frame Map/Unmap + Vector API/TBB Packing:</b> Persistently maps {@code gpuInstanceCarriers[slot]}
 *       and packs 64-byte {@code VkAccelerationStructureInstanceKHR} structs via
 *       {@link GpuDataVectorAccelerator#packTlasInstancesSoA}.</li>
 * </ul>
 */
public final class VulkanTLAS {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-TLAS");

    public static final int INSTANCE_FLAG_SOLID_OPAQUE   = 0x1 | 0x4; // TRIANGLE_FACING_CULL_DISABLE | FORCE_OPAQUE
    public static final int INSTANCE_FLAG_ALPHA_OR_TRANS = 0x1 | 0x8; // TRIANGLE_FACING_CULL_DISABLE | FORCE_NO_OPAQUE

    // PREFER_FAST_BUILD | ALLOW_UPDATE: TLAS is rebuilt/refitted every frame with dynamic entities;
    // FAST_BUILD slashes TLAS build time significantly while preserving fast top-level traversal!
    private static final int TLAS_BUILD_FLAGS =
            Vulkan.VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_BUILD_BIT_KHR()
                    | Vulkan.VK_BUILD_ACCELERATION_STRUCTURE_ALLOW_UPDATE_BIT_KHR();

    // Cached build size query watermark per slot (avoids redundant driver vkGetAccelerationStructureBuildSizesKHR every frame)
    private final int[] slotCachedSizeInstCap = new int[VulkanContext.MAX_FRAMES_IN_FLIGHT];
    private final long[] slotCachedTlasSize = new long[VulkanContext.MAX_FRAMES_IN_FLIGHT];
    private final long[] slotCachedBuildScratch = new long[VulkanContext.MAX_FRAMES_IN_FLIGHT];
    private final long[] slotCachedUpdateScratch = new long[VulkanContext.MAX_FRAMES_IN_FLIGHT];

    private static final float[] IDENTITY_3X4 = new float[]{
            1.0f, 0.0f, 0.0f, 0.0f,
            0.0f, 1.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 1.0f, 0.0f
    };

    /**
     * Per-instance TLAS entry binding a {@link VulkanBLAS} to a 3x4 affine world transform,
     * material record index, instance flags (FORCE_OPAQUE vs FORCE_NO_OPAQUE), and shader PBR flags.
     */
    public record TlasInstanceEntry(
            VulkanBLAS blas,
            float[] transform3x4,
            int customIndex,
            int mask,
            int sbtRecordOffset,
            int textureId,
            int instanceFlags,
            int pbrFlags,
            int entitySsboSlot
    ) {}

    private static final class StaticChunkSlot {
        VulkanBLAS blas;
        int blasGeneration;
        long blasDeviceAddress;
        float tx, ty, tz;
        final float[] transform3x4;
        int sbtRecordOffset;
        int textureId;
        int instanceFlags;
        int pbrFlags;
        long lastSeenFrame;
        TlasInstanceEntry cachedEntry;

        StaticChunkSlot(VulkanBLAS blas, float tx, float ty, float tz,
                        int sbtRecordOffset, int textureId, int instanceFlags, int pbrFlags, long frameId) {
            this.blas = blas;
            this.blasGeneration = blas.getGeneration();
            this.blasDeviceAddress = blas.getDeviceAddress();
            this.tx = tx;
            this.ty = ty;
            this.tz = tz;
            this.transform3x4 = new float[]{
                    1.0f, 0.0f, 0.0f, tx,
                    0.0f, 1.0f, 0.0f, ty,
                    0.0f, 0.0f, 1.0f, tz
            };
            this.sbtRecordOffset = sbtRecordOffset & 0x00FFFFFF;
            this.textureId = textureId;
            this.instanceFlags = instanceFlags & 0xFF;
            this.pbrFlags = pbrFlags;
            this.lastSeenFrame = frameId;
            rebuildCachedEntry();
        }

        void rebuildCachedEntry() {
            // Bit 0 (0x01) = Static Solid Opaque Terrain (rasterized in Hybrid Meshlet G-Buffer)
            // Bit 1 (0x02) = Translucent Water/Glass & Entities (foreground HWRT check in RayGen)
            // Bit 2 (0x04) = Pure Alpha-Cutout Terrain (leaves/grass/flowers/crops; alpha-tested in Meshlet G-Buffer,
            //                still hit by mask 0xFF shadow/GI/reflection rays!)
            final int cutoutBit = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT;
            final int transBit = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT;
            final int entityBit = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART;
            int tlasMask;
            if (instanceFlags == INSTANCE_FLAG_SOLID_OPAQUE) {
                tlasMask = 0x01;
            } else if ((pbrFlags & cutoutBit) != 0 && (pbrFlags & transBit) == 0 && (pbrFlags & entityBit) == 0) {
                tlasMask = 0x04;
            } else {
                tlasMask = 0x02;
            }
            this.cachedEntry = new TlasInstanceEntry(
                    blas, transform3x4, 0, tlasMask, sbtRecordOffset, textureId, instanceFlags, pbrFlags, -1);
        }
    }

    private final MemorySegment device;
    private MemorySegment accelerationStructure = MemorySegment.NULL;
    private long deviceAddress = 0L;
    private boolean built = false;

    // Tier 1: Persistent Static Terrain Chunks (keyed by packed origin + render layer)
    private final LinkedHashMap<Long, StaticChunkSlot> staticChunks = new LinkedHashMap<>(2048);
    // Coalesced Bulk Wave Staging Pool: accumulates newly built static chunks and commits them in ONE TLAS wave
    private final LinkedHashMap<Long, StaticChunkSlot> pendingStaticWave = new LinkedHashMap<>(256);
    private boolean pendingWaveHasImmediateEdit = false;
    private long pendingWaveFirstQueuedMs = 0L;
    private volatile long totalTlasWaveCommits = 0L;
    private volatile long totalCoalescedStaticChunks = 0L;
    private long staticTopologyVersion = 1L;
    private boolean staticListDirty = true;
    private final List<TlasInstanceEntry> cachedCombinedInstances = new ArrayList<>(2048);

    // Tier 2: Dynamic Entities, Items & Viewmodels (refreshed per frame)
    private final List<TlasInstanceEntry> dynamicInstances = new ArrayList<>(512);
    private long dynamicTopologyHash = 0L;

    // Reusable SoA packing buffers (zero per-frame allocation)
    private int soaCapacity = 2048;
    private float[] soaTransforms12 = new float[soaCapacity * 12];
    private int[] soaMasks = new int[soaCapacity];
    private int[] soaSbtOffsets = new int[soaCapacity];
    private int[] soaFlags = new int[soaCapacity];
    private long[] soaBlasAddrs = new long[soaCapacity];

    private static final int INSTANCE_SLOTS = VulkanContext.MAX_FRAMES_IN_FLIGHT;
    private final MemorySegment[] accelerationStructures = new MemorySegment[INSTANCE_SLOTS];
    private final long[] slotDeviceAddresses = new long[INSTANCE_SLOTS];
    private final VulkanVramCleaner.VulkanBufferCarrier[] gpuInstanceCarriers = new VulkanVramCleaner.VulkanBufferCarrier[INSTANCE_SLOTS];
    private final MemorySegment[] mappedInstanceCarriers = new MemorySegment[INSTANCE_SLOTS];
    private final long[] gpuInstanceCaps = new long[INSTANCE_SLOTS];
    private final long[] gpuInstanceRebarBytes = new long[INSTANCE_SLOTS];
    private final VulkanVramCleaner.VulkanBufferCarrier[] gpuTlasCarriers = new VulkanVramCleaner.VulkanBufferCarrier[INSTANCE_SLOTS];
    private final long[] gpuTlasCaps = new long[INSTANCE_SLOTS];
    private final VulkanVramCleaner.VulkanBufferCarrier[] gpuScratchCarriers = new VulkanVramCleaner.VulkanBufferCarrier[INSTANCE_SLOTS];
    private final long[] gpuScratchCaps = new long[INSTANCE_SLOTS];

    // Per-slot refit tracking state (open-world-safe periodic full rebuild + topology & live BLAS address invalidation)
    private final int[] slotBuiltInstanceCount = new int[INSTANCE_SLOTS];
    private final long[] slotBuiltStaticVersion = new long[INSTANCE_SLOTS];
    private final long[] slotBuiltDynamicTopologyHash = new long[INSTANCE_SLOTS];
    private final long[] slotBuiltBlasAddressHash = new long[INSTANCE_SLOTS];
    private final int[] slotRefitsSinceFullRebuild = new int[INSTANCE_SLOTS];

    private volatile long totalTlasRefits = 0L;
    private volatile long totalTlasRebuilds = 0L;

    public VulkanTLAS(MemorySegment device) {
        this.device = device;
        Arrays.fill(accelerationStructures, MemorySegment.NULL);
        Arrays.fill(mappedInstanceCarriers, MemorySegment.NULL);
        Arrays.fill(slotBuiltInstanceCount, -1);
    }

    // =========================================================================
    // Tier 1: Persistent Static Terrain Chunk API (Zero Per-Frame Alloc!)
    // =========================================================================

    public synchronized void beginStaticSync(long frameId) {
        // No-op marker; entries touched with frameId stay alive and untouched entries are pruned at endStaticSync
    }

    /**
     * Pure deterministic wave-flush decision helper (directly verifiable via JUnit 5 tests).
     */
    public static boolean shouldFlushStaticWave(
            int pendingCount,
            boolean hasImmediateEdit,
            long firstQueuedMs,
            long nowMs,
            boolean pipelineIdle,
            int waveMode,
            int chunkThreshold,
            int maxDelayMs) {
        if (pendingCount <= 0) {
            return false;
        }
        if (hasImmediateEdit || waveMode == JZWorkStrategyConfig.TLAS_WAVE_INSTANT) {
            return true;
        }
        if (pendingCount >= Math.max(1, chunkThreshold)) {
            return true;
        }
        if (pipelineIdle) {
            return true;
        }
        long elapsed = (firstQueuedMs > 0L) ? Math.max(0L, nowMs - firstQueuedMs) : 0L;
        return elapsed >= Math.max(0, maxDelayMs);
    }

    /**
     * Upserts or refreshes a persistent static chunk layer in Tier 1 without per-frame array allocation.
     * Delegates to {@link #touchStaticChunkInstance(long, VulkanBLAS, float, float, float, int, int, int, int, long, boolean)}
     * with {@code immediateLocalEdit = false}.
     */
    public synchronized void touchStaticChunkInstance(
            long staticKey,
            VulkanBLAS blas,
            float tx, float ty, float tz,
            int sbtRecordOffset,
            int textureId,
            int instanceFlags,
            int pbrFlags,
            long frameId) {
        touchStaticChunkInstance(staticKey, blas, tx, ty, tz, sbtRecordOffset, textureId, instanceFlags, pbrFlags, frameId, false);
    }

    /**
     * Upserts or stages a persistent static chunk layer in Tier 1.
     * <p>
     * When coalesced TLAS wave accumulation is enabled ({@link JZWorkStrategyConfig#tlasCommitWaveMode}),
     * newly streamed chunks accumulate inside {@link #pendingStaticWave} and flush into {@link #staticChunks}
     * in bulk waves so intermediate frames keep using fast hardware {@code MODE_UPDATE_KHR} TLAS refit.
     * Local player block edits ({@code immediateLocalEdit == true}) ALWAYS bypass wave delay and commit
     * immediately on the very next frame; destroyed old BLAS handles also swap immediately for VRAM safety.
     */
    public synchronized void touchStaticChunkInstance(
            long staticKey,
            VulkanBLAS blas,
            float tx, float ty, float tz,
            int sbtRecordOffset,
            int textureId,
            int instanceFlags,
            int pbrFlags,
            long frameId,
            boolean immediateLocalEdit) {
        if (blas == null || !blas.isBuilt() || blas.isDestroyed()) return;
        int gen = blas.getGeneration();
        long addr = blas.getDeviceAddress();
        JZWorkStrategyConfig cfg = JZWorkStrategyConfig.getInstance();
        boolean waveAccumulate = !immediateLocalEdit
                && cfg.tlasCommitWaveMode != JZWorkStrategyConfig.TLAS_WAVE_INSTANT;

        StaticChunkSlot existing = staticChunks.get(staticKey);
        if (existing != null) {
            existing.lastSeenFrame = frameId;
            boolean changed = (existing.blas != blas)
                    || (existing.blasGeneration != gen)
                    || (existing.blasDeviceAddress != addr)
                    || (existing.tx != tx || existing.ty != ty || existing.tz != tz)
                    || (existing.sbtRecordOffset != (sbtRecordOffset & 0x00FFFFFF))
                    || (existing.textureId != textureId)
                    || (existing.instanceFlags != (instanceFlags & 0xFF))
                    || (existing.pbrFlags != pbrFlags);
            if (!changed) {
                pendingStaticWave.remove(staticKey);
                return;
            }
            // Safety invariant: never leave a destroyed BLAS in active staticChunks!
            boolean mustApplyNow = immediateLocalEdit || !waveAccumulate
                    || existing.blas == null || existing.blas.isDestroyed() || !existing.blas.isBuilt();
            if (mustApplyNow) {
                pendingStaticWave.remove(staticKey);
                existing.blas = blas;
                existing.blasGeneration = gen;
                existing.blasDeviceAddress = addr;
                existing.tx = tx;
                existing.ty = ty;
                existing.tz = tz;
                existing.transform3x4[3] = tx;
                existing.transform3x4[7] = ty;
                existing.transform3x4[11] = tz;
                existing.sbtRecordOffset = sbtRecordOffset & 0x00FFFFFF;
                existing.textureId = textureId;
                existing.instanceFlags = instanceFlags & 0xFF;
                existing.pbrFlags = pbrFlags;
                existing.rebuildCachedEntry();
                staticTopologyVersion++;
                staticListDirty = true;
            } else {
                stagePendingStaticSlot(staticKey, new StaticChunkSlot(
                        blas, tx, ty, tz, sbtRecordOffset, textureId, instanceFlags, pbrFlags, frameId), false);
            }
            return;
        }

        // Brand-new chunk: commit immediately if local edit, Instant mode, or world is currently empty
        if (!waveAccumulate || staticChunks.isEmpty()) {
            pendingStaticWave.remove(staticKey);
            staticChunks.put(staticKey, new StaticChunkSlot(
                    blas, tx, ty, tz, sbtRecordOffset, textureId, instanceFlags, pbrFlags, frameId));
            staticTopologyVersion++;
            staticListDirty = true;
            return;
        }

        stagePendingStaticSlot(staticKey, new StaticChunkSlot(
                blas, tx, ty, tz, sbtRecordOffset, textureId, instanceFlags, pbrFlags, frameId), false);
    }

    private void stagePendingStaticSlot(long staticKey, StaticChunkSlot slot, boolean immediateEdit) {
        if (pendingStaticWave.isEmpty()) {
            pendingWaveFirstQueuedMs = System.currentTimeMillis();
        }
        pendingStaticWave.put(staticKey, slot);
        if (immediateEdit) {
            pendingWaveHasImmediateEdit = true;
        }
    }

    /**
     * Prunes unloaded chunks and flushes accumulated static chunk waves when threshold/timeout/idle triggers.
     */
    public synchronized int endStaticSync(long frameId) {
        return endStaticSync(frameId, false);
    }

    /**
     * Prunes unloaded chunks from active + staging pools and commits the accumulated bulk TLAS wave
     * if any trigger fires (chunk count threshold, max delay timeout, pipeline idle, or immediate local edit).
     */
    public synchronized int endStaticSync(long frameId, boolean chunkPipelineIdle) {
        int removed = 0;
        Iterator<Map.Entry<Long, StaticChunkSlot>> it = staticChunks.entrySet().iterator();
        while (it.hasNext()) {
            StaticChunkSlot slot = it.next().getValue();
            if (slot.lastSeenFrame != frameId || slot.blas.isDestroyed() || !slot.blas.isBuilt()) {
                it.remove();
                removed++;
            }
        }
        if (!pendingStaticWave.isEmpty()) {
            Iterator<Map.Entry<Long, StaticChunkSlot>> pit = pendingStaticWave.entrySet().iterator();
            while (pit.hasNext()) {
                StaticChunkSlot pSlot = pit.next().getValue();
                if (pSlot.lastSeenFrame != frameId || pSlot.blas.isDestroyed() || !pSlot.blas.isBuilt()) {
                    pit.remove();
                }
            }
            if (pendingStaticWave.isEmpty()) {
                pendingWaveFirstQueuedMs = 0L;
                pendingWaveHasImmediateEdit = false;
            }
        }

        boolean topologyChanged = (removed > 0);
        if (!pendingStaticWave.isEmpty()) {
            JZWorkStrategyConfig cfg = JZWorkStrategyConfig.getInstance();
            long nowMs = System.currentTimeMillis();
            boolean shouldFlush = shouldFlushStaticWave(
                    pendingStaticWave.size(),
                    pendingWaveHasImmediateEdit,
                    pendingWaveFirstQueuedMs,
                    nowMs,
                    chunkPipelineIdle,
                    cfg.tlasCommitWaveMode,
                    cfg.getEffectiveTlasWaveChunkThreshold(),
                    cfg.getEffectiveTlasWaveMaxDelayMs()
            );
            if (shouldFlush) {
                int flushed = pendingStaticWave.size();
                staticChunks.putAll(pendingStaticWave);
                pendingStaticWave.clear();
                pendingWaveFirstQueuedMs = 0L;
                pendingWaveHasImmediateEdit = false;
                totalTlasWaveCommits++;
                totalCoalescedStaticChunks += flushed;
                topologyChanged = true;
            }
        }

        if (topologyChanged) {
            staticTopologyVersion++;
            staticListDirty = true;
        }
        return removed;
    }

    public synchronized int getPendingStaticWaveCount() {
        return pendingStaticWave.size();
    }

    public long getTotalTlasWaveCommits() {
        return totalTlasWaveCommits;
    }

    public long getTotalCoalescedStaticChunks() {
        return totalCoalescedStaticChunks;
    }

    public synchronized int getStaticInstanceCount() {
        return staticChunks.size();
    }

    public synchronized int getDynamicInstanceCount() {
        return dynamicInstances.size();
    }

    public synchronized long getStaticTopologyVersion() {
        return staticTopologyVersion;
    }

    /**
     * Called by {@link VulkanBlasBatchManager} whenever an async BLAS compaction swaps a static BLAS
     * handle/deviceAddress during {@code endFrame}, invalidating TLAS in-place refit so the very next
     * TLAS build runs a full {@code MODE_BUILD_KHR} instead of an illegal {@code MODE_UPDATE_KHR}.
     */
    public synchronized void notifyBlasCompacted() {
        staticTopologyVersion++;
        Arrays.fill(slotBuiltInstanceCount, -1);
    }

    // =========================================================================
    // Tier 2: Dynamic Entity / General Instance API (100% Backwards-Compatible)
    // =========================================================================

    public synchronized void addInstance(VulkanBLAS blas) {
        if (blas != null && blas.isBuilt()) {
            int idx = getInstanceCount();
            addInstance(blas, IDENTITY_3X4, idx, 0xFF, 0, 0, INSTANCE_FLAG_SOLID_OPAQUE, 0, -1);
        }
    }

    public synchronized void addInstance(VulkanBLAS blas, float[] transform3x4, int customIndex, int mask, int sbtRecordOffset) {
        addInstance(blas, transform3x4, customIndex, mask, sbtRecordOffset, 0, INSTANCE_FLAG_SOLID_OPAQUE, 0, -1);
    }

    public synchronized void addInstance(VulkanBLAS blas, float[] transform3x4, int customIndex, int mask, int sbtRecordOffset, int textureId) {
        addInstance(blas, transform3x4, customIndex, mask, sbtRecordOffset, textureId, INSTANCE_FLAG_SOLID_OPAQUE, 0, -1);
    }

    public synchronized void addInstance(VulkanBLAS blas, float[] transform3x4, int customIndex, int mask,
                                         int sbtRecordOffset, int textureId, int instanceFlags, int pbrFlags) {
        addInstance(blas, transform3x4, customIndex, mask, sbtRecordOffset, textureId, instanceFlags, pbrFlags, -1);
    }

    public synchronized void addInstance(VulkanBLAS blas, float[] transform3x4, int customIndex, int mask,
                                         int sbtRecordOffset, int textureId, int instanceFlags, int pbrFlags,
                                         int entitySsboSlot) {
        if (blas != null && blas.isBuilt()) {
            float[] mat = (transform3x4 != null && transform3x4.length >= 12) ? transform3x4.clone() : IDENTITY_3X4;
            dynamicInstances.add(new TlasInstanceEntry(
                    blas, mat, customIndex & 0x00FFFFFF, mask & 0xFF, sbtRecordOffset & 0x00FFFFFF,
                    textureId, instanceFlags & 0xFF, pbrFlags, entitySsboSlot));
            // Mix BLAS address + flags + sbtOffset (NOT transform!) so moving entities keep identical topology hash -> enables TLAS REFIT!
            long h = blas.getDeviceAddress() ^ ((long) blas.getGeneration() << 48)
                    ^ ((long) (sbtRecordOffset & 0xFFFFFF) << 24) ^ (instanceFlags & 0xFF);
            dynamicTopologyHash = dynamicTopologyHash * 6364136223846793005L + h + 1442695040888963407L;
            staticListDirty = true;
        }
    }

    /**
     * Clears ONLY Tier 2 dynamic instances (entities/items/viewmodels), keeping Tier 1 persistent chunks resident!
     */
    public synchronized void clearDynamicInstances() {
        if (!dynamicInstances.isEmpty()) {
            dynamicInstances.clear();
            staticListDirty = true;
        }
        dynamicTopologyHash = 0L;
    }

    /**
     * Clears BOTH static and dynamic tiers (e.g. world unload / full reset / unit tests).
     */
    public synchronized void clearInstances() {
        if (!staticChunks.isEmpty()) {
            staticChunks.clear();
            staticTopologyVersion++;
        }
        pendingStaticWave.clear();
        pendingWaveFirstQueuedMs = 0L;
        pendingWaveHasImmediateEdit = false;
        dynamicInstances.clear();
        dynamicTopologyHash = 0L;
        cachedCombinedInstances.clear();
        staticListDirty = true;
    }

    public synchronized int getInstanceCount() {
        return staticChunks.size() + dynamicInstances.size();
    }

    /**
     * Returns the unified ordered instance list {@code [Tier 1 Static Chunks..., Tier 2 Dynamic Entities...]}
     * whose indices align 1:1 with {@code gl_InstanceCustomIndexEXT} and {@code ShaderSystem.updateInstanceSsbo}.
     */
    public synchronized List<TlasInstanceEntry> getBoundInstances() {
        rebuildCombinedListIfDirty();
        return List.copyOf(cachedCombinedInstances);
    }

    private void rebuildCombinedListIfDirty() {
        if (!staticListDirty) return;
        cachedCombinedInstances.clear();
        for (StaticChunkSlot slot : staticChunks.values()) {
            cachedCombinedInstances.add(slot.cachedEntry);
        }
        cachedCombinedInstances.addAll(dynamicInstances);
        staticListDirty = false;
    }

    private void ensureSoaCapacity(int needed) {
        if (needed <= soaCapacity) return;
        int newCap = Math.max(needed, soaCapacity * 2);
        soaTransforms12 = new float[newCap * 12];
        soaMasks = new int[newCap];
        soaSbtOffsets = new int[newCap];
        soaFlags = new int[newCap];
        soaBlasAddrs = new long[newCap];
        soaCapacity = newCap;
    }

    /**
     * Pure-Java decision logic determining whether this frame slot can execute a fast hardware
     * {@code VK_BUILD_ACCELERATION_STRUCTURE_MODE_UPDATE_KHR} refit instead of a full BVH rebuild.
     */
    public boolean shouldUseRefit(int slot, int instanceCount, long staticVersion, long dynHash, int maxRefits) {
        if (instanceCount <= 0) return false;
        if (slot < 0 || slot >= INSTANCE_SLOTS) return false;
        if (slotBuiltInstanceCount[slot] != instanceCount) return false;
        if (slotBuiltStaticVersion[slot] != staticVersion) return false;
        if (slotBuiltDynamicTopologyHash[slot] != dynHash) return false;
        return slotRefitsSinceFullRebuild[slot] < Math.max(1, maxRefits);
    }

    public long getTotalTlasRefits() { return totalTlasRefits; }
    public long getTotalTlasRebuilds() { return totalTlasRebuilds; }

    /**
     * Offline/headless TLAS build entrypoint (used when Vulkan RT is inactive or in unit verification tests).
     */
    public synchronized void build() {
        if (built) return;
        VulkanContext ctx = VulkanContext.getInstance();
        if (ctx.isInitialized() && ctx.isRayTracingEnabled()) {
            return;
        }
        rebuildCombinedListIfDirty();
        try (Arena arena = TbbArena.ofConfined()) {
            int instanceCount = Math.max(1, cachedCombinedInstances.size());
            long instanceBytes = (long) instanceCount * 64L;
            MemorySegment instancesMem = arena.allocate(instanceBytes, 16L);
            if (!cachedCombinedInstances.isEmpty()) {
                packCombinedIntoSoa(cachedCombinedInstances.size());
                GpuDataVectorAccelerator.packTlasInstancesSoA(
                        soaTransforms12, soaMasks, soaSbtOffsets, soaFlags, soaBlasAddrs,
                        instancesMem, cachedCombinedInstances.size());
            }
            this.deviceAddress = 0x30000000L;
            this.built = true;
        } catch (Throwable t) {
            LOGGER.error("[TLAS] Failed building offline TLAS:", t);
        }
    }

    private long packCombinedIntoSoa(int count) {
        ensureSoaCapacity(count);
        long addrHash = 0x9E3779B97F4A7C15L;
        for (int i = 0; i < count; i++) {
            TlasInstanceEntry e = cachedCombinedInstances.get(i);
            System.arraycopy(e.transform3x4(), 0, soaTransforms12, i * 12, 12);
            soaMasks[i] = e.mask();
            soaSbtOffsets[i] = e.sbtRecordOffset();
            soaFlags[i] = e.instanceFlags();
            long blasAddr = e.blas().getDeviceAddress();
            soaBlasAddrs[i] = blasAddr;
            addrHash = (addrHash * 6364136223846793005L) ^ blasAddr ^ ((long) i << 32);
        }
        return addrHash;
    }

    /**
     * Records a real hardware TLAS build or fast in-place REFIT directly onto the frame command buffer
     * with ZERO CPU stall, ZERO per-frame {@code mapMemory/unmapMemory}, and Vector API + TBB instance packing!
     */
    public synchronized boolean buildOnCommandBuffer(MemorySegment cmd, Arena arena) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
            return false;
        }

        rebuildCombinedListIfDirty();
        int instanceCount = cachedCombinedInstances.size();
        long instanceBytes = Math.max(64L, (long) instanceCount * 64L);
        int slot = Math.floorMod(ctx.getCurrentFrame(), INSTANCE_SLOTS);

        // 1. Ensure persistently mapped host-coherent/ReBAR instance buffer slot
        if (gpuInstanceCarriers[slot] == null || gpuInstanceCaps[slot] < instanceBytes) {
            releaseInstanceSlot(ctx.getDmaEngine(), slot);
            long newCap = Math.max(instanceBytes, 4096L * 64L);
            var alloc = ctx.allocateStreamingBuffer(
                    newCap,
                    0x00080000 | 0x00020000 | 0x20 /* AS_BUILD_INPUT_READ_ONLY | DEVICE_ADDR | STORAGE */
            );
            gpuInstanceCarriers[slot] = alloc.carrier();
            gpuInstanceCaps[slot] = newCap;
            gpuInstanceRebarBytes[slot] = alloc.reservedRebarBytes();

            mappedInstanceCarriers[slot] = gpuInstanceCarriers[slot].mapPersistent(device, newCap, arena);
            ctx.registerBdaRange(ctx.getBufferDeviceAddress(gpuInstanceCarriers[slot].buffer()), newCap, "TLAS_INST[" + slot + "]");
        }

        // 2. Pack all 64-byte VkAccelerationStructureInstanceKHR structs via Vector API + TBB (zero map/unmap!)
        long currentBlasAddrHash = 0L;
        if (instanceCount > 0) {
            currentBlasAddrHash = packCombinedIntoSoa(instanceCount);
            GpuDataVectorAccelerator.packTlasInstancesSoA(
                    soaTransforms12, soaMasks, soaSbtOffsets, soaFlags, soaBlasAddrs,
                    mappedInstanceCarriers[slot], instanceCount);
        }

        MemorySegment instancesData = VkAccelerationStructureGeometryInstancesDataKHR.allocate(arena);
        VkAccelerationStructureGeometryInstancesDataKHR.sType(instancesData, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_INSTANCES_DATA_KHR());
        VkAccelerationStructureGeometryInstancesDataKHR.pNext(instancesData, MemorySegment.NULL);
        VkAccelerationStructureGeometryInstancesDataKHR.arrayOfPointers(instancesData, 0);
        VkDeviceOrHostAddressConstKHR.deviceAddress(VkAccelerationStructureGeometryInstancesDataKHR.data(instancesData),
                ctx.getBufferDeviceAddress(gpuInstanceCarriers[slot].buffer()));

        MemorySegment geometry = VkAccelerationStructureGeometryKHR.allocate(arena);
        VkAccelerationStructureGeometryKHR.sType(geometry, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_KHR());
        VkAccelerationStructureGeometryKHR.pNext(geometry, MemorySegment.NULL);
        VkAccelerationStructureGeometryKHR.geometryType(geometry, 2 /* INSTANCES */);
        VkAccelerationStructureGeometryKHR.flags(geometry, 1);
        VkAccelerationStructureGeometryDataKHR.instances(VkAccelerationStructureGeometryKHR.geometry(geometry), instancesData);

        VulkanBatchCallScheduler scheduler = VulkanBatchCallScheduler.getInstance();
        boolean canRefit = !accelerationStructures[slot].equals(MemorySegment.NULL)
                && slotBuiltBlasAddressHash[slot] == currentBlasAddrHash
                && shouldUseRefit(slot, instanceCount, staticTopologyVersion, dynamicTopologyHash,
                        scheduler.getTlasMaxRefitsBeforeRebuild());

        MemorySegment buildInfo = VkAccelerationStructureBuildGeometryInfoKHR.allocate(arena);
        VkAccelerationStructureBuildGeometryInfoKHR.sType(buildInfo, 1000150000);
        VkAccelerationStructureBuildGeometryInfoKHR.pNext(buildInfo, MemorySegment.NULL);
        VkAccelerationStructureBuildGeometryInfoKHR.type(buildInfo, 0 /* TOP_LEVEL */);
        VkAccelerationStructureBuildGeometryInfoKHR.flags(buildInfo, TLAS_BUILD_FLAGS);
        VkAccelerationStructureBuildGeometryInfoKHR.mode(buildInfo, canRefit ? 1 /* UPDATE */ : 0 /* BUILD */);
        VkAccelerationStructureBuildGeometryInfoKHR.srcAccelerationStructure(buildInfo,
                canRefit ? accelerationStructures[slot] : MemorySegment.NULL);
        VkAccelerationStructureBuildGeometryInfoKHR.dstAccelerationStructure(buildInfo, MemorySegment.NULL);
        VkAccelerationStructureBuildGeometryInfoKHR.geometryCount(buildInfo, 1);
        VkAccelerationStructureBuildGeometryInfoKHR.pGeometries(buildInfo, geometry);

        long tlasSize;
        long buildScratchSize;
        long updateScratchSize;
        if (instanceCount <= slotCachedSizeInstCap[slot] && slotCachedTlasSize[slot] > 0L) {
            tlasSize = slotCachedTlasSize[slot];
            buildScratchSize = slotCachedBuildScratch[slot];
            updateScratchSize = slotCachedUpdateScratch[slot];
        } else {
            int queryCap = Math.max(instanceCount, Math.max(512, (instanceCount * 5) / 4));
            MemorySegment pMaxInst = arena.allocateFrom(ValueLayout.JAVA_INT, queryCap);
            MemorySegment sizeInfo = VkAccelerationStructureBuildSizesInfoKHR.allocate(arena);
            VkAccelerationStructureBuildSizesInfoKHR.sType(sizeInfo, 1000150020);
            VkAccelerationStructureBuildSizesInfoKHR.pNext(sizeInfo, MemorySegment.NULL);
            VulkanFastCmd.getAccelerationStructureBuildSizesKHR(
                    device.address(), 1 /* DEVICE */, buildInfo.address(), pMaxInst.address(), sizeInfo.address());

            tlasSize = VkAccelerationStructureBuildSizesInfoKHR.accelerationStructureSize(sizeInfo);
            buildScratchSize = Math.max(256L, VkAccelerationStructureBuildSizesInfoKHR.buildScratchSize(sizeInfo));
            updateScratchSize = Math.max(256L, VkAccelerationStructureBuildSizesInfoKHR.updateScratchSize(sizeInfo));
            slotCachedSizeInstCap[slot] = queryCap;
            slotCachedTlasSize[slot] = tlasSize;
            slotCachedBuildScratch[slot] = buildScratchSize;
            slotCachedUpdateScratch[slot] = updateScratchSize;
        }
        long scratchSize = canRefit ? updateScratchSize : buildScratchSize;

        // If TLAS buffer needs creation or growth, force a full BUILD (cannot UPDATE a brand-new AS)
        if (gpuTlasCarriers[slot] == null || gpuTlasCaps[slot] < tlasSize || accelerationStructures[slot].equals(MemorySegment.NULL)) {
            canRefit = false;
            VkAccelerationStructureBuildGeometryInfoKHR.mode(buildInfo, 0 /* BUILD */);
            VkAccelerationStructureBuildGeometryInfoKHR.srcAccelerationStructure(buildInfo, MemorySegment.NULL);
            scratchSize = buildScratchSize;

            if (!accelerationStructures[slot].equals(MemorySegment.NULL)) {
                MemorySegment oldAs = accelerationStructures[slot];
                MemorySegment pfnDestroy = ctx.getDeviceProc("vkDestroyAccelerationStructureKHR");
                if (!pfnDestroy.equals(MemorySegment.NULL)) {
                    ctx.deferCleanup(() -> PFN_vkDestroyAccelerationStructureKHR.invoke(pfnDestroy, device, oldAs, MemorySegment.NULL));
                }
            }
            if (gpuTlasCarriers[slot] != null) {
                var oldTlasBuf = gpuTlasCarriers[slot];
                ctx.deferCleanup(oldTlasBuf::close);
            }
            gpuTlasCaps[slot] = Math.max(tlasSize, 1024L * 1024L);
            gpuTlasCarriers[slot] = ctx.allocateBuffer(gpuTlasCaps[slot], 0x00100000 | 0x00020000, 1);

            MemorySegment asCreate = VkAccelerationStructureCreateInfoKHR.allocate(arena);
            VkAccelerationStructureCreateInfoKHR.sType(asCreate, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_CREATE_INFO_KHR());
            VkAccelerationStructureCreateInfoKHR.pNext(asCreate, MemorySegment.NULL);
            VkAccelerationStructureCreateInfoKHR.createFlags(asCreate, 0);
            VkAccelerationStructureCreateInfoKHR.buffer(asCreate, gpuTlasCarriers[slot].buffer());
            VkAccelerationStructureCreateInfoKHR.offset(asCreate, 0L);
            VkAccelerationStructureCreateInfoKHR.size(asCreate, gpuTlasCaps[slot]);
            VkAccelerationStructureCreateInfoKHR.type(asCreate, 0 /* TOP_LEVEL */);
            VkAccelerationStructureCreateInfoKHR.deviceAddress(asCreate, 0L);

            MemorySegment pAs = arena.allocate(Vulkan.C_POINTER);
            int asRes = PFN_vkCreateAccelerationStructureKHR.invoke(
                    ctx.getDeviceProc("vkCreateAccelerationStructureKHR"),
                    device, asCreate, MemorySegment.NULL, pAs);
            if (asRes != Vulkan.VK_SUCCESS()) {
                LOGGER.error("[TLAS] vkCreateAccelerationStructureKHR failed with VkResult={}", asRes);
                return false;
            }
            accelerationStructures[slot] = MemorySegment.ofAddress(pAs.get(ValueLayout.JAVA_LONG, 0));
            this.accelerationStructure = accelerationStructures[slot];

            MemorySegment addrInfo = VkAccelerationStructureDeviceAddressInfoKHR.allocate(arena);
            VkAccelerationStructureDeviceAddressInfoKHR.sType(addrInfo, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_DEVICE_ADDRESS_INFO_KHR());
            VkAccelerationStructureDeviceAddressInfoKHR.pNext(addrInfo, MemorySegment.NULL);
            VkAccelerationStructureDeviceAddressInfoKHR.accelerationStructure(addrInfo, accelerationStructures[slot]);
            slotDeviceAddresses[slot] = VulkanFastCmd.getAccelerationStructureDeviceAddressKHR(
                    device.address(), addrInfo.address());
            this.deviceAddress = slotDeviceAddresses[slot];
            ctx.registerBdaRange(slotDeviceAddresses[slot], gpuTlasCaps[slot], "TLAS_AS[" + slot + "]");
        }

        long requiredScratch = scratchSize + 256L;
        if (gpuScratchCarriers[slot] == null || gpuScratchCaps[slot] < requiredScratch) {
            if (gpuScratchCarriers[slot] != null) {
                var oldScratch = gpuScratchCarriers[slot];
                ctx.deferCleanup(oldScratch::close);
            }
            gpuScratchCaps[slot] = Math.max(requiredScratch, 1024L * 1024L);
            gpuScratchCarriers[slot] = ctx.allocateBuffer(gpuScratchCaps[slot], 0x20 | 0x00020000, 1);
            ctx.registerBdaRange(ctx.getBufferDeviceAddress(gpuScratchCarriers[slot].buffer()), gpuScratchCaps[slot], "TLAS_SCRATCH[" + slot + "]");
        }

        long alignedScratchAddr = (ctx.getBufferDeviceAddress(gpuScratchCarriers[slot].buffer()) + 255L) & ~255L;
        VkAccelerationStructureBuildGeometryInfoKHR.dstAccelerationStructure(buildInfo, accelerationStructures[slot]);
        VkDeviceOrHostAddressKHR.deviceAddress(VkAccelerationStructureBuildGeometryInfoKHR.scratchData(buildInfo),
                alignedScratchAddr);

        MemorySegment rangeInfo = VkAccelerationStructureBuildRangeInfoKHR.allocate(arena);
        VkAccelerationStructureBuildRangeInfoKHR.primitiveCount(rangeInfo, instanceCount);
        VkAccelerationStructureBuildRangeInfoKHR.primitiveOffset(rangeInfo, 0);
        VkAccelerationStructureBuildRangeInfoKHR.firstVertex(rangeInfo, 0);
        VkAccelerationStructureBuildRangeInfoKHR.transformOffset(rangeInfo, 0);
        MemorySegment ppRanges = arena.allocateFrom(ValueLayout.JAVA_LONG, rangeInfo.address());

        VulkanFastCmd.cmdBuildAccelerationStructuresKHR(
                cmd.address(), 1, buildInfo.address(), ppRanges.address());

        MemorySegment barrier = VkMemoryBarrier.allocate(arena);
        VkMemoryBarrier.sType(barrier, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
        VkMemoryBarrier.pNext(barrier, MemorySegment.NULL);
        VkMemoryBarrier.srcAccessMask(barrier, Vulkan.VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR());
        VkMemoryBarrier.dstAccessMask(barrier,
                Vulkan.VK_ACCESS_ACCELERATION_STRUCTURE_READ_BIT_KHR() | Vulkan.VK_ACCESS_SHADER_READ_BIT());
        VulkanFastCmd.cmdPipelineBarrier(cmd.address(),
                0x02000000 /* VK_PIPELINE_STAGE_ACCELERATION_STRUCTURE_BUILD_BIT_KHR */,
                Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR()
                        | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                0, 1, barrier.address(), 0, 0L, 0, 0L);

        // Keep active handle & deviceAddress synchronized with the current frame slot
        this.accelerationStructure = accelerationStructures[slot];
        this.deviceAddress = slotDeviceAddresses[slot];

        // Update slot refit/rebuild state & notify adaptive scheduler
        slotBuiltInstanceCount[slot] = instanceCount;
        slotBuiltStaticVersion[slot] = staticTopologyVersion;
        slotBuiltDynamicTopologyHash[slot] = dynamicTopologyHash;
        slotBuiltBlasAddressHash[slot] = currentBlasAddrHash;
        if (canRefit) {
            slotRefitsSinceFullRebuild[slot]++;
            totalTlasRefits++;
        } else {
            slotRefitsSinceFullRebuild[slot] = 0;
            totalTlasRebuilds++;
        }
        scheduler.recordTlasDecision(canRefit, instanceBytes);

        this.built = true;
        return true;
    }

    public long getDeviceAddress() {
        return deviceAddress;
    }

    public MemorySegment getHandle() {
        int slot = Math.floorMod(VulkanContext.getInstance().getCurrentFrame(), INSTANCE_SLOTS);
        MemorySegment h = accelerationStructures[slot];
        return !h.equals(MemorySegment.NULL) ? h : accelerationStructure;
    }

    public MemorySegment getHandle(int frameSlot) {
        return accelerationStructures[Math.floorMod(frameSlot, INSTANCE_SLOTS)];
    }

    public boolean isBuilt() {
        return built;
    }

    private void releaseInstanceSlot(VulkanDmaEngine dma, int slot) {
        if (mappedInstanceCarriers[slot] != null && !mappedInstanceCarriers[slot].equals(MemorySegment.NULL)
                && gpuInstanceCarriers[slot] != null) {
            gpuInstanceCarriers[slot].unmapIfNeeded(device);
            mappedInstanceCarriers[slot] = MemorySegment.NULL;
        }
        if (gpuInstanceCarriers[slot] != null) {
            gpuInstanceCarriers[slot].close();
            gpuInstanceCarriers[slot] = null;
        }
        if (gpuInstanceRebarBytes[slot] > 0L) {
            dma.releaseRebar(gpuInstanceRebarBytes[slot]);
            gpuInstanceRebarBytes[slot] = 0L;
        }
        gpuInstanceCaps[slot] = 0L;
    }

    public synchronized void destroy() {
        var dma = VulkanContext.getInstance().getDmaEngine();
        MemorySegment pfnDestroy = VulkanContext.getInstance().getDeviceProc("vkDestroyAccelerationStructureKHR");
        for (int s = 0; s < INSTANCE_SLOTS; s++) {
            releaseInstanceSlot(dma, s);
            if (!accelerationStructures[s].equals(MemorySegment.NULL)) {
                if (!pfnDestroy.equals(MemorySegment.NULL)) {
                    PFN_vkDestroyAccelerationStructureKHR.invoke(pfnDestroy, device, accelerationStructures[s], MemorySegment.NULL);
                }
                accelerationStructures[s] = MemorySegment.NULL;
            }
            if (gpuTlasCarriers[s] != null) { gpuTlasCarriers[s].close(); gpuTlasCarriers[s] = null; }
            if (gpuScratchCarriers[s] != null) { gpuScratchCarriers[s].close(); gpuScratchCarriers[s] = null; }
            gpuTlasCaps[s] = 0L;
            gpuScratchCaps[s] = 0L;
            slotDeviceAddresses[s] = 0L;
            slotBuiltInstanceCount[s] = -1;
            slotRefitsSinceFullRebuild[s] = 0;
        }
        accelerationStructure = MemorySegment.NULL;
        staticChunks.clear();
        dynamicInstances.clear();
        cachedCombinedInstances.clear();
        built = false;
        LOGGER.info("[TLAS] Two-tier TLAS released (refits={}, rebuilds={}).", totalTlasRefits, totalTlasRebuilds);
    }
}
