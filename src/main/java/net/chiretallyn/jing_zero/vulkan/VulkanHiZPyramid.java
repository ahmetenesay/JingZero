package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.shader.ShadercCompiler;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * <h1>VulkanHiZPyramid</h1>
 * Conservative max-depth Hierarchical-Z (Hi-Z) mip pyramid built via Vulkan 1.4 Compute
 * ({@code hiz_downsample.comp}) from the primary HWRT depth buffer ({@code imgHwrtDepth}).
 */
public final class VulkanHiZPyramid {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-HiZ");
    private static final VulkanHiZPyramid INSTANCE = new VulkanHiZPyramid();
    private static final int MAX_HIZ_MIPS = 12;
    private static final int MAX_SET_BANKS = VulkanContext.MAX_FRAMES_IN_FLIGHT * 2;
    private final MemorySegment[] mipViews = new MemorySegment[MAX_HIZ_MIPS];
    private final MemorySegment[] mipSets = new MemorySegment[MAX_SET_BANKS * MAX_HIZ_MIPS];
    private final long[] bankBoundSrcViewAddr = new long[MAX_SET_BANKS];
    private final int[] bankBoundViewGen = new int[MAX_SET_BANKS];
    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment setLayout = MemorySegment.NULL;
    private MemorySegment pipeLayout = MemorySegment.NULL;
    private MemorySegment computePipeline = MemorySegment.NULL;
    private MemorySegment descPool = MemorySegment.NULL;
    private MemorySegment sampler = MemorySegment.NULL;
    private VulkanVramCleaner.VulkanImageCarrier hizImage = null;
    private int width = 0;
    private int height = 0;
    private int mipCount = 0;
    private boolean initAttempted = false;
    private volatile boolean populated = false;
    private volatile int viewGeneration = 0;

    private VulkanHiZPyramid() {
        java.util.Arrays.fill(mipViews, MemorySegment.NULL);
        java.util.Arrays.fill(mipSets, MemorySegment.NULL);
    }

    public static VulkanHiZPyramid getInstance() {
        return INSTANCE;
    }

    public synchronized void dispatchDownsample(
            MemorySegment cmd,
            MemorySegment srcDepthImage,
            MemorySegment srcDepthView,
            int srcWidth,
            int srcHeight) {
        dispatchDownsample(cmd, srcDepthImage, srcDepthView, srcWidth, srcHeight, 1);
    }

    /**
     * @param sourceKind {@code 0} for Hybrid Meshlet G-Buffer depth, {@code 1} for HWRT depth.
     *                   Each {@code (frameSlot, sourceKind)} pair uses isolated descriptor sets so
     *                   we never overwrite in-flight or same-command-buffer descriptors.
     */
    public synchronized void dispatchDownsample(
            MemorySegment cmd,
            MemorySegment srcDepthImage,
            MemorySegment srcDepthView,
            int srcWidth,
            int srcHeight,
            int sourceKind) {
        if (cmd == null || cmd.equals(MemorySegment.NULL)
                || srcDepthImage == null || srcDepthImage.equals(MemorySegment.NULL)
                || srcDepthView == null || srcDepthView.equals(MemorySegment.NULL)
                || srcWidth <= 1 || srcHeight <= 1) {
            return;
        }
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || !ensureReady(ctx, srcWidth, srcHeight)) {
            return;
        }

