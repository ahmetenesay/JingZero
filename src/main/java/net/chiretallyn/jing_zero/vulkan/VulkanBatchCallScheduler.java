package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.jing_zero.ffm.FfmCallBatchRegistry;
import net.chiretallyn.jing_zero.hardware.HardwareMonitor;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.ui.work.JZWorkStrategyConfig;
import net.chiretallyn.vulkan.VkBufferCopy;
import net.chiretallyn.vulkan.VkImageMemoryBarrier;
import net.chiretallyn.vulkan.VkWriteDescriptorSet;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.EnumMap;

/**
 * <h1>VulkanBatchCallScheduler</h1>
 * Deterministic Fixed Per-Call-Type Batch Profile Registry &amp; Persistent Off-Heap Staging Pool for Vulkan FFM.
 * <p>
 * Instead of heuristic closed-loop EMA budget oscillation, every Vulkan command category uses an explicit,
 * compile-time fixed {@link CallProfile} specifying the exact batch call count, bytes per call, and per-frame
 * payload limit tuned for Panama FFM throughput:
 * <ul>
 *   <li>{@link CallType#DRAW_INDEXED}: max 256 draws coalesced/batch, 128 B/call cmd+push, 4 MB/frame geometry budget</li>
 *   <li>{@link CallType#TEXTURE_SUB_IMAGE}: fixed 64 uploads/frame, 262,144 B avg/call, 16 MB/frame staging budget</li>
 *   <li>{@link CallType#BLAS_BUILD}: fixed 12 builds/frame, 131,072 B/call, 4 MB/frame AS build budget</li>
 *   <li>{@link CallType#BLAS_COMPACT}: fixed 8 compactions/frame, 4,096 B/call</li>
 *   <li>{@link CallType#TLAS_REFIT}: fixed 1 refit/frame (64 consecutive refits before full rebuild), 65,536 B/call</li>
 *   <li>{@link CallType#PIPELINE_BARRIER}: fixed 16 image barriers coalesced per FFM call, 96 B per VkImageMemoryBarrier</li>
 *   <li>{@link CallType#DESCRIPTOR_WRITE}: fixed 32 writes per vkUpdateDescriptorSets call, 64 B per VkWriteDescriptorSet</li>
 *   <li>{@link CallType#COMPUTE_DISPATCH}: fixed 8 dispatches/batch, 24 B push/call</li>
 *   <li>{@link CallType#RAY_TRACE}: fixed 1 SBT traceRaysKHR dispatch/frame, 192 B SBT+push/call</li>
 * </ul>
 */
public final class VulkanBatchCallScheduler {

    public static final int FIXED_BLAS_BUILDS_PER_FRAME = 6;
    public static final int FIXED_BLAS_COMPACTIONS_PER_FRAME = 8;
    public static final long DEFAULT_ASYNC_BLAS_SCRATCH_BUDGET_BYTES = 32L * 1024L * 1024L;
    public static final long BURST_ASYNC_BLAS_SCRATCH_BUDGET_BYTES = 48L * 1024L * 1024L;
    private volatile int lastEffectiveBlasBatchSize = FIXED_BLAS_BUILDS_PER_FRAME;
    public static final int FIXED_TEXTURE_UPLOADS_PER_FRAME = 512;
    public static final long FIXED_TEXTURE_UPLOAD_BYTES_PER_FRAME = 32L * 1024L * 1024L;
    public static final int FIXED_INDIRECT_DRAW_MERGE_THRESHOLD = 4;
    public static final int FIXED_TLAS_MAX_REFITS_BEFORE_REBUILD = 64;
    private static final EnumMap<CallType, CallProfile> FIXED_PROFILES = new EnumMap<>(CallType.class);

