package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.jing_zero.hardware.HardwareMonitor;
import net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.vulkan.VkBufferCopy;
import net.chiretallyn.vulkan.VkImageMemoryBarrier;
import net.chiretallyn.vulkan.VkWriteDescriptorSet;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * <h1>VulkanBatchCallScheduler</h1>
 * Automatic Adaptive Batch-Call Optimizer &amp; Persistent Off-Heap Command Staging Pool for Vulkan FFM.
 * <p>
 * Enforces the golden law of Panama FFM GPU drivers:
 * <b>minimize FFM call frequency while maximizing payload density per call</b>, dynamically tuning
 * batch budgets every frame from live CPU record latency, GPU timestamp frame time, and bytes/call density.
 * <ul>
 *   <li>Balances BLAS build &amp; compaction batch budgets per frame (2..24 builds, 2..16 compactions) so chunk
 *       streaming never causes frame-time spikes while draining queues rapidly when GPU headroom exists.</li>
 *   <li>Balances deferred texture upload batch size (up to 32 MB staging coalesced into 1 pre-barrier + N copies + 1 post-barrier).</li>
 *   <li>Tracks draw-call coalescing efficiency (raw Blaze3D draws vs merged Vulkan draws + indirect multi-draws).</li>
 *   <li>Dynamically adapts {@link GpuDataVectorAccelerator} TBB parallelization thresholds based on frame pressure.</li>
 *   <li>Provides persistent {@link TbbArena}-backed off-heap scratch arrays (barriers, buffer copy regions,
 *       descriptor writes) eliminating per-frame {@code Arena} churn across Vulkan recording loops.</li>
 * </ul>
 */
public final class VulkanBatchCallScheduler {

    private static final VulkanBatchCallScheduler INSTANCE = new VulkanBatchCallScheduler();

    public static VulkanBatchCallScheduler getInstance() {
        return INSTANCE;
    }

    // Target frame budget (default 120 FPS = 8.33 ms; auto-scales gently around GPU/CPU load)
    private static final float DEFAULT_TARGET_FRAME_MS = 8.33f;

    private final ThreadLocal<ThreadScratch> threadScratch = ThreadLocal.withInitial(ThreadScratch::new);

    public MemorySegment borrowImageBarrierArray(int requiredCount) {
        return threadScratch.get().borrowBarriers(requiredCount);
    }

    // Frame accumulators (reset at beginFrame, published at endFrame)
    private long frameStartNs = 0L;
    private int frameFfmBatchCalls = 0;
    private long framePayloadBytes = 0L;
    private int frameRawDraws = 0;
    private int frameCoalescedDraws = 0;
    private int frameDeferredTexUploads = 0;
    private int frameBarriersSubmitted = 0;
    private int frameBarriersCoalesced = 0;
    private int frameBlasBuilt = 0;
    private int frameBlasCompacted = 0;
    private int frameTlasRefits = 0;
    private int frameTlasRebuilds = 0;

    // Adaptive budgets (volatile for lock-free read by subsystems)
    private volatile int maxBlasBuildsPerFrame = 8;
    private volatile int maxBlasCompactionsPerFrame = 6;
    private volatile long maxTextureUploadBytesPerFrame = 16L * 1024L * 1024L;
    private volatile int maxTextureUploadsPerFrame = 64;
    private final int indirectDrawMergeThreshold = 4;
    private final int tlasMaxRefitsBeforeRebuild = 64;

    // Smoothed telemetry metrics (EMA)
    private volatile float emaCpuRecordMs = 1.0f;
    private volatile float emaGpuFrameMs = 4.0f;
    private volatile double emaBytesPerFfmCall = 65536.0;
    private volatile float lastDrawCoalesceRatio = 1.0f;
    private volatile long totalFramesScheduled = 0L;

    private VulkanBatchCallScheduler() {
    }

