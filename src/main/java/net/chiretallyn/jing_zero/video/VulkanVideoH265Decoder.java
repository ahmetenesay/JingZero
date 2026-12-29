package net.chiretallyn.jing_zero.video;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;
import net.chiretallyn.vulkan.VkBufferCreateInfo;
import net.chiretallyn.vulkan.VkClearColorValue;
import net.chiretallyn.vulkan.VkCommandBufferAllocateInfo;
import net.chiretallyn.vulkan.VkCommandBufferBeginInfo;
import net.chiretallyn.vulkan.VkCommandPoolCreateInfo;
import net.chiretallyn.vulkan.VkComputePipelineCreateInfo;
import net.chiretallyn.vulkan.VkDescriptorImageInfo;
import net.chiretallyn.vulkan.VkDescriptorPoolCreateInfo;
import net.chiretallyn.vulkan.VkDescriptorPoolSize;
import net.chiretallyn.vulkan.VkDescriptorSetAllocateInfo;
import net.chiretallyn.vulkan.VkDescriptorSetLayoutBinding;
import net.chiretallyn.vulkan.VkDescriptorSetLayoutCreateInfo;
import net.chiretallyn.vulkan.VkExtent3D;
import net.chiretallyn.vulkan.VkFenceCreateInfo;
import net.chiretallyn.vulkan.VkImageBlit;
import net.chiretallyn.vulkan.VkImageCreateInfo;
import net.chiretallyn.vulkan.VkImageMemoryBarrier;
import net.chiretallyn.vulkan.VkImageSubresourceLayers;
import net.chiretallyn.vulkan.VkImageSubresourceRange;
import net.chiretallyn.vulkan.VkImageViewCreateInfo;
import net.chiretallyn.vulkan.VkImageViewUsageCreateInfo;
import net.chiretallyn.vulkan.VkMemoryAllocateInfo;
import net.chiretallyn.vulkan.VkMemoryRequirements;
import net.chiretallyn.vulkan.VkMemoryType;
import net.chiretallyn.vulkan.VkOffset3D;
import net.chiretallyn.vulkan.VkPhysicalDeviceMemoryProperties;
import net.chiretallyn.vulkan.VkPipelineLayoutCreateInfo;
import net.chiretallyn.vulkan.VkPipelineShaderStageCreateInfo;
import net.chiretallyn.vulkan.VkPushConstantRange;
import net.chiretallyn.vulkan.VkSamplerCreateInfo;
import net.chiretallyn.vulkan.VkShaderModuleCreateInfo;
import net.chiretallyn.vulkan.VkSubmitInfo;
import net.chiretallyn.vulkan.VkWriteDescriptorSet;
import net.chiretallyn.vulkan.Vulkan;
import net.chiretallyn.vulkan.video.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;

/**
 * Pure GPU Vulkan Video ({@code VK_KHR_video_decode_h265}) 4K60 decoder + 2D Compute NV12-&gt;RGBA converter.
 * Zero CPU frame decoding, zero 3D geometry.
 */
public final class VulkanVideoH265Decoder implements AutoCloseable {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-VulkanVideo");

    private static final int DPB_SLOTS = 4;
    private static final int VK_FORMAT_R8_UNORM = 9;
    private static final int VK_FORMAT_R8G8_UNORM = 16;
    private static final int VK_FORMAT_R8G8B8A8_UNORM = 37;
    private static final int VK_IMAGE_ASPECT_COLOR_BIT = 1;
    private static final int VK_IMAGE_ASPECT_PLANE_0_BIT = 0x00000010;
    private static final int VK_IMAGE_ASPECT_PLANE_1_BIT = 0x00000020;
    private static final int VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT = 0x00000008;
    private static final int VK_BUFFER_USAGE_VIDEO_DECODE_SRC_BIT_KHR = 0x00002000;
    private static final int VK_IMAGE_LAYOUT_UNDEFINED = 0;
    private static final int VK_IMAGE_LAYOUT_GENERAL = 1;
    private static final int VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL = 5;
    private static final int VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL = 6;
    private static final int VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL = 7;
    private static final int VK_IMAGE_LAYOUT_PRESENT_SRC_KHR = 1000001002;
    private static final int VK_IMAGE_LAYOUT_VIDEO_DECODE_DST_KHR = 1000024000;
    private static final int VK_IMAGE_LAYOUT_VIDEO_DECODE_DPB_KHR = 1000024002;

    private final VulkanContext ctx;
    private final Mp4H265AacDemuxer demuxer;
    private final int width;
    private final int height;
    private final int codedWidth;
    private final int codedHeight;
    // DPB NV12 single layered array image & per-slot views (compatible with GPUs lacking SEPARATE_REFERENCE_IMAGES_BIT_KHR)
    private MemorySegment dpbArrayImage = MemorySegment.NULL;
    private MemorySegment dpbArrayMemory = MemorySegment.NULL;
    private final MemorySegment[] dpbFullViews = new MemorySegment[DPB_SLOTS];
    private final MemorySegment[] dpbYViews = new MemorySegment[DPB_SLOTS];
    private final MemorySegment[] dpbUvViews = new MemorySegment[DPB_SLOTS];
    private final int[] dpbLayouts = new int[DPB_SLOTS];
    private final boolean[] dpbActivated = new boolean[DPB_SLOTS];
    private final MemorySegment[] descSets = new MemorySegment[DPB_SLOTS];
    private Arena resArena;
    // Function pointers
    private MemorySegment fnGetPhysVideoCaps = MemorySegment.NULL;
    private MemorySegment fnGetPhysVideoFormats = MemorySegment.NULL;
    private MemorySegment fnCreateVideoSession = MemorySegment.NULL;
    private MemorySegment fnDestroyVideoSession = MemorySegment.NULL;
    private MemorySegment fnGetVideoSessionMemReqs = MemorySegment.NULL;
    private MemorySegment fnBindVideoSessionMem = MemorySegment.NULL;
    private MemorySegment fnCreateVideoSessionParams = MemorySegment.NULL;
    private MemorySegment fnDestroyVideoSessionParams = MemorySegment.NULL;
    private MemorySegment fnCmdBeginVideoCoding = MemorySegment.NULL;
    private MemorySegment fnCmdControlVideoCoding = MemorySegment.NULL;
    private MemorySegment fnCmdDecodeVideo = MemorySegment.NULL;
    private MemorySegment fnCmdEndVideoCoding = MemorySegment.NULL;
    // Video session & memory
    private MemorySegment videoSession = MemorySegment.NULL;
    private MemorySegment videoSessionParams = MemorySegment.NULL;
    private MemorySegment[] sessionMemories = new MemorySegment[0];
    // Video command pool/buffer/fence
    private MemorySegment videoCmdPool = MemorySegment.NULL;
    private MemorySegment videoCmdBuf = MemorySegment.NULL;
    private MemorySegment decodeFence = MemorySegment.NULL;
    // Bitstream staging buffer
    private MemorySegment bitstreamBuffer = MemorySegment.NULL;
    private MemorySegment bitstreamMemory = MemorySegment.NULL;
    private MemorySegment bitstreamMapped = MemorySegment.NULL;
    private long bitstreamCapacity = 0L;
    private long bitstreamSizeAlignment = 4096L;
    // Output RGBA8 image + 2D NV12->RGBA compute pipeline
    private MemorySegment rgbaImage = MemorySegment.NULL;
    private MemorySegment rgbaMemory = MemorySegment.NULL;
    private MemorySegment rgbaView = MemorySegment.NULL;
    private int rgbaLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    private MemorySegment linearSampler = MemorySegment.NULL;
    private MemorySegment descSetLayout = MemorySegment.NULL;
    private MemorySegment descPool = MemorySegment.NULL;
    private MemorySegment computePipeLayout = MemorySegment.NULL;
    private MemorySegment computeShaderMod = MemorySegment.NULL;
    private MemorySegment computePipeline = MemorySegment.NULL;

    private int lastDecodedSampleIdx = -1;
    private int lastDecodedSlot = 0;
    private int prevRefSlot = -1;
    private int prevRefPoc = 0;
    private boolean sessionResetPending = true;

    public VulkanVideoH265Decoder(VulkanContext ctx, Mp4H265AacDemuxer demuxer) {
        this.ctx = ctx;
        this.demuxer = demuxer;
        this.width = demuxer.spsInfo.displayWidth() > 0 ? demuxer.spsInfo.displayWidth() : 3840;
        this.height = demuxer.spsInfo.displayHeight() > 0 ? demuxer.spsInfo.displayHeight() : 2160;
        this.codedWidth = demuxer.spsInfo.picWidthInLumaSamples > 0 ? demuxer.spsInfo.picWidthInLumaSamples : ((this.width + 63) & ~63);
        this.codedHeight = demuxer.spsInfo.picHeightInLumaSamples > 0 ? demuxer.spsInfo.picHeightInLumaSamples : ((this.height + 63) & ~63);
        init();
    }

    private static void transitionImageLayout(MemorySegment cmd, Arena a, MemorySegment img,
                                              int oldLayout, int newLayout,
                                              int srcAccess, int dstAccess, int srcStage, int dstStage) {
        transitionImageLayout(cmd, a, img, oldLayout, newLayout, srcAccess, dstAccess, srcStage, dstStage, 0);
    }

    private static void transitionImageLayout(MemorySegment cmd, Arena a, MemorySegment img,
                                              int oldLayout, int newLayout,
                                              int srcAccess, int dstAccess, int srcStage, int dstStage,
                                              int baseArrayLayer) {
        MemorySegment bar = VkImageMemoryBarrier.allocate(a);
        VkImageMemoryBarrier.sType(bar, Vulkan.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER());
        VkImageMemoryBarrier.pNext(bar, MemorySegment.NULL);
        VkImageMemoryBarrier.srcAccessMask(bar, srcAccess);
        VkImageMemoryBarrier.dstAccessMask(bar, dstAccess);
        VkImageMemoryBarrier.oldLayout(bar, oldLayout);
        VkImageMemoryBarrier.newLayout(bar, newLayout);
        VkImageMemoryBarrier.srcQueueFamilyIndex(bar, Vulkan.VK_QUEUE_FAMILY_IGNORED());
        VkImageMemoryBarrier.dstQueueFamilyIndex(bar, Vulkan.VK_QUEUE_FAMILY_IGNORED());
        VkImageMemoryBarrier.image(bar, img);
        MemorySegment range = VkImageMemoryBarrier.subresourceRange(bar);
        VkImageSubresourceRange.aspectMask(range, VK_IMAGE_ASPECT_COLOR_BIT);
        VkImageSubresourceRange.baseMipLevel(range, 0);
        VkImageSubresourceRange.levelCount(range, 1);
        VkImageSubresourceRange.baseArrayLayer(range, baseArrayLayer);
        VkImageSubresourceRange.layerCount(range, 1);
        VulkanFastCmd.cmdPipelineBarrier(cmd.address(), srcStage, dstStage, 0, 0, 0L, 0, 0L, 1, bar.address());
    }

    private static MemorySegment procInst(MemorySegment instance, String name) {
        try (Arena a = TbbArena.ofConfined()) {
            return Vulkan.vkGetInstanceProcAddr(instance, a.allocateFrom(name));
        }
    }

    private static MemorySegment procDev(MemorySegment device, String name) {
        try (Arena a = TbbArena.ofConfined()) {
            return Vulkan.vkGetDeviceProcAddr(device, a.allocateFrom(name));
        }
    }