    static {
        FIXED_PROFILES.put(CallType.DRAW_INDEXED,
                new CallProfile(CallType.DRAW_INDEXED, 256, 64, 16_384L, 4L * 1024L * 1024L, 25));
        FIXED_PROFILES.put(CallType.TEXTURE_SUB_IMAGE,
                new CallProfile(CallType.TEXTURE_SUB_IMAGE, FIXED_TEXTURE_UPLOADS_PER_FRAME, 32, 262_144L, FIXED_TEXTURE_UPLOAD_BYTES_PER_FRAME, 60));
        FIXED_PROFILES.put(CallType.BLAS_BUILD,
                new CallProfile(CallType.BLAS_BUILD, FIXED_BLAS_BUILDS_PER_FRAME, 12, 131_072L, 4L * 1024L * 1024L, 180));
        FIXED_PROFILES.put(CallType.BLAS_COMPACT,
                new CallProfile(CallType.BLAS_COMPACT, FIXED_BLAS_COMPACTIONS_PER_FRAME, 1, 4_096L, 65_536L, 35));
        FIXED_PROFILES.put(CallType.TLAS_REFIT,
                new CallProfile(CallType.TLAS_REFIT, 1, 1, 65_536L, 262_144L, 95));
        FIXED_PROFILES.put(CallType.PIPELINE_BARRIER,
                new CallProfile(CallType.PIPELINE_BARRIER, 16, 16, 1_536L, 32_768L, 4));
        FIXED_PROFILES.put(CallType.DESCRIPTOR_WRITE,
                new CallProfile(CallType.DESCRIPTOR_WRITE, 12, 32, 2_048L, 65_536L, 5));
        FIXED_PROFILES.put(CallType.COMPUTE_DISPATCH,
                new CallProfile(CallType.COMPUTE_DISPATCH, 8, 8, 24L, 4_096L, 120));
        FIXED_PROFILES.put(CallType.RAY_TRACE,
                new CallProfile(CallType.RAY_TRACE, 1, 1, 192L, 4_096L, 2500));
    }

    // Per-frame immutable telemetry counters (no adaptive mutation)
    private long frameStartNs = 0L;
    private volatile float lastCpuRecordMs = 0.5f;

    private static final VulkanBatchCallScheduler INSTANCE = new VulkanBatchCallScheduler();

    public static VulkanBatchCallScheduler getInstance() {
        return INSTANCE;
    }

    private final ThreadLocal<ThreadScratch> threadScratch = ThreadLocal.withInitial(ThreadScratch::new);

    public MemorySegment borrowImageBarrierArray(int requiredCount) {
        return threadScratch.get().borrowBarriers(requiredCount);
    }
    private volatile float lastGpuFrameMs = 2.0f;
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
    private volatile double lastBytesPerFfmCall = 65536.0;

    public CallProfile getProfile(CallType type) {
        return FIXED_PROFILES.get(type);
    }

    /**
     * Completes the current frame sample and records exact measured timings (zero adaptive drift).
     */
    public void endFrame() {
        float cpuMs = (frameStartNs != 0L) ? ((System.nanoTime() - frameStartNs) * 1e-6f) : lastCpuRecordMs;
        float gpuMs = HardwareMonitor.vulkanTimestampActive && HardwareMonitor.vulkanGpuFrameTimeMs > 0.01f
                ? HardwareMonitor.vulkanGpuFrameTimeMs
                : cpuMs;
        endFrameWithMeasuredTimings(cpuMs, gpuMs);
    }
    private volatile float lastDrawCoalesceRatio = 1.0f;
    private volatile long totalFramesScheduled = 0L;

    private VulkanBatchCallScheduler() {
    }

    /**
     * Deterministic frame telemetry completion without mutating fixed per-call-type budgets.
     */
    public void endFrameWithMeasuredTimings(float cpuRecordMs, float gpuFrameMs) {
        lastCpuRecordMs = Math.max(0.01f, Math.min(250.0f, cpuRecordMs));
        lastGpuFrameMs = Math.max(0.01f, Math.min(250.0f, gpuFrameMs));

        if (frameFfmBatchCalls > 0) {
            lastBytesPerFfmCall = (double) framePayloadBytes / (double) frameFfmBatchCalls;
        }
        if (frameRawDraws > 0 && frameCoalescedDraws > 0) {
            lastDrawCoalesceRatio = (float) frameRawDraws / (float) frameCoalescedDraws;
        }
        totalFramesScheduled++;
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
        FfmCallBatchRegistry.getInstance().recordCall(
                FfmCallBatchRegistry.CallKind.VK_DRAW_INDEXED, rawDraws, vertexAndIndexBytes, Math.max(0, coalescedDraws));
    }

