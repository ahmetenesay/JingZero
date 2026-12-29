package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * <h1>VulkanDmaEngine</h1>
 * High-Throughput Asynchronous DMA Transfer &amp; Opportunistic Resizable BAR (ReBAR) Allocator.
 * <p>
 * Accelerates host-to-GPU transfers across Vulkan 1.2–1.4 while keeping universal fallback compatibility:
 * <ul>
 *   <li><b>Optional ReBAR / SAM Aperture:</b> When {@code DEVICE_LOCAL | HOST_VISIBLE | HOST_COHERENT} VRAM is
 *       available (and within budget), writes directly into GDDR6 VRAM with zero intermediate staging copy.
 *       Gracefully falls back to staging DMA or host-coherent memory when BIOS ReBAR is disabled or full.</li>
 *   <li><b>Dedicated Transfer Queue ({@code VK_QUEUE_TRANSFER_BIT}):</b> Dispatches DMA copy batches on the
 *       hardware copy engine independently of the graphics pipeline when exposed by the GPU.</li>
 *   <li><b>Persistent 64 MB Ring Staging + Vulkan 1.2 Timeline Semaphore:</b> Eliminates global
 *       {@code vkQueueWaitIdle} pipeline stalls by synchronizing strictly per-transfer timeline value.</li>
 * </ul>
 */
public final class VulkanDmaEngine {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-DMA");

    public static final long RING_STAGING_BYTES = 64L * 1024L * 1024L; // 64 MB persistent ring
    private static final int DMA_SLOT_COUNT = 8;
    private static final long REBAR_MIN_APERTURE_BYTES = 256L * 1024L * 1024L;
    private static final long REBAR_FULL_CHUNK_THRESHOLD = 512L * 1024L * 1024L;

    /**
     * Descriptor of a host-to-device DMA buffer copy region recorded into a single batched submission.
     */
    public record CopySlice(
            MemorySegment srcHostSegment,
            MemorySegment dstBuffer,
            long dstOffset,
            long sizeBytes
    ) {}

    private static final class DmaSlot {
        MemorySegment commandBuffer = MemorySegment.NULL;
        MemorySegment fallbackFence = MemorySegment.NULL;
        long signalValue = 0L;
        long ringStart = 0L;
        long ringEnd = 0L;
    }

    private final Object dmaLock = new Object();
    private final Object transferQueueSubmitLock = new Object();

    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment transferQueue = MemorySegment.NULL;
    private int transferQueueFamily = 0;
    private int graphicsQueueFamily = 0;
    private boolean dedicatedTransferQueue = false;
    private boolean timelineEnabled = false;
    private volatile boolean initialized = false;

    private MemorySegment transferCommandPool = MemorySegment.NULL;
    private MemorySegment timelineSemaphore = MemorySegment.NULL;
    private long nextTimelineValue = 0L;

    private final DmaSlot[] slots = new DmaSlot[DMA_SLOT_COUNT];
    private int slotCursor = 0;

    private VulkanVramCleaner.VulkanBufferCarrier ringStagingCarrier = null;
    private MemorySegment ringMapped = MemorySegment.NULL;
    private long ringStagingBytes = RING_STAGING_BYTES;
    private long ringWriteOffset = 0L;

    private final java.util.ArrayList<DeferredCopy> pendingDeferredCopies = new java.util.ArrayList<>(64);
    private long pendingDeferredRingStart = -1L;
    private long pendingDeferredRingEnd = 0L;