    private void init() {
        this.resArena = Arena.ofShared();
        MemorySegment instance = ctx.getVkInstance();
        MemorySegment physDev = ctx.getPhysicalDevice();
        MemorySegment device = ctx.getDevice();

        fnGetPhysVideoCaps = procInst(instance, "vkGetPhysicalDeviceVideoCapabilitiesKHR");
        fnGetPhysVideoFormats = procInst(instance, "vkGetPhysicalDeviceVideoFormatPropertiesKHR");
        fnCreateVideoSession = procDev(device, "vkCreateVideoSessionKHR");
        fnDestroyVideoSession = procDev(device, "vkDestroyVideoSessionKHR");
        fnGetVideoSessionMemReqs = procDev(device, "vkGetVideoSessionMemoryRequirementsKHR");
        fnBindVideoSessionMem = procDev(device, "vkBindVideoSessionMemoryKHR");
        fnCreateVideoSessionParams = procDev(device, "vkCreateVideoSessionParametersKHR");
        fnDestroyVideoSessionParams = procDev(device, "vkDestroyVideoSessionParametersKHR");
        fnCmdBeginVideoCoding = procDev(device, "vkCmdBeginVideoCodingKHR");
        fnCmdControlVideoCoding = procDev(device, "vkCmdControlVideoCodingKHR");
        fnCmdDecodeVideo = procDev(device, "vkCmdDecodeVideoKHR");
        fnCmdEndVideoCoding = procDev(device, "vkCmdEndVideoCodingKHR");

        if (fnCreateVideoSession.equals(MemorySegment.NULL) || fnCmdDecodeVideo.equals(MemorySegment.NULL)) {
            throw new IllegalStateException("Vulkan Video KHR device procs missing");
        }

        try (Arena a = TbbArena.ofConfined()) {
            // 1. Build H.265 Decode Profile
            MemorySegment h265Prof = VkVideoDecodeH265ProfileInfoKHR.allocate(a);
            VkVideoDecodeH265ProfileInfoKHR.sType(h265Prof, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_DECODE_H265_PROFILE_INFO_KHR());
            VkVideoDecodeH265ProfileInfoKHR.pNext(h265Prof, MemorySegment.NULL);
            VkVideoDecodeH265ProfileInfoKHR.stdProfileIdc(h265Prof, VulkanVideo.STD_VIDEO_H265_PROFILE_IDC_MAIN());

            MemorySegment prof = VkVideoProfileInfoKHR.allocate(a);
            VkVideoProfileInfoKHR.sType(prof, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_PROFILE_INFO_KHR());
            VkVideoProfileInfoKHR.pNext(prof, h265Prof);
            VkVideoProfileInfoKHR.videoCodecOperation(prof, VulkanVideo.VK_VIDEO_CODEC_OPERATION_DECODE_H265_BIT_KHR());
            VkVideoProfileInfoKHR.chromaSubsampling(prof, VulkanVideo.VK_VIDEO_CHROMA_SUBSAMPLING_420_BIT_KHR());
            VkVideoProfileInfoKHR.lumaBitDepth(prof, VulkanVideo.VK_VIDEO_COMPONENT_BIT_DEPTH_8_BIT_KHR());
            VkVideoProfileInfoKHR.chromaBitDepth(prof, VulkanVideo.VK_VIDEO_COMPONENT_BIT_DEPTH_8_BIT_KHR());

            // 2. Query Video Capabilities
            MemorySegment h265Caps = VkVideoDecodeH265CapabilitiesKHR.allocate(a);
            VkVideoDecodeH265CapabilitiesKHR.sType(h265Caps, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_DECODE_H265_CAPABILITIES_KHR());
            VkVideoDecodeH265CapabilitiesKHR.pNext(h265Caps, MemorySegment.NULL);

            MemorySegment decCaps = VkVideoDecodeCapabilitiesKHR.allocate(a);
            VkVideoDecodeCapabilitiesKHR.sType(decCaps, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_DECODE_CAPABILITIES_KHR());
            VkVideoDecodeCapabilitiesKHR.pNext(decCaps, h265Caps);

            MemorySegment vidCaps = VkVideoCapabilitiesKHR.allocate(a);
            VkVideoCapabilitiesKHR.sType(vidCaps, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_CAPABILITIES_KHR());
            VkVideoCapabilitiesKHR.pNext(vidCaps, decCaps);

            int capRes = PFN_vkGetPhysicalDeviceVideoCapabilitiesKHR.invoke(fnGetPhysVideoCaps, physDev, prof, vidCaps);
            if (capRes != 0) {
                throw new IllegalStateException("vkGetPhysicalDeviceVideoCapabilitiesKHR failed: " + capRes);
            }
            this.bitstreamSizeAlignment = Math.max(4096L, VkVideoCapabilitiesKHR.minBitstreamBufferSizeAlignment(vidCaps));
            LOGGER.info("[VulkanVideo] Caps: vidFlags=0x{} decFlags=0x{} bsOffAlign={} bsSzAlign={} maxDpb={} maxActiveRef={}",
                    Integer.toHexString(VkVideoCapabilitiesKHR.flags(vidCaps)),
                    Integer.toHexString(VkVideoDecodeCapabilitiesKHR.flags(decCaps)),
                    VkVideoCapabilitiesKHR.minBitstreamBufferOffsetAlignment(vidCaps),
                    VkVideoCapabilitiesKHR.minBitstreamBufferSizeAlignment(vidCaps),
                    VkVideoCapabilitiesKHR.maxDpbSlots(vidCaps),
                    VkVideoCapabilitiesKHR.maxActiveReferencePictures(vidCaps));

            MemorySegment stdHdrVer = VkVideoCapabilitiesKHR.stdHeaderVersion(vidCaps);

            // 3. Create VkVideoSessionKHR
            MemorySegment sessInfo = VkVideoSessionCreateInfoKHR.allocate(a);
            VkVideoSessionCreateInfoKHR.sType(sessInfo, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_SESSION_CREATE_INFO_KHR());
            VkVideoSessionCreateInfoKHR.pNext(sessInfo, MemorySegment.NULL);
            VkVideoSessionCreateInfoKHR.queueFamilyIndex(sessInfo, ctx.getVideoDecodeQueueFamily());
            VkVideoSessionCreateInfoKHR.flags(sessInfo, 0);
            VkVideoSessionCreateInfoKHR.pVideoProfile(sessInfo, prof);
            VkVideoSessionCreateInfoKHR.pictureFormat(sessInfo, VulkanVideo.VK_FORMAT_G8_B8R8_2PLANE_420_UNORM());
            MemorySegment maxExtent = VkVideoSessionCreateInfoKHR.maxCodedExtent(sessInfo);
            net.chiretallyn.vulkan.video.VkExtent2D.width(maxExtent, codedWidth);
            net.chiretallyn.vulkan.video.VkExtent2D.height(maxExtent, codedHeight);
            VkVideoSessionCreateInfoKHR.referencePictureFormat(sessInfo, VulkanVideo.VK_FORMAT_G8_B8R8_2PLANE_420_UNORM());
            VkVideoSessionCreateInfoKHR.maxDpbSlots(sessInfo, DPB_SLOTS);
            VkVideoSessionCreateInfoKHR.maxActiveReferencePictures(sessInfo, 2);
            VkVideoSessionCreateInfoKHR.pStdHeaderVersion(sessInfo, stdHdrVer);

            MemorySegment pSess = a.allocate(ValueLayout.ADDRESS);
            int sessRes = PFN_vkCreateVideoSessionKHR.invoke(fnCreateVideoSession, device, sessInfo, MemorySegment.NULL, pSess);
            if (sessRes != 0) {
                throw new IllegalStateException("vkCreateVideoSessionKHR failed: " + sessRes);
            }
            this.videoSession = pSess.get(ValueLayout.ADDRESS, 0);

            // 4. Bind Video Session Memory
            MemorySegment pMemCount = a.allocate(ValueLayout.JAVA_INT);
            PFN_vkGetVideoSessionMemoryRequirementsKHR.invoke(fnGetVideoSessionMemReqs, device, videoSession, pMemCount, MemorySegment.NULL);
            int memCount = pMemCount.get(ValueLayout.JAVA_INT, 0);
            if (memCount > 0) {
                MemorySegment memReqs = VkVideoSessionMemoryRequirementsKHR.allocateArray(memCount, a);
                for (int i = 0; i < memCount; i++) {
                    MemorySegment s = VkVideoSessionMemoryRequirementsKHR.asSlice(memReqs, i);
                    VkVideoSessionMemoryRequirementsKHR.sType(s, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_SESSION_MEMORY_REQUIREMENTS_KHR());
                    VkVideoSessionMemoryRequirementsKHR.pNext(s, MemorySegment.NULL);
                }
                PFN_vkGetVideoSessionMemoryRequirementsKHR.invoke(fnGetVideoSessionMemReqs, device, videoSession, pMemCount, memReqs);

                this.sessionMemories = new MemorySegment[memCount];
                MemorySegment bindInfos = VkBindVideoSessionMemoryInfoKHR.allocateArray(memCount, a);
                for (int i = 0; i < memCount; i++) {
                    MemorySegment req = VkVideoSessionMemoryRequirementsKHR.asSlice(memReqs, i);
                    MemorySegment mr = VkVideoSessionMemoryRequirementsKHR.memoryRequirements(req);
                    long size = net.chiretallyn.vulkan.video.VkMemoryRequirements.size(mr);
                    int typeBits = net.chiretallyn.vulkan.video.VkMemoryRequirements.memoryTypeBits(mr);
                    int memType = findMemoryType(typeBits, 1 /* DEVICE_LOCAL */);
                    if (memType < 0) memType = findMemoryType(typeBits, 0);
                    MemorySegment mem = allocDeviceMemory(size, memType, a);
                    this.sessionMemories[i] = mem;

                    MemorySegment b = VkBindVideoSessionMemoryInfoKHR.asSlice(bindInfos, i);
                    VkBindVideoSessionMemoryInfoKHR.sType(b, VulkanVideo.VK_STRUCTURE_TYPE_BIND_VIDEO_SESSION_MEMORY_INFO_KHR());
                    VkBindVideoSessionMemoryInfoKHR.pNext(b, MemorySegment.NULL);
                    VkBindVideoSessionMemoryInfoKHR.memoryBindIndex(b, VkVideoSessionMemoryRequirementsKHR.memoryBindIndex(req));
                    VkBindVideoSessionMemoryInfoKHR.memory(b, mem);
                    VkBindVideoSessionMemoryInfoKHR.memoryOffset(b, 0L);
                    VkBindVideoSessionMemoryInfoKHR.memorySize(b, size);
                }
                int bindRes = PFN_vkBindVideoSessionMemoryKHR.invoke(fnBindVideoSessionMem, device, videoSession, memCount, bindInfos);
                if (bindRes != 0) {
                    throw new IllegalStateException("vkBindVideoSessionMemoryKHR failed: " + bindRes);
                }
            }

            // 5. Create Video Session Parameters (VPS/SPS/PPS)
            createVideoSessionParameters(a, device);

            // 6. Create Video Decode Command Pool, Command Buffer & Fence
            MemorySegment cpInfo = VkCommandPoolCreateInfo.allocate(a);
            VkCommandPoolCreateInfo.sType(cpInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO());
            VkCommandPoolCreateInfo.pNext(cpInfo, MemorySegment.NULL);
            VkCommandPoolCreateInfo.flags(cpInfo, 2 /* RESET_COMMAND_BUFFER_BIT */);
            VkCommandPoolCreateInfo.queueFamilyIndex(cpInfo, ctx.getVideoDecodeQueueFamily());
            MemorySegment pCp = a.allocate(ValueLayout.ADDRESS);
            Vulkan.vkCreateCommandPool(device, cpInfo, MemorySegment.NULL, pCp);
            this.videoCmdPool = pCp.get(ValueLayout.ADDRESS, 0);

            MemorySegment cbInfo = VkCommandBufferAllocateInfo.allocate(a);
            VkCommandBufferAllocateInfo.sType(cbInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO());
            VkCommandBufferAllocateInfo.pNext(cbInfo, MemorySegment.NULL);
            VkCommandBufferAllocateInfo.commandPool(cbInfo, videoCmdPool);
            VkCommandBufferAllocateInfo.level(cbInfo, 0);
            VkCommandBufferAllocateInfo.commandBufferCount(cbInfo, 1);
            MemorySegment pCb = a.allocate(ValueLayout.ADDRESS);
            Vulkan.vkAllocateCommandBuffers(device, cbInfo, pCb);
            this.videoCmdBuf = pCb.get(ValueLayout.ADDRESS, 0);

            MemorySegment fInfo = VkFenceCreateInfo.allocate(a);
            VkFenceCreateInfo.sType(fInfo, Vulkan.VK_STRUCTURE_TYPE_FENCE_CREATE_INFO());
            VkFenceCreateInfo.pNext(fInfo, MemorySegment.NULL);
            VkFenceCreateInfo.flags(fInfo, 0);
            MemorySegment pFence = a.allocate(ValueLayout.ADDRESS);
            Vulkan.vkCreateFence(device, fInfo, MemorySegment.NULL, pFence);
            this.decodeFence = pFence.get(ValueLayout.ADDRESS, 0);

            // 7. Create Bitstream Buffer (2 MB host-visible, aligned)
            this.bitstreamCapacity = 2L * 1024L * 1024L;
            MemorySegment profList = VkVideoProfileListInfoKHR.allocate(a);
            VkVideoProfileListInfoKHR.sType(profList, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_PROFILE_LIST_INFO_KHR());
            VkVideoProfileListInfoKHR.pNext(profList, MemorySegment.NULL);
            VkVideoProfileListInfoKHR.profileCount(profList, 1);
            VkVideoProfileListInfoKHR.pProfiles(profList, prof);

            MemorySegment bufInfo = VkBufferCreateInfo.allocate(a);
            VkBufferCreateInfo.sType(bufInfo, Vulkan.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO());
            VkBufferCreateInfo.pNext(bufInfo, profList);
            VkBufferCreateInfo.flags(bufInfo, 0);
            VkBufferCreateInfo.size(bufInfo, bitstreamCapacity);
            VkBufferCreateInfo.usage(bufInfo, VK_BUFFER_USAGE_VIDEO_DECODE_SRC_BIT_KHR);
            VkBufferCreateInfo.sharingMode(bufInfo, 0);
            MemorySegment pBuf = a.allocate(ValueLayout.ADDRESS);
            if (Vulkan.vkCreateBuffer(device, bufInfo, MemorySegment.NULL, pBuf) != 0) {
                throw new IllegalStateException("Failed to create video bitstream VkBuffer");
            }
            this.bitstreamBuffer = pBuf.get(ValueLayout.ADDRESS, 0);

            MemorySegment bReqs = VkMemoryRequirements.allocate(a);
            Vulkan.vkGetBufferMemoryRequirements(device, bitstreamBuffer, bReqs);
            int bMemType = findMemoryType(VkMemoryRequirements.memoryTypeBits(bReqs), 2 | 4 /* HOST_VISIBLE | HOST_COHERENT */);
            this.bitstreamMemory = allocDeviceMemory(VkMemoryRequirements.size(bReqs), bMemType, a);
            Vulkan.vkBindBufferMemory(device, bitstreamBuffer, bitstreamMemory, 0L);

            MemorySegment pMap = a.allocate(ValueLayout.ADDRESS);
            Vulkan.vkMapMemory(device, bitstreamMemory, 0L, bitstreamCapacity, 0, pMap);
            this.bitstreamMapped = pMap.get(ValueLayout.ADDRESS, 0).reinterpret(bitstreamCapacity);

            // 8. Create DPB NV12 Images + Y/UV Plane Views + RGBA8 Output + Compute Pipeline
            createDpbImagesAndViews(a, device, profList);
            createRgbaOutputAndComputePipeline(a, device);
        }

        LOGGER.info("[VulkanVideo] Initialized 4K60 H.265 GPU decoder (display={}x{}, coded={}x{}, vps={} sps={} pps={} stRps={} log2Poc={} dpb={} reorder={} confBottom={}, {} samples).",
                width, height, codedWidth, codedHeight,
                demuxer.spsInfo.vpsId, demuxer.spsInfo.spsId, demuxer.ppsInfo.ppsId,
                demuxer.spsInfo.shortTermRefPicSets.size(),
                demuxer.spsInfo.log2MaxPicOrderCntLsbMinus4,
                demuxer.spsInfo.maxDecPicBufferingMinus1,
                demuxer.spsInfo.maxNumReorderPics,
                demuxer.spsInfo.confWinBottomOffset,
                demuxer.videoSamples.size());
    }