    public void recordTextureBatch(int uploadCount, long totalBytes, int ffmCallsIssued) {
        frameDeferredTexUploads += uploadCount;
        framePayloadBytes += Math.max(0L, totalBytes);
        frameFfmBatchCalls += Math.max(0, ffmCallsIssued);
        FfmCallBatchRegistry.getInstance().recordCall(
                FfmCallBatchRegistry.CallKind.VK_TEXTURE_SUB_IMAGE, uploadCount, totalBytes, Math.max(0, ffmCallsIssued));
    }

    public void recordBarrierBatch(int barriersInSingleCall) {
        if (barriersInSingleCall <= 0) return;
        frameFfmBatchCalls++;
        frameBarriersSubmitted++;
        if (barriersInSingleCall > 1) {
            frameBarriersCoalesced += (barriersInSingleCall - 1);
        }
        FfmCallBatchRegistry.getInstance().recordCall(
                FfmCallBatchRegistry.CallKind.VK_PIPELINE_BARRIER, barriersInSingleCall, barriersInSingleCall * 96L, 1);
    }

    public void recordBlasBatch(int builtCount, int compactedCount, long totalBytes) {
        frameBlasBuilt += builtCount;
        frameBlasCompacted += compactedCount;
        if (builtCount > 0) frameFfmBatchCalls++;
        if (compactedCount > 0) frameFfmBatchCalls += compactedCount;
        framePayloadBytes += Math.max(0L, totalBytes);
        if (builtCount > 0) {
            FfmCallBatchRegistry.getInstance().recordCall(
                    FfmCallBatchRegistry.CallKind.VK_BLAS_BUILD, builtCount, totalBytes, 1);
        }
        if (compactedCount > 0) {
            FfmCallBatchRegistry.getInstance().recordCall(
                    FfmCallBatchRegistry.CallKind.VK_BLAS_COMPACT, compactedCount, compactedCount * 4096L, compactedCount);
        }
    }

    public void recordTlasDecision(boolean wasRefit, long instanceBytes) {
        if (wasRefit) frameTlasRefits++;
        else frameTlasRebuilds++;
        frameFfmBatchCalls++;
        framePayloadBytes += Math.max(0L, instanceBytes);
        FfmCallBatchRegistry.getInstance().recordCall(
                FfmCallBatchRegistry.CallKind.VK_TLAS_REFIT, 1, instanceBytes, 1);
    }

    /**
     * Pure deterministic adaptive batch computation (also directly verifiable via unit tests).
     */
    public static int computeAdaptiveBlasBatchSize(
            int policy, int manualBatchSize, float gpuFrameMs, int pendingQueueDepth, boolean asyncComputeActive) {
        if (policy == JZWorkStrategyConfig.BLAS_BATCH_MANUAL) {
            return Math.max(4, Math.min(64, manualBatchSize));
        }
        float ms = (gpuFrameMs > 0.01f && Float.isFinite(gpuFrameMs)) ? gpuFrameMs : 12.0f;
        boolean burst = pendingQueueDepth >= 48;
        if (asyncComputeActive) {
            if (burst && ms < 10.5f) return 48;
            if (burst && ms < 16.0f) return 36;
            if (ms < 8.5f) return 32;
            if (ms < 14.0f) return 24;
            if (ms < 20.0f) return 16;
            return 10;
        } else {
            if (burst && ms < 8.5f) return 24;
            if (ms < 10.0f) return 16;
            if (ms < 16.0f) return 12;
            if (ms < 22.0f) return 8;
            return 6;
        }
    }

