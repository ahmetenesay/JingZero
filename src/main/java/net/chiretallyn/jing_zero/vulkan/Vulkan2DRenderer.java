package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Bare-Metal Vulkan 2D Hardware Rasterizer & Presenter (Zero LWJGL).
 * <p>
 * Bypasses all legacy Minecraft OpenGL texture pipelines (GlStateManager, GL11C, guiGraphics.blit).
 * Directly uploads Skia off-heap 2D pixel buffers (F3 telemetry, vector UI, HUDs) into a host-coherent
 * staging buffer and issues direct hardware DMA transfer commands (vkCmdCopyBufferToImage)
 * into the Vulkan 1.4 swapchain image on the primary GPU.
 */
public final class Vulkan2DRenderer {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");
    private static final Vulkan2DRenderer INSTANCE = new Vulkan2DRenderer();

    public static Vulkan2DRenderer getInstance() {
        return INSTANCE;
    }

    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment physicalDevice = MemorySegment.NULL;

    private MemorySegment stagingBuffer = MemorySegment.NULL;
    private MemorySegment stagingMemory = MemorySegment.NULL;
    private MemorySegment mappedSegment = MemorySegment.NULL;
    private long bufferCapacity = 0;

    private int bufferWidth = 0;
    private int bufferHeight = 0;
    private volatile boolean hasPendingFrame = false;

    private Vulkan2DRenderer() {}

    public synchronized void init(MemorySegment device, MemorySegment physicalDevice) {
        this.device = device;
        this.physicalDevice = physicalDevice;
        LOGGER.info("[Vulkan2DRenderer] Initialized bare-metal 2D transfer pipeline.");
    }

    /**
     * Uploads Skia native off-heap pixel buffer directly into the Vulkan staging memory.
     */
    public synchronized void uploadPixels(MemorySegment pixelBuffer, int width, int height) {
        if (pixelBuffer == null || pixelBuffer.equals(MemorySegment.NULL) || width <= 0 || height <= 0) {
            return;
        }

        if (device.equals(MemorySegment.NULL)) {
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized()) {
                init(ctx.getDevice(), ctx.getPhysicalDeviceInfo().device());
            } else {
                return;
            }
        }

        long requiredBytes = (long) width * height * 4L;
        ensureBufferCapacity(requiredBytes);