    private void createVideoSessionParameters(Arena a, MemorySegment device) {
        var spsI = demuxer.spsInfo;
        var ppsI = demuxer.ppsInfo;

        MemorySegment decPicMgr = StdVideoH265DecPicBufMgr.allocate(a);
        decPicMgr.fill((byte) 0);
        StdVideoH265DecPicBufMgr.max_dec_pic_buffering_minus1(decPicMgr, 0, (byte) Math.max(1, spsI.maxDecPicBufferingMinus1));
        StdVideoH265DecPicBufMgr.max_num_reorder_pics(decPicMgr, 0, (byte) spsI.maxNumReorderPics);
        StdVideoH265DecPicBufMgr.max_latency_increase_plus1(decPicMgr, 0, (byte) spsI.maxLatencyIncreasePlus1);

        MemorySegment ptl = StdVideoH265ProfileTierLevel.allocate(a);
        ptl.fill((byte) 0);
        int ptlFlags = (spsI.generalTierFlag ? 1 : 0)
                | (spsI.generalProgressiveSourceFlag ? (1 << 1) : 0)
                | (spsI.generalInterlacedSourceFlag ? (1 << 2) : 0)
                | (spsI.generalNonPackedConstraintFlag ? (1 << 3) : 0)
                | (spsI.generalFrameOnlyConstraintFlag ? (1 << 4) : 0);
        StdVideoH265ProfileTierLevel.flags(ptl).set(ValueLayout.JAVA_INT, 0, ptlFlags);
        StdVideoH265ProfileTierLevel.general_profile_idc(ptl, VulkanVideo.STD_VIDEO_H265_PROFILE_IDC_MAIN());
        StdVideoH265ProfileTierLevel.general_level_idc(ptl, VulkanVideo.STD_VIDEO_H265_LEVEL_IDC_5_1());

        MemorySegment vps = StdVideoH265VideoParameterSet.allocate(a);
        vps.fill((byte) 0);
        int vpsFlags = (spsI.vpsTemporalIdNestingFlag ? 1 : 0)
                | (spsI.vpsSubLayerOrderingInfoPresentFlag ? (1 << 1) : 0);
        StdVideoH265VideoParameterSet.flags(vps).set(ValueLayout.JAVA_INT, 0, vpsFlags);
        StdVideoH265VideoParameterSet.vps_video_parameter_set_id(vps, (byte) spsI.vpsId);
        StdVideoH265VideoParameterSet.vps_max_sub_layers_minus1(vps, (byte) spsI.maxSubLayersMinus1);
        StdVideoH265VideoParameterSet.pDecPicBufMgr(vps, decPicMgr);
        StdVideoH265VideoParameterSet.pProfileTierLevel(vps, ptl);

        MemorySegment stRpsArray = MemorySegment.NULL;
        int stRpsCount = spsI.shortTermRefPicSets.size();
        if (stRpsCount > 0) {
            stRpsArray = StdVideoH265ShortTermRefPicSet.allocateArray(stRpsCount, a);
            stRpsArray.fill((byte) 0);
            for (int i = 0; i < stRpsCount; i++) {
                var r = spsI.shortTermRefPicSets.get(i);
                MemorySegment sr = StdVideoH265ShortTermRefPicSet.asSlice(stRpsArray, i);
                int rFlags = (r.interRefPicSetPredictionFlag ? 1 : 0)
                        | (r.deltaRpsSign ? (1 << 1) : 0);
                StdVideoH265ShortTermRefPicSet.flags(sr).set(ValueLayout.JAVA_INT, 0, rFlags);
                StdVideoH265ShortTermRefPicSet.delta_idx_minus1(sr, r.deltaIdxMinus1);
                StdVideoH265ShortTermRefPicSet.use_delta_flag(sr, (short) r.useDeltaFlag);
                StdVideoH265ShortTermRefPicSet.abs_delta_rps_minus1(sr, (short) r.absDeltaRpsMinus1);
                StdVideoH265ShortTermRefPicSet.used_by_curr_pic_flag(sr, (short) r.usedByCurrPicFlag);
                StdVideoH265ShortTermRefPicSet.used_by_curr_pic_s0_flag(sr, (short) r.usedByCurrPicS0Flag);
                StdVideoH265ShortTermRefPicSet.used_by_curr_pic_s1_flag(sr, (short) r.usedByCurrPicS1Flag);
                StdVideoH265ShortTermRefPicSet.num_negative_pics(sr, (byte) r.numNegativePics);
                StdVideoH265ShortTermRefPicSet.num_positive_pics(sr, (byte) r.numPositivePics);
                for (int j = 0; j < r.deltaPocS0Minus1.length && j < 16; j++) {
                    StdVideoH265ShortTermRefPicSet.delta_poc_s0_minus1(sr, j, (short) r.deltaPocS0Minus1[j]);
                }
                for (int j = 0; j < r.deltaPocS1Minus1.length && j < 16; j++) {
                    StdVideoH265ShortTermRefPicSet.delta_poc_s1_minus1(sr, j, (short) r.deltaPocS1Minus1[j]);
                }
            }
        }

        MemorySegment vui = MemorySegment.NULL;
        if (spsI.vuiParametersPresentFlag) {
            vui = StdVideoH265SequenceParameterSetVui.allocate(a);
            vui.fill((byte) 0);
            int vuiFlags = spsI.vuiTimingInfoPresentFlag ? (1 << 11) : 0;
            StdVideoH265SequenceParameterSetVui.flags(vui).set(ValueLayout.JAVA_INT, 0, vuiFlags);
            if (spsI.vuiTimingInfoPresentFlag) {
                StdVideoH265SequenceParameterSetVui.vui_num_units_in_tick(vui, spsI.vuiNumUnitsInTick);
                StdVideoH265SequenceParameterSetVui.vui_time_scale(vui, spsI.vuiTimeScale);
            }
        }

        MemorySegment sps = StdVideoH265SequenceParameterSet.allocate(a);
        sps.fill((byte) 0);
        // Exact bit positions from vk_video/vulkan_video_codec_h265std.h StdVideoH265SpsFlags
        int spsFlags = (spsI.spsTemporalIdNestingFlag ? 1 : 0)
                | (spsI.separateColourPlaneFlag ? (1 << 1) : 0)
                | (spsI.conformanceWindowFlag ? (1 << 2) : 0)
                | (spsI.spsSubLayerOrderingInfoPresentFlag ? (1 << 3) : 0)
                | (spsI.scalingListEnabledFlag ? (1 << 4) : 0)
                | (spsI.spsScalingListDataPresentFlag ? (1 << 5) : 0)
                | (spsI.ampEnabledFlag ? (1 << 6) : 0)
                | (spsI.sampleAdaptiveOffsetEnabledFlag ? (1 << 7) : 0)
                | (spsI.pcmEnabledFlag ? (1 << 8) : 0)
                | (spsI.pcmLoopFilterDisabledFlag ? (1 << 9) : 0)
                | (spsI.longTermRefPicsPresentFlag ? (1 << 10) : 0)
                | (spsI.spsTemporalMvpEnabledFlag ? (1 << 11) : 0)
                | (spsI.strongIntraSmoothingEnabledFlag ? (1 << 12) : 0)
                | (spsI.vuiParametersPresentFlag ? (1 << 13) : 0);
        StdVideoH265SequenceParameterSet.flags(sps).set(ValueLayout.JAVA_INT, 0, spsFlags);
        StdVideoH265SequenceParameterSet.chroma_format_idc(sps, spsI.chromaFormatIdc);
        StdVideoH265SequenceParameterSet.pic_width_in_luma_samples(sps, codedWidth);
        StdVideoH265SequenceParameterSet.pic_height_in_luma_samples(sps, codedHeight);
        StdVideoH265SequenceParameterSet.conf_win_left_offset(sps, spsI.confWinLeftOffset);
        StdVideoH265SequenceParameterSet.conf_win_right_offset(sps, spsI.confWinRightOffset);
        StdVideoH265SequenceParameterSet.conf_win_top_offset(sps, spsI.confWinTopOffset);
        StdVideoH265SequenceParameterSet.conf_win_bottom_offset(sps, spsI.confWinBottomOffset);
        StdVideoH265SequenceParameterSet.sps_video_parameter_set_id(sps, (byte) spsI.vpsId);
        StdVideoH265SequenceParameterSet.sps_max_sub_layers_minus1(sps, (byte) spsI.maxSubLayersMinus1);
        StdVideoH265SequenceParameterSet.sps_seq_parameter_set_id(sps, (byte) spsI.spsId);
        StdVideoH265SequenceParameterSet.bit_depth_luma_minus8(sps, (byte) spsI.bitDepthLumaMinus8);
        StdVideoH265SequenceParameterSet.bit_depth_chroma_minus8(sps, (byte) spsI.bitDepthChromaMinus8);
        StdVideoH265SequenceParameterSet.log2_max_pic_order_cnt_lsb_minus4(sps, (byte) spsI.log2MaxPicOrderCntLsbMinus4);
        StdVideoH265SequenceParameterSet.log2_min_luma_coding_block_size_minus3(sps, (byte) spsI.log2MinLumaCodingBlockSizeMinus3);
        StdVideoH265SequenceParameterSet.log2_diff_max_min_luma_coding_block_size(sps, (byte) spsI.log2DiffMaxMinLumaCodingBlockSize);
        StdVideoH265SequenceParameterSet.log2_min_luma_transform_block_size_minus2(sps, (byte) spsI.log2MinLumaTransformBlockSizeMinus2);
        StdVideoH265SequenceParameterSet.log2_diff_max_min_luma_transform_block_size(sps, (byte) spsI.log2DiffMaxMinLumaTransformBlockSize);
        StdVideoH265SequenceParameterSet.max_transform_hierarchy_depth_inter(sps, (byte) spsI.maxTransformHierarchyDepthInter);
        StdVideoH265SequenceParameterSet.max_transform_hierarchy_depth_intra(sps, (byte) spsI.maxTransformHierarchyDepthIntra);
        StdVideoH265SequenceParameterSet.num_short_term_ref_pic_sets(sps, (byte) stRpsCount);
        StdVideoH265SequenceParameterSet.pShortTermRefPicSet(sps, stRpsArray);
        StdVideoH265SequenceParameterSet.pSequenceParameterSetVui(sps, vui);
        StdVideoH265SequenceParameterSet.pDecPicBufMgr(sps, decPicMgr);
        StdVideoH265SequenceParameterSet.pProfileTierLevel(sps, ptl);

        MemorySegment pps = StdVideoH265PictureParameterSet.allocate(a);
        pps.fill((byte) 0);
        int ppsFlags = (ppsI.dependentSliceSegmentsEnabledFlag ? 1 : 0)
                | (ppsI.outputFlagPresentFlag ? (1 << 1) : 0)
                | (ppsI.signDataHidingEnabledFlag ? (1 << 2) : 0)
                | (ppsI.cabacInitPresentFlag ? (1 << 3) : 0)
                | (ppsI.constrainedIntraPredFlag ? (1 << 4) : 0)
                | (ppsI.transformSkipEnabledFlag ? (1 << 5) : 0)
                | (ppsI.cuQpDeltaEnabledFlag ? (1 << 6) : 0)
                | (ppsI.ppsSliceChromaQpOffsetsPresentFlag ? (1 << 7) : 0)
                | (ppsI.weightedPredFlag ? (1 << 8) : 0)
                | (ppsI.weightedBipredFlag ? (1 << 9) : 0)
                | (ppsI.transquantBypassEnabledFlag ? (1 << 10) : 0)
                | (ppsI.tilesEnabledFlag ? (1 << 11) : 0)
                | (ppsI.entropyCodingSyncEnabledFlag ? (1 << 12) : 0)
                | (ppsI.loopFilterAcrossSlicesEnabledFlag ? (1 << 15) : 0)
                | (ppsI.deblockingFilterControlPresentFlag ? (1 << 16) : 0)
                | (ppsI.deblockingFilterOverrideEnabledFlag ? (1 << 17) : 0)
                | (ppsI.ppsDeblockingFilterDisabledFlag ? (1 << 18) : 0)
                | (ppsI.listsModificationPresentFlag ? (1 << 20) : 0)
                | (ppsI.sliceSegmentHeaderExtensionPresentFlag ? (1 << 21) : 0);
        StdVideoH265PictureParameterSet.flags(pps).set(ValueLayout.JAVA_INT, 0, ppsFlags);
        StdVideoH265PictureParameterSet.pps_pic_parameter_set_id(pps, (byte) ppsI.ppsId);
        StdVideoH265PictureParameterSet.pps_seq_parameter_set_id(pps, (byte) ppsI.spsId);
        StdVideoH265PictureParameterSet.sps_video_parameter_set_id(pps, (byte) spsI.vpsId);
        StdVideoH265PictureParameterSet.num_extra_slice_header_bits(pps, (byte) ppsI.numExtraSliceHeaderBits);
        StdVideoH265PictureParameterSet.num_ref_idx_l0_default_active_minus1(pps, (byte) ppsI.numRefIdxL0DefaultActiveMinus1);
        StdVideoH265PictureParameterSet.num_ref_idx_l1_default_active_minus1(pps, (byte) ppsI.numRefIdxL1DefaultActiveMinus1);
        StdVideoH265PictureParameterSet.init_qp_minus26(pps, (byte) ppsI.initQpMinus26);
        StdVideoH265PictureParameterSet.diff_cu_qp_delta_depth(pps, (byte) ppsI.diffCuQpDeltaDepth);
        StdVideoH265PictureParameterSet.pps_cb_qp_offset(pps, (byte) ppsI.ppsCbQpOffset);
        StdVideoH265PictureParameterSet.pps_cr_qp_offset(pps, (byte) ppsI.ppsCrQpOffset);
        StdVideoH265PictureParameterSet.pps_beta_offset_div2(pps, (byte) ppsI.ppsBetaOffsetDiv2);
        StdVideoH265PictureParameterSet.pps_tc_offset_div2(pps, (byte) ppsI.ppsTcOffsetDiv2);
        StdVideoH265PictureParameterSet.log2_parallel_merge_level_minus2(pps, (byte) ppsI.log2ParallelMergeLevelMinus2);

        MemorySegment h265Add = VkVideoDecodeH265SessionParametersAddInfoKHR.allocate(a);
        VkVideoDecodeH265SessionParametersAddInfoKHR.sType(h265Add, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_DECODE_H265_SESSION_PARAMETERS_ADD_INFO_KHR());
        VkVideoDecodeH265SessionParametersAddInfoKHR.pNext(h265Add, MemorySegment.NULL);
        VkVideoDecodeH265SessionParametersAddInfoKHR.stdVPSCount(h265Add, 1);
        VkVideoDecodeH265SessionParametersAddInfoKHR.pStdVPSs(h265Add, vps);
        VkVideoDecodeH265SessionParametersAddInfoKHR.stdSPSCount(h265Add, 1);
        VkVideoDecodeH265SessionParametersAddInfoKHR.pStdSPSs(h265Add, sps);
        VkVideoDecodeH265SessionParametersAddInfoKHR.stdPPSCount(h265Add, 1);
        VkVideoDecodeH265SessionParametersAddInfoKHR.pStdPPSs(h265Add, pps);

        MemorySegment h265Create = VkVideoDecodeH265SessionParametersCreateInfoKHR.allocate(a);
        VkVideoDecodeH265SessionParametersCreateInfoKHR.sType(h265Create, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_DECODE_H265_SESSION_PARAMETERS_CREATE_INFO_KHR());
        VkVideoDecodeH265SessionParametersCreateInfoKHR.pNext(h265Create, MemorySegment.NULL);
        VkVideoDecodeH265SessionParametersCreateInfoKHR.maxStdVPSCount(h265Create, 2);
        VkVideoDecodeH265SessionParametersCreateInfoKHR.maxStdSPSCount(h265Create, 2);
        VkVideoDecodeH265SessionParametersCreateInfoKHR.maxStdPPSCount(h265Create, 2);
        VkVideoDecodeH265SessionParametersCreateInfoKHR.pParametersAddInfo(h265Create, h265Add);

        MemorySegment pCreate = VkVideoSessionParametersCreateInfoKHR.allocate(a);
        VkVideoSessionParametersCreateInfoKHR.sType(pCreate, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_SESSION_PARAMETERS_CREATE_INFO_KHR());
        VkVideoSessionParametersCreateInfoKHR.pNext(pCreate, h265Create);
        VkVideoSessionParametersCreateInfoKHR.flags(pCreate, 0);
        VkVideoSessionParametersCreateInfoKHR.videoSessionParametersTemplate(pCreate, MemorySegment.NULL);
        VkVideoSessionParametersCreateInfoKHR.videoSession(pCreate, videoSession);

        MemorySegment pParams = a.allocate(ValueLayout.ADDRESS);
        int res = PFN_vkCreateVideoSessionParametersKHR.invoke(fnCreateVideoSessionParams, device, pCreate, MemorySegment.NULL, pParams);
        if (res != 0) {
            throw new IllegalStateException("vkCreateVideoSessionParametersKHR failed: " + res);
        }
        this.videoSessionParams = pParams.get(ValueLayout.ADDRESS, 0);
    }