    public void beginFrame() {
        frameStartNs = System.nanoTime();
        frameFfmBatchCalls = 0;
        framePayloadBytes = 0L;
        frameRawDraws = 0;
        frameCoalescedDraws = 0;
        frameDeferredTexUploads = 0;
        frameBarriersSubmitted = 0;
        frameBarriersCoalesced = 0;
        frameBlasBuilt = 0;
        frameBlasCompacted = 0;
        frameTlasRefits = 0;
        frameTlasRebuilds = 0;
    }

    public void recordBatchCall(long payloadBytes) {
        frameFfmBatchCalls++;
        if (payloadBytes > 0L) {
            framePayloadBytes += payloadBytes;
        }
    }

    public void recordDrawStats(int rawDraws, int coalescedDraws, long vertexAndIndexBytes) {
        frameRawDraws += rawDraws;
        frameCoalescedDraws += coalescedDraws;
        frameFfmBatchCalls += Math.max(0, coalescedDraws);
        framePayloadBytes += Math.max(0L, vertexAndIndexBytes);
    }

    public void recordTextureBatch(int uploadCount, long totalBytes, int ffmCallsIssued) {
        frameDeferredTexUploads += uploadCount;
        framePayloadBytes += Math.max(0L, totalBytes);
        frameFfmBatchCalls += Math.max(0, ffmCallsIssued);
    }

    public void recordBarrierBatch(int barriersInSingleCall) {
        if (barriersInSingleCall <= 0) return;
        frameFfmBatchCalls++;
        frameBarriersSubmitted++;
        if (barriersInSingleCall > 1) {
            frameBarriersCoalesced += (barriersInSingleCall - 1);
        }
    }

    public void recordBlasBatch(int builtCount, int compactedCount, long totalBytes) {
        frameBlasBuilt += builtCount;
        frameBlasCompacted += compactedCount;
        if (builtCount > 0) frameFfmBatchCalls++;
        if (compactedCount > 0) frameFfmBatchCalls += compactedCount;
        framePayloadBytes += Math.max(0L, totalBytes);
    }

    public void recordTlasDecision(boolean wasRefit, long instanceBytes) {
        if (wasRefit) frameTlasRefits++;
        else frameTlasRebuilds++;
        frameFfmBatchCalls++;
        framePayloadBytes += Math.max(0L, instanceBytes);
    }

    /**
     * Completes the current frame sample and adapts batch budgets &amp; TBB thresholds via closed-loop control.
     */
    public void endFrame() {
        float cpuMs = (frameStartNs != 0L) ? ((System.nanoTime() - frameStartNs) * 1e-6f) : emaCpuRecordMs;
        float gpuMs = HardwareMonitor.vulkanTimestampActive && HardwareMonitor.vulkanGpuFrameTimeMs > 0.01f
                ? HardwareMonitor.vulkanGpuFrameTimeMs
                : cpuMs;
        endFrameWithMeasuredTimings(cpuMs, gpuMs);
    }