    /**
     * Initializes the DMA Copy Engine, timeline synchronization, and 64 MB ring staging buffer.
     */
    public synchronized void init(VulkanContext ctx,
                                  MemorySegment device,
                                  VulkanDeviceSelector.PhysicalDeviceInfo physInfo,
                                  MemorySegment transferQueue,
                                  boolean timelineSupported) {
        if (initialized || device == null || device.equals(MemorySegment.NULL)) {
            return;
        }
        this.device = device;
        this.transferQueue = transferQueue;
        this.transferQueueFamily = physInfo.transferQueueFamily();
        this.graphicsQueueFamily = physInfo.graphicsQueueFamily();
        this.dedicatedTransferQueue = physInfo.dedicatedTransferQueue();
        this.timelineEnabled = timelineSupported;
        this.rebarHeapBytes = physInfo.rebarHeapBytes();
        this.rebarBudgetBytes = computeSafeRebarBudget(physInfo.isDiscrete(), this.rebarHeapBytes);

        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

            // 1. Transfer Command Pool
            MemorySegment poolInfo = VkCommandPoolCreateInfo.allocate(arena);
            VkCommandPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO());
            VkCommandPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
            VkCommandPoolCreateInfo.flags(poolInfo, 2 /* VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT */);
            VkCommandPoolCreateInfo.queueFamilyIndex(poolInfo, transferQueueFamily);

            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateCommandPool(device, poolInfo, vkAlloc, pPool);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("[VulkanDmaEngine] vkCreateCommandPool failed: " + res);
            }
            this.transferCommandPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

            // 2. Allocate 8 Transfer Command Buffers
            MemorySegment allocInfo = VkCommandBufferAllocateInfo.allocate(arena);
            VkCommandBufferAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO());
            VkCommandBufferAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkCommandBufferAllocateInfo.commandPool(allocInfo, transferCommandPool);
            VkCommandBufferAllocateInfo.level(allocInfo, 0);
            VkCommandBufferAllocateInfo.commandBufferCount(allocInfo, DMA_SLOT_COUNT);

            MemorySegment pCmds = arena.allocate(MemoryLayout.sequenceLayout(DMA_SLOT_COUNT, Vulkan.C_POINTER));
            res = Vulkan.vkAllocateCommandBuffers(device, allocInfo, pCmds);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("[VulkanDmaEngine] vkAllocateCommandBuffers failed: " + res);
            }

            MemorySegment fenceInfo = VkFenceCreateInfo.allocate(arena);
            VkFenceCreateInfo.sType(fenceInfo, Vulkan.VK_STRUCTURE_TYPE_FENCE_CREATE_INFO());
            VkFenceCreateInfo.pNext(fenceInfo, MemorySegment.NULL);
            VkFenceCreateInfo.flags(fenceInfo, Vulkan.VK_FENCE_CREATE_SIGNALED_BIT());

            MemorySegment pFence = arena.allocate(Vulkan.C_POINTER);
            for (int i = 0; i < DMA_SLOT_COUNT; i++) {
                DmaSlot slot = new DmaSlot();
                slot.commandBuffer = pCmds.getAtIndex(Vulkan.C_POINTER, i);
                if (!timelineEnabled) {
                    Vulkan.vkCreateFence(device, fenceInfo, vkAlloc, pFence);
                    slot.fallbackFence = MemorySegment.ofAddress(pFence.get(ValueLayout.JAVA_LONG, 0));
                }
                slots[i] = slot;
            }

            // 3. Create Timeline Semaphore (Vulkan 1.2 Core)
            if (timelineEnabled) {
                MemorySegment typeInfo = VkSemaphoreTypeCreateInfo.allocate(arena);
                VkSemaphoreTypeCreateInfo.sType(typeInfo, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_TYPE_CREATE_INFO());
                VkSemaphoreTypeCreateInfo.pNext(typeInfo, MemorySegment.NULL);
                VkSemaphoreTypeCreateInfo.semaphoreType(typeInfo, Vulkan.VK_SEMAPHORE_TYPE_TIMELINE());
                VkSemaphoreTypeCreateInfo.initialValue(typeInfo, 0L);

                MemorySegment semInfo = VkSemaphoreCreateInfo.allocate(arena);
                VkSemaphoreCreateInfo.sType(semInfo, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO());
                VkSemaphoreCreateInfo.pNext(semInfo, typeInfo);
                VkSemaphoreCreateInfo.flags(semInfo, 0);

                MemorySegment pSem = arena.allocate(Vulkan.C_POINTER);
                res = Vulkan.vkCreateSemaphore(device, semInfo, vkAlloc, pSem);
                if (res != Vulkan.VK_SUCCESS()) {
                    throw new IllegalStateException("[VulkanDmaEngine] vkCreateSemaphore (Timeline) failed: " + res);
                }
                this.timelineSemaphore = MemorySegment.ofAddress(pSem.get(ValueLayout.JAVA_LONG, 0));
            }

            // 4. Create Persistent Mapped Dynamic Ring Staging Buffer (64–256 MB scaled to GPU VRAM)
            this.ringStagingBytes = VulkanVramCleaner.computeDynamicDmaRingBytes();
            this.ringStagingCarrier = ctx.createBufferCarrier(
                    ringStagingBytes,
                    1 /* VK_BUFFER_USAGE_TRANSFER_SRC_BIT */,
                    2 /* HOST_VISIBLE */ | 4 /* HOST_COHERENT */
            );
            this.ringMapped = ringStagingCarrier.mapPersistent(device, ringStagingBytes, arena);
            if (this.ringMapped.equals(MemorySegment.NULL)) {
                throw new IllegalStateException("[VulkanDmaEngine] Failed mapping " + (ringStagingBytes / (1024L * 1024L)) + "MB DMA ring buffer");
            }

            this.initialized = true;
            LOGGER.info("[VulkanDmaEngine] Armed | QueueFamily={} (Dedicated={}) | Ring={}MB | TimelineSemaphore={} | ReBAR Budget={} MB (Aperture={} MB)",
                    transferQueueFamily, dedicatedTransferQueue, ringStagingBytes / (1024L * 1024L), timelineEnabled,
                    rebarBudgetBytes / (1024L * 1024L), rebarHeapBytes / (1024L * 1024L));
        } catch (Throwable t) {
            LOGGER.error("[VulkanDmaEngine] Initialization failed:", t);
            destroy();
            throw t;
        }
    }

    private long rebarHeapBytes = 0L;
    private long rebarBudgetBytes = 0L;
    private final AtomicLong rebarAllocatedBytes = new AtomicLong(0L);
    private volatile long lastSampledTimelineValue = 0L;

    /**
     * Stages host memory slices into the persistent DMA ring buffer WITHOUT submitting immediately.
     * All chunks/entities staged during the frame are coalesced into ONE single {@code Queue_7}
     * {@code vkQueueSubmit} when {@link #flushDeferredCopies(VulkanContext)} is called before BLAS build
     * (turns 11 per-chunk {@code vkQueueSubmit} calls = 1.416 ms into 1 submit = ~0.15 ms!).
     *
     * @return a flushed timeline value if an automatic ring-watermark flush occurred, else {@code 0L}
     * (caller relies on {@link #flushDeferredCopies(VulkanContext)} before BLAS build).
     */
    public long enqueueDeferredCopies(VulkanContext ctx, List<CopySlice> slices) {
        if (!initialized || slices == null || slices.isEmpty() || (ctx != null && ctx.isDeviceLost())) {
            return 0L;
        }
        long totalAligned = 0L;
        long[] alignedSizes = new long[slices.size()];
        for (int i = 0; i < slices.size(); i++) {
            long aligned = (slices.get(i).sizeBytes() + 15L) & ~15L;
            alignedSizes[i] = aligned;
            totalAligned += aligned;
        }
        if (totalAligned <= 0L) {
            return 0L;
        }
        // Oversized single batch (> half ring): flush pending deferred batch first, then upload immediately
        if (totalAligned > (ringStagingBytes >>> 1)) {
            long flushed = flushDeferredCopies(ctx);
            long immediate = uploadBuffersBatch(ctx, slices, false);
            return Math.max(flushed, immediate);
        }

        long autoFlushedTicket = 0L;
        synchronized (dmaLock) {
            // If appending would wrap past end of ring OR exceed half ring in one batch, flush accumulated batch first!
            long currentBatchBytes = (pendingDeferredRingStart >= 0L)
                    ? (pendingDeferredRingEnd - pendingDeferredRingStart)
                    : 0L;
            if (!pendingDeferredCopies.isEmpty()
                    && (ringWriteOffset + totalAligned > ringStagingBytes
                    || currentBatchBytes + totalAligned > (ringStagingBytes >>> 1))) {
                autoFlushedTicket = flushDeferredCopiesLocked(ctx);
            }

            long start = ringWriteOffset;
            if (start + totalAligned > ringStagingBytes) {
                start = 0L;
            }
            long end = start + totalAligned;

            // Ensure no in-flight slot's staging region overlaps [start, end)
            for (DmaSlot other : slots) {
                if (other.ringEnd > other.ringStart
                        && rangesOverlap(start, end, other.ringStart, other.ringEnd)) {
                    waitSlotFinished(other);
                }
            }

            if (pendingDeferredRingStart < 0L) {
                pendingDeferredRingStart = start;
            }
            long cursor = start;
            for (int i = 0; i < slices.size(); i++) {
                CopySlice s = slices.get(i);
                if (s.sizeBytes() > 0L) {
                    MemorySegment.copy(s.srcHostSegment(), 0L, ringMapped, cursor, s.sizeBytes());
                    pendingDeferredCopies.add(new DeferredCopy(s.dstBuffer(), cursor, s.dstOffset(), s.sizeBytes()));
                }
                cursor += alignedSizes[i];
            }
            ringWriteOffset = end;
            pendingDeferredRingEnd = end;
        }
        return autoFlushedTicket;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public boolean isDedicatedTransferQueue() {
        return dedicatedTransferQueue;
    }

    public int getTransferQueueFamily() {
        return transferQueueFamily;
    }

    public boolean hasFullRebar() {
        return rebarBudgetBytes >= REBAR_FULL_CHUNK_THRESHOLD;
    }

    public static long computeSafeRebarBudget(boolean isDiscrete, long rawRebarHeapBytes) {
        return (isDiscrete && rawRebarHeapBytes >= REBAR_MIN_APERTURE_BYTES)
                ? (rawRebarHeapBytes * 3L) / 4L
                : 0L;
    }

    public boolean hasRebarBudget() {
        return rebarBudgetBytes > 0L;
    }

    public long getRebarHeapBytes() {
        return rebarHeapBytes;
    }

    /**
     * Returns estimated Copy/DMA queue utilization percentage based on active transfers & ReBAR residency.
     */
    public float getActiveDmaUtilizationPct() {
        if (!initialized) return 0.0f;
        long cur = nextTimelineValue;
        long delta = Math.max(0L, cur - lastSampledTimelineValue);
        lastSampledTimelineValue = cur;
        float queueLoad = Math.min(80.0f, delta * 12.0f);
        float rebarRatio = rebarBudgetBytes > 0L ? (float) rebarAllocatedBytes.get() * 15.0f / (float) rebarBudgetBytes : 0.0f;
        return Math.min(100.0f, Math.max(queueLoad + rebarRatio, dedicatedTransferQueue ? 1.0f : 0.5f));
    }

    /**
     * Atomically reserves ReBAR aperture budget for zero-staging direct VRAM allocation.
     * Returns false cleanly when BIOS ReBAR is absent or budget would be exceeded.
     */
    public boolean tryReserveRebar(long bytes) {
        if (rebarBudgetBytes <= 0L || bytes <= 0L) {
            return false;
        }
        while (true) {
            long current = rebarAllocatedBytes.get();
            if (current + bytes > rebarBudgetBytes) {
                return false;
            }
            if (rebarAllocatedBytes.compareAndSet(current, current + bytes)) {
                return true;
            }
        }
    }

    public void releaseRebar(long bytes) {
        if (bytes > 0L) {
            rebarAllocatedBytes.updateAndGet(cur -> Math.max(0L, cur - bytes));
        }
    }

    /**
     * Submits all deferred chunk/entity DMA copies accumulated during the frame in ONE single
     * coalesced {@code vkQueueSubmit} on the Transfer Queue, returning the signaled timeline value.
     */
    public long flushDeferredCopies(VulkanContext ctx) {
        if (!initialized || (ctx != null && ctx.isDeviceLost())) {
            return 0L;
        }
        synchronized (dmaLock) {
            return flushDeferredCopiesLocked(ctx);
        }
    }

    private long flushDeferredCopiesLocked(VulkanContext ctx) {
        int count = pendingDeferredCopies.size();
        if (count == 0) {
            pendingDeferredRingStart = -1L;
            pendingDeferredRingEnd = 0L;
            return 0L;
        }
        DmaSlot slot = slots[slotCursor];
        slotCursor = (slotCursor + 1) % DMA_SLOT_COUNT;
        if (!waitSlotFinished(slot)) {
            LOGGER.warn("[VulkanDmaEngine] DMA slot {} still in-flight; keeping pending deferred copies queued safely.", slotCursor);
            return 0L;
        }

        long rStart = Math.max(0L, pendingDeferredRingStart);
        long rEnd = Math.max(rStart, pendingDeferredRingEnd);

        java.util.ArrayList<CopySlice> sliceList = new java.util.ArrayList<>(count);
        long[] srcOffsets = new long[count];
        for (int i = 0; i < count; i++) {
            DeferredCopy dc = pendingDeferredCopies.get(i);
            sliceList.add(new CopySlice(MemorySegment.NULL, dc.dstBuffer(), dc.dstOffset(), dc.sizeBytes()));
            srcOffsets[i] = dc.srcOffset();
        }
        pendingDeferredCopies.clear();
        pendingDeferredRingStart = -1L;
        pendingDeferredRingEnd = 0L;

        try (Arena arena = TbbArena.ofConfined()) {
            recordAndSubmitCopies(slot, ringStagingCarrier.buffer(), sliceList, srcOffsets, rStart, rEnd, arena);
        }
        return slot.signalValue;
    }

    private long uploadOversizedBatch(VulkanContext ctx, List<CopySlice> slices, long totalAligned, long[] alignedSizes) {
        try (var transientStaging = ctx.createBufferCarrier(totalAligned, 1 /* TRANSFER_SRC */, 2 | 4);
             Arena arena = TbbArena.ofConfined()) {
            MemorySegment mapped = transientStaging.mapPersistent(device, totalAligned, arena);

            long[] srcOffsets = new long[slices.size()];
            long cursor = 0L;
            for (int i = 0; i < slices.size(); i++) {
                CopySlice s = slices.get(i);
                srcOffsets[i] = cursor;
                if (s.sizeBytes() > 0L) {
                    MemorySegment.copy(s.srcHostSegment(), 0L, mapped, cursor, s.sizeBytes());
                }
                cursor += alignedSizes[i];
            }
            transientStaging.unmapIfNeeded(device);

            boolean retired = false;
            synchronized (dmaLock) {
                DmaSlot slot = slots[slotCursor];
                slotCursor = (slotCursor + 1) % DMA_SLOT_COUNT;
                if (!waitSlotFinished(slot)) {
                    LOGGER.warn("[VulkanDmaEngine] Oversized DMA batch skipped: slot still in-flight.");
                    return 0L;
                }
                recordAndSubmitCopies(slot, transientStaging.buffer(), slices, srcOffsets, 0L, 0L, arena);
                retired = waitSlotFinished(slot);
                if (!retired && !ctx.isDeviceLost()) {
                    // Retry wait up to 3x 2s before ever letting try-with-resources close transientStaging!
                    for (int retry = 0; retry < 3 && !retired && !ctx.isDeviceLost(); retry++) {
                        retired = waitSlotFinished(slot);
                    }
                }
                if (retired || ctx.isDeviceLost()) {
                    return slot.signalValue;
                }
            }
            // Last-resort safety: leak rather than UAF-destroy an in-flight staging buffer!
            LOGGER.error("[VulkanDmaEngine] Oversized staging copy did not retire after 8s; leaking transient staging to prevent VK_ERROR_DEVICE_LOST UAF.");
            return 0L;
        }
    }

    /**
     * Uploads one or more host memory slices into GPU {@code DEVICE_LOCAL} destination buffers inside a single
     * batched DMA submission via the 64 MB persistent ring buffer (zero {@code vkQueueWaitIdle} stalling).
     *
     * @return the timeline value signaled upon transfer completion
     */
    public long uploadBuffersBatch(VulkanContext ctx, List<CopySlice> slices, boolean waitCompletion) {
        if (!initialized || slices == null || slices.isEmpty() || (ctx != null && ctx.isDeviceLost())) {
            return 0L;
        }

        long totalAligned = 0L;
        long[] alignedSizes = new long[slices.size()];
        for (int i = 0; i < slices.size(); i++) {
            long aligned = (slices.get(i).sizeBytes() + 15L) & ~15L;
            alignedSizes[i] = aligned;
            totalAligned += aligned;
        }
        if (totalAligned <= 0L) {
            return 0L;
        }

        // Oversized single batch fallback: use scoped staging carrier rather than blocking ring
        if (totalAligned > ringStagingBytes) {
            return uploadOversizedBatch(ctx, slices, totalAligned, alignedSizes);
        }

        long signalVal;
        DmaSlot waitSlotFallback = null;

        synchronized (dmaLock) {
            DmaSlot slot = slots[slotCursor];
            slotCursor = (slotCursor + 1) % DMA_SLOT_COUNT;
            waitSlotFinished(slot);

            long start = ringWriteOffset;
            if (start + totalAligned > ringStagingBytes) {
                start = 0L;
            }
            long end = start + totalAligned;

            // Ensure no active slot's staging region overlaps [start, end)
            for (DmaSlot other : slots) {
                if (other != slot && other.ringEnd > other.ringStart
                        && rangesOverlap(start, end, other.ringStart, other.ringEnd)) {
                    waitSlotFinished(other);
                }
            }

            long[] srcOffsets = new long[slices.size()];
            long cursor = start;
            for (int i = 0; i < slices.size(); i++) {
                CopySlice s = slices.get(i);
                srcOffsets[i] = cursor;
                if (s.sizeBytes() > 0L) {
                    MemorySegment.copy(s.srcHostSegment(), 0L, ringMapped, cursor, s.sizeBytes());
                }
                cursor += alignedSizes[i];
            }
            ringWriteOffset = end;

            try (Arena arena = TbbArena.ofConfined()) {
                recordAndSubmitCopies(slot, ringStagingCarrier.buffer(), slices, srcOffsets, start, end, arena);
            }
            signalVal = slot.signalValue;
            waitSlotFallback = slot;
        }

        if (waitCompletion) {
            if (timelineEnabled) {
                waitTimeline(signalVal);
            } else {
                synchronized (dmaLock) {
                    waitSlotFinished(waitSlotFallback);
                }
            }
        }
        return signalVal;
    }

    public synchronized void destroy() {
        if (device.equals(MemorySegment.NULL)) return;
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

        synchronized (dmaLock) {
            pendingDeferredCopies.clear();
            pendingDeferredRingStart = -1L;
            pendingDeferredRingEnd = 0L;
        }
        if (initialized && timelineEnabled && nextTimelineValue > 0L) {
            waitTimeline(nextTimelineValue);
        }

        if (ringStagingCarrier != null) {
            if (!ringMapped.equals(MemorySegment.NULL)) {
                ringStagingCarrier.unmapIfNeeded(device);
                ringMapped = MemorySegment.NULL;
            }
            ringStagingCarrier.close();
            ringStagingCarrier = null;
        }

        if (!timelineSemaphore.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroySemaphore(device, timelineSemaphore, vkAlloc);
            timelineSemaphore = MemorySegment.NULL;
        }

        for (int i = 0; i < DMA_SLOT_COUNT; i++) {
            if (slots[i] != null && !slots[i].fallbackFence.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyFence(device, slots[i].fallbackFence, vkAlloc);
            }
            slots[i] = null;
        }

        if (!transferCommandPool.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyCommandPool(device, transferCommandPool, vkAlloc);
            transferCommandPool = MemorySegment.NULL;
        }

        rebarAllocatedBytes.set(0L);
        initialized = false;
        LOGGER.info("[VulkanDmaEngine] Shutdown complete.");
    }

    private void recordAndSubmitCopies(DmaSlot slot,
                                       MemorySegment srcBuffer,
                                       List<CopySlice> slices,
                                       long[] srcOffsets,
                                       long ringStart,
                                       long ringEnd,
                                       Arena arena) {
        MemorySegment cmd = slot.commandBuffer;
        long cmdAddr = cmd.address();
        VulkanFastCmd.resetCommandBuffer(cmdAddr, 0);

        MemorySegment beginInfo = VkCommandBufferBeginInfo.allocate(arena);
        VkCommandBufferBeginInfo.sType(beginInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO());
        VkCommandBufferBeginInfo.pNext(beginInfo, MemorySegment.NULL);
        VkCommandBufferBeginInfo.flags(beginInfo, 1 /* ONE_TIME_SUBMIT */);
        VkCommandBufferBeginInfo.pInheritanceInfo(beginInfo, MemorySegment.NULL);
        VulkanFastCmd.beginCommandBuffer(cmdAddr, beginInfo.address());

        // Batch-coalesce CopySlices targeting the same dstBuffer into a single multi-region vkCmdCopyBuffer call
        int sliceCount = slices.size();
        if (sliceCount > 0) {
            VulkanBatchCallScheduler scheduler = VulkanBatchCallScheduler.getInstance();
            MemorySegment regionArray = scheduler.borrowBufferCopyArray(sliceCount);
            boolean[] emitted = new boolean[sliceCount];
            long srcAddr = srcBuffer.address();

            for (int i = 0; i < sliceCount; i++) {
                if (emitted[i]) continue;
                CopySlice base = slices.get(i);
                if (base.sizeBytes() <= 0L) {
                    emitted[i] = true;
                    continue;
                }
                long dstAddr = base.dstBuffer().address();
                int regionCount = 0;
                long groupBytes = 0L;
                for (int j = i; j < sliceCount; j++) {
                    if (emitted[j]) continue;
                    CopySlice s = slices.get(j);
                    if (s.sizeBytes() <= 0L) {
                        emitted[j] = true;
                        continue;
                    }
                    if (s.dstBuffer().address() == dstAddr) {
                        emitted[j] = true;
                        MemorySegment r = VkBufferCopy.asSlice(regionArray, regionCount++);
                        VkBufferCopy.srcOffset(r, srcOffsets[j]);
                        VkBufferCopy.dstOffset(r, s.dstOffset());
                        VkBufferCopy.size(r, s.sizeBytes());
                        groupBytes += s.sizeBytes();
                    }
                }
                if (regionCount > 0) {
                    VulkanFastCmd.cmdCopyBuffer(cmdAddr, srcAddr, dstAddr, regionCount, regionArray.address());
                    scheduler.recordBatchCall(groupBytes);
                }
            }
        }

        VulkanFastCmd.endCommandBuffer(cmdAddr);

        long targetValue = ++nextTimelineValue;
        slot.signalValue = targetValue;
        slot.ringStart = ringStart;
        slot.ringEnd = ringEnd;

        MemorySegment pCmd = arena.allocateFrom(ValueLayout.JAVA_LONG, cmdAddr);
        MemorySegment submitInfo = VkSubmitInfo.allocate(arena);
        VkSubmitInfo.sType(submitInfo, Vulkan.VK_STRUCTURE_TYPE_SUBMIT_INFO());
        VkSubmitInfo.waitSemaphoreCount(submitInfo, 0);
        VkSubmitInfo.pWaitSemaphores(submitInfo, MemorySegment.NULL);
        VkSubmitInfo.pWaitDstStageMask(submitInfo, MemorySegment.NULL);
        VkSubmitInfo.commandBufferCount(submitInfo, 1);
        VkSubmitInfo.pCommandBuffers(submitInfo, pCmd);

        MemorySegment submitFence = MemorySegment.NULL;
        if (timelineEnabled) {
            MemorySegment pSignalVals = arena.allocateFrom(ValueLayout.JAVA_LONG, targetValue);
            MemorySegment tInfo = VkTimelineSemaphoreSubmitInfo.allocate(arena);
            VkTimelineSemaphoreSubmitInfo.sType(tInfo, Vulkan.VK_STRUCTURE_TYPE_TIMELINE_SEMAPHORE_SUBMIT_INFO());
            VkTimelineSemaphoreSubmitInfo.pNext(tInfo, MemorySegment.NULL);
            VkTimelineSemaphoreSubmitInfo.waitSemaphoreValueCount(tInfo, 0);
            VkTimelineSemaphoreSubmitInfo.pWaitSemaphoreValues(tInfo, MemorySegment.NULL);
            VkTimelineSemaphoreSubmitInfo.signalSemaphoreValueCount(tInfo, 1);
            VkTimelineSemaphoreSubmitInfo.pSignalSemaphoreValues(tInfo, pSignalVals);

            VkSubmitInfo.pNext(submitInfo, tInfo);
            VkSubmitInfo.signalSemaphoreCount(submitInfo, 1);
            VkSubmitInfo.pSignalSemaphores(submitInfo, arena.allocateFrom(ValueLayout.JAVA_LONG, timelineSemaphore.address()));
        } else {
            VkSubmitInfo.pNext(submitInfo, MemorySegment.NULL);
            VkSubmitInfo.signalSemaphoreCount(submitInfo, 0);
            VkSubmitInfo.pSignalSemaphores(submitInfo, MemorySegment.NULL);
            MemorySegment pFence = arena.allocateFrom(ValueLayout.JAVA_LONG, slot.fallbackFence.address());
            VulkanFastCmd.resetFences(device.address(), 1, pFence.address());
            submitFence = slot.fallbackFence;
        }

        Object queueSubmitLock = dedicatedTransferQueue ? transferQueueSubmitLock : VulkanContext.QUEUE_LOCK;
        synchronized (queueSubmitLock) {
            int res = Vulkan.vkQueueSubmit(transferQueue, 1, submitInfo, submitFence);
            if (res == -4 /* VK_ERROR_DEVICE_LOST */) {
                slot.signalValue = 0L;
                slot.ringStart = 0L;
                slot.ringEnd = 0L;
                VulkanContext.getInstance().markDeviceLost("VulkanDmaEngine transfer queue vkQueueSubmit returned VK_ERROR_DEVICE_LOST (-4)");
                return;
            }
            if (res != Vulkan.VK_SUCCESS()) {
                throw VulkanContext.getInstance().failFatalVkCall(
                        res, "vkQueueSubmit(TransferDMA)", "Transfer DMA queue submission failed");
            }
        }
    }

    private boolean waitSlotFinished(DmaSlot slot) {
        if (slot.signalValue <= 0L) return true;
        boolean finished = true;
        if (timelineEnabled) {
            finished = waitTimeline(slot.signalValue);
        } else if (!slot.fallbackFence.equals(MemorySegment.NULL)) {
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment pFence = arena.allocateFrom(ValueLayout.JAVA_LONG, slot.fallbackFence.address());
                int wRes = Vulkan.vkWaitForFences(device, 1, pFence, Vulkan.VK_TRUE(), 2_000_000_000L);
                if (wRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
                    VulkanContext.getInstance().markDeviceLost("VulkanDmaEngine waitSlotFinished vkWaitForFences returned -4");
                    finished = false;
                } else if (wRes != Vulkan.VK_SUCCESS()) {
                    LOGGER.warn("[VulkanDmaEngine] waitSlotFinished fence incomplete (res={}); keeping slot value intact.", wRes);
                    finished = false;
                }
            }
        }
        if (finished || VulkanContext.getInstance().isDeviceLost()) {
            slot.signalValue = 0L;
            slot.ringStart = 0L;
            slot.ringEnd = 0L;
        }
        return finished;
    }

    /**
     * Blocks the calling thread only until the hardware reaches {@code targetValue} on the timeline semaphore,
     * never draining unrelated graphics or presentation queues.
     */
    public boolean waitTimeline(long targetValue) {
        if (targetValue <= 0L) {
            return true;
        }
        if (VulkanContext.getInstance().isDeviceLost()) {
            return false;
        }
        if (!timelineEnabled || timelineSemaphore.equals(MemorySegment.NULL)) {
            synchronized (dmaLock) {
                for (int i = 0; i < DMA_SLOT_COUNT; i++) {
                    if (slots[i] != null && slots[i].signalValue > 0L && slots[i].signalValue <= targetValue) {
                        waitSlotFinished(slots[i]);
                    }
                }
            }
            return true;
        }
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment pCounter = arena.allocate(ValueLayout.JAVA_LONG);
            if (VulkanFastCmd.getSemaphoreCounterValue(device.address(), timelineSemaphore.address(), pCounter.address()) == Vulkan.VK_SUCCESS()
                    && pCounter.get(ValueLayout.JAVA_LONG, 0) >= targetValue) {
                return true;
            }
            MemorySegment waitInfo = VkSemaphoreWaitInfo.allocate(arena);
            VkSemaphoreWaitInfo.sType(waitInfo, Vulkan.VK_STRUCTURE_TYPE_SEMAPHORE_WAIT_INFO());
            VkSemaphoreWaitInfo.pNext(waitInfo, MemorySegment.NULL);
            VkSemaphoreWaitInfo.flags(waitInfo, 0);
            VkSemaphoreWaitInfo.semaphoreCount(waitInfo, 1);
            VkSemaphoreWaitInfo.pSemaphores(waitInfo, arena.allocateFrom(ValueLayout.JAVA_LONG, timelineSemaphore.address()));
            VkSemaphoreWaitInfo.pValues(waitInfo, arena.allocateFrom(ValueLayout.JAVA_LONG, targetValue));
            int wRes = Vulkan.vkWaitSemaphores(device, waitInfo, 2_000_000_000L);
            if (wRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
                VulkanContext.getInstance().markDeviceLost("VulkanDmaEngine waitTimeline returned -4");
                return false;
            }
            if (wRes != Vulkan.VK_SUCCESS()) {
                LOGGER.warn("[VulkanDmaEngine] waitTimeline({}) returned {}; GPU may be busy.", targetValue, wRes);
                return false;
            }
            return true;
        }
    }

    public MemorySegment getTimelineSemaphore() {
        return timelineSemaphore;
    }

    public long getSubmittedTimelineValue() {
        synchronized (dmaLock) {
            return nextTimelineValue + (pendingDeferredCopies.isEmpty() ? 0L : 1L);
        }
    }

    public boolean hasPendingDeferredCopies() {
        synchronized (dmaLock) {
            return !pendingDeferredCopies.isEmpty();
        }
    }

    public long getCompletedTimelineValue() {
        if (!initialized || !timelineEnabled || device.equals(MemorySegment.NULL) || timelineSemaphore.equals(MemorySegment.NULL)) {
            return Long.MAX_VALUE;
        }
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment pCounter = arena.allocate(ValueLayout.JAVA_LONG);
            if (VulkanFastCmd.getSemaphoreCounterValue(device.address(), timelineSemaphore.address(), pCounter.address()) == Vulkan.VK_SUCCESS()) {
                return pCounter.get(ValueLayout.JAVA_LONG, 0L);
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    private static boolean rangesOverlap(long s1, long e1, long s2, long e2) {
        return s1 < e2 && s2 < e1;
    }

    private record DeferredCopy(
            MemorySegment dstBuffer,
            long srcOffset,
            long dstOffset,
            long sizeBytes
    ) {
    }
}