    private void createDpbImagesAndViews(Arena a, MemorySegment device, MemorySegment profList) {
        int usage = VulkanVideo.VK_IMAGE_USAGE_VIDEO_DECODE_DST_BIT_KHR()
                | VulkanVideo.VK_IMAGE_USAGE_VIDEO_DECODE_DPB_BIT_KHR()
                | 0x00000004 /* VK_IMAGE_USAGE_SAMPLED_BIT */;

        // Single 2D-array NV12 DPB image satisfies VUID-VkVideoBeginCodingInfoKHR-flags-07244
        // even when VK_VIDEO_CAPABILITY_SEPARATE_REFERENCE_IMAGES_BIT_KHR is not advertised.
        MemorySegment imgInfo = VkImageCreateInfo.allocate(a);
        VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
        VkImageCreateInfo.pNext(imgInfo, profList);
        VkImageCreateInfo.flags(imgInfo, VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT);
        VkImageCreateInfo.imageType(imgInfo, 1 /* 2D */);
        VkImageCreateInfo.format(imgInfo, VulkanVideo.VK_FORMAT_G8_B8R8_2PLANE_420_UNORM());
        MemorySegment ext = VkImageCreateInfo.extent(imgInfo);
        VkExtent3D.width(ext, codedWidth);
        VkExtent3D.height(ext, codedHeight);
        VkExtent3D.depth(ext, 1);
        VkImageCreateInfo.mipLevels(imgInfo, 1);
        VkImageCreateInfo.arrayLayers(imgInfo, DPB_SLOTS);
        VkImageCreateInfo.samples(imgInfo, 1);
        VkImageCreateInfo.tiling(imgInfo, 0 /* OPTIMAL */);
        VkImageCreateInfo.usage(imgInfo, usage);
        VkImageCreateInfo.sharingMode(imgInfo, 0);
        VkImageCreateInfo.initialLayout(imgInfo, VK_IMAGE_LAYOUT_UNDEFINED);

        MemorySegment pImg = a.allocate(ValueLayout.ADDRESS);
        if (Vulkan.vkCreateImage(device, imgInfo, MemorySegment.NULL, pImg) != 0) {
            throw new IllegalStateException("Failed to create NV12 DPB array VkImage");
        }
        dpbArrayImage = pImg.get(ValueLayout.ADDRESS, 0);

        MemorySegment mReq = VkMemoryRequirements.allocate(a);
        Vulkan.vkGetImageMemoryRequirements(device, dpbArrayImage, mReq);
        int mType = findMemoryType(VkMemoryRequirements.memoryTypeBits(mReq), 1 /* DEVICE_LOCAL */);
        dpbArrayMemory = allocDeviceMemory(VkMemoryRequirements.size(mReq), mType, a);
        Vulkan.vkBindImageMemory(device, dpbArrayImage, dpbArrayMemory, 0L);

        for (int i = 0; i < DPB_SLOTS; i++) {
            dpbFullViews[i] = createImageView(a, device, dpbArrayImage, VulkanVideo.VK_FORMAT_G8_B8R8_2PLANE_420_UNORM(), VK_IMAGE_ASPECT_COLOR_BIT,
                    VulkanVideo.VK_IMAGE_USAGE_VIDEO_DECODE_DST_BIT_KHR() | VulkanVideo.VK_IMAGE_USAGE_VIDEO_DECODE_DPB_BIT_KHR(), i);
            dpbYViews[i] = createImageView(a, device, dpbArrayImage, VK_FORMAT_R8_UNORM, VK_IMAGE_ASPECT_PLANE_0_BIT, 0x00000004 /* SAMPLED_BIT */, i);
            dpbUvViews[i] = createImageView(a, device, dpbArrayImage, VK_FORMAT_R8G8_UNORM, VK_IMAGE_ASPECT_PLANE_1_BIT, 0x00000004 /* SAMPLED_BIT */, i);
            dpbLayouts[i] = VK_IMAGE_LAYOUT_UNDEFINED;
            dpbActivated[i] = false;
        }
    }