        try (Arena arena = TbbArena.ofConfined()) {
            long cmdAddr = cmd.address();
            var sched = VulkanBatchCallScheduler.getInstance();

            // Transition all Hi-Z mip levels to GENERAL
            // SyncVal: wait for previous frame's Task/Compute/Fragment reads before UNDEFINED->GENERAL overwrite!
            int hizPrevReadStages = Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT()
                    | Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT()
                    | (ctx.isMeshShaderEnabled() ? 0x00080000 /* TASK_SHADER_BIT_EXT */ : 0);
            MemorySegment initBar = sched.borrowImageBarrierArray(1);
            VulkanBatchCallScheduler.writeImageBarrier(
                    initBar, 0, hizImage.image().address(),
                    0, 1 /* GENERAL */, 0, Vulkan.VK_ACCESS_SHADER_WRITE_BIT(),
                    1, 0, mipCount, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr, hizPrevReadStages, Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                    0, 0, 0L, 0, 0L, 1, initBar.address());

            VulkanFastCmd.cmdBindPipeline(cmdAddr, 1 /* COMPUTE */, computePipeline.address());

            int prevW = srcWidth;
            int prevH = srcHeight;
            MemorySegment prevView = srcDepthView;
            MemorySegment pSet = arena.allocate(ValueLayout.JAVA_LONG);
            MemorySegment pPush = arena.allocate(16, 4);

            int bank = (Math.floorMod(ctx.getCurrentFrame(), VulkanContext.MAX_FRAMES_IN_FLIGHT) * 2) + (sourceKind & 1);
            int bankBase = bank * MAX_HIZ_MIPS;

            // Update static descriptor bank ONLY when srcDepthView or HiZ target generation changed
            // (eliminates 10 redundant vkUpdateDescriptorSets driver calls every steady-state frame!)
            long srcViewAddr = srcDepthView.address();
            if (bankBoundSrcViewAddr[bank] != srcViewAddr || bankBoundViewGen[bank] != viewGeneration) {
                MemorySegment iiSrcs = VkDescriptorImageInfo.allocateArray(mipCount, arena);
                MemorySegment iiDsts = VkDescriptorImageInfo.allocateArray(mipCount, arena);
                MemorySegment writes = VkWriteDescriptorSet.allocateArray(mipCount * 2L, arena);
                MemorySegment pv = srcDepthView;
                for (int m = 0; m < mipCount; m++) {
                    MemorySegment activeSet = mipSets[bankBase + m];
                    MemorySegment iiSrc = VkDescriptorImageInfo.asSlice(iiSrcs, m);
                    VkDescriptorImageInfo.sampler(iiSrc, sampler);
                    VkDescriptorImageInfo.imageView(iiSrc, pv);
                    VkDescriptorImageInfo.imageLayout(iiSrc, m == 0 ? 5 /* SHADER_READ_ONLY */ : 1 /* GENERAL */);

                    MemorySegment iiDst = VkDescriptorImageInfo.asSlice(iiDsts, m);
                    VkDescriptorImageInfo.sampler(iiDst, MemorySegment.NULL);
                    VkDescriptorImageInfo.imageView(iiDst, mipViews[m]);
                    VkDescriptorImageInfo.imageLayout(iiDst, 1 /* GENERAL */);

                    MemorySegment w0 = VkWriteDescriptorSet.asSlice(writes, m * 2L);
                    VkWriteDescriptorSet.sType(w0, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                    VkWriteDescriptorSet.pNext(w0, MemorySegment.NULL);
                    VkWriteDescriptorSet.dstSet(w0, activeSet);
                    VkWriteDescriptorSet.dstBinding(w0, 0);
                    VkWriteDescriptorSet.dstArrayElement(w0, 0);
                    VkWriteDescriptorSet.descriptorCount(w0, 1);
                    VkWriteDescriptorSet.descriptorType(w0, 1 /* COMBINED_IMAGE_SAMPLER */);
                    VkWriteDescriptorSet.pImageInfo(w0, iiSrc);

                    MemorySegment w1 = VkWriteDescriptorSet.asSlice(writes, m * 2L + 1);
                    VkWriteDescriptorSet.sType(w1, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                    VkWriteDescriptorSet.pNext(w1, MemorySegment.NULL);
                    VkWriteDescriptorSet.dstSet(w1, activeSet);
                    VkWriteDescriptorSet.dstBinding(w1, 1);
                    VkWriteDescriptorSet.dstArrayElement(w1, 0);
                    VkWriteDescriptorSet.descriptorCount(w1, 1);
                    VkWriteDescriptorSet.descriptorType(w1, 3 /* STORAGE_IMAGE */);
                    VkWriteDescriptorSet.pImageInfo(w1, iiDst);

                    pv = mipViews[m];
                }
                VulkanFastCmd.updateDescriptorSets(device.address(), mipCount * 2, writes.address(), 0, 0L);
                bankBoundSrcViewAddr[bank] = srcViewAddr;
                bankBoundViewGen[bank] = viewGeneration;
            }

            for (int m = 0; m < mipCount; m++) {
                int dstW = Math.max(1, width >> m);
                int dstH = Math.max(1, height >> m);
                MemorySegment activeSet = mipSets[bankBase + m];

                pSet.set(ValueLayout.JAVA_LONG, 0L, activeSet.address());
                VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 1, pipeLayout.address(), 0, 1, pSet.address(), 0, 0L);

                pPush.setAtIndex(ValueLayout.JAVA_INT, 0, prevW);
                pPush.setAtIndex(ValueLayout.JAVA_INT, 1, prevH);
                pPush.setAtIndex(ValueLayout.JAVA_INT, 2, dstW);
                pPush.setAtIndex(ValueLayout.JAVA_INT, 3, dstH);
                VulkanFastCmd.cmdPushConstants(cmdAddr, pipeLayout.address(), 0x00000020, 0, 16, pPush.address());

                VulkanFastCmd.cmdDispatch(cmdAddr, (dstW + 7) >> 3, (dstH + 7) >> 3, 1);

                // Only emit inter-mip barrier when another mip reads this mip; the final mip is covered by finalBar below!
                if (m + 1 < mipCount) {
                    MemorySegment mipBar = sched.borrowImageBarrierArray(1);
                    VulkanBatchCallScheduler.writeImageBarrier(
                            mipBar, 0, hizImage.image().address(),
                            1, 1, Vulkan.VK_ACCESS_SHADER_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                            1, m, 1, 0, 1);
                    VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                            Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                            Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                            0, 0, 0L, 0, 0L, 1, mipBar.address());
                }

                prevW = dstW;
                prevH = dstH;
                prevView = mipViews[m];
            }

            // Transition all Hi-Z mip levels from GENERAL -> SHADER_READ_ONLY_OPTIMAL for next-frame Task Shader occlusion culling
            MemorySegment finalBar = sched.borrowImageBarrierArray(1);
            VulkanBatchCallScheduler.writeImageBarrier(
                    finalBar, 0, hizImage.image().address(),
                    1 /* GENERAL */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                    Vulkan.VK_ACCESS_SHADER_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                    1, 0, mipCount, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                    Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT()
                            | (ctx.isMeshShaderEnabled() ? 0x00080000 /* TASK_SHADER_BIT_EXT */ : 0)
                            | Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                    0, 0, 0L, 0, 0L, 1, finalBar.address());
            populated = true;
        }
    }

    private boolean ensureReady(VulkanContext ctx, int srcW, int srcH) {
        int targetW = Math.max(1, srcW >> 1);
        int targetH = Math.max(1, srcH >> 1);
        if (!computePipeline.equals(MemorySegment.NULL) && hizImage != null && width == targetW && height == targetH) {
            return true;
        }
        if (computePipeline.equals(MemorySegment.NULL)) {
            if (initAttempted) return false;
            initAttempted = true;
            if (!initPipeline(ctx)) return false;
        }
        rebuildTargets(ctx, targetW, targetH);
        return hizImage != null;
    }

    private boolean initPipeline(VulkanContext ctx) {
        this.device = ctx.getDevice();
        if (device == null || device.equals(MemorySegment.NULL)) return false;
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment bindings = VkDescriptorSetLayoutBinding.allocateArray(2, arena);
            MemorySegment b0 = VkDescriptorSetLayoutBinding.asSlice(bindings, 0);
            VkDescriptorSetLayoutBinding.binding(b0, 0);
            VkDescriptorSetLayoutBinding.descriptorType(b0, 1 /* COMBINED_IMAGE_SAMPLER */);
            VkDescriptorSetLayoutBinding.descriptorCount(b0, 1);
            VkDescriptorSetLayoutBinding.stageFlags(b0, 0x00000020);
            MemorySegment b1 = VkDescriptorSetLayoutBinding.asSlice(bindings, 1);
            VkDescriptorSetLayoutBinding.binding(b1, 1);
            VkDescriptorSetLayoutBinding.descriptorType(b1, 3 /* STORAGE_IMAGE */);
            VkDescriptorSetLayoutBinding.descriptorCount(b1, 1);
            VkDescriptorSetLayoutBinding.stageFlags(b1, 0x00000020);

            MemorySegment setInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
            VkDescriptorSetLayoutCreateInfo.sType(setInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
            VkDescriptorSetLayoutCreateInfo.pNext(setInfo, MemorySegment.NULL);
            VkDescriptorSetLayoutCreateInfo.bindingCount(setInfo, 2);
            VkDescriptorSetLayoutCreateInfo.pBindings(setInfo, bindings);

            MemorySegment pSetL = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateDescriptorSetLayout(device, setInfo, vkAlloc, pSetL) != Vulkan.VK_SUCCESS())
                return false;
            this.setLayout = MemorySegment.ofAddress(pSetL.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment pushRange = VkPushConstantRange.allocate(arena);
            VkPushConstantRange.stageFlags(pushRange, 0x00000020);
            VkPushConstantRange.offset(pushRange, 0);
            VkPushConstantRange.size(pushRange, 16);

            MemorySegment pL = arena.allocateFrom(ValueLayout.JAVA_LONG, setLayout.address());
            MemorySegment plInfo = VkPipelineLayoutCreateInfo.allocate(arena);
            VkPipelineLayoutCreateInfo.sType(plInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
            VkPipelineLayoutCreateInfo.pNext(plInfo, MemorySegment.NULL);
            VkPipelineLayoutCreateInfo.setLayoutCount(plInfo, 1);
            VkPipelineLayoutCreateInfo.pSetLayouts(plInfo, pL);
            VkPipelineLayoutCreateInfo.pushConstantRangeCount(plInfo, 1);
            VkPipelineLayoutCreateInfo.pPushConstantRanges(plInfo, pushRange);

            MemorySegment pPipeL = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreatePipelineLayout(device, plInfo, vkAlloc, pPipeL) != Vulkan.VK_SUCCESS()) return false;
            this.pipeLayout = MemorySegment.ofAddress(pPipeL.get(ValueLayout.JAVA_LONG, 0));

            int totalSets = MAX_SET_BANKS * MAX_HIZ_MIPS;
            MemorySegment poolSizes = VkDescriptorPoolSize.allocateArray(2, arena);
            VkDescriptorPoolSize.type(VkDescriptorPoolSize.asSlice(poolSizes, 0), 1);
            VkDescriptorPoolSize.descriptorCount(VkDescriptorPoolSize.asSlice(poolSizes, 0), totalSets);
            VkDescriptorPoolSize.type(VkDescriptorPoolSize.asSlice(poolSizes, 1), 3);
            VkDescriptorPoolSize.descriptorCount(VkDescriptorPoolSize.asSlice(poolSizes, 1), totalSets);

            MemorySegment poolInfo = VkDescriptorPoolCreateInfo.allocate(arena);
            VkDescriptorPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO());
            VkDescriptorPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
            VkDescriptorPoolCreateInfo.maxSets(poolInfo, totalSets);
            VkDescriptorPoolCreateInfo.poolSizeCount(poolInfo, 2);
            VkDescriptorPoolCreateInfo.pPoolSizes(poolInfo, poolSizes);

            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateDescriptorPool(device, poolInfo, vkAlloc, pPool) != Vulkan.VK_SUCCESS()) return false;
            this.descPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment layoutsArr = arena.allocate(ValueLayout.JAVA_LONG, totalSets);
            for (int i = 0; i < totalSets; i++) layoutsArr.setAtIndex(ValueLayout.JAVA_LONG, i, setLayout.address());
            MemorySegment allocInfo = VkDescriptorSetAllocateInfo.allocate(arena);
            VkDescriptorSetAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO());
            VkDescriptorSetAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkDescriptorSetAllocateInfo.descriptorPool(allocInfo, descPool);
            VkDescriptorSetAllocateInfo.descriptorSetCount(allocInfo, totalSets);
            VkDescriptorSetAllocateInfo.pSetLayouts(allocInfo, layoutsArr);
            MemorySegment pSets = arena.allocate(ValueLayout.JAVA_LONG, totalSets);
            if (Vulkan.vkAllocateDescriptorSets(device, allocInfo, pSets) != Vulkan.VK_SUCCESS()) return false;
            for (int i = 0; i < totalSets; i++) {
                mipSets[i] = MemorySegment.ofAddress(pSets.getAtIndex(ValueLayout.JAVA_LONG, i));
            }

            MemorySegment sInfo = VkSamplerCreateInfo.allocate(arena);
            VkSamplerCreateInfo.sType(sInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
            VkSamplerCreateInfo.pNext(sInfo, MemorySegment.NULL);
            VkSamplerCreateInfo.magFilter(sInfo, 0 /* NEAREST */);
            VkSamplerCreateInfo.minFilter(sInfo, 0);
            VkSamplerCreateInfo.mipmapMode(sInfo, 0);
            VkSamplerCreateInfo.addressModeU(sInfo, 2 /* CLAMP_TO_EDGE */);
            VkSamplerCreateInfo.addressModeV(sInfo, 2);
            VkSamplerCreateInfo.addressModeW(sInfo, 2);
            VkSamplerCreateInfo.maxAnisotropy(sInfo, 1.0f);
            VkSamplerCreateInfo.maxLod(sInfo, (float) MAX_HIZ_MIPS);
            MemorySegment pSamp = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateSampler(device, sInfo, vkAlloc, pSamp) != Vulkan.VK_SUCCESS()) return false;
            this.sampler = MemorySegment.ofAddress(pSamp.get(ValueLayout.JAVA_LONG, 0));

            boolean preferJit = JZVideoConfig.getInstance().shaderCompileType != 0;
            byte[] spv = ShadercCompiler.loadOrCompileSpv("/shaders/vulkan/compiled/hiz_downsample.spv", preferJit);
            MemorySegment spvSeg = arena.allocate(spv.length);
            MemorySegment.copy(spv, 0, spvSeg, ValueLayout.JAVA_BYTE, 0, spv.length);

            MemorySegment modInfo = VkShaderModuleCreateInfo.allocate(arena);
            VkShaderModuleCreateInfo.sType(modInfo, Vulkan.VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO());
            VkShaderModuleCreateInfo.pNext(modInfo, MemorySegment.NULL);
            VkShaderModuleCreateInfo.codeSize(modInfo, spv.length);
            VkShaderModuleCreateInfo.pCode(modInfo, spvSeg);
            MemorySegment pMod = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateShaderModule(device, modInfo, vkAlloc, pMod) != Vulkan.VK_SUCCESS()) return false;
            MemorySegment mod = MemorySegment.ofAddress(pMod.get(ValueLayout.JAVA_LONG, 0));

            try {
                MemorySegment stage = VkPipelineShaderStageCreateInfo.allocate(arena);
                VkPipelineShaderStageCreateInfo.sType(stage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
                VkPipelineShaderStageCreateInfo.pNext(stage, MemorySegment.NULL);
                VkPipelineShaderStageCreateInfo.stage(stage, 0x00000020);
                VkPipelineShaderStageCreateInfo.module(stage, mod);
                VkPipelineShaderStageCreateInfo.pName(stage, arena.allocateFrom("main"));

                MemorySegment compInfo = VkComputePipelineCreateInfo.allocate(arena);
                VkComputePipelineCreateInfo.sType(compInfo, Vulkan.VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO());
                VkComputePipelineCreateInfo.pNext(compInfo, MemorySegment.NULL);
                VkComputePipelineCreateInfo.stage(compInfo, stage);
                VkComputePipelineCreateInfo.layout(compInfo, pipeLayout);
                VkComputePipelineCreateInfo.basePipelineIndex(compInfo, -1);

                MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
                MemorySegment cache = VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
                if (Vulkan.vkCreateComputePipelines(device, cache, 1, compInfo, vkAlloc, pPipe) == Vulkan.VK_SUCCESS()) {
                    this.computePipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
                    LOGGER.info("[VulkanHiZPyramid] Initialized GPU Hi-Z depth pyramid compute pipeline.");
                    return true;
                }
            } finally {
                Vulkan.vkDestroyShaderModule(device, mod, vkAlloc);
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanHiZPyramid] Init skipped: {}", t.getMessage());
        }
        return false;
    }

    private void rebuildTargets(VulkanContext ctx, int w, int h) {
        releaseTargets();
        this.width = w;
        this.height = h;
        this.mipCount = Math.max(1, Math.min(MAX_HIZ_MIPS, 32 - Integer.numberOfLeadingZeros(Math.max(w, h))));
        int usage = 8 /* STORAGE */ | 4 /* SAMPLED */ | 1 | 2;
        this.hizImage = ctx.createImageCarrier(w, h, 100 /* R32_SFLOAT */, usage, 1, mipCount);
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
        try (Arena arena = TbbArena.ofConfined()) {
            for (int m = 0; m < mipCount; m++) {
                MemorySegment vi = VkImageViewCreateInfo.allocate(arena);
                VkImageViewCreateInfo.sType(vi, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
                VkImageViewCreateInfo.pNext(vi, MemorySegment.NULL);
                VkImageViewCreateInfo.image(vi, hizImage.image());
                VkImageViewCreateInfo.viewType(vi, 1 /* 2D */);
                VkImageViewCreateInfo.format(vi, 100 /* R32_SFLOAT */);
                MemorySegment sr = VkImageViewCreateInfo.subresourceRange(vi);
                VkImageSubresourceRange.aspectMask(sr, 1);
                VkImageSubresourceRange.baseMipLevel(sr, m);
                VkImageSubresourceRange.levelCount(sr, 1);
                VkImageSubresourceRange.baseArrayLayer(sr, 0);
                VkImageSubresourceRange.layerCount(sr, 1);
                MemorySegment pv = arena.allocate(Vulkan.C_POINTER);
                if (Vulkan.vkCreateImageView(device, vi, vkAlloc, pv) == Vulkan.VK_SUCCESS()) {
                    mipViews[m] = MemorySegment.ofAddress(pv.get(ValueLayout.JAVA_LONG, 0));
                }
            }
        }
        populated = false;
        viewGeneration++;
        java.util.Arrays.fill(bankBoundSrcViewAddr, 0L);
        java.util.Arrays.fill(bankBoundViewGen, -1);
    }

    public MemorySegment getHiZImageView() {
        return (hizImage != null) ? hizImage.imageView() : MemorySegment.NULL;
    }

    public MemorySegment getSampler() {
        return sampler;
    }

    public boolean isPopulated() {
        return populated && hizImage != null && !hizImage.imageView().equals(MemorySegment.NULL);
    }

    public int getViewGeneration() {
        return viewGeneration;
    }

    public int getMipCount() {
        return mipCount;
    }

    private void releaseTargets() {
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
            for (int m = 0; m < MAX_HIZ_MIPS; m++) {
                if (!mipViews[m].equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroyImageView(device, mipViews[m], vkAlloc);
                    mipViews[m] = MemorySegment.NULL;
                }
            }
        }
        if (hizImage != null) {
            hizImage.close();
            hizImage = null;
        }
        width = 0;
        height = 0;
        mipCount = 0;
        populated = false;
    }

    public synchronized void destroy() {
        releaseTargets();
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
            if (!sampler.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySampler(device, sampler, vkAlloc);
                sampler = MemorySegment.NULL;
            }
        }
        java.util.Arrays.fill(mipSets, MemorySegment.NULL);
        device = MemorySegment.NULL;
        initAttempted = false;
    }
}
