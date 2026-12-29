package net.chiretallyn.jing_zero.vulkan.rt;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;
import net.chiretallyn.jing_zero.vulkan.VulkanSlabAllocator;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * <h1>VulkanBlasBatchManager</h1>
 * Non-Blocking Batched BLAS Build Queue &amp; Async Compaction Engine for Open-World Ray Tracing.
 * <p>
 * Eliminates the 1-FPS synchronous {@code submitOneShotCommand} GPU stalls previously caused by
 * building each chunk or entity {@link VulkanBLAS} one-by-one with a fresh scratch allocation:
 * <ul>
 *   <li><b>Single Batched {@code vkCmdBuildAccelerationStructuresKHR}:</b> Pops up to
 *       {@link VulkanBatchCallScheduler#getMaxBlasBuildsPerFrame()} pending BLAS descriptors per frame,
 *       packs their scratch ranges into ONE persistent shared scratch buffer, and records ALL builds
 *       in a SINGLE FFM downcall + ONE memory barrier right before TLAS &amp; Ray Tracing!</li>
 *   <li><b>Async Static Terrain BLAS Compaction:</b> Records
 *       {@code vkCmdWriteAccelerationStructuresPropertiesKHR} into a persistent query pool for
 *       {@code STATIC_TERRAIN} BLASes; on a later frame after fence retirement, reads back compacted
 *       sizes non-blockingly and compacts oversized BLASes via {@code vkCmdCopyAccelerationStructureKHR}
 *       ({@code COMPACT}), shrinking VRAM footprint ~40-50% and accelerating ray traversal.</li>
 * </ul>
 */
public final class VulkanBlasBatchManager {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-BlasBatch");
    private static final VulkanBlasBatchManager INSTANCE = new VulkanBlasBatchManager();

    public static VulkanBlasBatchManager getInstance() {
        return INSTANCE;
    }

    private static final int COMPACTION_QUERY_POOL_SIZE = 256;
    private static final int VK_QUERY_TYPE_AS_COMPACTED_SIZE_KHR = 1000150000;
    private static final int VK_COPY_AS_MODE_COMPACT_KHR = 1;
    private static final long MIN_SCRATCH_POOL_BYTES = 16L * 1024L * 1024L; // 16 MB per scratch slot
    private static final int SCRATCH_SLOT_INLINE_BASE = VulkanContext.MAX_FRAMES_IN_FLIGHT;
    private static final int SCRATCH_SLOT_COUNT = VulkanContext.MAX_FRAMES_IN_FLIGHT * 2;
    private final ArrayDeque<PendingBlasBuild> asyncStaticBuildQueue = new ArrayDeque<>(256);
    private final ArrayDeque<PendingBlasBuild> urgentInlineBuildQueue = new ArrayDeque<>(64);
    private final ArrayDeque<InFlightAsyncBatch> inFlightAsyncBatches = new ArrayDeque<>(16);
    private final VulkanVramCleaner.VulkanBufferCarrier[] scratchCarriers = new VulkanVramCleaner.VulkanBufferCarrier[SCRATCH_SLOT_COUNT];
    private final long[] scratchCaps = new long[SCRATCH_SLOT_COUNT];
    private final long[] scratchDeviceAddrs = new long[SCRATCH_SLOT_COUNT];
    private long pendingAsyncDmaTimelineValue = 0L;
    private volatile long lastCompletedAsyncTimelineVal = 0L;
    private volatile long totalAsyncComputeBuilds = 0L;

    public synchronized boolean hasAsyncStaticWork() {
        return !asyncStaticBuildQueue.isEmpty() || !compactionQueue.isEmpty();
    }

    public synchronized boolean hasUrgentInlineWork() {
        return !urgentInlineBuildQueue.isEmpty();
    }

    public synchronized boolean hasAnyWork() {
        return !urgentInlineBuildQueue.isEmpty() || !asyncStaticBuildQueue.isEmpty() || !compactionQueue.isEmpty();
    }

    /**
     * Non-blocking promotion of Queue 2 Async Compute BLAS builds &amp; compactions whose
     * {@code blasComputeTimelineSemaphore} value has been reached on the GPU.
     */
    public synchronized int pollCompletedAsyncBuilds(long completedComputeTimelineVal, VulkanContext ctx) {
        if (completedComputeTimelineVal > this.lastCompletedAsyncTimelineVal) {
            this.lastCompletedAsyncTimelineVal = completedComputeTimelineVal;
        }
        if (inFlightAsyncBatches.isEmpty()) {
            return 0;
        }
        int promoted = 0;
        boolean anyCompacted = false;
        while (!inFlightAsyncBatches.isEmpty()
                && inFlightAsyncBatches.peekFirst().completionTimelineVal() <= completedComputeTimelineVal) {
            InFlightAsyncBatch done = inFlightAsyncBatches.pollFirst();
            if (done == null) break;
            for (PendingBlasBuild job : done.builds()) {
                if (job != null && job.owner() != null && !job.owner().isDestroyed()) {
                    job.owner().markGpuBuildRecorded();
                    promoted++;
                }
            }
            for (DeferredAsyncCompaction comp : done.compactions()) {
                if (comp != null && comp.owner() != null) {
                    comp.owner().swapWithCompactedHandle(ctx, comp.compactAs(), comp.compactCarrier(), comp.compactAddr());
                    totalCompactionsCompleted++;
                    totalCompactionBytesSaved += comp.savedBytes();
                    anyCompacted = true;
                    promoted++;
                }
            }
        }
        if (anyCompacted && ctx != null) {
            VulkanTLAS activeTlas = ctx.getOrCreateFrameTlas();
            if (activeTlas != null) {
                activeTlas.notifyBlasCompacted();
            }
        }
        return promoted;
    }

    /**
     * Records a 1-frame pipelined batch of {@code STATIC_TERRAIN} OMM + BLAS builds and static compactions
     * onto dedicated Vulkan Async Compute Queue 2 (zero Queue 0 stall!).
     */
    public synchronized AsyncBlasSubmitResult recordAsyncComputeStaticBatch(
            MemorySegment computeCmd, Arena arena, int frameSlot, long targetComputeTimelineVal) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || ctx.isDeviceLost() || !ctx.isRayTracingEnabled() || computeCmd == null || computeCmd.equals(MemorySegment.NULL)) {
            return new AsyncBlasSubmitResult(0, 0, 0L);
        }
        if (asyncStaticBuildQueue.isEmpty() && compactionQueue.isEmpty()) {
            return new AsyncBlasSubmitResult(0, 0, 0L);
        }
        int scratchSlot = Math.max(0, Math.min(VulkanContext.MAX_FRAMES_IN_FLIGHT - 1, frameSlot));
        VulkanBatchCallScheduler scheduler = VulkanBatchCallScheduler.getInstance();
        int queueDepth = asyncStaticBuildQueue.size();
        int maxBuilds = scheduler.getEffectiveBlasBatchSize(queueDepth);
        long maxScratchBudget = scheduler.getMaxBlasScratchBytesPerBatch(queueDepth, true);

        List<PendingBlasBuild> batch = new ArrayList<>(Math.min(maxBuilds, queueDepth));
        long totalScratchNeeded = 0L;
        long totalMicromapScratchNeeded = 0L;
        long totalUploadedBytes = 0L;
        long scratchAlign = Math.max(256L, this.minScratchAlignment);
        long alignMask = scratchAlign - 1L;

        while (!asyncStaticBuildQueue.isEmpty() && batch.size() < maxBuilds) {
            PendingBlasBuild peek = asyncStaticBuildQueue.peekFirst();
            if (peek == null || peek.owner().isDestroyed()) {
                asyncStaticBuildQueue.pollFirst();
                continue;
            }
            long alignedScratch = (Math.max(scratchAlign, peek.scratchSizeBytes()) + alignMask) & ~alignMask;
            if (!batch.isEmpty() && (totalScratchNeeded + alignedScratch) > maxScratchBudget) {
                break; // Respect GPU scratch byte cap so dense macro columns never spike compute time
            }
            PendingBlasBuild job = asyncStaticBuildQueue.pollFirst();
            totalScratchNeeded += alignedScratch;
            if (!job.ommMicromap().equals(MemorySegment.NULL) && job.ommCutoutCount() > 0) {
                long alignedMmScratch = (Math.max(scratchAlign, job.ommMicromapScratchBytes()) + alignMask) & ~alignMask;
                totalMicromapScratchNeeded += alignedMmScratch;
            }
            totalUploadedBytes += job.totalUploadedBytes();
            batch.add(job);
        }

        long requiredDmaVal = 0L;
        if (!batch.isEmpty() && pendingAsyncDmaTimelineValue > 0L) {
            requiredDmaVal = pendingAsyncDmaTimelineValue;
            // CRITICAL SYNC FIX: Keep pendingAsyncDmaTimelineValue active while remaining queued static
            // BLASes still depend on recently submitted DMA copies; only clear once the queue drains!
            if (asyncStaticBuildQueue.isEmpty()) {
                pendingAsyncDmaTimelineValue = 0L;
            }
        }

        List<DeferredAsyncCompaction> deferredCompactions = new ArrayList<>(8);
        int builtCount = recordBatchBuildsInternal(
                ctx, computeCmd, arena, scratchSlot, batch,
                Math.max(totalScratchNeeded, totalMicromapScratchNeeded), false /* defer markGpuBuildRecorded */,
                targetComputeTimelineVal);
        int compactedCount = recordCompactionsInternal(
                ctx, computeCmd, arena, true /* asyncComputeDeferSwap */, deferredCompactions);

        if (builtCount > 0 || compactedCount > 0) {
            inFlightAsyncBatches.addLast(new InFlightAsyncBatch(
                    targetComputeTimelineVal, batch, deferredCompactions));
            totalAsyncComputeBuilds += builtCount;
            scheduler.recordBlasBatch(builtCount, compactedCount, totalUploadedBytes);
        }
        if (fixedBlasPool != null && fixedBlasPool.isAlive()) {
            fixedBlasPool.reset();
        }
        return new AsyncBlasSubmitResult(builtCount, compactedCount, requiredDmaVal);
    }

    /**
     * When {@code asyncStaticHandledOnQueue2} is {@code true}, Queue 0 executes ONLY urgent low-latency
     * {@code ACTIVE_TERRAIN} (local player edits) and {@code DYNAMIC_ENTITY} BLASes while static terrain
     * chunk BLASes and compactions execute completely asynchronously on Queue 2.
     */
    public synchronized int recordBatchedBuildsAndCompactions(
            MemorySegment cmd, Arena arena, boolean asyncStaticHandledOnQueue2) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || ctx.isDeviceLost() || !ctx.isRayTracingEnabled() || cmd == null || cmd.equals(MemorySegment.NULL)) {
            return 0;
        }
        if (asyncStaticHandledOnQueue2 && urgentInlineBuildQueue.isEmpty()) {
            return 0;
        }
        if (!asyncStaticHandledOnQueue2 && urgentInlineBuildQueue.isEmpty()
                && asyncStaticBuildQueue.isEmpty() && compactionQueue.isEmpty()) {
            return 0;
        }

        VulkanBatchCallScheduler scheduler = VulkanBatchCallScheduler.getInstance();
        int totalPending = urgentInlineBuildQueue.size() + (asyncStaticHandledOnQueue2 ? 0 : asyncStaticBuildQueue.size());
        int maxBuilds = asyncStaticHandledOnQueue2
                ? Math.max(16, urgentInlineBuildQueue.size())
                : scheduler.getEffectiveBlasBatchSize(totalPending);
        long maxScratchBudget = scheduler.getMaxBlasScratchBytesPerBatch(totalPending, false);

        List<PendingBlasBuild> batch = new ArrayList<>(Math.min(maxBuilds, Math.max(1, totalPending)));
        long totalScratchNeeded = 0L;
        long totalMicromapScratchNeeded = 0L;
        long totalUploadedBytes = 0L;
        long scratchAlign = Math.max(256L, this.minScratchAlignment);
        long alignMask = scratchAlign - 1L;

        // Always prioritize urgent inline builds (local block edits & dynamic entities)
        while (!urgentInlineBuildQueue.isEmpty() && batch.size() < maxBuilds) {
            PendingBlasBuild job = urgentInlineBuildQueue.pollFirst();
            if (job == null || job.owner().isDestroyed()) continue;
            long alignedScratch = (Math.max(scratchAlign, job.scratchSizeBytes()) + alignMask) & ~alignMask;
            totalScratchNeeded += alignedScratch;
            if (!job.ommMicromap().equals(MemorySegment.NULL) && job.ommCutoutCount() > 0) {
                long alignedMmScratch = (Math.max(scratchAlign, job.ommMicromapScratchBytes()) + alignMask) & ~alignMask;
                totalMicromapScratchNeeded += alignedMmScratch;
            }
            totalUploadedBytes += job.totalUploadedBytes();
            batch.add(job);
        }

        // If Queue 2 Async Compute is disabled or unavailable, drain static terrain BLASes inline on Queue 0
        if (!asyncStaticHandledOnQueue2) {
            while (!asyncStaticBuildQueue.isEmpty() && batch.size() < maxBuilds) {
                PendingBlasBuild peek = asyncStaticBuildQueue.peekFirst();
                if (peek == null || peek.owner().isDestroyed()) {
                    asyncStaticBuildQueue.pollFirst();
                    continue;
                }
                long alignedScratch = (Math.max(scratchAlign, peek.scratchSizeBytes()) + alignMask) & ~alignMask;
                if (!batch.isEmpty() && (totalScratchNeeded + alignedScratch) > maxScratchBudget) {
                    break;
                }
                PendingBlasBuild job = asyncStaticBuildQueue.pollFirst();
                totalScratchNeeded += alignedScratch;
                if (!job.ommMicromap().equals(MemorySegment.NULL) && job.ommCutoutCount() > 0) {
                    long alignedMmScratch = (Math.max(scratchAlign, job.ommMicromapScratchBytes()) + alignMask) & ~alignMask;
                    totalMicromapScratchNeeded += alignedMmScratch;
                }
                totalUploadedBytes += job.totalUploadedBytes();
                batch.add(job);
            }
        }

        if (!batch.isEmpty() && pendingDmaTimelineValue > 0L) {
            var dma = ctx.getDmaEngine();
            if (dma != null && dma.isInitialized()) {
                MemorySegment dmaSem = dma.getTimelineSemaphore();
                if (ctx.isTimelineSemaphoreEnabled() && dmaSem != null && !dmaSem.equals(MemorySegment.NULL)) {
                    ctx.registerPendingDmaWait(dmaSem, pendingDmaTimelineValue,
                            0x02000000 /* VK_PIPELINE_STAGE_ACCELERATION_STRUCTURE_BUILD_BIT_KHR */
                                    | Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT());
                } else {
                    dma.waitTimeline(pendingDmaTimelineValue);
                }
            }
            if (urgentInlineBuildQueue.isEmpty() && (asyncStaticHandledOnQueue2 || asyncStaticBuildQueue.isEmpty())) {
                pendingDmaTimelineValue = 0L;
            }
        }

        int inlineSlot = SCRATCH_SLOT_INLINE_BASE + Math.max(0, Math.min(VulkanContext.MAX_FRAMES_IN_FLIGHT - 1, ctx.getCurrentFrame()));
        int builtCount = recordBatchBuildsInternal(
                ctx, cmd, arena, inlineSlot, batch,
                Math.max(totalScratchNeeded, totalMicromapScratchNeeded), true /* markBuiltImmediately */, 0L);
        int compactedCount = asyncStaticHandledOnQueue2
                ? 0
                : recordCompactionsInternal(ctx, cmd, arena, false, null);

        if (builtCount > 0 || compactedCount > 0) {
            scheduler.recordBlasBatch(builtCount, compactedCount, totalUploadedBytes);
        }
        if (fixedBlasPool != null && fixedBlasPool.isAlive()) {
            fixedBlasPool.reset();
        }
        return builtCount + compactedCount;
    }

    /**
     * Records a budgeted batch of pending BLAS builds (ONE {@code vkCmdBuildAccelerationStructuresKHR} call!)
     * and processes ready async BLAS compactions onto the active Queue 0 command buffer BEFORE TLAS &amp; RT.
     */
    public synchronized int recordBatchedBuildsAndCompactions(MemorySegment cmd, Arena arena) {
        return recordBatchedBuildsAndCompactions(cmd, arena, false);
    }

    private int recordBatchBuildsInternal(
            VulkanContext ctx, MemorySegment cmd, Arena arena, int scratchSlot,
            List<PendingBlasBuild> batch, long requiredScratchBytes, boolean markBuiltImmediately,
            long asyncCompletionTimelineVal) {
        if (batch == null || batch.isEmpty()) {
            return 0;
        }
        long cmdAddr = cmd.address();
        long currentFrameId = ctx.getSubmittedFrameCounter();
        int builtCount = 0;

        ensureResources(ctx, scratchSlot, requiredScratchBytes, arena);
        long scratchAlign = Math.max(256L, this.minScratchAlignment);
        long alignMask = scratchAlign - 1L;
        long slotScratchAddr = scratchDeviceAddrs[scratchSlot];
        MemorySegment pfnBuild = ctx.getDeviceProc("vkCmdBuildAccelerationStructuresKHR");
        if (pfnBuild.equals(MemorySegment.NULL) || slotScratchAddr == 0L) {
            for (PendingBlasBuild job : batch) {
                if (job != null && job.owner() != null) {
                    job.owner().markPendingBuildCancelled();
                }
            }
            return 0;
        }

        // Count OMM micromap builds upfront so we only use ALL_COMMANDS stage if Sync1 micromap build actually executes
        int mmCount = 0;
        for (int i = 0; i < batch.size(); i++) {
            PendingBlasBuild job = batch.get(i);
            if (!job.ommMicromap().equals(MemorySegment.NULL) && job.ommCutoutCount() > 0) {
                mmCount++;
            }
        }

        // Ensure any prior transfer writes to vertex/index/micromap buffers are visible to build stages
        MemorySegment preBar = VkMemoryBarrier.allocate(arena);
        VkMemoryBarrier.sType(preBar, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
        VkMemoryBarrier.pNext(preBar, MemorySegment.NULL);
        VkMemoryBarrier.srcAccessMask(preBar, Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT());
        VkMemoryBarrier.dstAccessMask(preBar,
                Vulkan.VK_ACCESS_ACCELERATION_STRUCTURE_READ_BIT_KHR()
                        | Vulkan.VK_ACCESS_SHADER_READ_BIT());
        int preDstStage = (mmCount > 0)
                ? (0x02000000 /* AS_BUILD */ | 0x00010000 /* ALL_COMMANDS for Sync1 OMM */)
                : (0x02000000 /* VK_PIPELINE_STAGE_ACCELERATION_STRUCTURE_BUILD_BIT_KHR */ | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT());
        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(),
                preDstStage,
                0, 1, preBar.address(), 0, 0L, 0, 0L);

        if (fixedBlasPool == null || !fixedBlasPool.isAlive()) {
            try {
                fixedBlasPool = net.chiretallyn.jing_zero.memory.TbbMemoryPool.createFixedPool(2L * 1024L * 1024L);
            } catch (Throwable ignored) {
            }
        }
        java.lang.foreign.SegmentAllocator batchAlloc =
                (fixedBlasPool != null && fixedBlasPool.isAlive()) ? fixedBlasPool : arena;
        long alignedScratchBase = (slotScratchAddr + alignMask) & ~alignMask;
        int n = batch.size();

                // Bake all pending hardware VkMicromapEXT objects in ONE vkCmdBuildMicromapsEXT call BEFORE BLAS build!
                if (mmCount > 0) {
                    MemorySegment pfnBuildMm = ctx.getDeviceProc("vkCmdBuildMicromapsEXT");
                    if (!pfnBuildMm.equals(MemorySegment.NULL)) {
                        MemorySegment mmBuildInfos = VkMicromapBuildInfoEXT.allocateArray(mmCount, batchAlloc);
                        MemorySegment mmUsages = VkMicromapUsageEXT.allocateArray(mmCount, batchAlloc);
                        int mIdx = 0;
                        long mmScratchCursor = 0L;
                        for (int i = 0; i < n; i++) {
                            PendingBlasBuild job = batch.get(i);
                            if (job.ommMicromap().equals(MemorySegment.NULL) || job.ommCutoutCount() <= 0) continue;
                            MemorySegment mu = VkMicromapUsageEXT.asSlice(mmUsages, mIdx);
                            VkMicromapUsageEXT.count(mu, job.ommCutoutCount());
                            VkMicromapUsageEXT.subdivisionLevel(mu, 2);
                            VkMicromapUsageEXT.format(mu, Vulkan.VK_OPACITY_MICROMAP_FORMAT_4_STATE_EXT());

                            MemorySegment mb = VkMicromapBuildInfoEXT.asSlice(mmBuildInfos, mIdx);
                            mb.fill((byte) 0);
                            VkMicromapBuildInfoEXT.sType(mb, Vulkan.VK_STRUCTURE_TYPE_MICROMAP_BUILD_INFO_EXT());
                            VkMicromapBuildInfoEXT.type(mb, Vulkan.VK_MICROMAP_TYPE_OPACITY_MICROMAP_EXT());
                            VkMicromapBuildInfoEXT.flags(mb, Vulkan.VK_BUILD_MICROMAP_PREFER_FAST_TRACE_BIT_EXT());
                            VkMicromapBuildInfoEXT.mode(mb, Vulkan.VK_BUILD_MICROMAP_MODE_BUILD_EXT());
                            VkMicromapBuildInfoEXT.dstMicromap(mb, job.ommMicromap());
                            VkMicromapBuildInfoEXT.usageCountsCount(mb, 1);
                            VkMicromapBuildInfoEXT.pUsageCounts(mb, mu);
                            VkDeviceOrHostAddressConstKHR.deviceAddress(VkMicromapBuildInfoEXT.data(mb), job.ommDataDeviceAddr());
                            VkDeviceOrHostAddressKHR.deviceAddress(VkMicromapBuildInfoEXT.scratchData(mb), alignedScratchBase + mmScratchCursor);
                            VkDeviceOrHostAddressConstKHR.deviceAddress(VkMicromapBuildInfoEXT.triangleArray(mb), job.ommTriDeviceAddr());
                            VkMicromapBuildInfoEXT.triangleArrayStride(mb, VkMicromapTriangleEXT.layout().byteSize());

                            long alignedMmScratch = (Math.max(scratchAlign, job.ommMicromapScratchBytes()) + alignMask) & ~alignMask;
                            mmScratchCursor += alignedMmScratch;
                            mIdx++;
                        }
                        PFN_vkCmdBuildMicromapsEXT.invoke(pfnBuildMm, cmd, mmCount, mmBuildInfos);

                        MemorySegment mmBar = VkMemoryBarrier.allocate(arena);
                        VkMemoryBarrier.sType(mmBar, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
                        VkMemoryBarrier.pNext(mmBar, MemorySegment.NULL);
                        VkMemoryBarrier.srcAccessMask(mmBar, Vulkan.VK_ACCESS_MEMORY_WRITE_BIT());
                        VkMemoryBarrier.dstAccessMask(mmBar,
                                Vulkan.VK_ACCESS_ACCELERATION_STRUCTURE_READ_BIT_KHR()
                                        | Vulkan.VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR());
                        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                                0x00010000 /* ALL_COMMANDS */,
                                0x02000000 /* AS_BUILD */,
                                0, 1, mmBar.address(), 0, 0L, 0, 0L);
                    }
                }
                MemorySegment triArray = VkAccelerationStructureGeometryTrianglesDataKHR.allocateArray(n, batchAlloc);
                MemorySegment geomArray = VkAccelerationStructureGeometryKHR.allocateArray(n, batchAlloc);
                MemorySegment buildInfoArray = VkAccelerationStructureBuildGeometryInfoKHR.allocateArray(n, batchAlloc);
                MemorySegment rangeArray = VkAccelerationStructureBuildRangeInfoKHR.allocateArray(n, batchAlloc);
                MemorySegment ppRanges = batchAlloc.allocate(MemoryLayout.sequenceLayout(n, ValueLayout.JAVA_LONG));
                MemorySegment ommArray = VkAccelerationStructureTrianglesOpacityMicromapEXT.allocateArray(n, batchAlloc);
                MemorySegment ommUsageArray = VkMicromapUsageEXT.allocateArray(n, batchAlloc);

                long scratchCursor = 0L;
                for (int i = 0; i < n; i++) {
                    PendingBlasBuild job = batch.get(i);
                    MemorySegment triPNext = MemorySegment.NULL;
                    if (job.ommIndexBufferAddr() != 0L && job.triangleCount() > 0) {
                        boolean hasRealMm = !job.ommMicromap().equals(MemorySegment.NULL) && job.ommCutoutCount() > 0;
                        MemorySegment ommUsage = VkMicromapUsageEXT.asSlice(ommUsageArray, i);
                        VkMicromapUsageEXT.count(ommUsage, hasRealMm ? job.ommCutoutCount() : job.triangleCount());
                        VkMicromapUsageEXT.subdivisionLevel(ommUsage, hasRealMm ? 2 : 0);
                        VkMicromapUsageEXT.format(ommUsage, hasRealMm
                                ? Vulkan.VK_OPACITY_MICROMAP_FORMAT_4_STATE_EXT()
                                : Vulkan.VK_OPACITY_MICROMAP_FORMAT_2_STATE_EXT());

                        MemorySegment ommExt = VkAccelerationStructureTrianglesOpacityMicromapEXT.asSlice(ommArray, i);
                        VkAccelerationStructureTrianglesOpacityMicromapEXT.sType(
                                ommExt, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_TRIANGLES_OPACITY_MICROMAP_EXT());
                        VkAccelerationStructureTrianglesOpacityMicromapEXT.pNext(ommExt, MemorySegment.NULL);
                        VkAccelerationStructureTrianglesOpacityMicromapEXT.indexType(ommExt, Vulkan.VK_INDEX_TYPE_UINT16());
                        VkDeviceOrHostAddressConstKHR.deviceAddress(
                                VkAccelerationStructureTrianglesOpacityMicromapEXT.indexBuffer(ommExt),
                                job.ommIndexBufferAddr());
                        VkAccelerationStructureTrianglesOpacityMicromapEXT.indexStride(ommExt, 2L);
                        VkAccelerationStructureTrianglesOpacityMicromapEXT.baseTriangle(ommExt, 0);
                        VkAccelerationStructureTrianglesOpacityMicromapEXT.usageCountsCount(ommExt, 1);
                        VkAccelerationStructureTrianglesOpacityMicromapEXT.pUsageCounts(ommExt, ommUsage);
                        VkAccelerationStructureTrianglesOpacityMicromapEXT.ppUsageCounts(ommExt, MemorySegment.NULL);
                        VkAccelerationStructureTrianglesOpacityMicromapEXT.micromap(ommExt,
                                hasRealMm ? job.ommMicromap() : MemorySegment.NULL);
                        triPNext = ommExt;
                    }

                    MemorySegment tri = VkAccelerationStructureGeometryTrianglesDataKHR.asSlice(triArray, i);
                    VkAccelerationStructureGeometryTrianglesDataKHR.sType(tri, 1000150005);
                    VkAccelerationStructureGeometryTrianglesDataKHR.pNext(tri, triPNext);
                    VkAccelerationStructureGeometryTrianglesDataKHR.vertexFormat(tri, 106 /* R32G32B32_SFLOAT */);
                    VkAccelerationStructureGeometryTrianglesDataKHR.vertexStride(tri, job.vertexStride());
                    VkAccelerationStructureGeometryTrianglesDataKHR.maxVertex(tri, Math.max(0, job.vertexCount() - 1));
                    VkDeviceOrHostAddressConstKHR.deviceAddress(
                            VkAccelerationStructureGeometryTrianglesDataKHR.vertexData(tri), job.vertexDeviceAddr());
                    VkAccelerationStructureGeometryTrianglesDataKHR.indexType(tri, 1 /* UINT32 */);
                    VkDeviceOrHostAddressConstKHR.deviceAddress(
                            VkAccelerationStructureGeometryTrianglesDataKHR.indexData(tri), job.indexDeviceAddr());
                    VkDeviceOrHostAddressConstKHR.deviceAddress(
                            VkAccelerationStructureGeometryTrianglesDataKHR.transformData(tri), 0L);

                    MemorySegment geom = VkAccelerationStructureGeometryKHR.asSlice(geomArray, i);
                    VkAccelerationStructureGeometryKHR.sType(geom, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_KHR());
                    VkAccelerationStructureGeometryKHR.pNext(geom, MemorySegment.NULL);
                    VkAccelerationStructureGeometryKHR.geometryType(geom, 0 /* TRIANGLES */);
                    VkAccelerationStructureGeometryKHR.flags(geom, job.geometryFlags());
                    VkAccelerationStructureGeometryDataKHR.triangles(VkAccelerationStructureGeometryKHR.geometry(geom), tri);

                    MemorySegment info = VkAccelerationStructureBuildGeometryInfoKHR.asSlice(buildInfoArray, i);
                    VkAccelerationStructureBuildGeometryInfoKHR.sType(info, 1000150000);
                    VkAccelerationStructureBuildGeometryInfoKHR.pNext(info, MemorySegment.NULL);
                    VkAccelerationStructureBuildGeometryInfoKHR.type(info, 1 /* BOTTOM_LEVEL */);
                    VkAccelerationStructureBuildGeometryInfoKHR.flags(info, job.buildFlags());
                    VkAccelerationStructureBuildGeometryInfoKHR.mode(info, job.buildMode());
                    VkAccelerationStructureBuildGeometryInfoKHR.srcAccelerationStructure(info,
                            job.buildMode() == 1 ? job.accelerationStructure() : MemorySegment.NULL);
                    VkAccelerationStructureBuildGeometryInfoKHR.dstAccelerationStructure(info, job.accelerationStructure());
                    VkAccelerationStructureBuildGeometryInfoKHR.geometryCount(info, 1);
                    VkAccelerationStructureBuildGeometryInfoKHR.pGeometries(info, geom);
                    VkDeviceOrHostAddressKHR.deviceAddress(
                            VkAccelerationStructureBuildGeometryInfoKHR.scratchData(info),
                            alignedScratchBase + scratchCursor);

                    long alignedScratch = (Math.max(scratchAlign, job.scratchSizeBytes()) + alignMask) & ~alignMask;
                    scratchCursor += alignedScratch;

                    MemorySegment range = VkAccelerationStructureBuildRangeInfoKHR.asSlice(rangeArray, i);
                    VkAccelerationStructureBuildRangeInfoKHR.primitiveCount(range, job.triangleCount());
                    VkAccelerationStructureBuildRangeInfoKHR.primitiveOffset(range, 0);
                    VkAccelerationStructureBuildRangeInfoKHR.firstVertex(range, 0);
                    VkAccelerationStructureBuildRangeInfoKHR.transformOffset(range, 0);
                    ppRanges.setAtIndex(ValueLayout.JAVA_LONG, i, range.address());
                }

                // ONE single batched vkCmdBuildAccelerationStructuresKHR C2 MutableCallSite downcall for all N BLASes!
                VulkanFastCmd.cmdBuildAccelerationStructuresKHR(
                        cmdAddr, n, buildInfoArray.address(), ppRanges.address());

                // ONE single memory barrier ensuring all built BLASes are visible to compaction query & TLAS
                MemorySegment bar = VkMemoryBarrier.allocate(arena);
                VkMemoryBarrier.sType(bar, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
                VkMemoryBarrier.pNext(bar, MemorySegment.NULL);
                VkMemoryBarrier.srcAccessMask(bar, Vulkan.VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR());
                VkMemoryBarrier.dstAccessMask(bar,
                        Vulkan.VK_ACCESS_ACCELERATION_STRUCTURE_READ_BIT_KHR()
                                | Vulkan.VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR());
                VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                        0x02000000 /* AS_BUILD */,
                        markBuiltImmediately
                                ? (0x02000000 | Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR())
                                : 0x02000000 /* AS_BUILD on dedicated Compute Queue */,
                        0, 1, bar.address(), 0, 0L, 0, 0L);

                // Queue static terrain BLASes for async compaction size query
                MemorySegment pfnWriteProps = ctx.getDeviceProc("vkCmdWriteAccelerationStructuresPropertiesKHR");
                boolean canQueryCompact = !compactionQueryPool.equals(MemorySegment.NULL)
                        && !pfnWriteProps.equals(MemorySegment.NULL);

                for (int i = 0; i < n; i++) {
                    PendingBlasBuild job = batch.get(i);
                    if (markBuiltImmediately) {
                        job.owner().markGpuBuildRecorded();
                    }
                    builtCount++;
                    if (canQueryCompact && job.eligibleForCompaction() && job.originalAsSizeBytes() >= 4096L) {
                        int qSlot = allocateQuerySlot();
                        if (qSlot >= 0) {
                            VulkanFastCmd.cmdResetQueryPool(cmdAddr, compactionQueryPool.address(), qSlot, 1);
                            MemorySegment pAsSingle = arena.allocateFrom(ValueLayout.JAVA_LONG, job.accelerationStructure().address());
                            VulkanFastCmd.cmdWriteAccelerationStructuresPropertiesKHR(
                                    cmdAddr, 1, pAsSingle.address(),
                                    VK_QUERY_TYPE_AS_COMPACTED_SIZE_KHR, compactionQueryPool.address(), qSlot);
                            compactionQueue.addLast(new PendingCompactionQuery(
                                    job.owner(), job.accelerationStructure(), job.originalAsSizeBytes(),
                                    qSlot, currentFrameId, asyncCompletionTimelineVal));
                        }
                    }
                }
                totalBatchedBuilds += builtCount;
        return builtCount;
    }
    private final ArrayDeque<PendingCompactionQuery> compactionQueue = new ArrayDeque<>(128);
    private final boolean[] querySlotInUse = new boolean[COMPACTION_QUERY_POOL_SIZE];
    private int queryCursor = 0;

    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment compactionQueryPool = MemorySegment.NULL;

    private int recordCompactionsInternal(
            VulkanContext ctx, MemorySegment cmd, Arena arena,
            boolean deferSwapUntilAsyncComplete, List<DeferredAsyncCompaction> deferredOut) {
        if (compactionQueue.isEmpty() || compactionQueryPool.equals(MemorySegment.NULL)) {
            return 0;
        }
        long cmdAddr = cmd.address();
        long currentFrameId = ctx.getSubmittedFrameCounter();
        VulkanBatchCallScheduler scheduler = VulkanBatchCallScheduler.getInstance();
        int compactedCount = 0;

        MemorySegment pfnCopyAs = ctx.getDeviceProc("vkCmdCopyAccelerationStructureKHR");
        MemorySegment pfnCreateAs = ctx.getDeviceProc("vkCreateAccelerationStructureKHR");
        MemorySegment pfnGetAddr = ctx.getDeviceProc("vkGetAccelerationStructureDeviceAddressKHR");
        if (pfnCopyAs.equals(MemorySegment.NULL) || pfnCreateAs.equals(MemorySegment.NULL) || pfnGetAddr.equals(MemorySegment.NULL)) {
            return 0;
        }
        int maxCompacts = scheduler.getMaxBlasCompactionsPerFrame();
        MemorySegment pResult = arena.allocate(ValueLayout.JAVA_LONG);
        boolean anyCompacted = false;

        while (!compactionQueue.isEmpty() && compactedCount < maxCompacts) {
            PendingCompactionQuery q = compactionQueue.peekFirst();
            // For Queue 2 async builds, strictly wait until Queue 2's timeline semaphore has retired the build!
            if (q.requiredAsyncTimelineVal() > 0L && lastCompletedAsyncTimelineVal < q.requiredAsyncTimelineVal()) {
                break;
            }
            // Also ensure Queue 0 in-flight frames that may reference this BLAS have retired
            long retireFrames = deferSwapUntilAsyncComplete
                    ? (VulkanContext.MAX_FRAMES_IN_FLIGHT + 1L)
                    : VulkanContext.MAX_FRAMES_IN_FLIGHT;
            if (currentFrameId - q.submittedFrameId() < retireFrames) {
                break;
            }
            int qSlot = q.querySlot();
            if (q.owner().isDestroyed() || !q.owner().getHandle().equals(q.srcAs())) {
                compactionQueue.pollFirst();
                querySlotInUse[qSlot] = false;
                continue;
            }
            int qRes = VulkanFastCmd.getQueryPoolResults(
                    device.address(), compactionQueryPool.address(), qSlot, 1,
                    8L, pResult.address(), 8L, Vulkan.VK_QUERY_RESULT_64_BIT());
            if (qRes == Vulkan.VK_NOT_READY()) {
                // Keep entry queued and querySlotInUse[qSlot] reserved until GPU completes the query write
                break;
            }
            compactionQueue.pollFirst();
            try {
                if (qRes != Vulkan.VK_SUCCESS()) {
                    continue;
                }
                long compactedSize = pResult.get(ValueLayout.JAVA_LONG, 0L);
                // Compact only when worthwhile (>15% VRAM savings)
                if (compactedSize > 0L && compactedSize < (long) (q.originalAsSize() * 0.85)) {
                    VulkanVramCleaner.VulkanBufferCarrier compactCarrier = VulkanSlabAllocator.getInstance()
                            .allocateDeviceBuffer(ctx, device, compactedSize,
                                    0x00100000 | 0x00020000 /* AS_STORAGE | DEVICE_ADDR */, 1, true);
                    MemorySegment asCreate = VkAccelerationStructureCreateInfoKHR.allocate(arena);
                    VkAccelerationStructureCreateInfoKHR.sType(asCreate, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_CREATE_INFO_KHR());
                    VkAccelerationStructureCreateInfoKHR.pNext(asCreate, MemorySegment.NULL);
                    VkAccelerationStructureCreateInfoKHR.createFlags(asCreate, 0);
                    VkAccelerationStructureCreateInfoKHR.buffer(asCreate, compactCarrier.buffer());
                    VkAccelerationStructureCreateInfoKHR.offset(asCreate, 0L);
                    VkAccelerationStructureCreateInfoKHR.size(asCreate, compactedSize);
                    VkAccelerationStructureCreateInfoKHR.type(asCreate, 1 /* BOTTOM_LEVEL */);
                    VkAccelerationStructureCreateInfoKHR.deviceAddress(asCreate, 0L);

                    MemorySegment pNewAs = arena.allocate(Vulkan.C_POINTER);
                    int cRes = PFN_vkCreateAccelerationStructureKHR.invoke(pfnCreateAs, device, asCreate, MemorySegment.NULL, pNewAs);
                    if (cRes != Vulkan.VK_SUCCESS()) {
                        compactCarrier.close();
                        continue;
                    }
                    MemorySegment compactAs = MemorySegment.ofAddress(pNewAs.get(ValueLayout.JAVA_LONG, 0L));

                    MemorySegment copyInfo = VkCopyAccelerationStructureInfoKHR.allocate(arena);
                    VkCopyAccelerationStructureInfoKHR.sType(copyInfo, Vulkan.VK_STRUCTURE_TYPE_COPY_ACCELERATION_STRUCTURE_INFO_KHR());
                    VkCopyAccelerationStructureInfoKHR.pNext(copyInfo, MemorySegment.NULL);
                    VkCopyAccelerationStructureInfoKHR.src(copyInfo, q.srcAs());
                    VkCopyAccelerationStructureInfoKHR.dst(copyInfo, compactAs);
                    VkCopyAccelerationStructureInfoKHR.mode(copyInfo, VK_COPY_AS_MODE_COMPACT_KHR);
                    VulkanFastCmd.cmdCopyAccelerationStructureKHR(cmdAddr, copyInfo.address());

                    MemorySegment addrInfo = VkAccelerationStructureDeviceAddressInfoKHR.allocate(arena);
                    VkAccelerationStructureDeviceAddressInfoKHR.sType(addrInfo, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_DEVICE_ADDRESS_INFO_KHR());
                    VkAccelerationStructureDeviceAddressInfoKHR.pNext(addrInfo, MemorySegment.NULL);
                    VkAccelerationStructureDeviceAddressInfoKHR.accelerationStructure(addrInfo, compactAs);
                    long compactAddr = VulkanFastCmd.getAccelerationStructureDeviceAddressKHR(
                            device.address(), addrInfo.address());

                    long saved = q.originalAsSize() - compactedSize;
                    if (deferSwapUntilAsyncComplete && deferredOut != null) {
                        deferredOut.add(new DeferredAsyncCompaction(q.owner(), compactAs, compactCarrier, compactAddr, saved));
                    } else {
                        q.owner().swapWithCompactedHandle(ctx, compactAs, compactCarrier, compactAddr);
                        totalCompactionsCompleted++;
                        totalCompactionBytesSaved += saved;
                    }
                    compactedCount++;
                    anyCompacted = true;
                }
            } catch (Throwable t) {
                LOGGER.debug("[BlasBatch] Async compaction skipped for slot {}: {}", qSlot, t.getMessage());
            } finally {
                querySlotInUse[qSlot] = false;
            }
        }

        if (anyCompacted && !deferSwapUntilAsyncComplete) {
            VulkanTLAS activeTlas = ctx.getOrCreateFrameTlas();
            if (activeTlas != null) {
                activeTlas.notifyBlasCompacted();
            }
            MemorySegment bar = VkMemoryBarrier.allocate(arena);
            VkMemoryBarrier.sType(bar, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
            VkMemoryBarrier.pNext(bar, MemorySegment.NULL);
            VkMemoryBarrier.srcAccessMask(bar, Vulkan.VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR());
            VkMemoryBarrier.dstAccessMask(bar, Vulkan.VK_ACCESS_ACCELERATION_STRUCTURE_READ_BIT_KHR());
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                    0x02000000 /* AS_BUILD */,
                    0x02000000 | Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR(),
                    0, 1, bar.address(), 0, 0L, 0, 0L);
        }
        return compactedCount;
    }

    private record PendingCompactionQuery(
            VulkanBLAS owner,
            MemorySegment srcAs,
            long originalAsSize,
            int querySlot,
            long submittedFrameId,
            long requiredAsyncTimelineVal
    ) {}

    public synchronized void enqueueBuild(PendingBlasBuild job) {
        if (job == null || job.owner() == null) return;
        if (job.owner().getBuildProfile() == VulkanBLAS.BuildProfile.STATIC_TERRAIN) {
            asyncStaticBuildQueue.addLast(job);
        } else {
            urgentInlineBuildQueue.addLast(job);
        }
    }
    private long minScratchAlignment = 256L;
    private long pendingDmaTimelineValue = 0L;

    public synchronized int getPendingBuildCount() {
        return asyncStaticBuildQueue.size() + urgentInlineBuildQueue.size();
    }
    // Dedicated 2 MB pre-allocated tbb::fixed_pool for zero-syscall BLAS descriptor staging (O(1) reset per batch)
    private volatile net.chiretallyn.jing_zero.memory.TbbMemoryPool fixedBlasPool = null;

    // Telemetry counters
    private volatile long totalBatchedBuilds = 0L;

    public synchronized int getPendingAsyncStaticBuildCount() {
        return asyncStaticBuildQueue.size();
    }
    private volatile long totalCompactionsCompleted = 0L;
    private volatile long totalCompactionBytesSaved = 0L;

    private VulkanBlasBatchManager() {}

    private static long queryMinScratchAlignment(VulkanContext ctx, Arena arena) {
        try {
            var phys = ctx.getPhysicalDeviceInfo();
            if (phys == null || phys.device() == null || phys.device().equals(MemorySegment.NULL)) {
                return 256L;
            }
            MemorySegment asProps = VkPhysicalDeviceAccelerationStructurePropertiesKHR.allocate(arena);
            VkPhysicalDeviceAccelerationStructurePropertiesKHR.sType(asProps,
                    Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ACCELERATION_STRUCTURE_PROPERTIES_KHR());
            VkPhysicalDeviceAccelerationStructurePropertiesKHR.pNext(asProps, MemorySegment.NULL);

            MemorySegment props2 = VkPhysicalDeviceProperties2.allocate(arena);
            VkPhysicalDeviceProperties2.sType(props2, Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2());
            VkPhysicalDeviceProperties2.pNext(props2, asProps);

            Vulkan.vkGetPhysicalDeviceProperties2(phys.device(), props2);
            long queried = Integer.toUnsignedLong(
                    VkPhysicalDeviceAccelerationStructurePropertiesKHR.minAccelerationStructureScratchOffsetAlignment(asProps));
            // Round up to power of two >= 256
            long aligned = Math.max(256L, queried);
            if ((aligned & (aligned - 1L)) != 0L) {
                aligned = Long.highestOneBit(aligned) << 1;
            }
            return aligned;
        } catch (Throwable ignored) {
            return 256L;
        }
    }

    public synchronized int getInFlightAsyncBatchCount() {
        return inFlightAsyncBatches.size();
    }

    public long getTotalAsyncComputeBuilds() {
        return totalAsyncComputeBuilds;
    }

    public synchronized void trackPendingDmaTimeline(long timelineValue) {
        if (timelineValue > this.pendingDmaTimelineValue) {
            this.pendingDmaTimelineValue = timelineValue;
        }
        if (timelineValue > this.pendingAsyncDmaTimelineValue) {
            this.pendingAsyncDmaTimelineValue = timelineValue;
        }
    }

    private void ensureResources(VulkanContext ctx, int scratchSlot, long requiredScratchBytes, Arena arena) {
        MemorySegment dev = ctx.getDevice();
        if (dev == null || dev.equals(MemorySegment.NULL)) return;
        if (!this.device.equals(dev)) {
            if (!this.device.equals(MemorySegment.NULL)) {
                destroyDeviceResourcesOnly();
            }
            this.device = dev;
            this.minScratchAlignment = queryMinScratchAlignment(ctx, arena);
        }
        if (compactionQueryPool.equals(MemorySegment.NULL)) {
            MemorySegment qInfo = VkQueryPoolCreateInfo.allocate(arena);
            VkQueryPoolCreateInfo.sType(qInfo, Vulkan.VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO());
            VkQueryPoolCreateInfo.pNext(qInfo, MemorySegment.NULL);
            VkQueryPoolCreateInfo.flags(qInfo, 0);
            VkQueryPoolCreateInfo.queryType(qInfo, VK_QUERY_TYPE_AS_COMPACTED_SIZE_KHR);
            VkQueryPoolCreateInfo.queryCount(qInfo, COMPACTION_QUERY_POOL_SIZE);
            VkQueryPoolCreateInfo.pipelineStatistics(qInfo, 0);
            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateQueryPool(device, qInfo, TbbVulkanCallbacks.callbacksSegment(), pPool) == Vulkan.VK_SUCCESS()) {
                this.compactionQueryPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));
            }
        }
        // Reserve extra alignment headroom so base address can be aligned to minScratchAlignment
        long align = Math.max(256L, this.minScratchAlignment);
        long targetScratch = Math.max(MIN_SCRATCH_POOL_BYTES, requiredScratchBytes + align);
        if (scratchCarriers[scratchSlot] == null || scratchCaps[scratchSlot] < targetScratch) {
            if (scratchCarriers[scratchSlot] != null) {
                var old = scratchCarriers[scratchSlot];
                ctx.unregisterBdaRange(scratchDeviceAddrs[scratchSlot], "BLAS_SCRATCH[" + scratchSlot + "]");
                ctx.deferCleanup(old::close);
            }
            long allocSize = Math.max(targetScratch, scratchCaps[scratchSlot] * 2L);
            // Queue 2 Async Compute BLAS & Queue 0 inline BLAS both write into scratch pools;
            // allocate with CONCURRENT sharing across graphics/transfer/compute queue families.
            scratchCarriers[scratchSlot] = ctx.createBufferCarrier(allocSize, 0x20 | 0x00020000 /* STORAGE | BDA */, 1 /* DEVICE_LOCAL */, true);
            scratchCaps[scratchSlot] = allocSize;
            scratchDeviceAddrs[scratchSlot] = ctx.getBufferDeviceAddress(scratchCarriers[scratchSlot].buffer());
            ctx.registerBdaRange(scratchDeviceAddrs[scratchSlot], allocSize, "BLAS_SCRATCH[" + scratchSlot + "]");
        }
    }

    public synchronized int getPendingCompactionCount() {
        return compactionQueue.size();
    }

    public long getTotalBatchedBuilds() { return totalBatchedBuilds; }

    /**
     * Clears pending BLAS build &amp; compaction queues on dimension change or world unload
     * without destroying the reusable shared scratch buffer or query pool.
     */
    public synchronized void clearPendingQueues() {
        // Cancel pending world-chunk static builds cleanly (marking their pendingGpuBuild=false so
        // nothing gets stuck in limbo), while PRESERVING DYNAMIC_ENTITY bone BLAS builds whose
        // ModelPart caches live across world loads/dimension switches!
        for (PendingBlasBuild b : asyncStaticBuildQueue) {
            if (b != null && b.owner() != null) {
                b.owner().markPendingBuildCancelled();
            }
        }
        asyncStaticBuildQueue.clear();
        java.util.ArrayList<PendingBlasBuild> preservedEntityBuilds = new java.util.ArrayList<>();
        for (PendingBlasBuild b : urgentInlineBuildQueue) {
            if (b != null && b.owner() != null) {
                if (b.owner().getBuildProfile() == VulkanBLAS.BuildProfile.DYNAMIC_ENTITY
                        && !b.owner().isDestroyed()) {
                    preservedEntityBuilds.add(b);
                } else {
                    b.owner().markPendingBuildCancelled();
                }
            }
        }
        urgentInlineBuildQueue.clear();
        urgentInlineBuildQueue.addAll(preservedEntityBuilds);
        inFlightAsyncBatches.clear();
        compactionQueue.clear();
        java.util.Arrays.fill(querySlotInUse, false);
        pendingDmaTimelineValue = 0L;
        pendingAsyncDmaTimelineValue = 0L;
    }
    public long getTotalCompactionsCompleted() { return totalCompactionsCompleted; }
    public long getTotalCompactionBytesSaved() { return totalCompactionBytesSaved; }

    private void destroyDeviceResourcesOnly() {
        inFlightAsyncBatches.clear();
        compactionQueue.clear();
        java.util.Arrays.fill(querySlotInUse, false);
        for (int i = 0; i < SCRATCH_SLOT_COUNT; i++) {
            if (scratchCarriers[i] != null) {
                scratchCarriers[i].close();
                scratchCarriers[i] = null;
            }
            scratchCaps[i] = 0L;
            scratchDeviceAddrs[i] = 0L;
        }
        if (!device.equals(MemorySegment.NULL) && !compactionQueryPool.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyQueryPool(device, compactionQueryPool, TbbVulkanCallbacks.callbacksSegment());
            compactionQueryPool = MemorySegment.NULL;
        }
        if (fixedBlasPool != null) {
            fixedBlasPool.close();
            fixedBlasPool = null;
        }
        device = MemorySegment.NULL;
    }

    public synchronized void destroy() {
        for (PendingBlasBuild b : asyncStaticBuildQueue) {
            if (b != null && b.owner() != null) {
                b.owner().markPendingBuildCancelled();
            }
        }
        asyncStaticBuildQueue.clear();
        for (PendingBlasBuild b : urgentInlineBuildQueue) {
            if (b != null && b.owner() != null) {
                b.owner().markPendingBuildCancelled();
            }
        }
        urgentInlineBuildQueue.clear();
        destroyDeviceResourcesOnly();
    }

    public record AsyncBlasSubmitResult(int recordedBuilds, int recordedCompactions, long requiredDmaTimelineVal) {
        public boolean hasWork() {
            return recordedBuilds > 0 || recordedCompactions > 0;
        }
    }

    private int allocateQuerySlot() {
        for (int probe = 0; probe < COMPACTION_QUERY_POOL_SIZE; probe++) {
            int idx = (queryCursor + probe) % COMPACTION_QUERY_POOL_SIZE;
            if (!querySlotInUse[idx]) {
                querySlotInUse[idx] = true;
                queryCursor = (idx + 1) % COMPACTION_QUERY_POOL_SIZE;
                return idx;
            }
        }
        return -1;
    }

    public record PendingBlasBuild(
            VulkanBLAS owner,
            MemorySegment accelerationStructure,
            long vertexDeviceAddr,
            int vertexCount,
            int vertexStride,
            long indexDeviceAddr,
            int triangleCount,
            int buildFlags,
            int buildMode,
            long scratchSizeBytes,
            long originalAsSizeBytes,
            boolean eligibleForCompaction,
            long totalUploadedBytes,
            long ommIndexBufferAddr,
            MemorySegment ommMicromap,
            long ommDataDeviceAddr,
            long ommTriDeviceAddr,
            long ommMicromapScratchBytes,
            int ommCutoutCount,
            int geometryFlags
    ) {
        public PendingBlasBuild(
                VulkanBLAS owner,
                MemorySegment accelerationStructure,
                long vertexDeviceAddr,
                int vertexCount,
                int vertexStride,
                long indexDeviceAddr,
                int triangleCount,
                int buildFlags,
                int buildMode,
                long scratchSizeBytes,
                long originalAsSizeBytes,
                boolean eligibleForCompaction,
                long totalUploadedBytes,
                long ommIndexBufferAddr) {
            this(owner, accelerationStructure, vertexDeviceAddr, vertexCount, vertexStride,
                    indexDeviceAddr, triangleCount, buildFlags, buildMode, scratchSizeBytes,
                    originalAsSizeBytes, eligibleForCompaction, totalUploadedBytes, ommIndexBufferAddr,
                    MemorySegment.NULL, 0L, 0L, 0L, 0, 2 /* NO_DUPLICATE_ANY_HIT_INVOCATION */);
        }
    }

    private record DeferredAsyncCompaction(
            VulkanBLAS owner,
            MemorySegment compactAs,
            VulkanVramCleaner.VulkanBufferCarrier compactCarrier,
            long compactAddr,
            long savedBytes
    ) {
    }

    private record InFlightAsyncBatch(
            long completionTimelineVal,
            List<PendingBlasBuild> builds,
            List<DeferredAsyncCompaction> compactions
    ) {
    }
}