    private void createRgbaOutputAndComputePipeline(Arena a, MemorySegment device) {
        MemorySegment imgInfo = VkImageCreateInfo.allocate(a);
        VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
        VkImageCreateInfo.pNext(imgInfo, MemorySegment.NULL);
        VkImageCreateInfo.flags(imgInfo, 0);
        VkImageCreateInfo.imageType(imgInfo, 1);
        VkImageCreateInfo.format(imgInfo, VK_FORMAT_R8G8B8A8_UNORM);
        MemorySegment ext = VkImageCreateInfo.extent(imgInfo);
        VkExtent3D.width(ext, width);
        VkExtent3D.height(ext, height);
        VkExtent3D.depth(ext, 1);
        VkImageCreateInfo.mipLevels(imgInfo, 1);
        VkImageCreateInfo.arrayLayers(imgInfo, 1);
        VkImageCreateInfo.samples(imgInfo, 1);
        VkImageCreateInfo.tiling(imgInfo, 0);
        VkImageCreateInfo.usage(imgInfo, 8 /* STORAGE */ | 1 /* TRANSFER_SRC */);
        VkImageCreateInfo.sharingMode(imgInfo, 0);
        VkImageCreateInfo.initialLayout(imgInfo, VK_IMAGE_LAYOUT_UNDEFINED);

        MemorySegment pImg = a.allocate(ValueLayout.ADDRESS);
        Vulkan.vkCreateImage(device, imgInfo, MemorySegment.NULL, pImg);
        rgbaImage = pImg.get(ValueLayout.ADDRESS, 0);

        MemorySegment mReq = VkMemoryRequirements.allocate(a);
        Vulkan.vkGetImageMemoryRequirements(device, rgbaImage, mReq);
        rgbaMemory = allocDeviceMemory(VkMemoryRequirements.size(mReq), findMemoryType(VkMemoryRequirements.memoryTypeBits(mReq), 1), a);
        Vulkan.vkBindImageMemory(device, rgbaImage, rgbaMemory, 0L);
        rgbaView = createImageView(a, device, rgbaImage, VK_FORMAT_R8G8B8A8_UNORM, VK_IMAGE_ASPECT_COLOR_BIT, 0);

        // Linear sampler
        MemorySegment sampInfo = VkSamplerCreateInfo.allocate(a);
        VkSamplerCreateInfo.sType(sampInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
        VkSamplerCreateInfo.magFilter(sampInfo, 1 /* LINEAR */);
        VkSamplerCreateInfo.minFilter(sampInfo, 1 /* LINEAR */);
        VkSamplerCreateInfo.addressModeU(sampInfo, 2 /* CLAMP_TO_EDGE */);
        VkSamplerCreateInfo.addressModeV(sampInfo, 2);
        VkSamplerCreateInfo.addressModeW(sampInfo, 2);
        MemorySegment pSamp = a.allocate(ValueLayout.ADDRESS);
        Vulkan.vkCreateSampler(device, sampInfo, MemorySegment.NULL, pSamp);
        linearSampler = pSamp.get(ValueLayout.ADDRESS, 0);

        // Descriptor set layout: binding 0 (Y), binding 1 (UV), binding 2 (outRgba)
        MemorySegment bindings = VkDescriptorSetLayoutBinding.allocateArray(3, a);
        for (int i = 0; i < 3; i++) {
            MemorySegment b = VkDescriptorSetLayoutBinding.asSlice(bindings, i);
            VkDescriptorSetLayoutBinding.binding(b, i);
            VkDescriptorSetLayoutBinding.descriptorType(b, i < 2 ? 1 /* COMBINED_IMAGE_SAMPLER */ : 3 /* STORAGE_IMAGE */);
            VkDescriptorSetLayoutBinding.descriptorCount(b, 1);
            VkDescriptorSetLayoutBinding.stageFlags(b, Vulkan.VK_SHADER_STAGE_COMPUTE_BIT());
        }
        MemorySegment dslInfo = VkDescriptorSetLayoutCreateInfo.allocate(a);
        VkDescriptorSetLayoutCreateInfo.sType(dslInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
        VkDescriptorSetLayoutCreateInfo.bindingCount(dslInfo, 3);
        VkDescriptorSetLayoutCreateInfo.pBindings(dslInfo, bindings);
        MemorySegment pDsl = a.allocate(ValueLayout.ADDRESS);
        Vulkan.vkCreateDescriptorSetLayout(device, dslInfo, MemorySegment.NULL, pDsl);
        descSetLayout = pDsl.get(ValueLayout.ADDRESS, 0);

        // Descriptor pool + 4 sets (1 per DPB slot)
        MemorySegment poolSizes = VkDescriptorPoolSize.allocateArray(2, a);
        VkDescriptorPoolSize.type(VkDescriptorPoolSize.asSlice(poolSizes, 0), 1);
        VkDescriptorPoolSize.descriptorCount(VkDescriptorPoolSize.asSlice(poolSizes, 0), DPB_SLOTS * 2);
        VkDescriptorPoolSize.type(VkDescriptorPoolSize.asSlice(poolSizes, 1), 3);
        VkDescriptorPoolSize.descriptorCount(VkDescriptorPoolSize.asSlice(poolSizes, 1), DPB_SLOTS);
        MemorySegment dpInfo = VkDescriptorPoolCreateInfo.allocate(a);
        VkDescriptorPoolCreateInfo.sType(dpInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO());
        VkDescriptorPoolCreateInfo.maxSets(dpInfo, DPB_SLOTS);
        VkDescriptorPoolCreateInfo.poolSizeCount(dpInfo, 2);
        VkDescriptorPoolCreateInfo.pPoolSizes(dpInfo, poolSizes);
        MemorySegment pDp = a.allocate(ValueLayout.ADDRESS);
        Vulkan.vkCreateDescriptorPool(device, dpInfo, MemorySegment.NULL, pDp);
        descPool = pDp.get(ValueLayout.ADDRESS, 0);

        MemorySegment pLayouts = a.allocate(MemoryLayout.sequenceLayout(DPB_SLOTS, ValueLayout.ADDRESS));
        for (int i = 0; i < DPB_SLOTS; i++) pLayouts.setAtIndex(ValueLayout.ADDRESS, i, descSetLayout);
        MemorySegment dsAlloc = VkDescriptorSetAllocateInfo.allocate(a);
        VkDescriptorSetAllocateInfo.sType(dsAlloc, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO());
        VkDescriptorSetAllocateInfo.descriptorPool(dsAlloc, descPool);
        VkDescriptorSetAllocateInfo.descriptorSetCount(dsAlloc, DPB_SLOTS);
        VkDescriptorSetAllocateInfo.pSetLayouts(dsAlloc, pLayouts);
        MemorySegment pSets = a.allocate(MemoryLayout.sequenceLayout(DPB_SLOTS, ValueLayout.ADDRESS));
        Vulkan.vkAllocateDescriptorSets(device, dsAlloc, pSets);

        for (int i = 0; i < DPB_SLOTS; i++) {
            descSets[i] = pSets.getAtIndex(ValueLayout.ADDRESS, i);
            MemorySegment imgInfos = VkDescriptorImageInfo.allocateArray(3, a);
            VkDescriptorImageInfo.sampler(VkDescriptorImageInfo.asSlice(imgInfos, 0), linearSampler);
            VkDescriptorImageInfo.imageView(VkDescriptorImageInfo.asSlice(imgInfos, 0), dpbYViews[i]);
            VkDescriptorImageInfo.imageLayout(VkDescriptorImageInfo.asSlice(imgInfos, 0), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            VkDescriptorImageInfo.sampler(VkDescriptorImageInfo.asSlice(imgInfos, 1), linearSampler);
            VkDescriptorImageInfo.imageView(VkDescriptorImageInfo.asSlice(imgInfos, 1), dpbUvViews[i]);
            VkDescriptorImageInfo.imageLayout(VkDescriptorImageInfo.asSlice(imgInfos, 1), VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            VkDescriptorImageInfo.sampler(VkDescriptorImageInfo.asSlice(imgInfos, 2), MemorySegment.NULL);
            VkDescriptorImageInfo.imageView(VkDescriptorImageInfo.asSlice(imgInfos, 2), rgbaView);
            VkDescriptorImageInfo.imageLayout(VkDescriptorImageInfo.asSlice(imgInfos, 2), VK_IMAGE_LAYOUT_GENERAL);

            MemorySegment writes = VkWriteDescriptorSet.allocateArray(3, a);
            for (int b = 0; b < 3; b++) {
                MemorySegment w = VkWriteDescriptorSet.asSlice(writes, b);
                VkWriteDescriptorSet.sType(w, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                VkWriteDescriptorSet.dstSet(w, descSets[i]);
                VkWriteDescriptorSet.dstBinding(w, b);
                VkWriteDescriptorSet.descriptorCount(w, 1);
                VkWriteDescriptorSet.descriptorType(w, b < 2 ? 1 : 3);
                VkWriteDescriptorSet.pImageInfo(w, VkDescriptorImageInfo.asSlice(imgInfos, b));
            }
            Vulkan.vkUpdateDescriptorSets(device, 3, writes, 0, MemorySegment.NULL);
        }

        // Pipeline layout with 8-byte push constants (width, height)
        MemorySegment pcRange = VkPushConstantRange.allocate(a);
        VkPushConstantRange.stageFlags(pcRange, Vulkan.VK_SHADER_STAGE_COMPUTE_BIT());
        VkPushConstantRange.offset(pcRange, 0);
        VkPushConstantRange.size(pcRange, 8);
        MemorySegment plInfo = VkPipelineLayoutCreateInfo.allocate(a);
        VkPipelineLayoutCreateInfo.sType(plInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
        VkPipelineLayoutCreateInfo.setLayoutCount(plInfo, 1);
        VkPipelineLayoutCreateInfo.pSetLayouts(plInfo, a.allocateFrom(ValueLayout.ADDRESS, descSetLayout));
        VkPipelineLayoutCreateInfo.pushConstantRangeCount(plInfo, 1);
        VkPipelineLayoutCreateInfo.pPushConstantRanges(plInfo, pcRange);
        MemorySegment pPl = a.allocate(ValueLayout.ADDRESS);
        Vulkan.vkCreatePipelineLayout(device, plInfo, MemorySegment.NULL, pPl);
        computePipeLayout = pPl.get(ValueLayout.ADDRESS, 0);

        byte[] spvBytes;
        try (InputStream is = VulkanVideoH265Decoder.class.getResourceAsStream("/shaders/vulkan/compiled/nv12_to_rgba.spv")) {
            if (is == null) throw new IllegalStateException("Missing compiled nv12_to_rgba.spv");
            spvBytes = is.readAllBytes();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        MemorySegment spvSeg = a.allocate(spvBytes.length, 4);
        MemorySegment.copy(spvBytes, 0, spvSeg, ValueLayout.JAVA_BYTE, 0, spvBytes.length);
        MemorySegment smInfo = VkShaderModuleCreateInfo.allocate(a);
        VkShaderModuleCreateInfo.sType(smInfo, Vulkan.VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO());
        VkShaderModuleCreateInfo.codeSize(smInfo, spvBytes.length);
        VkShaderModuleCreateInfo.pCode(smInfo, spvSeg);
        MemorySegment pSm = a.allocate(ValueLayout.ADDRESS);
        Vulkan.vkCreateShaderModule(device, smInfo, MemorySegment.NULL, pSm);
        computeShaderMod = pSm.get(ValueLayout.ADDRESS, 0);

        MemorySegment stage = VkPipelineShaderStageCreateInfo.allocate(a);
        VkPipelineShaderStageCreateInfo.sType(stage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
        VkPipelineShaderStageCreateInfo.stage(stage, Vulkan.VK_SHADER_STAGE_COMPUTE_BIT());
        VkPipelineShaderStageCreateInfo.module(stage, computeShaderMod);
        VkPipelineShaderStageCreateInfo.pName(stage, a.allocateFrom("main"));

        MemorySegment cpCreate = VkComputePipelineCreateInfo.allocate(a);
        VkComputePipelineCreateInfo.sType(cpCreate, Vulkan.VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO());
        VkComputePipelineCreateInfo.stage(cpCreate, stage);
        VkComputePipelineCreateInfo.layout(cpCreate, computePipeLayout);
        MemorySegment pPipe = a.allocate(ValueLayout.ADDRESS);
        Vulkan.vkCreateComputePipelines(device, MemorySegment.NULL, 1, cpCreate, MemorySegment.NULL, pPipe);
        computePipeline = pPipe.get(ValueLayout.ADDRESS, 0);
    }

    public boolean decodeUpToSample(int targetSampleIdx) {
        int clampedTarget = Math.max(0, Math.min(demuxer.videoSamples.size() - 1, targetSampleIdx));
        if (lastDecodedSampleIdx < clampedTarget && lastDecodedSlot >= 0) {
            // Cross-queue SyncVal barrier (SYNC-HAZARD-WRITE-RACING-READ): retire any in-flight
            // Graphics Queue NV12->RGBA compute read of dpbArrayImage before Video Decode Queue
            // transitions DPB layers back to VIDEO_DECODE_DPB_KHR.
            MemorySegment gfxQ = ctx.getGraphicsQueue();
            if (gfxQ != null && !gfxQ.equals(MemorySegment.NULL)) {
                Vulkan.vkQueueWaitIdle(gfxQ);
            }
        }
        while (lastDecodedSampleIdx < clampedTarget) {
            int nextIdx = lastDecodedSampleIdx + 1;
            if (!decodeSingleSample(nextIdx)) {
                return false;
            }
            lastDecodedSampleIdx = nextIdx;
        }
        return true;
    }

    private boolean decodeSingleSample(int sampleIdx) {
        var sample = demuxer.videoSamples.get(sampleIdx);
        var annexSample = demuxer.extractSampleAnnexBWithSlices(sample);
        byte[] annexB = annexSample.data();
        int[] sliceOffsetsArr = annexSample.sliceOffsets();
        if (annexB.length == 0 || sliceOffsetsArr.length == 0 || annexB.length > bitstreamCapacity) {
            return false;
        }
        long alignedRange = ((annexB.length + bitstreamSizeAlignment - 1L) / bitstreamSizeAlignment) * bitstreamSizeAlignment;
        alignedRange = Math.min(bitstreamCapacity, alignedRange);
        MemorySegment.copy(annexB, 0, bitstreamMapped, ValueLayout.JAVA_BYTE, 0, annexB.length);
        if (alignedRange > annexB.length) {
            bitstreamMapped.asSlice(annexB.length, alignedRange - annexB.length).fill((byte) 0);
        }

        int dstSlot = sampleIdx % DPB_SLOTS;
        boolean hasRef = !sample.isKeyframe() && prevRefSlot >= 0 && prevRefSlot != dstSlot && dpbActivated[prevRefSlot];

        try (Arena a = TbbArena.ofConfined()) {
            VulkanFastCmd.resetCommandBuffer(videoCmdBuf.address(), 0);
            MemorySegment beginInfo = VkCommandBufferBeginInfo.allocate(a);
            VkCommandBufferBeginInfo.sType(beginInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO());
            VkCommandBufferBeginInfo.flags(beginInfo, 1);
            VulkanFastCmd.beginCommandBuffer(videoCmdBuf.address(), beginInfo.address());

            // Transition destination DPB layer (and reference layer if needed) to VIDEO_DECODE_DPB_KHR
            if (dpbLayouts[dstSlot] != VK_IMAGE_LAYOUT_VIDEO_DECODE_DPB_KHR) {
                transitionImageLayout(videoCmdBuf, a, dpbArrayImage, dpbLayouts[dstSlot], VK_IMAGE_LAYOUT_VIDEO_DECODE_DPB_KHR,
                        0, 0x00010000 /* VK_ACCESS_MEMORY_WRITE_BIT */,
                        Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(), Vulkan.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT(), dstSlot);
                dpbLayouts[dstSlot] = VK_IMAGE_LAYOUT_VIDEO_DECODE_DPB_KHR;
            }
            if (hasRef && dpbLayouts[prevRefSlot] != VK_IMAGE_LAYOUT_VIDEO_DECODE_DPB_KHR) {
                transitionImageLayout(videoCmdBuf, a, dpbArrayImage, dpbLayouts[prevRefSlot], VK_IMAGE_LAYOUT_VIDEO_DECODE_DPB_KHR,
                        0 /* cross-queue/compute read already retired by decodeFence */, 0x00008000 /* VK_ACCESS_MEMORY_READ_BIT */,
                        Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(), Vulkan.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT(), prevRefSlot);
                dpbLayouts[prevRefSlot] = VK_IMAGE_LAYOUT_VIDEO_DECODE_DPB_KHR;
            }

            // Prepare reference slot infos:
            // In BeginVideoCoding, unactivated setup slots MUST pass slotIndex = -1;
            // in vkCmdDecodeVideoKHR pSetupReferenceSlot, slotIndex MUST be dstSlot.
            int beginSlotCount = hasRef ? 2 : 1;
            MemorySegment beginSlots = VkVideoReferenceSlotInfoKHR.allocateArray(beginSlotCount, a);

            MemorySegment dstPicRes = VkVideoPictureResourceInfoKHR.allocate(a);
            VkVideoPictureResourceInfoKHR.sType(dstPicRes, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_PICTURE_RESOURCE_INFO_KHR());
            net.chiretallyn.vulkan.video.VkExtent2D.width(VkVideoPictureResourceInfoKHR.codedExtent(dstPicRes), codedWidth);
            net.chiretallyn.vulkan.video.VkExtent2D.height(VkVideoPictureResourceInfoKHR.codedExtent(dstPicRes), codedHeight);
            VkVideoPictureResourceInfoKHR.baseArrayLayer(dstPicRes, 0);
            VkVideoPictureResourceInfoKHR.imageViewBinding(dstPicRes, dpbFullViews[dstSlot]);

            MemorySegment dstDpbRef = StdVideoDecodeH265ReferenceInfo.allocate(a);
            dstDpbRef.fill((byte) 0);
            StdVideoDecodeH265ReferenceInfo.PicOrderCntVal(dstDpbRef, sampleIdx);

            MemorySegment dstDpbSlot = VkVideoDecodeH265DpbSlotInfoKHR.allocate(a);
            VkVideoDecodeH265DpbSlotInfoKHR.sType(dstDpbSlot, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_DECODE_H265_DPB_SLOT_INFO_KHR());
            VkVideoDecodeH265DpbSlotInfoKHR.pStdReferenceInfo(dstDpbSlot, dstDpbRef);

            MemorySegment setupSlot = VkVideoReferenceSlotInfoKHR.allocate(a);
            VkVideoReferenceSlotInfoKHR.sType(setupSlot, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_REFERENCE_SLOT_INFO_KHR());
            VkVideoReferenceSlotInfoKHR.pNext(setupSlot, dstDpbSlot);
            VkVideoReferenceSlotInfoKHR.slotIndex(setupSlot, dstSlot);
            VkVideoReferenceSlotInfoKHR.pPictureResource(setupSlot, dstPicRes);

            MemorySegment s0 = VkVideoReferenceSlotInfoKHR.asSlice(beginSlots, 0);
            VkVideoReferenceSlotInfoKHR.sType(s0, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_REFERENCE_SLOT_INFO_KHR());
            VkVideoReferenceSlotInfoKHR.pNext(s0, dstDpbSlot);
            VkVideoReferenceSlotInfoKHR.slotIndex(s0, dpbActivated[dstSlot] ? dstSlot : -1);
            VkVideoReferenceSlotInfoKHR.pPictureResource(s0, dstPicRes);

            MemorySegment refSlotForDecode = MemorySegment.NULL;
            if (hasRef) {
                MemorySegment refPicRes = VkVideoPictureResourceInfoKHR.allocate(a);
                VkVideoPictureResourceInfoKHR.sType(refPicRes, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_PICTURE_RESOURCE_INFO_KHR());
                net.chiretallyn.vulkan.video.VkExtent2D.width(VkVideoPictureResourceInfoKHR.codedExtent(refPicRes), codedWidth);
                net.chiretallyn.vulkan.video.VkExtent2D.height(VkVideoPictureResourceInfoKHR.codedExtent(refPicRes), codedHeight);
                VkVideoPictureResourceInfoKHR.baseArrayLayer(refPicRes, 0);
                VkVideoPictureResourceInfoKHR.imageViewBinding(refPicRes, dpbFullViews[prevRefSlot]);

                MemorySegment refInfo = StdVideoDecodeH265ReferenceInfo.allocate(a);
                refInfo.fill((byte) 0);
                StdVideoDecodeH265ReferenceInfo.PicOrderCntVal(refInfo, prevRefPoc);

                MemorySegment refDpbSlot = VkVideoDecodeH265DpbSlotInfoKHR.allocate(a);
                VkVideoDecodeH265DpbSlotInfoKHR.sType(refDpbSlot, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_DECODE_H265_DPB_SLOT_INFO_KHR());
                VkVideoDecodeH265DpbSlotInfoKHR.pStdReferenceInfo(refDpbSlot, refInfo);

                MemorySegment s1 = VkVideoReferenceSlotInfoKHR.asSlice(beginSlots, 1);
                VkVideoReferenceSlotInfoKHR.sType(s1, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_REFERENCE_SLOT_INFO_KHR());
                VkVideoReferenceSlotInfoKHR.pNext(s1, refDpbSlot);
                VkVideoReferenceSlotInfoKHR.slotIndex(s1, prevRefSlot);
                VkVideoReferenceSlotInfoKHR.pPictureResource(s1, refPicRes);
                refSlotForDecode = s1;
            }

            // Begin Video Coding
            MemorySegment beginVid = VkVideoBeginCodingInfoKHR.allocate(a);
            VkVideoBeginCodingInfoKHR.sType(beginVid, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_BEGIN_CODING_INFO_KHR());
            VkVideoBeginCodingInfoKHR.videoSession(beginVid, videoSession);
            VkVideoBeginCodingInfoKHR.videoSessionParameters(beginVid, videoSessionParams);
            VkVideoBeginCodingInfoKHR.referenceSlotCount(beginVid, beginSlotCount);
            VkVideoBeginCodingInfoKHR.pReferenceSlots(beginVid, beginSlots);
            PFN_vkCmdBeginVideoCodingKHR.invoke(fnCmdBeginVideoCoding, videoCmdBuf, beginVid);

            if (sessionResetPending) {
                MemorySegment ctrl = VkVideoCodingControlInfoKHR.allocate(a);
                VkVideoCodingControlInfoKHR.sType(ctrl, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_CODING_CONTROL_INFO_KHR());
                VkVideoCodingControlInfoKHR.flags(ctrl, 1 /* VK_VIDEO_CODING_CONTROL_RESET_BIT_KHR */);
                PFN_vkCmdControlVideoCodingKHR.invoke(fnCmdControlVideoCoding, videoCmdBuf, ctrl);
                sessionResetPending = false;
            }

            // Setup H.265 Picture Info
            MemorySegment stdPic = StdVideoDecodeH265PictureInfo.allocate(a);
            stdPic.fill((byte) 0);
            boolean useSpsStRps = !sample.isKeyframe() && !demuxer.spsInfo.shortTermRefPicSets.isEmpty();
            int picFlags = (sample.isKeyframe() ? (1 | (1 << 1)) : 0)
                    | (1 << 2) /* IsReference */
                    | (useSpsStRps ? (1 << 3) /* short_term_ref_pic_set_sps_flag */ : 0);
            StdVideoDecodeH265PictureInfo.flags(stdPic).set(ValueLayout.JAVA_INT, 0, picFlags);
            StdVideoDecodeH265PictureInfo.sps_video_parameter_set_id(stdPic, (byte) demuxer.spsInfo.vpsId);
            StdVideoDecodeH265PictureInfo.pps_seq_parameter_set_id(stdPic, (byte) demuxer.spsInfo.spsId);
            StdVideoDecodeH265PictureInfo.pps_pic_parameter_set_id(stdPic, (byte) demuxer.ppsInfo.ppsId);
            StdVideoDecodeH265PictureInfo.NumDeltaPocsOfRefRpsIdx(stdPic, (byte) 0);
            StdVideoDecodeH265PictureInfo.PicOrderCntVal(stdPic, sampleIdx);
            for (int r = 0; r < 8; r++) {
                StdVideoDecodeH265PictureInfo.RefPicSetStCurrBefore(stdPic, r, (byte) 0xFF);
                StdVideoDecodeH265PictureInfo.RefPicSetStCurrAfter(stdPic, r, (byte) 0xFF);
                StdVideoDecodeH265PictureInfo.RefPicSetLtCurr(stdPic, r, (byte) 0xFF);
            }
            if (hasRef) {
                StdVideoDecodeH265PictureInfo.NumBitsForSTRefPicSetInSlice(stdPic, (short) 0);
                StdVideoDecodeH265PictureInfo.RefPicSetStCurrBefore(stdPic, 0, (byte) prevRefSlot);
            }

            if (sampleIdx <= 1) {
                StringBuilder hex = new StringBuilder();
                int take = Math.min(16, annexB.length);
                for (int h = 0; h < take; h++) hex.append(String.format("%02x ", annexB[h] & 0xFF));
                LOGGER.info("[VulkanVideo] Frame {} (key={}, hasRef={}): len={} aligned={} sliceOffsets={} picFlags=0x{} bytes=[{}]",
                        sampleIdx, sample.isKeyframe(), hasRef, annexB.length, alignedRange,
                        Arrays.toString(sliceOffsetsArr), Integer.toHexString(picFlags), hex.toString().trim());
            }

            MemorySegment pSliceOffsets = a.allocate(MemoryLayout.sequenceLayout(sliceOffsetsArr.length, ValueLayout.JAVA_INT));
            for (int si = 0; si < sliceOffsetsArr.length; si++) {
                pSliceOffsets.setAtIndex(ValueLayout.JAVA_INT, si, sliceOffsetsArr[si]);
            }
            MemorySegment h265Pic = VkVideoDecodeH265PictureInfoKHR.allocate(a);
            VkVideoDecodeH265PictureInfoKHR.sType(h265Pic, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_DECODE_H265_PICTURE_INFO_KHR());
            VkVideoDecodeH265PictureInfoKHR.pStdPictureInfo(h265Pic, stdPic);
            VkVideoDecodeH265PictureInfoKHR.sliceSegmentCount(h265Pic, sliceOffsetsArr.length);
            VkVideoDecodeH265PictureInfoKHR.pSliceSegmentOffsets(h265Pic, pSliceOffsets);

            MemorySegment decInfo = VkVideoDecodeInfoKHR.allocate(a);
            VkVideoDecodeInfoKHR.sType(decInfo, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_DECODE_INFO_KHR());
            VkVideoDecodeInfoKHR.pNext(decInfo, h265Pic);
            VkVideoDecodeInfoKHR.srcBuffer(decInfo, bitstreamBuffer);
            VkVideoDecodeInfoKHR.srcBufferOffset(decInfo, 0L);
            VkVideoDecodeInfoKHR.srcBufferRange(decInfo, alignedRange);
            MemorySegment decDst = VkVideoDecodeInfoKHR.dstPictureResource(decInfo);
            VkVideoPictureResourceInfoKHR.sType(decDst, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_PICTURE_RESOURCE_INFO_KHR());
            VkVideoPictureResourceInfoKHR.pNext(decDst, MemorySegment.NULL);
            net.chiretallyn.vulkan.video.VkExtent2D.width(VkVideoPictureResourceInfoKHR.codedExtent(decDst), codedWidth);
            net.chiretallyn.vulkan.video.VkExtent2D.height(VkVideoPictureResourceInfoKHR.codedExtent(decDst), codedHeight);
            VkVideoPictureResourceInfoKHR.baseArrayLayer(decDst, 0);
            VkVideoPictureResourceInfoKHR.imageViewBinding(decDst, dpbFullViews[dstSlot]);
            VkVideoDecodeInfoKHR.pSetupReferenceSlot(decInfo, setupSlot);
            VkVideoDecodeInfoKHR.referenceSlotCount(decInfo, hasRef ? 1 : 0);
            VkVideoDecodeInfoKHR.pReferenceSlots(decInfo, refSlotForDecode);

            PFN_vkCmdDecodeVideoKHR.invoke(fnCmdDecodeVideo, videoCmdBuf, decInfo);

            MemorySegment endVid = VkVideoEndCodingInfoKHR.allocate(a);
            VkVideoEndCodingInfoKHR.sType(endVid, VulkanVideo.VK_STRUCTURE_TYPE_VIDEO_END_CODING_INFO_KHR());
            PFN_vkCmdEndVideoCodingKHR.invoke(fnCmdEndVideoCoding, videoCmdBuf, endVid);

            // Transition decoded NV12 layer to SHADER_READ_ONLY_OPTIMAL for 2D compute conversion
            // (Avoid SHADER_READ_BIT on Video Decode queue stage mask per VUID-02820; decodeFence ensures host/gfx visibility.)
            transitionImageLayout(videoCmdBuf, a, dpbArrayImage, VK_IMAGE_LAYOUT_VIDEO_DECODE_DPB_KHR, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                    0x00010000 /* VK_ACCESS_MEMORY_WRITE_BIT */, 0,
                    Vulkan.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT(), Vulkan.VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT(), dstSlot);
            dpbLayouts[dstSlot] = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;

            VulkanFastCmd.endCommandBuffer(videoCmdBuf.address());

            MemorySegment sub = VkSubmitInfo.allocate(a);
            VkSubmitInfo.sType(sub, Vulkan.VK_STRUCTURE_TYPE_SUBMIT_INFO());
            VkSubmitInfo.commandBufferCount(sub, 1);
            VkSubmitInfo.pCommandBuffers(sub, a.allocateFrom(ValueLayout.ADDRESS, videoCmdBuf));

            Vulkan.vkResetFences(ctx.getDevice(), 1, a.allocateFrom(ValueLayout.ADDRESS, decodeFence));
            int subRes = Vulkan.vkQueueSubmit(ctx.getVideoDecodeQueue(), 1, sub, decodeFence);
            if (subRes != 0) {
                LOGGER.warn("[VulkanVideo] vkQueueSubmit failed on sample {}: res={}", sampleIdx, subRes);
                return false;
            }
            int waitRes = Vulkan.vkWaitForFences(ctx.getDevice(), 1, a.allocateFrom(ValueLayout.ADDRESS, decodeFence), 1, 2_000_000_000L);
            if (waitRes != 0) {
                LOGGER.warn("[VulkanVideo] vkWaitForFences failed/timed out on sample {}: res={}", sampleIdx, waitRes);
                return false;
            }

            dpbActivated[dstSlot] = true;
            lastDecodedSlot = dstSlot;
            prevRefSlot = dstSlot;
            prevRefPoc = sampleIdx;
            return true;
        }
    }

    public void recordPresentFrame(MemorySegment gfxCmd, Arena a, MemorySegment swapchainImage, int winW, int winH) {
        long cmdAddr = gfxCmd.address();

        // 1. Transition rgbaImage -> GENERAL for compute write (guard previous frame's blit read!)
        int prevSrcAccess = (rgbaLayout == VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL) ? Vulkan.VK_ACCESS_TRANSFER_READ_BIT() : 0;
        int prevSrcStage = (rgbaLayout == VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL)
                ? Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT()
                : Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT();
        transitionImageLayout(gfxCmd, a, rgbaImage, rgbaLayout, VK_IMAGE_LAYOUT_GENERAL,
                prevSrcAccess, Vulkan.VK_ACCESS_SHADER_WRITE_BIT(), prevSrcStage, Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT());

        // 2. Dispatch 2D NV12->RGBA compute shader
        VulkanFastCmd.cmdBindPipeline(cmdAddr, 1 /* COMPUTE */, computePipeline.address());
        VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 1, computePipeLayout.address(), 0, 1,
                a.allocateFrom(ValueLayout.ADDRESS, descSets[lastDecodedSlot]).address(), 0, 0L);
        MemorySegment pc = a.allocate(8, 4);
        pc.set(ValueLayout.JAVA_INT, 0, width);
        pc.set(ValueLayout.JAVA_INT, 4, height);
        VulkanFastCmd.cmdPushConstants(cmdAddr, computePipeLayout.address(), Vulkan.VK_SHADER_STAGE_COMPUTE_BIT(), 0, 8, pc.address());
        VulkanFastCmd.cmdDispatch(cmdAddr, (width + 15) / 16, (height + 15) / 16, 1);

        // 3. Transition rgbaImage -> TRANSFER_SRC_OPTIMAL, swapchainImage -> TRANSFER_DST_OPTIMAL
        transitionImageLayout(gfxCmd, a, rgbaImage, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                Vulkan.VK_ACCESS_SHADER_WRITE_BIT(), Vulkan.VK_ACCESS_TRANSFER_READ_BIT(),
                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(), Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT());
        rgbaLayout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;

        transitionImageLayout(gfxCmd, a, swapchainImage, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                0, Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(),
                Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT() | Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(),
                Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT());

        // 4. Clear letterbox bars to black & blit 4K video preserving 16:9 aspect ratio
        MemorySegment clearCol = VkClearColorValue.allocate(a);
        clearCol.fill((byte) 0);
        MemorySegment range = VkImageSubresourceRange.allocate(a);
        VkImageSubresourceRange.aspectMask(range, VK_IMAGE_ASPECT_COLOR_BIT);
        VkImageSubresourceRange.levelCount(range, 1);
        VkImageSubresourceRange.layerCount(range, 1);
        Vulkan.vkCmdClearColorImage(gfxCmd, swapchainImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, clearCol, 1, range);

        // Synchronize clear -> blit writes on swapchainImage (prevents SYNC-HAZARD-WRITE-AFTER-WRITE)
        transitionImageLayout(gfxCmd, a, swapchainImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(),
                Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(), Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT());

        float videoAspect = (float) width / (float) Math.max(1, height);
        float winAspect = (float) winW / (float) Math.max(1, winH);
        int dstX0 = 0, dstY0 = 0, dstX1 = winW, dstY1 = winH;
        if (winAspect > videoAspect) {
            int scaledW = Math.round(winH * videoAspect);
            dstX0 = (winW - scaledW) / 2;
            dstX1 = dstX0 + scaledW;
        } else if (winAspect < videoAspect) {
            int scaledH = Math.round(winW / videoAspect);
            dstY0 = (winH - scaledH) / 2;
            dstY1 = dstY0 + scaledH;
        }

        MemorySegment blit = VkImageBlit.allocate(a);
        blit.fill((byte) 0);
        VkImageSubresourceLayers.aspectMask(VkImageBlit.srcSubresource(blit), VK_IMAGE_ASPECT_COLOR_BIT);
        VkImageSubresourceLayers.layerCount(VkImageBlit.srcSubresource(blit), 1);
        VkOffset3D.x(VkImageBlit.srcOffsets(blit, 1), width);
        VkOffset3D.y(VkImageBlit.srcOffsets(blit, 1), height);
        VkOffset3D.z(VkImageBlit.srcOffsets(blit, 1), 1);

        VkImageSubresourceLayers.aspectMask(VkImageBlit.dstSubresource(blit), VK_IMAGE_ASPECT_COLOR_BIT);
        VkImageSubresourceLayers.layerCount(VkImageBlit.dstSubresource(blit), 1);
        VkOffset3D.x(VkImageBlit.dstOffsets(blit, 0), dstX0);
        VkOffset3D.y(VkImageBlit.dstOffsets(blit, 0), dstY0);
        VkOffset3D.z(VkImageBlit.dstOffsets(blit, 0), 0);
        VkOffset3D.x(VkImageBlit.dstOffsets(blit, 1), dstX1);
        VkOffset3D.y(VkImageBlit.dstOffsets(blit, 1), dstY1);
        VkOffset3D.z(VkImageBlit.dstOffsets(blit, 1), 1);

        Vulkan.vkCmdBlitImage(gfxCmd,
                rgbaImage, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                swapchainImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                1, blit, 1 /* VK_FILTER_LINEAR */);

        // 5. Transition swapchainImage -> PRESENT_SRC_KHR
        transitionImageLayout(gfxCmd, a, swapchainImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR,
                Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), 0,
                Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(), Vulkan.VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT());
    }

    private MemorySegment createImageView(Arena a, MemorySegment device, MemorySegment img, int format, int aspectMask, int viewUsage) {
        return createImageView(a, device, img, format, aspectMask, viewUsage, 0);
    }

    private MemorySegment createImageView(Arena a, MemorySegment device, MemorySegment img, int format, int aspectMask, int viewUsage, int baseArrayLayer) {
        MemorySegment ivInfo = VkImageViewCreateInfo.allocate(a);
        VkImageViewCreateInfo.sType(ivInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
        if (viewUsage != 0) {
            MemorySegment usageInfo = VkImageViewUsageCreateInfo.allocate(a);
            VkImageViewUsageCreateInfo.sType(usageInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_USAGE_CREATE_INFO());
            VkImageViewUsageCreateInfo.pNext(usageInfo, MemorySegment.NULL);
            VkImageViewUsageCreateInfo.usage(usageInfo, viewUsage);
            VkImageViewCreateInfo.pNext(ivInfo, usageInfo);
        } else {
            VkImageViewCreateInfo.pNext(ivInfo, MemorySegment.NULL);
        }
        VkImageViewCreateInfo.image(ivInfo, img);
        VkImageViewCreateInfo.viewType(ivInfo, 1 /* 2D */);
        VkImageViewCreateInfo.format(ivInfo, format);
        MemorySegment sub = VkImageViewCreateInfo.subresourceRange(ivInfo);
        VkImageSubresourceRange.aspectMask(sub, aspectMask);
        VkImageSubresourceRange.levelCount(sub, 1);
        VkImageSubresourceRange.baseArrayLayer(sub, baseArrayLayer);
        VkImageSubresourceRange.layerCount(sub, 1);
        MemorySegment pIv = a.allocate(ValueLayout.ADDRESS);
        Vulkan.vkCreateImageView(device, ivInfo, MemorySegment.NULL, pIv);
        return pIv.get(ValueLayout.ADDRESS, 0);
    }

    private MemorySegment allocDeviceMemory(long size, int memTypeIndex, Arena a) {
        MemorySegment ai = VkMemoryAllocateInfo.allocate(a);
        VkMemoryAllocateInfo.sType(ai, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
        VkMemoryAllocateInfo.allocationSize(ai, size);
        VkMemoryAllocateInfo.memoryTypeIndex(ai, memTypeIndex);
        MemorySegment pMem = a.allocate(ValueLayout.ADDRESS);
        if (Vulkan.vkAllocateMemory(ctx.getDevice(), ai, MemorySegment.NULL, pMem) != 0) {
            throw new IllegalStateException("vkAllocateMemory failed for video resource");
        }
        return pMem.get(ValueLayout.ADDRESS, 0);
    }

    private int findMemoryType(int typeFilter, int requiredProps) {
        try (Arena a = TbbArena.ofConfined()) {
            MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(a);
            Vulkan.vkGetPhysicalDeviceMemoryProperties(ctx.getPhysicalDevice(), memProps);
            int count = VkPhysicalDeviceMemoryProperties.memoryTypeCount(memProps);
            for (int i = 0; i < count; i++) {
                if ((typeFilter & (1 << i)) != 0) {
                    int flags = VkMemoryType.propertyFlags(VkPhysicalDeviceMemoryProperties.memoryTypes(memProps, i));
                    if ((flags & requiredProps) == requiredProps) return i;
                }
            }
        }
        return -1;
    }

    @Override
    public void close() {
        MemorySegment device = ctx.getDevice();
        if (device.equals(MemorySegment.NULL)) return;
        try {
            Vulkan.vkDeviceWaitIdle(device);
        } catch (Throwable ignored) {
        }
        if (!computePipeline.equals(MemorySegment.NULL))
            Vulkan.vkDestroyPipeline(device, computePipeline, MemorySegment.NULL);
        if (!computeShaderMod.equals(MemorySegment.NULL))
            Vulkan.vkDestroyShaderModule(device, computeShaderMod, MemorySegment.NULL);
        if (!computePipeLayout.equals(MemorySegment.NULL))
            Vulkan.vkDestroyPipelineLayout(device, computePipeLayout, MemorySegment.NULL);
        if (!descPool.equals(MemorySegment.NULL)) Vulkan.vkDestroyDescriptorPool(device, descPool, MemorySegment.NULL);
        if (!descSetLayout.equals(MemorySegment.NULL))
            Vulkan.vkDestroyDescriptorSetLayout(device, descSetLayout, MemorySegment.NULL);
        if (!linearSampler.equals(MemorySegment.NULL))
            Vulkan.vkDestroySampler(device, linearSampler, MemorySegment.NULL);
        if (!rgbaView.equals(MemorySegment.NULL)) Vulkan.vkDestroyImageView(device, rgbaView, MemorySegment.NULL);
        if (!rgbaImage.equals(MemorySegment.NULL)) Vulkan.vkDestroyImage(device, rgbaImage, MemorySegment.NULL);
        if (!rgbaMemory.equals(MemorySegment.NULL)) Vulkan.vkFreeMemory(device, rgbaMemory, MemorySegment.NULL);
        for (int i = 0; i < DPB_SLOTS; i++) {
            if (dpbYViews[i] != null && !dpbYViews[i].equals(MemorySegment.NULL))
                Vulkan.vkDestroyImageView(device, dpbYViews[i], MemorySegment.NULL);
            if (dpbUvViews[i] != null && !dpbUvViews[i].equals(MemorySegment.NULL))
                Vulkan.vkDestroyImageView(device, dpbUvViews[i], MemorySegment.NULL);
            if (dpbFullViews[i] != null && !dpbFullViews[i].equals(MemorySegment.NULL))
                Vulkan.vkDestroyImageView(device, dpbFullViews[i], MemorySegment.NULL);
        }
        if (dpbArrayImage != null && !dpbArrayImage.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyImage(device, dpbArrayImage, MemorySegment.NULL);
            dpbArrayImage = MemorySegment.NULL;
        }
        if (dpbArrayMemory != null && !dpbArrayMemory.equals(MemorySegment.NULL)) {
            Vulkan.vkFreeMemory(device, dpbArrayMemory, MemorySegment.NULL);
            dpbArrayMemory = MemorySegment.NULL;
        }
        if (!bitstreamMapped.equals(MemorySegment.NULL)) Vulkan.vkUnmapMemory(device, bitstreamMemory);
        if (!bitstreamBuffer.equals(MemorySegment.NULL))
            Vulkan.vkDestroyBuffer(device, bitstreamBuffer, MemorySegment.NULL);
        if (!bitstreamMemory.equals(MemorySegment.NULL))
            Vulkan.vkFreeMemory(device, bitstreamMemory, MemorySegment.NULL);
        if (!decodeFence.equals(MemorySegment.NULL)) Vulkan.vkDestroyFence(device, decodeFence, MemorySegment.NULL);
        if (!videoCmdPool.equals(MemorySegment.NULL))
            Vulkan.vkDestroyCommandPool(device, videoCmdPool, MemorySegment.NULL);
        if (!videoSessionParams.equals(MemorySegment.NULL))
            PFN_vkDestroyVideoSessionParametersKHR.invoke(fnDestroyVideoSessionParams, device, videoSessionParams, MemorySegment.NULL);
        if (!videoSession.equals(MemorySegment.NULL))
            PFN_vkDestroyVideoSessionKHR.invoke(fnDestroyVideoSession, device, videoSession, MemorySegment.NULL);
        for (MemorySegment mem : sessionMemories) {
            if (mem != null && !mem.equals(MemorySegment.NULL)) Vulkan.vkFreeMemory(device, mem, MemorySegment.NULL);
        }
        if (resArena != null) {
            resArena.close();
            resArena = null;
        }
    }
}