    /**
     * Deterministic entrypoint for both live runtime and unit tests to step the adaptive scheduler.
     */
    public void endFrameWithMeasuredTimings(float cpuRecordMs, float gpuFrameMs) {
        float clampedCpu = Math.max(0.05f, Math.min(250.0f, cpuRecordMs));
        float clampedGpu = Math.max(0.05f, Math.min(250.0f, gpuFrameMs));

        emaCpuRecordMs = emaCpuRecordMs * 0.85f + clampedCpu * 0.15f;
        emaGpuFrameMs = emaGpuFrameMs * 0.85f + clampedGpu * 0.15f;

        if (frameFfmBatchCalls > 0) {
            double density = (double) framePayloadBytes / (double) frameFfmBatchCalls;
            emaBytesPerFfmCall = emaBytesPerFfmCall * 0.85 + density * 0.15;
        }
        if (frameRawDraws > 0 && frameCoalescedDraws > 0) {
            lastDrawCoalesceRatio = (float) frameRawDraws / (float) frameCoalescedDraws;
        }

        float worstMs = Math.max(emaCpuRecordMs, emaGpuFrameMs);
        float loadRatio = worstMs / DEFAULT_TARGET_FRAME_MS;

        // Closed-loop adaptive budget tuning:
        // - Under heavy load (>1.35x target): tighten BLAS/compaction/texture budgets per frame to keep frametimes silky smooth
        // - With ample headroom (<0.75x target): expand batch density per FFM call to drain queues faster
        if (loadRatio > 1.35f) {
            maxBlasBuildsPerFrame = Math.max(2, maxBlasBuildsPerFrame - 2);
            maxBlasCompactionsPerFrame = Math.max(2, maxBlasCompactionsPerFrame - 1);
            maxTextureUploadsPerFrame = Math.max(16, maxTextureUploadsPerFrame - 8);
            maxTextureUploadBytesPerFrame = Math.max(4L * 1024L * 1024L, maxTextureUploadBytesPerFrame - 2L * 1024L * 1024L);
            // Lower TBB thresholds slightly to recruit more CPU cores when CPU-bound
            if (emaCpuRecordMs > emaGpuFrameMs) {
                GpuDataVectorAccelerator.updateAdaptiveThresholds(1024, 4096, 8192, 256);
            }
        } else if (loadRatio < 0.75f) {
            maxBlasBuildsPerFrame = Math.min(24, maxBlasBuildsPerFrame + 2);
            maxBlasCompactionsPerFrame = Math.min(16, maxBlasCompactionsPerFrame + 1);
            maxTextureUploadsPerFrame = Math.min(128, maxTextureUploadsPerFrame + 8);
            maxTextureUploadBytesPerFrame = Math.min(32L * 1024L * 1024L, maxTextureUploadBytesPerFrame + 2L * 1024L * 1024L);
            GpuDataVectorAccelerator.updateAdaptiveThresholds(2048, 8192, 16384, 512);
        }

        totalFramesScheduled++;
    }

    // =========================================================================
    // Persistent TBBMalloc Staging Arrays (Zero Per-Frame Arena Allocation)
    // =========================================================================

    public MemorySegment borrowBufferCopyArray(int requiredCount) {
        return threadScratch.get().borrowBufferCopies(requiredCount);
    }

    public MemorySegment borrowDescriptorWriteArray(int requiredCount) {
        return threadScratch.get().borrowDescriptorWrites(requiredCount);
    }

    // Thread-local persistent TBBMalloc off-heap staging buffers so concurrent DMA workers and
    // RenderThread NEVER stomp on the same VkBufferCopy / VkImageMemoryBarrier / VkWriteDescriptorSet scratch!
    private static final class ThreadScratch {
        final Arena arena = TbbArena.ofAuto();
        MemorySegment barrierStaging;
        int barrierCapacity = 64;
        MemorySegment bufferCopyStaging;
        int bufferCopyCapacity = 256;
        MemorySegment descriptorWriteStaging;
        int descriptorWriteCapacity = 128;

        ThreadScratch() {
            this.barrierStaging = VkImageMemoryBarrier.allocateArray(barrierCapacity, arena);
            this.bufferCopyStaging = VkBufferCopy.allocateArray(bufferCopyCapacity, arena);
            this.descriptorWriteStaging = VkWriteDescriptorSet.allocateArray(descriptorWriteCapacity, arena);
        }

        MemorySegment borrowBarriers(int requiredCount) {
            if (requiredCount > barrierCapacity) {
                barrierCapacity = Math.max(requiredCount, barrierCapacity * 2);
                barrierStaging = VkImageMemoryBarrier.allocateArray(barrierCapacity, arena);
            }
            return barrierStaging;
        }

        MemorySegment borrowBufferCopies(int requiredCount) {
            if (requiredCount > bufferCopyCapacity) {
                bufferCopyCapacity = Math.max(requiredCount, bufferCopyCapacity * 2);
                bufferCopyStaging = VkBufferCopy.allocateArray(bufferCopyCapacity, arena);
            }
            return bufferCopyStaging;
        }

