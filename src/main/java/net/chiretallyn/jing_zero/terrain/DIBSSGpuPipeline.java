package net.chiretallyn.jing_zero.terrain;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.shader.JingZeroShaderSources;
import net.chiretallyn.jing_zero.shader.ShadercCompiler;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;
import net.chiretallyn.shaderc.Shaderc;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * <h1>DIBSSGpuPipeline</h1>
 * Real Vulkan 1.4 Compute Pipeline executing {@link DIBSS_Culler#DIBSS_COMPUTE_SHADER_GLSL}
 * directly on the GPU via Panama FFM.
 * <p>
 * Compiles the inline Java GLSL string via {@link ShadercCompiler}, uploads per-frame candidate
 * {@code MeshNodeMeta} AABBs and {@code DIBSSUniformParameters} into double-buffered host-coherent
 * VRAM buffers, dispatches 64-lane subgroup ballot spherical wavefront culling
 * ({@code vkCmdDispatch(nodeCount, 1, 1)}), and reads back compact visibility flags + indirect
 * command counts.
 */
public final class DIBSSGpuPipeline {

    public static final int MAX_CANDIDATE_NODES = 8192;
    private static final Logger LOGGER = LogManager.getLogger("JingZero-DIBSS-GPU");
    private static final DIBSSGpuPipeline INSTANCE = new DIBSSGpuPipeline();
    private static final int FRAME_SLOTS = VulkanContext.MAX_FRAMES_IN_FLIGHT;
    private static final long UBO_BYTES = 192L;           // DIBSSUniformParameters (std140)
    private static final long NODE_META_BYTES = 48L;      // MeshNodeMeta (std430: exact SPIR-V ArrayStride 48)
    private static final long INDIRECT_CMD_BYTES = 20L;   // VkDrawIndexedIndirectCommand
    private final MemorySegment[] descriptorSets = new MemorySegment[FRAME_SLOTS];
    private final VulkanVramCleaner.VulkanBufferCarrier[] uboCarriers = new VulkanVramCleaner.VulkanBufferCarrier[FRAME_SLOTS];
    private final VulkanVramCleaner.VulkanBufferCarrier[] nodeMetaCarriers = new VulkanVramCleaner.VulkanBufferCarrier[FRAME_SLOTS];
    private final VulkanVramCleaner.VulkanBufferCarrier[] visFlagsCarriers = new VulkanVramCleaner.VulkanBufferCarrier[FRAME_SLOTS];
    private final VulkanVramCleaner.VulkanBufferCarrier[] indirectCmdCarriers = new VulkanVramCleaner.VulkanBufferCarrier[FRAME_SLOTS];
    private final VulkanVramCleaner.VulkanBufferCarrier[] atomicCounterCarriers = new VulkanVramCleaner.VulkanBufferCarrier[FRAME_SLOTS];

    // Persistent host-coherent mappings (eliminates 5x vkMapMemory/vkUnmapMemory FFM calls per dispatch!)
    private final MemorySegment[] mappedUbo = new MemorySegment[FRAME_SLOTS];
    private final MemorySegment[] mappedNodeMeta = new MemorySegment[FRAME_SLOTS];
    private final MemorySegment[] mappedVisFlags = new MemorySegment[FRAME_SLOTS];
    private final MemorySegment[] mappedAtomicCounter = new MemorySegment[FRAME_SLOTS];

    // Reusable persistent TBBArena scratch for zero-allocation compute command recording
    private final Arena persistentScratchArena = TbbArena.ofShared();
    private final MemorySegment persistentBarrier;
    private final MemorySegment persistentSetPtr;
    // Double-buffered async compute state tracked PER ring slot so retired GPU compute results
    // from frame (currentFrame - FRAME_SLOTS) are always consumable without vkWaitForFences stalls
    private final int[] slotSubmittedCount = new int[FRAME_SLOTS];
    private final long[] slotSubmittedFrameId = new long[FRAME_SLOTS];
    private volatile boolean initialized = false;
    private volatile boolean initFailed = false;
    private int activeSlot = 0;
    private long lastVisibleCount = 0;
    private long lastIndirectCount = 0;

    // Pending async frame compute dispatch queued from LevelRendererMixin.applyFrustum -> flushed on frame cmd buffer
    private float[] queuedBounds6 = null;
    private int[] queuedMatFlags = null;
    private int queuedNodeCount = 0;
    private float queuedRNear = DIBSS_Culler.DEFAULT_R_NEAR;
    private float queuedRHorizon = DIBSS_Culler.DEFAULT_R_HORIZON;
    private float[] queuedFrustum24 = null;
    private double queuedCamX = 0.0;
    private double queuedCamY = 0.0;
    private double queuedCamZ = 0.0;
    private boolean hasQueuedDispatch = false;
    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment shaderModule = MemorySegment.NULL;
    private MemorySegment descriptorSetLayout = MemorySegment.NULL;
    private MemorySegment descriptorPool = MemorySegment.NULL;
    private MemorySegment pipelineLayout = MemorySegment.NULL;
    private MemorySegment computePipeline = MemorySegment.NULL;
    private DIBSSGpuPipeline() {
        java.util.Arrays.fill(mappedUbo, MemorySegment.NULL);
        java.util.Arrays.fill(mappedNodeMeta, MemorySegment.NULL);
        java.util.Arrays.fill(mappedVisFlags, MemorySegment.NULL);
        java.util.Arrays.fill(mappedAtomicCounter, MemorySegment.NULL);
        java.util.Arrays.fill(slotSubmittedCount, 0);
        java.util.Arrays.fill(slotSubmittedFrameId, -1L);
        this.persistentBarrier = VkMemoryBarrier.allocate(persistentScratchArena);
        VkMemoryBarrier.sType(this.persistentBarrier, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
        VkMemoryBarrier.pNext(this.persistentBarrier, MemorySegment.NULL);
        VkMemoryBarrier.srcAccessMask(this.persistentBarrier, Vulkan.VK_ACCESS_SHADER_WRITE_BIT());
        VkMemoryBarrier.dstAccessMask(this.persistentBarrier,
                Vulkan.VK_ACCESS_HOST_READ_BIT()
                        | Vulkan.VK_ACCESS_INDIRECT_COMMAND_READ_BIT()
                        | Vulkan.VK_ACCESS_SHADER_READ_BIT());
        this.persistentSetPtr = persistentScratchArena.allocate(ValueLayout.JAVA_LONG);
    }

    public static DIBSSGpuPipeline getInstance() {
        return INSTANCE;
    }

    public boolean isReady() {
        return initialized && !computePipeline.equals(MemorySegment.NULL);
    }

    public synchronized boolean hasQueuedComputeDispatch() {
        return hasQueuedDispatch;
    }

    public long getLastVisibleCount() {
        return lastVisibleCount;
    }

    public long getLastIndirectCount() {
        return lastIndirectCount;
    }

    public MemorySegment getIndirectCmdBuffer(int slot) {
        int s = Math.floorMod(slot, FRAME_SLOTS);
        return (indirectCmdCarriers[s] != null) ? indirectCmdCarriers[s].buffer() : MemorySegment.NULL;
    }

    public MemorySegment getAtomicCounterBuffer(int slot) {
        int s = Math.floorMod(slot, FRAME_SLOTS);
        return (atomicCounterCarriers[s] != null) ? atomicCounterCarriers[s].buffer() : MemorySegment.NULL;
    }

    /**
     * Records GPU-driven indirect indexed draws driven by DIBSS atomic visibility counters
     * using {@code vkCmdDrawIndexedIndirectCount} (zero CPU readback).
     */
    public void recordIndirectDrawCount(MemorySegment cmd, int slot, int maxDrawCount) {
        if (!initialized || cmd == null || cmd.equals(MemorySegment.NULL) || maxDrawCount <= 0) {
            return;
        }
        int s = Math.floorMod(slot, FRAME_SLOTS);
        MemorySegment cmdBuf = getIndirectCmdBuffer(s);
        MemorySegment cntBuf = getAtomicCounterBuffer(s);
        if (cmdBuf.equals(MemorySegment.NULL) || cntBuf.equals(MemorySegment.NULL)) {
            return;
        }
        int clampedMax = Math.min(maxDrawCount, MAX_CANDIDATE_NODES);
        MemorySegment pfn = VulkanContext.getInstance().getDeviceProc("vkCmdDrawIndexedIndirectCount");
        if (pfn != null && !pfn.equals(MemorySegment.NULL)) {
            PFN_vkCmdDrawIndexedIndirectCount.invoke(
                    pfn, cmd, cmdBuf, 0L, cntBuf, 0L, clampedMax, (int) INDIRECT_CMD_BYTES);
        } else {
            VulkanFastCmd.cmdDrawIndexedIndirect(cmd.address(), cmdBuf.address(), 0L, clampedMax, (int) INDIRECT_CMD_BYTES);
        }
    }

    /**
     * Pure ring-slot selection helper: returns the index of the newest retired ring slot
     * ({@code currentFrame - slotFrameId >= frameSlots}) matching {@code expectedCount}, or {@code -1} if none.
     */
    public static int selectNewestRetiredSlot(long[] slotFrameIds, int[] slotCounts, long currentFrame, int expectedCount, int frameSlots) {
        if (slotFrameIds == null || slotCounts == null || expectedCount <= 0 || frameSlots <= 0) {
            return -1;
        }
        int bestSlot = -1;
        long bestFrame = Long.MIN_VALUE;
        int len = Math.min(slotFrameIds.length, slotCounts.length);
        for (int s = 0; s < len; s++) {
            long fid = slotFrameIds[s];
            if (fid >= 0L && slotCounts[s] == expectedCount && (currentFrame - fid) >= frameSlots) {
                if (fid > bestFrame) {
                    bestFrame = fid;
                    bestSlot = s;
                }
            }
        }
        return bestSlot;
    }

    /**
     * Executes DIBSS Dual-Manifold Visibility Culling directly on the Vulkan GPU compute queue.
     *
     * @return Visible node count, or {@code -1} if GPU compute is unavailable (caller should fall back to TBB CPU).
     */
    /**
     * Queues a non-blocking DIBSS GPU compute pass to be recorded on the active Vulkan frame command
     * buffer during {@link VulkanContext#endFrame}, avoiding any mid-frame {@code vkWaitForFences} stall.
     */
    public synchronized boolean queueFrameComputePass(
            float[] aabbBounds6,
            int[] materialFlags,
            int nodeCount,
            float rNear,
            float rHorizon,
            float[] frustumPlanes24,
            double camX,
            double camY,
            double camZ) {
        if (aabbBounds6 == null || nodeCount <= 0 || nodeCount > MAX_CANDIDATE_NODES) {
            return false;
        }
        if (!ensureInitialized()) {
            return false;
        }
        int n = Math.min(nodeCount, aabbBounds6.length / 6);
        int floatsNeeded = n * 6;
        if (queuedBounds6 == null || queuedBounds6.length < floatsNeeded) {
            queuedBounds6 = new float[floatsNeeded];
        }
        System.arraycopy(aabbBounds6, 0, queuedBounds6, 0, floatsNeeded);
        if (materialFlags != null) {
            if (queuedMatFlags == null || queuedMatFlags.length < n) {
                queuedMatFlags = new int[n];
            }
            System.arraycopy(materialFlags, 0, queuedMatFlags, 0, Math.min(n, materialFlags.length));
        } else {
            queuedMatFlags = null;
        }
        if (frustumPlanes24 != null && frustumPlanes24.length >= 24) {
            if (queuedFrustum24 == null) {
                queuedFrustum24 = new float[24];
            }
            System.arraycopy(frustumPlanes24, 0, queuedFrustum24, 0, 24);
        } else {
            queuedFrustum24 = null;
        }
        queuedNodeCount = n;
        queuedRNear = rNear;
        queuedRHorizon = rHorizon;
        queuedCamX = camX;
        queuedCamY = camY;
        queuedCamZ = camZ;
        hasQueuedDispatch = true;
        return true;
    }

    /**
     * Flushes any queued DIBSS GPU compute pass directly onto the active frame command buffer.
     * Invoked by {@link VulkanContext#endFrame} right before Ray Tracing &amp; Graphics passes.
     */
    public synchronized boolean flushQueuedComputePass(MemorySegment cmd) {
        if (!hasQueuedDispatch || cmd == null || cmd.equals(MemorySegment.NULL)) {
            return false;
        }
        hasQueuedDispatch = false;
        recordOnFrameCommandBuffer(
                cmd, queuedBounds6, queuedMatFlags, queuedNodeCount,
                queuedRNear, queuedRHorizon, queuedFrustum24,
                queuedCamX, queuedCamY, queuedCamZ);
        return true;
    }

    private synchronized boolean ensureInitialized() {
        if (initialized) {
            return true;
        }
        if (initFailed) {
            return false;
        }
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || ctx.getDevice().equals(MemorySegment.NULL)) {
            return false;
        }
        this.device = ctx.getDevice();

        try (Arena arena = TbbArena.ofConfined()) {
            byte[] spv = DIBSS_Culler.getOrCompileComputeSpv();
            if (spv == null || spv.length < 20) {
                LOGGER.warn("[DIBSSGpuPipeline] Failed compiling inline DIBSS compute shader; falling back to TBB CPU.");
                initFailed = true;
                return false;
            }

            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

            // 1. Create VkShaderModule
            int alignedSize = (spv.length + 3) & ~3;
            MemorySegment codeSeg = arena.allocate(alignedSize);
            MemorySegment.copy(MemorySegment.ofArray(spv), 0L, codeSeg, 0L, spv.length);
            MemorySegment modInfo = VkShaderModuleCreateInfo.allocate(arena);
            VkShaderModuleCreateInfo.sType(modInfo, Vulkan.VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO());
            VkShaderModuleCreateInfo.pNext(modInfo, MemorySegment.NULL);
            VkShaderModuleCreateInfo.flags(modInfo, 0);
            VkShaderModuleCreateInfo.codeSize(modInfo, spv.length);
            VkShaderModuleCreateInfo.pCode(modInfo, codeSeg);
            MemorySegment pMod = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateShaderModule(device, modInfo, vkAlloc, pMod);
            if (res != Vulkan.VK_SUCCESS()) {
                initFailed = true;
                return false;
            }
            this.shaderModule = MemorySegment.ofAddress(pMod.get(ValueLayout.JAVA_LONG, 0));

            // 2. DescriptorSetLayout (5 bindings: 0=UBO, 1=NodeMeta, 2=VisFlags, 3=IndirectCmd, 4=AtomicCounter)
            int[] dTypes = {6 /* UNIFORM_BUFFER */, 7 /* STORAGE_BUFFER */, 7, 7, 7};
            MemorySegment bindings = VkDescriptorSetLayoutBinding.allocateArray(5, arena);
            for (int i = 0; i < 5; i++) {
                MemorySegment b = VkDescriptorSetLayoutBinding.asSlice(bindings, i);
                VkDescriptorSetLayoutBinding.binding(b, i);
                VkDescriptorSetLayoutBinding.descriptorType(b, dTypes[i]);
                VkDescriptorSetLayoutBinding.descriptorCount(b, 1);
                VkDescriptorSetLayoutBinding.stageFlags(b, 0x00000020 /* VK_SHADER_STAGE_COMPUTE_BIT */);
                VkDescriptorSetLayoutBinding.pImmutableSamplers(b, MemorySegment.NULL);
            }
            MemorySegment layoutInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
            VkDescriptorSetLayoutCreateInfo.sType(layoutInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
            VkDescriptorSetLayoutCreateInfo.pNext(layoutInfo, MemorySegment.NULL);
            VkDescriptorSetLayoutCreateInfo.flags(layoutInfo, 0);
            VkDescriptorSetLayoutCreateInfo.bindingCount(layoutInfo, 5);
            VkDescriptorSetLayoutCreateInfo.pBindings(layoutInfo, bindings);
            MemorySegment pLayout = arena.allocate(Vulkan.C_POINTER);
            Vulkan.vkCreateDescriptorSetLayout(device, layoutInfo, vkAlloc, pLayout);
            this.descriptorSetLayout = MemorySegment.ofAddress(pLayout.get(ValueLayout.JAVA_LONG, 0));

            // 3. DescriptorPool & Double-Buffered Sets
            MemorySegment poolSizes = VkDescriptorPoolSize.allocateArray(2, arena);
            VkDescriptorPoolSize.type(VkDescriptorPoolSize.asSlice(poolSizes, 0), 6 /* UBO */);
            VkDescriptorPoolSize.descriptorCount(VkDescriptorPoolSize.asSlice(poolSizes, 0), FRAME_SLOTS);
            VkDescriptorPoolSize.type(VkDescriptorPoolSize.asSlice(poolSizes, 1), 7 /* SSBO */);
            VkDescriptorPoolSize.descriptorCount(VkDescriptorPoolSize.asSlice(poolSizes, 1), 4 * FRAME_SLOTS);

            MemorySegment poolInfo = VkDescriptorPoolCreateInfo.allocate(arena);
            VkDescriptorPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO());
            VkDescriptorPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
            VkDescriptorPoolCreateInfo.flags(poolInfo, 0);
            VkDescriptorPoolCreateInfo.maxSets(poolInfo, FRAME_SLOTS);
            VkDescriptorPoolCreateInfo.poolSizeCount(poolInfo, 2);
            VkDescriptorPoolCreateInfo.pPoolSizes(poolInfo, poolSizes);
            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            Vulkan.vkCreateDescriptorPool(device, poolInfo, vkAlloc, pPool);
            this.descriptorPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment pSetLayouts = arena.allocate(ValueLayout.JAVA_LONG, FRAME_SLOTS);
            for (int s = 0; s < FRAME_SLOTS; s++) {
                pSetLayouts.setAtIndex(ValueLayout.JAVA_LONG, s, descriptorSetLayout.address());
            }
            MemorySegment allocInfo = VkDescriptorSetAllocateInfo.allocate(arena);
            VkDescriptorSetAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO());
            VkDescriptorSetAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkDescriptorSetAllocateInfo.descriptorPool(allocInfo, descriptorPool);
            VkDescriptorSetAllocateInfo.descriptorSetCount(allocInfo, FRAME_SLOTS);
            VkDescriptorSetAllocateInfo.pSetLayouts(allocInfo, pSetLayouts);
            MemorySegment pSets = arena.allocate(ValueLayout.JAVA_LONG, FRAME_SLOTS);
            Vulkan.vkAllocateDescriptorSets(device, allocInfo, pSets);
            for (int s = 0; s < FRAME_SLOTS; s++) {
                this.descriptorSets[s] = MemorySegment.ofAddress(pSets.getAtIndex(ValueLayout.JAVA_LONG, s));
            }

            // 4. Allocate Buffers & Bind Descriptors
            int hostFlags = 2 | 4; // HOST_VISIBLE | HOST_COHERENT
            MemorySegment writes = VkWriteDescriptorSet.allocateArray(5 * FRAME_SLOTS, arena);
            MemorySegment bufInfos = VkDescriptorBufferInfo.allocateArray(5 * FRAME_SLOTS, arena);

            for (int s = 0; s < FRAME_SLOTS; s++) {
                uboCarriers[s] = ctx.allocateBuffer(UBO_BYTES, 0x10 /* UBO */, hostFlags);
                nodeMetaCarriers[s] = ctx.allocateBuffer(MAX_CANDIDATE_NODES * NODE_META_BYTES, 0x20 /* SSBO */, hostFlags);
                visFlagsCarriers[s] = ctx.allocateBuffer(MAX_CANDIDATE_NODES * 4L, 0x20, hostFlags);
                indirectCmdCarriers[s] = ctx.allocateBuffer(MAX_CANDIDATE_NODES * INDIRECT_CMD_BYTES, 0x20 | 0x40 /* SSBO | INDIRECT */, hostFlags);
                atomicCounterCarriers[s] = ctx.allocateBuffer(16L, 0x20 | 0x40, hostFlags);

                // Persistently map all host-coherent buffers ONCE at init (zero map/unmap per frame)
                MemorySegment pMapInit = arena.allocate(ValueLayout.ADDRESS);
                VulkanFastCmd.mapMemory(device.address(), uboCarriers[s].memory().address(), 0L, UBO_BYTES, 0, pMapInit.address());
                mappedUbo[s] = MemorySegment.ofAddress(pMapInit.get(ValueLayout.JAVA_LONG, 0)).reinterpret(UBO_BYTES);

                VulkanFastCmd.mapMemory(device.address(), nodeMetaCarriers[s].memory().address(), 0L, MAX_CANDIDATE_NODES * NODE_META_BYTES, 0, pMapInit.address());
                mappedNodeMeta[s] = MemorySegment.ofAddress(pMapInit.get(ValueLayout.JAVA_LONG, 0)).reinterpret(MAX_CANDIDATE_NODES * NODE_META_BYTES);

                VulkanFastCmd.mapMemory(device.address(), visFlagsCarriers[s].memory().address(), 0L, MAX_CANDIDATE_NODES * 4L, 0, pMapInit.address());
                mappedVisFlags[s] = MemorySegment.ofAddress(pMapInit.get(ValueLayout.JAVA_LONG, 0)).reinterpret(MAX_CANDIDATE_NODES * 4L);

                VulkanFastCmd.mapMemory(device.address(), atomicCounterCarriers[s].memory().address(), 0L, 16L, 0, pMapInit.address());
                mappedAtomicCounter[s] = MemorySegment.ofAddress(pMapInit.get(ValueLayout.JAVA_LONG, 0)).reinterpret(16L);

                MemorySegment[] bufs = {
                        uboCarriers[s].buffer(),
                        nodeMetaCarriers[s].buffer(),
                        visFlagsCarriers[s].buffer(),
                        indirectCmdCarriers[s].buffer(),
                        atomicCounterCarriers[s].buffer()
                };
                long[] ranges = {
                        UBO_BYTES,
                        MAX_CANDIDATE_NODES * NODE_META_BYTES,
                        MAX_CANDIDATE_NODES * 4L,
                        MAX_CANDIDATE_NODES * INDIRECT_CMD_BYTES,
                        16L
                };
                for (int b = 0; b < 5; b++) {
                    int idx = s * 5 + b;
                    MemorySegment bi = VkDescriptorBufferInfo.asSlice(bufInfos, idx);
                    VkDescriptorBufferInfo.buffer(bi, bufs[b]);
                    VkDescriptorBufferInfo.offset(bi, 0L);
                    VkDescriptorBufferInfo.range(bi, ranges[b]);

                    MemorySegment w = VkWriteDescriptorSet.asSlice(writes, idx);
                    VkWriteDescriptorSet.sType(w, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                    VkWriteDescriptorSet.pNext(w, MemorySegment.NULL);
                    VkWriteDescriptorSet.dstSet(w, descriptorSets[s]);
                    VkWriteDescriptorSet.dstBinding(w, b);
                    VkWriteDescriptorSet.dstArrayElement(w, 0);
                    VkWriteDescriptorSet.descriptorCount(w, 1);
                    VkWriteDescriptorSet.descriptorType(w, b == 0 ? 6 : 7);
                    VkWriteDescriptorSet.pImageInfo(w, MemorySegment.NULL);
                    VkWriteDescriptorSet.pBufferInfo(w, bi);
                    VkWriteDescriptorSet.pTexelBufferView(w, MemorySegment.NULL);
                }
            }
            VulkanFastCmd.updateDescriptorSets(device.address(), 5 * FRAME_SLOTS, writes.address(), 0, 0L);

            // 5. Pipeline Layout & Compute Pipeline
            MemorySegment pSetL = arena.allocateFrom(ValueLayout.JAVA_LONG, descriptorSetLayout.address());
            MemorySegment pipeLayoutInfo = VkPipelineLayoutCreateInfo.allocate(arena);
            VkPipelineLayoutCreateInfo.sType(pipeLayoutInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
            VkPipelineLayoutCreateInfo.pNext(pipeLayoutInfo, MemorySegment.NULL);
            VkPipelineLayoutCreateInfo.flags(pipeLayoutInfo, 0);
            VkPipelineLayoutCreateInfo.setLayoutCount(pipeLayoutInfo, 1);
            VkPipelineLayoutCreateInfo.pSetLayouts(pipeLayoutInfo, pSetL);
            VkPipelineLayoutCreateInfo.pushConstantRangeCount(pipeLayoutInfo, 0);
            VkPipelineLayoutCreateInfo.pPushConstantRanges(pipeLayoutInfo, MemorySegment.NULL);
            MemorySegment pPipeLayout = arena.allocate(Vulkan.C_POINTER);
            Vulkan.vkCreatePipelineLayout(device, pipeLayoutInfo, vkAlloc, pPipeLayout);
            this.pipelineLayout = MemorySegment.ofAddress(pPipeLayout.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment stage = VkPipelineShaderStageCreateInfo.allocate(arena);
            VkPipelineShaderStageCreateInfo.sType(stage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
            VkPipelineShaderStageCreateInfo.pNext(stage, MemorySegment.NULL);
            VkPipelineShaderStageCreateInfo.flags(stage, 0);
            VkPipelineShaderStageCreateInfo.stage(stage, 0x00000020 /* COMPUTE */);
            VkPipelineShaderStageCreateInfo.module(stage, shaderModule);
            VkPipelineShaderStageCreateInfo.pName(stage, arena.allocateFrom("main"));
            VkPipelineShaderStageCreateInfo.pSpecializationInfo(stage, MemorySegment.NULL);

            MemorySegment compInfo = VkComputePipelineCreateInfo.allocate(arena);
            VkComputePipelineCreateInfo.sType(compInfo, Vulkan.VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO());
            VkComputePipelineCreateInfo.pNext(compInfo, MemorySegment.NULL);
            VkComputePipelineCreateInfo.flags(compInfo, 0);
            VkComputePipelineCreateInfo.stage(compInfo, stage);
            VkComputePipelineCreateInfo.layout(compInfo, pipelineLayout);
            VkComputePipelineCreateInfo.basePipelineHandle(compInfo, MemorySegment.NULL);
            VkComputePipelineCreateInfo.basePipelineIndex(compInfo, -1);

            MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
            MemorySegment pipeCache = net.chiretallyn.jing_zero.vulkan.VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
            res = Vulkan.vkCreateComputePipelines(device, pipeCache, 1, compInfo, vkAlloc, pPipe);
            if (res != Vulkan.VK_SUCCESS()) {
                LOGGER.warn("[DIBSSGpuPipeline] vkCreateComputePipelines failed ({}); using TBB CPU fallback.", res);
                initFailed = true;
                return false;
            }
            this.computePipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
            this.initialized = true;
            LOGGER.info("[DIBSSGpuPipeline] Vulkan 1.4 Inline Compute DIBSS Culling Pipeline ready (maxNodes={}, spv={}B).",
                    MAX_CANDIDATE_NODES, spv.length);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[DIBSSGpuPipeline] Init exception ({}); using TBB CPU fallback.", t.getMessage());
            initFailed = true;
            return false;
        }
    }

    /**
     * Non-blocking readback of the newest retired async GPU compute slot whose frame fence has
     * already completed ({@code currentFrame - slotFrameId >= MAX_FRAMES_IN_FLIGHT}) and whose node count matches.
     *
     * @return Visible count (&ge; 0) if GPU compute visibility was consumed, or {@code -1} if caller should use Embree fallback.
     */
    public synchronized int tryReadCompletedAsyncVisibility(boolean[] outVisibility, int expectedCount) {
        if (!initialized || outVisibility == null || expectedCount <= 0 || outVisibility.length < expectedCount) {
            return -1;
        }
        long currentFrame = VulkanContext.getInstance().getSubmittedFrameCounter();
        int retiredSlot = selectNewestRetiredSlot(slotSubmittedFrameId, slotSubmittedCount, currentFrame, expectedCount, FRAME_SLOTS);
        if (retiredSlot < 0) {
            return -1;
        }
        MemorySegment visSrc = mappedVisFlags[retiredSlot];
        if (visSrc == null || visSrc.equals(MemorySegment.NULL)) {
            return -1;
        }
        int visible = 0;
        for (int i = 0; i < expectedCount; i++) {
            boolean v = visSrc.getAtIndex(ValueLayout.JAVA_INT, i) != 0;
            outVisibility[i] = v;
            if (v) visible++;
        }
        this.lastVisibleCount = visible;
        this.lastIndirectCount = Integer.toUnsignedLong(mappedAtomicCounter[retiredSlot].get(ValueLayout.JAVA_INT, 0L));
        return visible;
    }

    /**
     * Records a non-blocking DIBSS GPU compute pass directly onto the active frame command buffer
     * using persistently mapped UBO/SSBO slots (ZERO CPU-GPU fence stall, ZERO map/unmap per frame).
     */
    public synchronized void recordOnFrameCommandBuffer(
            MemorySegment cmd,
            float[] aabbBounds6,
            int[] materialFlags,
            int nodeCount,
            float rNear,
            float rHorizon,
            float[] frustumPlanes24,
            double camX,
            double camY,
            double camZ) {
        if (cmd == null || cmd.equals(MemorySegment.NULL) || aabbBounds6 == null || nodeCount <= 0 || nodeCount > MAX_CANDIDATE_NODES) {
            return;
        }
        if (!ensureInitialized()) return;
        int n = Math.min(nodeCount, aabbBounds6.length / 6);
        int slot = Math.floorMod(VulkanContext.getInstance().getCurrentFrame(), FRAME_SLOTS);
        activeSlot = slot;

        populateSlotBuffers(slot, aabbBounds6, materialFlags, n, rNear, rHorizon, frustumPlanes24, camX, camY, camZ);
        long cmdAddr = cmd.address();
        VulkanFastCmd.cmdBindPipeline(cmdAddr, 1 /* COMPUTE */, computePipeline.address());
        persistentSetPtr.set(ValueLayout.JAVA_LONG, 0L, descriptorSets[slot].address());
        VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 1, pipelineLayout.address(), 0, 1, persistentSetPtr.address(), 0, 0L);
        VulkanFastCmd.cmdDispatch(cmdAddr, n, 1, 1);
        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                0x00004000 /* VK_PIPELINE_STAGE_HOST_BIT */
                        | 0x00000002 /* VK_PIPELINE_STAGE_DRAW_INDIRECT_BIT */
                        | 0x00000008 /* VK_PIPELINE_STAGE_VERTEX_SHADER_BIT */,
                0, 1, persistentBarrier.address(), 0, 0L, 0, 0L);
        slotSubmittedCount[slot] = n;
        slotSubmittedFrameId[slot] = VulkanContext.getInstance().getSubmittedFrameCounter();
    }

    private void populateSlotBuffers(int slot, float[] aabbBounds6, int[] materialFlags, int n,
                                     float rNear, float rHorizon, float[] frustumPlanes24,
                                     double camX, double camY, double camZ) {
        // 1. Write UBO directly into persistent mapping (zero mapMemory/unmapMemory!)
        MemorySegment uboDst = mappedUbo[slot];
        int camIntX = (int) Math.floor(camX);
        int camIntY = (int) Math.floor(camY);
        int camIntZ = (int) Math.floor(camZ);
        uboDst.set(ValueLayout.JAVA_INT, 0L, camIntX);
        uboDst.set(ValueLayout.JAVA_INT, 4L, camIntY);
        uboDst.set(ValueLayout.JAVA_INT, 8L, camIntZ);
        uboDst.set(ValueLayout.JAVA_FLOAT, 12L, rNear * rNear);
        uboDst.set(ValueLayout.JAVA_FLOAT, 16L, (float) (camX - camIntX));
        uboDst.set(ValueLayout.JAVA_FLOAT, 20L, (float) (camY - camIntY));
        uboDst.set(ValueLayout.JAVA_FLOAT, 24L, (float) (camZ - camIntZ));
        uboDst.set(ValueLayout.JAVA_FLOAT, 28L, rNear);
        boolean hasPlanes = frustumPlanes24 != null && frustumPlanes24.length >= 24;
        for (int p = 0; p < 24; p++) {
            uboDst.set(ValueLayout.JAVA_FLOAT, 32L + (long) p * 4L, hasPlanes ? frustumPlanes24[p] : 0.0f);
        }
        uboDst.set(ValueLayout.JAVA_FLOAT, 128L, rHorizon);
        uboDst.set(ValueLayout.JAVA_INT, 132L, n);
        uboDst.set(ValueLayout.JAVA_FLOAT, 136L, 0.50f);
        uboDst.set(ValueLayout.JAVA_FLOAT, 140L, DIBSS_Culler.DEFAULT_TRANSMITTANCE_LIMIT);
        uboDst.set(ValueLayout.JAVA_FLOAT, 144L, DIBSS_Culler.DEFAULT_VOLUMETRIC_EXTINCTION);
        uboDst.set(ValueLayout.JAVA_FLOAT, 148L, 0.0f);
        uboDst.set(ValueLayout.JAVA_FLOAT, 152L, 0.0f);
        uboDst.set(ValueLayout.JAVA_FLOAT, 156L, 0.0f);

        // 2. Write NodeMetadataBuffer directly into persistent mapping
        MemorySegment metaDst = mappedNodeMeta[slot];
        for (int i = 0; i < n; i++) {
            int b = i * 6;
            long off = (long) i * NODE_META_BYTES;
            int matF = (materialFlags != null && i < materialFlags.length) ? materialFlags[i] : DIBSS_Culler.MATERIAL_FLAG_OPAQUE;
            metaDst.set(ValueLayout.JAVA_FLOAT, off, aabbBounds6[b]);
            metaDst.set(ValueLayout.JAVA_FLOAT, off + 4L, aabbBounds6[b + 1]);
            metaDst.set(ValueLayout.JAVA_FLOAT, off + 8L, aabbBounds6[b + 2]);
            metaDst.set(ValueLayout.JAVA_INT,   off + 12L, 0);
            metaDst.set(ValueLayout.JAVA_FLOAT, off + 16L, aabbBounds6[b + 3]);
            metaDst.set(ValueLayout.JAVA_FLOAT, off + 20L, aabbBounds6[b + 4]);
            metaDst.set(ValueLayout.JAVA_FLOAT, off + 24L, aabbBounds6[b + 5]);
            metaDst.set(ValueLayout.JAVA_INT,   off + 28L, 0);
            metaDst.set(ValueLayout.JAVA_INT,   off + 32L, 0);
            metaDst.set(ValueLayout.JAVA_INT,   off + 36L, 0);
            metaDst.set(ValueLayout.JAVA_INT,   off + 40L, matF);
            metaDst.set(ValueLayout.JAVA_INT,   off + 44L, 0);
        }

        // 3. Zero atomic command counter directly
        mappedAtomicCounter[slot].set(ValueLayout.JAVA_INT, 0L, 0);
    }

    public synchronized int evaluateDualManifoldGpu(
            float[] aabbBounds6,
            int[] materialFlags,
            boolean[] outVisibility,
            int nodeCount,
            float rNear,
            float rHorizon,
            float[] frustumPlanes24,
            double camX,
            double camY,
            double camZ) {
        if (aabbBounds6 == null || outVisibility == null || nodeCount <= 0 || nodeCount > MAX_CANDIDATE_NODES) {
            return -1;
        }
        if (!ensureInitialized()) {
            return -1;
        }

        int n = Math.min(nodeCount, Math.min(aabbBounds6.length / 6, outVisibility.length));
        int slot = activeSlot;
        activeSlot = (activeSlot + 1) % FRAME_SLOTS;

        try {
            // 1. Populate persistently mapped UBO, NodeMeta SSBO, and atomic counter (zero map/unmap!)
            populateSlotBuffers(slot, aabbBounds6, materialFlags, n, rNear, rHorizon, frustumPlanes24, camX, camY, camZ);

            // 2. Dispatch Compute Workgroups on Vulkan Queue (1 workgroup of 64 lanes per candidate node)
            final MemorySegment setToBind = descriptorSets[slot];
            VulkanContext.getInstance().submitOneShotCommand((cmd, cmdArena) -> {
                long cmdAddr = cmd.address();
                VulkanFastCmd.cmdBindPipeline(cmdAddr, 1 /* COMPUTE */, computePipeline.address());
                persistentSetPtr.set(ValueLayout.JAVA_LONG, 0L, setToBind.address());
                VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 1, pipelineLayout.address(), 0, 1, persistentSetPtr.address(), 0, 0L);
                VulkanFastCmd.cmdDispatch(cmdAddr, n, 1, 1);
                VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                        Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                        0x00004000 /* VK_PIPELINE_STAGE_HOST_BIT */,
                        0, 1, persistentBarrier.address(), 0, 0L, 0, 0L);
            });

            // 3. Read back visibility flags directly from persistent mapping (zero map/unmap!)
            MemorySegment visSrc = mappedVisFlags[slot];
            int visible = 0;
            for (int i = 0; i < n; i++) {
                boolean v = visSrc.getAtIndex(ValueLayout.JAVA_INT, i) != 0;
                outVisibility[i] = v;
                if (v) visible++;
            }

            this.lastIndirectCount = Integer.toUnsignedLong(mappedAtomicCounter[slot].get(ValueLayout.JAVA_INT, 0L));
            this.lastVisibleCount = visible;
            return visible;
        } catch (Throwable t) {
            LOGGER.warn("[DIBSSGpuPipeline] GPU dispatch failed ({}); falling back to TBB CPU.", t.getMessage());
            return -1;
        }
    }

    public synchronized void destroy() {
        if (device.equals(MemorySegment.NULL)) {
            return;
        }
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
        if (!computePipeline.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipeline(device, computePipeline, vkAlloc);
            computePipeline = MemorySegment.NULL;
        }
        if (!pipelineLayout.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipelineLayout(device, pipelineLayout, vkAlloc);
            pipelineLayout = MemorySegment.NULL;
        }
        if (!descriptorPool.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyDescriptorPool(device, descriptorPool, vkAlloc);
            descriptorPool = MemorySegment.NULL;
        }
        java.util.Arrays.fill(descriptorSets, MemorySegment.NULL);
        if (!descriptorSetLayout.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyDescriptorSetLayout(device, descriptorSetLayout, vkAlloc);
            descriptorSetLayout = MemorySegment.NULL;
        }
        if (!shaderModule.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyShaderModule(device, shaderModule, vkAlloc);
            shaderModule = MemorySegment.NULL;
        }
        for (int s = 0; s < FRAME_SLOTS; s++) {
            if (mappedUbo[s] != null && !mappedUbo[s].equals(MemorySegment.NULL) && uboCarriers[s] != null) {
                VulkanFastCmd.unmapMemory(device.address(), uboCarriers[s].memory().address());
                mappedUbo[s] = MemorySegment.NULL;
            }
            if (mappedNodeMeta[s] != null && !mappedNodeMeta[s].equals(MemorySegment.NULL) && nodeMetaCarriers[s] != null) {
                VulkanFastCmd.unmapMemory(device.address(), nodeMetaCarriers[s].memory().address());
                mappedNodeMeta[s] = MemorySegment.NULL;
            }
            if (mappedVisFlags[s] != null && !mappedVisFlags[s].equals(MemorySegment.NULL) && visFlagsCarriers[s] != null) {
                VulkanFastCmd.unmapMemory(device.address(), visFlagsCarriers[s].memory().address());
                mappedVisFlags[s] = MemorySegment.NULL;
            }
            if (mappedAtomicCounter[s] != null && !mappedAtomicCounter[s].equals(MemorySegment.NULL) && atomicCounterCarriers[s] != null) {
                VulkanFastCmd.unmapMemory(device.address(), atomicCounterCarriers[s].memory().address());
                mappedAtomicCounter[s] = MemorySegment.NULL;
            }
            if (uboCarriers[s] != null) {
                uboCarriers[s].close();
                uboCarriers[s] = null;
            }
            if (nodeMetaCarriers[s] != null) {
                nodeMetaCarriers[s].close();
                nodeMetaCarriers[s] = null;
            }
            if (visFlagsCarriers[s] != null) {
                visFlagsCarriers[s].close();
                visFlagsCarriers[s] = null;
            }
            if (indirectCmdCarriers[s] != null) {
                indirectCmdCarriers[s].close();
                indirectCmdCarriers[s] = null;
            }
            if (atomicCounterCarriers[s] != null) {
                atomicCounterCarriers[s].close();
                atomicCounterCarriers[s] = null;
            }
        }
        java.util.Arrays.fill(slotSubmittedCount, 0);
        java.util.Arrays.fill(slotSubmittedFrameId, -1L);
        initialized = false;
        initFailed = false;
        device = MemorySegment.NULL;
    }
}