        if (mappedSegment != null && !mappedSegment.equals(MemorySegment.NULL)) {
            MemorySegment.copy(pixelBuffer, 0L, mappedSegment, 0L, requiredBytes);
            this.bufferWidth = width;
            this.bufferHeight = height;
            this.hasPendingFrame = true;
        }
    }

    private void ensureBufferCapacity(long requiredBytes) {
        if (stagingBuffer.equals(MemorySegment.NULL) || bufferCapacity < requiredBytes) {
            destroyBuffer();

            long allocSize = Math.max(requiredBytes, 1920L * 1080L * 4L); // Allocate at least 1080p
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                // 1. Create Staging Buffer (TRANSFER_SRC)
                MemorySegment bufInfo = VkBufferCreateInfo.allocate(arena);
                VkBufferCreateInfo.sType(bufInfo, Vulkan.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO());
                VkBufferCreateInfo.pNext(bufInfo, MemorySegment.NULL);
                VkBufferCreateInfo.flags(bufInfo, 0);
                VkBufferCreateInfo.size(bufInfo, allocSize);
                VkBufferCreateInfo.usage(bufInfo, 1 /* VK_BUFFER_USAGE_TRANSFER_SRC_BIT */);
                VkBufferCreateInfo.sharingMode(bufInfo, 0 /* VK_SHARING_MODE_EXCLUSIVE */);
                VkBufferCreateInfo.queueFamilyIndexCount(bufInfo, 0);
                VkBufferCreateInfo.pQueueFamilyIndices(bufInfo, MemorySegment.NULL);

                MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
                MemorySegment pBuf = arena.allocate(Vulkan.C_POINTER);
                int res = Vulkan.vkCreateBuffer(device, bufInfo, vkAlloc, pBuf);
                if (res != Vulkan.VK_SUCCESS()) {
                    LOGGER.error("[Vulkan2DRenderer] Failed to create staging buffer: {}", res);
                    return;
                }
                this.stagingBuffer = MemorySegment.ofAddress(pBuf.get(ValueLayout.JAVA_LONG, 0));

                // 2. Query Memory Requirements
                MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
                Vulkan.vkGetBufferMemoryRequirements(device, this.stagingBuffer, memReqs);
                long reqSize = VkMemoryRequirements.size(memReqs);
                int typeFilter = VkMemoryRequirements.memoryTypeBits(memReqs);

                // 3. Find Host-Visible + Host-Coherent Memory Type
                int memTypeIndex = findMemoryType(typeFilter, 2 /* HOST_VISIBLE */ | 4 /* HOST_COHERENT */);
                if (memTypeIndex == -1) {
                    LOGGER.error("[Vulkan2DRenderer] No suitable host-visible memory type found!");
                    return;
                }

                // 4. Allocate Device Memory
                MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
                VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
                VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
                VkMemoryAllocateInfo.allocationSize(allocInfo, reqSize);
                VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memTypeIndex);

                MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
                res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
                if (res != Vulkan.VK_SUCCESS()) {
                    LOGGER.error("[Vulkan2DRenderer] Failed allocating staging memory: {}", res);
                    return;
                }
                this.stagingMemory = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));

                // 5. Bind Buffer Memory
                Vulkan.vkBindBufferMemory(device, this.stagingBuffer, this.stagingMemory, 0L);

                // 6. Map Memory Continuously
                MemorySegment ppData = arena.allocate(Vulkan.C_POINTER);
                res = Vulkan.vkMapMemory(device, this.stagingMemory, 0L, reqSize, 0, ppData);
                if (res != Vulkan.VK_SUCCESS()) {
                    LOGGER.error("[Vulkan2DRenderer] Failed mapping staging memory: {}", res);
                    return;
                }
                long mappedAddr = ppData.get(ValueLayout.JAVA_LONG, 0);
                this.mappedSegment = MemorySegment.ofAddress(mappedAddr).reinterpret(reqSize);
                this.bufferCapacity = reqSize;
                net.chiretallyn.jing_zero.memory.VulkanVramCleaner.onVramAllocated(reqSize);

                LOGGER.info("[Vulkan2DRenderer] Host-visible staging buffer allocated: {} MB", (reqSize / (1024 * 1024)));
            }
        }
    }

    private int findMemoryType(int typeFilter, int properties) {
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(arena);
            Vulkan.vkGetPhysicalDeviceMemoryProperties(physicalDevice, memProps);

            int typeCount = VkPhysicalDeviceMemoryProperties.memoryTypeCount(memProps);
            MemorySegment memTypes = VkPhysicalDeviceMemoryProperties.memoryTypes(memProps);

            for (int i = 0; i < typeCount; i++) {
                if ((typeFilter & (1 << i)) != 0) {
                    MemorySegment typeSlice = VkMemoryType.asSlice(memTypes, i);
                    int flags = VkMemoryType.propertyFlags(typeSlice);
                    if ((flags & properties) == properties) {
                        return i;
                    }
                }
            }
        }
        return -1;
    }

    /**
     * Records the direct hardware DMA transfer of 2D Skia pixels into the target swapchain image.
     */
    public synchronized boolean recordTransfer(MemorySegment cmd, MemorySegment swapchainImage, int targetWidth, int targetHeight) {
        if (stagingBuffer.equals(MemorySegment.NULL) || bufferWidth <= 0 || bufferHeight <= 0) {
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                // 1. Barrier: Transition to TRANSFER_DST_OPTIMAL
                transitionImageLayout(cmd, swapchainImage,
                        0 /* VK_IMAGE_LAYOUT_UNDEFINED */,
                        7 /* VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL */,
                        0, Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(),
                        Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(),
                        Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(),
                        arena);

                // 2. Clear Swapchain Surface to Cyberpunk Dark Background (#0F111A)
                MemorySegment clearColor = VkClearColorValue.allocate(arena);
                VkClearColorValue.float32(clearColor, 0, 0.058f);
                VkClearColorValue.float32(clearColor, 1, 0.066f);
                VkClearColorValue.float32(clearColor, 2, 0.102f);
                VkClearColorValue.float32(clearColor, 3, 1.0f);

                MemorySegment range = VkImageSubresourceRange.allocate(arena);
                VkImageSubresourceRange.aspectMask(range, 1 /* VK_IMAGE_ASPECT_COLOR_BIT */);
                VkImageSubresourceRange.baseMipLevel(range, 0);
                VkImageSubresourceRange.levelCount(range, 1);
                VkImageSubresourceRange.baseArrayLayer(range, 0);
                VkImageSubresourceRange.layerCount(range, 1);

                VulkanFastCmd.cmdClearColorImage(cmd.address(), swapchainImage.address(),
                        7 /* VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL */, clearColor.address(), 1, range.address());

                // 3. Barrier: Transition to PRESENT_SRC_KHR
                transitionImageLayout(cmd, swapchainImage,
                        7 /* VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL */,
                        1000001002 /* VK_IMAGE_LAYOUT_PRESENT_SRC_KHR */,
                        Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), 0,
                        Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(),
                        Vulkan.VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT(),
                        arena);
            }
            return true;
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            // 1. Barrier: Transition swapchain image to TRANSFER_DST_OPTIMAL (7)
            transitionImageLayout(cmd, swapchainImage,
                    0 /* VK_IMAGE_LAYOUT_UNDEFINED */,
                    7 /* VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL */,
                    0, Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(),
                    arena);

            // 2. Issue DMA Copy from Staging Buffer to Swapchain Image
            MemorySegment region = VkBufferImageCopy.allocate(arena);
            VkBufferImageCopy.bufferOffset(region, 0L);
            VkBufferImageCopy.bufferRowLength(region, 0);
            VkBufferImageCopy.bufferImageHeight(region, 0);

            MemorySegment subres = VkBufferImageCopy.imageSubresource(region);
            VkImageSubresourceLayers.aspectMask(subres, Vulkan.VK_IMAGE_ASPECT_COLOR_BIT());
            VkImageSubresourceLayers.mipLevel(subres, 0);
            VkImageSubresourceLayers.baseArrayLayer(subres, 0);
            VkImageSubresourceLayers.layerCount(subres, 1);

            MemorySegment offset = VkBufferImageCopy.imageOffset(region);
            VkOffset3D.x(offset, 0);
            VkOffset3D.y(offset, 0);
            VkOffset3D.z(offset, 0);

            MemorySegment extent = VkBufferImageCopy.imageExtent(region);
            VkExtent3D.width(extent, Math.min(bufferWidth, targetWidth));
            VkExtent3D.height(extent, Math.min(bufferHeight, targetHeight));
            VkExtent3D.depth(extent, 1);

            VulkanFastCmd.cmdCopyBufferToImage(cmd.address(), stagingBuffer.address(), swapchainImage.address(),
                    7 /* VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL */, 1, region.address());

            // 3. Barrier: Transition swapchain image to PRESENT_SRC_KHR (1000001002)
            transitionImageLayout(cmd, swapchainImage,
                    7 /* VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL */,
                    1000001002 /* VK_IMAGE_LAYOUT_PRESENT_SRC_KHR */,
                    Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(),
                    0,
                    Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT(),
                    arena);

            this.hasPendingFrame = false;
            return true;
        }
    }

    private void transitionImageLayout(MemorySegment cmd, MemorySegment image,
                                       int oldLayout, int newLayout,
                                       int srcAccess, int dstAccess,
                                       int srcStage, int dstStage,
                                       Arena arena) {
        MemorySegment barrier = VkImageMemoryBarrier.allocate(arena);
        VkImageMemoryBarrier.sType(barrier, Vulkan.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER());
        VkImageMemoryBarrier.pNext(barrier, MemorySegment.NULL);
        VkImageMemoryBarrier.oldLayout(barrier, oldLayout);
        VkImageMemoryBarrier.newLayout(barrier, newLayout);
        VkImageMemoryBarrier.srcAccessMask(barrier, srcAccess);
        VkImageMemoryBarrier.dstAccessMask(barrier, dstAccess);
        VkImageMemoryBarrier.srcQueueFamilyIndex(barrier, -1 /* VK_QUEUE_FAMILY_IGNORED */);
        VkImageMemoryBarrier.dstQueueFamilyIndex(barrier, -1 /* VK_QUEUE_FAMILY_IGNORED */);
        VkImageMemoryBarrier.image(barrier, image);

        MemorySegment subres = VkImageMemoryBarrier.subresourceRange(barrier);
        VkImageSubresourceRange.aspectMask(subres, Vulkan.VK_IMAGE_ASPECT_COLOR_BIT());
        VkImageSubresourceRange.baseMipLevel(subres, 0);
        VkImageSubresourceRange.levelCount(subres, 1);
        VkImageSubresourceRange.baseArrayLayer(subres, 0);
        VkImageSubresourceRange.layerCount(subres, 1);

        VulkanFastCmd.cmdPipelineBarrier(cmd.address(), srcStage, dstStage, 0, 0, 0L, 0, 0L, 1, barrier.address());
    }

    public synchronized void destroyBuffer() {
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment dev = device;
            MemorySegment buf = stagingBuffer;
            MemorySegment mem = stagingMemory;
            MemorySegment mapped = mappedSegment;
            long cap = bufferCapacity;

            stagingBuffer = MemorySegment.NULL;
            stagingMemory = MemorySegment.NULL;
            mappedSegment = MemorySegment.NULL;
            bufferCapacity = 0;

            Runnable destroyAction = () -> {
                MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
                if (mapped != null && !mapped.equals(MemorySegment.NULL)) {
                    try {
                        Vulkan.vkUnmapMemory(dev, mem);
                    } catch (Throwable ignored) {}
                }
                if (buf != null && !buf.equals(MemorySegment.NULL)) {
                    try {
                        Vulkan.vkDestroyBuffer(dev, buf, vkAlloc);
                    } catch (Throwable ignored) {}
                }
                if (mem != null && !mem.equals(MemorySegment.NULL)) {
                    try {
                        Vulkan.vkFreeMemory(dev, mem, vkAlloc);
                    } catch (Throwable ignored) {}
                }
                if (cap > 0) {
                    net.chiretallyn.jing_zero.memory.VulkanVramCleaner.onVramFreed(cap);
                }
            };

            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized()) {
                ctx.enqueueDeferredDestruction(destroyAction);
            } else {
                destroyAction.run();
            }
        }
    }

    public boolean hasPendingFrame() {
        return hasPendingFrame;
    }
}