        MemorySegment borrowDescriptorWrites(int requiredCount) {
            if (requiredCount > descriptorWriteCapacity) {
                descriptorWriteCapacity = Math.max(requiredCount, descriptorWriteCapacity * 2);
                descriptorWriteStaging = VkWriteDescriptorSet.allocateArray(descriptorWriteCapacity, arena);
            }
            return descriptorWriteStaging;
        }
    }

    /**
     * Helper to populate a single {@link VkImageMemoryBarrier} slot inside a batched barrier array
     * so N image layout transitions execute in ONE {@code VulkanFastCmd.cmdPipelineBarrier} call.
     */
    public static void writeImageBarrier(
            MemorySegment barrierArray, int index,
            long imageHandle,
            int oldLayout, int newLayout,
            int srcAccessMask, int dstAccessMask,
            int aspectMask, int baseMipLevel, int levelCount, int baseArrayLayer, int layerCount) {
        MemorySegment b = VkImageMemoryBarrier.asSlice(barrierArray, index);
        VkImageMemoryBarrier.sType(b, 45 /* VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER */);
        VkImageMemoryBarrier.pNext(b, MemorySegment.NULL);
        VkImageMemoryBarrier.srcAccessMask(b, srcAccessMask);
        VkImageMemoryBarrier.dstAccessMask(b, dstAccessMask);
        VkImageMemoryBarrier.oldLayout(b, oldLayout);
        VkImageMemoryBarrier.newLayout(b, newLayout);
        VkImageMemoryBarrier.srcQueueFamilyIndex(b, -1 /* VK_QUEUE_FAMILY_IGNORED */);
        VkImageMemoryBarrier.dstQueueFamilyIndex(b, -1 /* VK_QUEUE_FAMILY_IGNORED */);
        VkImageMemoryBarrier.image(b, MemorySegment.ofAddress(imageHandle));
        MemorySegment sub = VkImageMemoryBarrier.subresourceRange(b);
        sub.set(ValueLayout.JAVA_INT, 0L, aspectMask);
        sub.set(ValueLayout.JAVA_INT, 4L, baseMipLevel);
        sub.set(ValueLayout.JAVA_INT, 8L, levelCount);
        sub.set(ValueLayout.JAVA_INT, 12L, baseArrayLayer);
        sub.set(ValueLayout.JAVA_INT, 16L, layerCount);
    }

    // =========================================================================
    // Adaptive Budget & Telemetry Getters
    // =========================================================================

    public int getMaxBlasBuildsPerFrame() { return maxBlasBuildsPerFrame; }
    public int getMaxBlasCompactionsPerFrame() { return maxBlasCompactionsPerFrame; }
    public long getMaxTextureUploadBytesPerFrame() { return maxTextureUploadBytesPerFrame; }
    public int getMaxTextureUploadsPerFrame() { return maxTextureUploadsPerFrame; }
    public int getIndirectDrawMergeThreshold() { return indirectDrawMergeThreshold; }
    public int getTlasMaxRefitsBeforeRebuild() { return tlasMaxRefitsBeforeRebuild; }

    public float getEmaCpuRecordMs() { return emaCpuRecordMs; }
    public float getEmaGpuFrameMs() { return emaGpuFrameMs; }
    public double getEmaBytesPerFfmCall() { return emaBytesPerFfmCall; }
    public float getLastDrawCoalesceRatio() { return lastDrawCoalesceRatio; }
    public int getLastFrameBarriersCoalesced() { return frameBarriersCoalesced; }
    public int getLastFrameFfmBatchCalls() { return frameFfmBatchCalls; }
    public long getLastFramePayloadBytes() { return framePayloadBytes; }
    public long getTotalFramesScheduled() { return totalFramesScheduled; }
}