    public int getMaxBlasBuildsPerFrame() {
        return getEffectiveBlasBatchSize(0);
    }

    /**
     * Hybrid BLAS Batch Policy:
     * <ul>
     *   <li><b>Auto Adaptive (default):</b> Scales BLAS builds per batch dynamically using live hardware GPU
     *       timestamps ({@link #lastGpuFrameMs}), pending queue depth (burst acceleration), and whether
     *       dedicated Async Compute Queue 2 offload is active.</li>
     *   <li><b>Manual Override:</b> Honors the exact user-configured batch cap ({@code 4..64}) from
     *       {@link JZWorkStrategyConfig#blasManualBatchSize}.</li>
     * </ul>
     */
    public int getEffectiveBlasBatchSize(int pendingQueueDepth) {
        JZWorkStrategyConfig cfg = JZWorkStrategyConfig.getInstance();
        int batch = computeAdaptiveBlasBatchSize(
                cfg.blasBatchPolicy,
                cfg.blasManualBatchSize,
                lastGpuFrameMs,
                pendingQueueDepth,
                cfg.asyncComputeBlasEnabled
        );
        lastEffectiveBlasBatchSize = batch;
        return batch;
    }

    public long getMaxBlasScratchBytesPerBatch(int pendingQueueDepth, boolean asyncComputeActive) {
        if (asyncComputeActive && pendingQueueDepth >= 32) {
            return BURST_ASYNC_BLAS_SCRATCH_BUDGET_BYTES;
        }
        return DEFAULT_ASYNC_BLAS_SCRATCH_BUDGET_BYTES;
    }

    public int getLastEffectiveBlasBatchSize() {
        return lastEffectiveBlasBatchSize;
    }

    public int getMaxBlasCompactionsPerFrame() {
        return JZWorkStrategyConfig.getInstance().asyncComputeBlasEnabled ? 12 : FIXED_BLAS_COMPACTIONS_PER_FRAME;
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

    private static final class ThreadScratch {
        final Arena arena = net.chiretallyn.jing_zero.memory.JZMemoryEngine.createManagedThreadScratchArena();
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
    // Fixed Profile & Telemetry Getters
    // =========================================================================

    public long getMaxTextureUploadBytesPerFrame() {
        return FIXED_TEXTURE_UPLOAD_BYTES_PER_FRAME;
    }

    public int getMaxTextureUploadsPerFrame() {
        return FIXED_TEXTURE_UPLOADS_PER_FRAME;
    }

    public int getIndirectDrawMergeThreshold() {
        return FIXED_INDIRECT_DRAW_MERGE_THRESHOLD;
    }

    public int getTlasMaxRefitsBeforeRebuild() {
        return FIXED_TLAS_MAX_REFITS_BEFORE_REBUILD;
    }

    public float getEmaCpuRecordMs() {
        return lastCpuRecordMs;
    }

    public float getEmaGpuFrameMs() {
        return lastGpuFrameMs;
    }

    public double getEmaBytesPerFfmCall() {
        return lastBytesPerFfmCall;
    }

    public enum CallType {
        DRAW_INDEXED,
        TEXTURE_SUB_IMAGE,
        BLAS_BUILD,
        BLAS_COMPACT,
        TLAS_REFIT,
        PIPELINE_BARRIER,
        DESCRIPTOR_WRITE,
        COMPUTE_DISPATCH,
        RAY_TRACE
    }

    public record CallProfile(
            CallType type,
            int fixedCallsPerFrame,
            int maxItemsPerFfmCall,
            long fixedBytesPerCall,
            long maxBytesPerFrame,
            int estimatedGpuCostUs
    ) {
    }
    public float getLastDrawCoalesceRatio() { return lastDrawCoalesceRatio; }
    public int getLastFrameBarriersCoalesced() { return frameBarriersCoalesced; }
    public int getLastFrameFfmBatchCalls() { return frameFfmBatchCalls; }
    public long getLastFramePayloadBytes() { return framePayloadBytes; }
    public long getTotalFramesScheduled() { return totalFramesScheduled; }
}
