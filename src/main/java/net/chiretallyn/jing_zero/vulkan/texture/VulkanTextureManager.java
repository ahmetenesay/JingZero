package net.chiretallyn.jing_zero.vulkan.texture;

import net.chiretallyn.jing_zero.vulkan.*;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * <h1>VulkanTextureManager</h1>
 * Bare-Metal Vulkan 1.4 Native Texture & Combined Image Sampler Subsystem (Zero LWJGL / Zero OpenGL).
 * <p>
 * Intercepts Blaze3D texture allocations and DMA uploads directly from {@code NativeImage.pixels},
 * streaming RGBA8 image data into device-local {@code VkImage} allocations with automated layout transitions,
 * pre-allocated descriptor sets, and high-performance nearest-neighbor UI samplers.
 */
public final class VulkanTextureManager {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");
    private static final VulkanTextureManager INSTANCE = new VulkanTextureManager();

    public static VulkanTextureManager getInstance() {
        return INSTANCE;
    }

    public record TextureEntry(
            int id,
            int width,
            int height,
            MemorySegment image,
            MemorySegment memory,
            MemorySegment imageView,
            MemorySegment descriptorSet
    ) {}

    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment physicalDevice = MemorySegment.NULL;
    private MemorySegment graphicsQueue = MemorySegment.NULL;

    // Dedicated Transfer Command Pool & Buffer (Prevents race conditions with swapchain render command buffers)
    private MemorySegment transferCommandPool = MemorySegment.NULL;
    private MemorySegment transferCommandBuffer = MemorySegment.NULL;

    private MemorySegment descriptorSetLayout = MemorySegment.NULL;
    private MemorySegment descriptorPool = MemorySegment.NULL;
    private MemorySegment defaultSampler = MemorySegment.NULL;

    private MemorySegment stagingBuffer = MemorySegment.NULL;
    private MemorySegment stagingMemory = MemorySegment.NULL;
    private MemorySegment mappedStaging = MemorySegment.NULL;
    private long stagingCapacity = 16L * 1024L * 1024L; // 16 MB initial capacity

    private TextureEntry defaultWhiteTexture = null;
    private final Map<Integer, TextureEntry> textures = new ConcurrentHashMap<>();
    private volatile int currentBoundTexture = 0;

    // OpenGL pixelStore unpacking parameters
    private volatile int unpackRowLength = 0;
    private volatile int unpackSkipPixels = 0;
    private volatile int unpackSkipRows = 0;

    private boolean initialized = false;

    private VulkanTextureManager() {}

    public synchronized void init(MemorySegment device, VulkanDeviceSelector.PhysicalDeviceInfo physicalDeviceInfo, MemorySegment graphicsQueue, MemorySegment ignoredPool) {
        if (initialized) return;

        this.device = device;
        this.physicalDevice = physicalDeviceInfo.device();
        this.graphicsQueue = graphicsQueue;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

            // 1. Create Dedicated Transfer Command Pool
            MemorySegment poolCreateInfo = VkCommandPoolCreateInfo.allocate(arena);
            VkCommandPoolCreateInfo.sType(poolCreateInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO());
            VkCommandPoolCreateInfo.pNext(poolCreateInfo, MemorySegment.NULL);
            VkCommandPoolCreateInfo.flags(poolCreateInfo, 2 /* VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT */);
            VkCommandPoolCreateInfo.queueFamilyIndex(poolCreateInfo, physicalDeviceInfo.graphicsQueueFamily());

            MemorySegment pCmdPool = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateCommandPool(device, poolCreateInfo, vkAlloc, pCmdPool);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("Failed to create transfer command pool: " + res);
            }
            this.transferCommandPool = MemorySegment.ofAddress(pCmdPool.get(ValueLayout.JAVA_LONG, 0));

            // Allocate 1 dedicated reusable transfer command buffer
            MemorySegment allocInfo = VkCommandBufferAllocateInfo.allocate(arena);
            VkCommandBufferAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO());
            VkCommandBufferAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkCommandBufferAllocateInfo.commandPool(allocInfo, this.transferCommandPool);
            VkCommandBufferAllocateInfo.level(allocInfo, 0 /* VK_COMMAND_BUFFER_LEVEL_PRIMARY */);
            VkCommandBufferAllocateInfo.commandBufferCount(allocInfo, 1);

            MemorySegment pCmdBuf = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkAllocateCommandBuffers(device, allocInfo, pCmdBuf);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("Failed to allocate transfer command buffer: " + res);
            }
            this.transferCommandBuffer = MemorySegment.ofAddress(pCmdBuf.get(ValueLayout.JAVA_LONG, 0));

            // 2. Create Descriptor Set Layout (Set 0, Binding 0: VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
            MemorySegment binding = VkDescriptorSetLayoutBinding.allocate(arena);
            VkDescriptorSetLayoutBinding.binding(binding, 0);
            VkDescriptorSetLayoutBinding.descriptorType(binding, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
            VkDescriptorSetLayoutBinding.descriptorCount(binding, 1);
            VkDescriptorSetLayoutBinding.stageFlags(binding, 16 /* VK_SHADER_STAGE_FRAGMENT_BIT */);
            VkDescriptorSetLayoutBinding.pImmutableSamplers(binding, MemorySegment.NULL);

            MemorySegment layoutInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
            VkDescriptorSetLayoutCreateInfo.sType(layoutInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
            VkDescriptorSetLayoutCreateInfo.pNext(layoutInfo, MemorySegment.NULL);
            VkDescriptorSetLayoutCreateInfo.flags(layoutInfo, 0);
            VkDescriptorSetLayoutCreateInfo.bindingCount(layoutInfo, 1);
            VkDescriptorSetLayoutCreateInfo.pBindings(layoutInfo, binding);

            MemorySegment pLayout = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkCreateDescriptorSetLayout(device, layoutInfo, vkAlloc, pLayout);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("Failed to create descriptor set layout: " + res);
            }
            this.descriptorSetLayout = MemorySegment.ofAddress(pLayout.get(ValueLayout.JAVA_LONG, 0));

            // 3. Create Descriptor Pool (Capable of 4096 textures)
            MemorySegment poolSize = VkDescriptorPoolSize.allocate(arena);
            VkDescriptorPoolSize.type(poolSize, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
            VkDescriptorPoolSize.descriptorCount(poolSize, 4096);

            MemorySegment poolInfo = VkDescriptorPoolCreateInfo.allocate(arena);
            VkDescriptorPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO());
            VkDescriptorPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
            VkDescriptorPoolCreateInfo.flags(poolInfo, 1 /* VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT */);
            VkDescriptorPoolCreateInfo.maxSets(poolInfo, 4096);
            VkDescriptorPoolCreateInfo.poolSizeCount(poolInfo, 1);
            VkDescriptorPoolCreateInfo.pPoolSizes(poolInfo, poolSize);

            MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkCreateDescriptorPool(device, poolInfo, vkAlloc, pPool);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("Failed to create descriptor pool: " + res);
            }
            this.descriptorPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

            // 4. Create Default Sampler (Nearest Filtering for crisp Minecraft pixel-art & GUI)
            MemorySegment samplerInfo = VkSamplerCreateInfo.allocate(arena);
            VkSamplerCreateInfo.sType(samplerInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
            VkSamplerCreateInfo.pNext(samplerInfo, MemorySegment.NULL);
            VkSamplerCreateInfo.flags(samplerInfo, 0);
            VkSamplerCreateInfo.magFilter(samplerInfo, 0 /* VK_FILTER_NEAREST */);
            VkSamplerCreateInfo.minFilter(samplerInfo, 0 /* VK_FILTER_NEAREST */);
            VkSamplerCreateInfo.mipmapMode(samplerInfo, 0 /* VK_SAMPLER_MIPMAP_MODE_NEAREST */);
            VkSamplerCreateInfo.addressModeU(samplerInfo, 0 /* VK_SAMPLER_ADDRESS_MODE_REPEAT */);
            VkSamplerCreateInfo.addressModeV(samplerInfo, 0 /* VK_SAMPLER_ADDRESS_MODE_REPEAT */);
            VkSamplerCreateInfo.addressModeW(samplerInfo, 0 /* VK_SAMPLER_ADDRESS_MODE_REPEAT */);
            VkSamplerCreateInfo.mipLodBias(samplerInfo, 0.0f);
            VkSamplerCreateInfo.anisotropyEnable(samplerInfo, 0);
            VkSamplerCreateInfo.maxAnisotropy(samplerInfo, 1.0f);
            VkSamplerCreateInfo.compareEnable(samplerInfo, 0);
            VkSamplerCreateInfo.compareOp(samplerInfo, 0 /* VK_COMPARE_OP_NEVER */);
            VkSamplerCreateInfo.minLod(samplerInfo, 0.0f);
            VkSamplerCreateInfo.maxLod(samplerInfo, 16.0f);
            VkSamplerCreateInfo.borderColor(samplerInfo, 0 /* VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK */);
            VkSamplerCreateInfo.unnormalizedCoordinates(samplerInfo, 0);

            MemorySegment pSampler = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkCreateSampler(device, samplerInfo, vkAlloc, pSampler);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("Failed to create sampler: " + res);
            }
            this.defaultSampler = MemorySegment.ofAddress(pSampler.get(ValueLayout.JAVA_LONG, 0));

            // 5. Allocate Staging Buffer
            allocateStagingBuffer(stagingCapacity);

            // 6. Create Default 1x1 White Texture (id = 0)
            createDefaultWhiteTexture(arena);

            this.initialized = true;
            LOGGER.info("[VulkanTextureManager] Initialized dedicated transfer pool, descriptor pool (4096 sets) and default sampler.");
        }
    }

    private void allocateStagingBuffer(long size) {
        destroyStagingBuffer();

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

            MemorySegment bufInfo = VkBufferCreateInfo.allocate(arena);
            VkBufferCreateInfo.sType(bufInfo, Vulkan.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO());
            VkBufferCreateInfo.pNext(bufInfo, MemorySegment.NULL);
            VkBufferCreateInfo.flags(bufInfo, 0);
            VkBufferCreateInfo.size(bufInfo, size);
            VkBufferCreateInfo.usage(bufInfo, 1 /* VK_BUFFER_USAGE_TRANSFER_SRC_BIT */);
            VkBufferCreateInfo.sharingMode(bufInfo, 0 /* VK_SHARING_MODE_EXCLUSIVE */);

            MemorySegment pBuf = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateBuffer(device, bufInfo, vkAlloc, pBuf);
            if (res != Vulkan.VK_SUCCESS()) throw new IllegalStateException("vkCreateBuffer staging failed: " + res);
            this.stagingBuffer = MemorySegment.ofAddress(pBuf.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
            Vulkan.vkGetBufferMemoryRequirements(device, this.stagingBuffer, memReqs);
            int memType = findMemoryType(VkMemoryRequirements.memoryTypeBits(memReqs), 2 /* HOST_VISIBLE */ | 4 /* HOST_COHERENT */);

            MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
            VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
            VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkMemoryAllocateInfo.allocationSize(allocInfo, VkMemoryRequirements.size(memReqs));
            VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memType);

            MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
            if (res != Vulkan.VK_SUCCESS()) throw new IllegalStateException("vkAllocateMemory staging failed: " + res);
            this.stagingMemory = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));

            Vulkan.vkBindBufferMemory(device, this.stagingBuffer, this.stagingMemory, 0L);

            MemorySegment pData = arena.allocate(Vulkan.C_POINTER);
            Vulkan.vkMapMemory(device, this.stagingMemory, 0L, size, 0, pData);
            this.mappedStaging = MemorySegment.ofAddress(pData.get(ValueLayout.JAVA_LONG, 0)).reinterpret(size);
            this.stagingCapacity = size;
        }
    }

    private void destroyStagingBuffer() {
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            if (!mappedStaging.equals(MemorySegment.NULL)) {
                Vulkan.vkUnmapMemory(device, stagingMemory);
                mappedStaging = MemorySegment.NULL;
            }
            if (!stagingBuffer.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyBuffer(device, stagingBuffer, vkAlloc);
                Vulkan.vkFreeMemory(device, stagingMemory, vkAlloc);
                stagingBuffer = MemorySegment.NULL;
                stagingMemory = MemorySegment.NULL;
            }
        }
    }

    private void createDefaultWhiteTexture(Arena arena) {
        int width = 1;
        int height = 1;
        TextureEntry entry = allocateTextureEntry(0, width, height, arena);

        // Fill 1 pixel with 0xFFFFFFFF (pure white RGBA)
        mappedStaging.set(ValueLayout.JAVA_BYTE, 0, (byte) 0xFF);
        mappedStaging.set(ValueLayout.JAVA_BYTE, 1, (byte) 0xFF);
        mappedStaging.set(ValueLayout.JAVA_BYTE, 2, (byte) 0xFF);
        mappedStaging.set(ValueLayout.JAVA_BYTE, 3, (byte) 0xFF);

        executeSingleTimeCommands(cmd -> {
            try (Arena cmdArena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                transitionImageLayout(cmd, entry.image(),
                        0 /* UNDEFINED */, 7 /* TRANSFER_DST_OPTIMAL */,
                        0, 2 /* TRANSFER_WRITE_BIT */,
                        1 /* TOP_OF_PIPE */, 4096 /* TRANSFER_BIT */, cmdArena);

                MemorySegment region = VkBufferImageCopy.allocate(cmdArena);
                VkBufferImageCopy.bufferOffset(region, 0L);
                VkBufferImageCopy.bufferRowLength(region, 0);
                VkBufferImageCopy.bufferImageHeight(region, 0);

                MemorySegment subres = VkBufferImageCopy.imageSubresource(region);
                VkImageSubresourceLayers.aspectMask(subres, 1 /* COLOR */);
                VkImageSubresourceLayers.mipLevel(subres, 0);
                VkImageSubresourceLayers.baseArrayLayer(subres, 0);
                VkImageSubresourceLayers.layerCount(subres, 1);

                MemorySegment offset = VkBufferImageCopy.imageOffset(region);
                VkOffset3D.x(offset, 0);
                VkOffset3D.y(offset, 0);
                VkOffset3D.z(offset, 0);

                MemorySegment extent = VkBufferImageCopy.imageExtent(region);
                VkExtent3D.width(extent, 1);
                VkExtent3D.height(extent, 1);
                VkExtent3D.depth(extent, 1);

                Vulkan.vkCmdCopyBufferToImage(cmd, stagingBuffer, entry.image(), 7 /* TRANSFER_DST_OPTIMAL */, 1, region);

                transitionImageLayout(cmd, entry.image(),
                        7 /* TRANSFER_DST_OPTIMAL */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                        2 /* TRANSFER_WRITE_BIT */, 32 /* SHADER_READ_BIT */,
                        4096 /* TRANSFER_BIT */, 16 /* FRAGMENT_SHADER_BIT */, cmdArena);
            }
        });

        this.defaultWhiteTexture = entry;
    }

    public void pixelStore(int pname, int param) {
        if (pname == 3314) { // GL_UNPACK_ROW_LENGTH
            this.unpackRowLength = param;
        } else if (pname == 3316) { // GL_UNPACK_SKIP_PIXELS
            this.unpackSkipPixels = param;
        } else if (pname == 3315) { // GL_UNPACK_SKIP_ROWS
            this.unpackSkipRows = param;
        }
    }

    public void bindTexture(int textureId) {
        this.currentBoundTexture = textureId;
    }

    public int getBoundTexture() {
        return this.currentBoundTexture;
    }

    public synchronized void prepareTexture(int textureId, int width, int height) {
        if (!initialized || textureId <= 0 || width <= 0 || height <= 0) return;

        TextureEntry existing = textures.get(textureId);
        if (existing != null && existing.width() >= width && existing.height() >= height) {
            return;
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            if (existing != null) {
                // Defer destruction safely so GPU in-flight frames don't crash with DEVICE_LOST
                final TextureEntry toDelete = existing;
                VulkanContext.getInstance().deferCleanup(() -> destroyTextureEntry(toDelete));
            }
            TextureEntry newEntry = allocateTextureEntry(textureId, width, height, arena);

            // Transition from UNDEFINED to SHADER_READ_ONLY_OPTIMAL
            executeSingleTimeCommands(cmd -> {
                try (Arena cmdArena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                    transitionImageLayout(cmd, newEntry.image(),
                            0 /* UNDEFINED */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                            0, 32 /* SHADER_READ_BIT */,
                            1 /* TOP_OF_PIPE */, 16 /* FRAGMENT_SHADER_BIT */, cmdArena);
                }
            });

            textures.put(textureId, newEntry);
        }
    }

    public synchronized void uploadSubImage(int textureId, int level, int xOffset, int yOffset, int width, int height, long pPixels) {
        if (!initialized || textureId <= 0 || pPixels == 0 || width <= 0 || height <= 0) return;
        // Skip mipmap sub-levels (levels > 0) to avoid redundant transfers for 2D UI
        if (level > 0) return;

        TextureEntry entry = textures.get(textureId);
        int targetW = Math.max(width, xOffset + width);
        int targetH = Math.max(height, yOffset + height);

        if (entry == null || entry.width() < targetW || entry.height() < targetH) {
            int allocW = Math.max(targetW, 256);
            int allocH = Math.max(targetH, 256);
            prepareTexture(textureId, allocW, allocH);
            entry = textures.get(textureId);
            if (entry == null) return;
        }

        int rowLength = (this.unpackRowLength > 0) ? this.unpackRowLength : width;
        int skipX = this.unpackSkipPixels;
        int skipY = this.unpackSkipRows;

        long bytesPerRow = (long) width * 4L;
        long requiredBytes = bytesPerRow * height;

        if (requiredBytes > stagingCapacity) {
            allocateStagingBuffer(Math.max(requiredBytes, stagingCapacity * 2));
        }

        // DMA Copy host off-heap pixels into staging buffer row-by-row respecting unpack row length & skip offsets
        try {
            long maxSrcBytes = ((long) (skipY + height) * rowLength) * 4L;
            MemorySegment srcSeg = MemorySegment.ofAddress(pPixels).reinterpret(maxSrcBytes);

            for (int r = 0; r < height; r++) {
                long srcOffset = (((long) (skipY + r) * rowLength) + skipX) * 4L;
                long dstOffset = (long) r * bytesPerRow;
                MemorySegment.copy(srcSeg, srcOffset, mappedStaging, dstOffset, bytesPerRow);
            }
        } finally {
            this.unpackRowLength = 0;
            this.unpackSkipPixels = 0;
            this.unpackSkipRows = 0;
        }

        final TextureEntry targetEntry = entry;
        executeSingleTimeCommands(cmd -> {
            try (Arena cmdArena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                // 1. Barrier: SHADER_READ_ONLY_OPTIMAL -> TRANSFER_DST_OPTIMAL
                transitionImageLayout(cmd, targetEntry.image(),
                        5 /* SHADER_READ_ONLY_OPTIMAL */, 7 /* TRANSFER_DST_OPTIMAL */,
                        32 /* SHADER_READ_BIT */, 2 /* TRANSFER_WRITE_BIT */,
                        16 /* FRAGMENT_SHADER_BIT */, 4096 /* TRANSFER_BIT */, cmdArena);

                // 2. Issue DMA Copy from Staging Buffer to VkImage
                MemorySegment region = VkBufferImageCopy.allocate(cmdArena);
                VkBufferImageCopy.bufferOffset(region, 0L);
                VkBufferImageCopy.bufferRowLength(region, 0);
                VkBufferImageCopy.bufferImageHeight(region, 0);

                MemorySegment subres = VkBufferImageCopy.imageSubresource(region);
                VkImageSubresourceLayers.aspectMask(subres, 1 /* COLOR */);
                VkImageSubresourceLayers.mipLevel(subres, 0);
                VkImageSubresourceLayers.baseArrayLayer(subres, 0);
                VkImageSubresourceLayers.layerCount(subres, 1);

                MemorySegment offset = VkBufferImageCopy.imageOffset(region);
                VkOffset3D.x(offset, xOffset);
                VkOffset3D.y(offset, yOffset);
                VkOffset3D.z(offset, 0);

                MemorySegment extent = VkBufferImageCopy.imageExtent(region);
                VkExtent3D.width(extent, width);
                VkExtent3D.height(extent, height);
                VkExtent3D.depth(extent, 1);

                Vulkan.vkCmdCopyBufferToImage(cmd, stagingBuffer, targetEntry.image(), 7 /* TRANSFER_DST_OPTIMAL */, 1, region);

                // 3. Barrier: TRANSFER_DST_OPTIMAL -> SHADER_READ_ONLY_OPTIMAL
                transitionImageLayout(cmd, targetEntry.image(),
                        7 /* TRANSFER_DST_OPTIMAL */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                        2 /* TRANSFER_WRITE_BIT */, 32 /* SHADER_READ_BIT */,
                        4096 /* TRANSFER_BIT */, 16 /* FRAGMENT_SHADER_BIT */, cmdArena);
            }
        });
    }

    private TextureEntry allocateTextureEntry(int id, int width, int height, Arena arena) {
        MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

        // 1. Create VkImage
        MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
        VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
        VkImageCreateInfo.pNext(imgInfo, MemorySegment.NULL);
        VkImageCreateInfo.flags(imgInfo, 0);
        VkImageCreateInfo.imageType(imgInfo, 1 /* VK_IMAGE_TYPE_2D */);
        VkImageCreateInfo.format(imgInfo, 37 /* VK_FORMAT_R8G8B8A8_UNORM */);

        MemorySegment extent = VkImageCreateInfo.extent(imgInfo);
        VkExtent3D.width(extent, width);
        VkExtent3D.height(extent, height);
        VkExtent3D.depth(extent, 1);

        VkImageCreateInfo.mipLevels(imgInfo, 1);
        VkImageCreateInfo.arrayLayers(imgInfo, 1);
        VkImageCreateInfo.samples(imgInfo, 1 /* VK_SAMPLE_COUNT_1_BIT */);
        VkImageCreateInfo.tiling(imgInfo, 0 /* VK_IMAGE_TILING_OPTIMAL */);
        VkImageCreateInfo.usage(imgInfo, 2 /* TRANSFER_DST */ | 4 /* SAMPLED */);
        VkImageCreateInfo.sharingMode(imgInfo, 0 /* EXCLUSIVE */);
        VkImageCreateInfo.initialLayout(imgInfo, 0 /* VK_IMAGE_LAYOUT_UNDEFINED */);

        MemorySegment pImg = arena.allocate(Vulkan.C_POINTER);
        int res = Vulkan.vkCreateImage(device, imgInfo, vkAlloc, pImg);
        if (res != Vulkan.VK_SUCCESS()) throw new IllegalStateException("vkCreateImage failed: " + res);
        MemorySegment image = MemorySegment.ofAddress(pImg.get(ValueLayout.JAVA_LONG, 0));

        // 2. Allocate Device-Local Memory
        MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
        Vulkan.vkGetImageMemoryRequirements(device, image, memReqs);
        int memType = findMemoryType(VkMemoryRequirements.memoryTypeBits(memReqs), 1 /* VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT */);
        if (memType == -1) {
            memType = findMemoryType(VkMemoryRequirements.memoryTypeBits(memReqs), 0);
        }

        MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
        VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
        VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
        VkMemoryAllocateInfo.allocationSize(allocInfo, VkMemoryRequirements.size(memReqs));
        VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memType);

        MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
        res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
        if (res != Vulkan.VK_SUCCESS()) throw new IllegalStateException("vkAllocateMemory failed: " + res);
        MemorySegment memory = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));

        Vulkan.vkBindImageMemory(device, image, memory, 0L);

        // 3. Create VkImageView
        MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
        VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
        VkImageViewCreateInfo.pNext(viewInfo, MemorySegment.NULL);
        VkImageViewCreateInfo.flags(viewInfo, 0);
        VkImageViewCreateInfo.image(viewInfo, image);
        VkImageViewCreateInfo.viewType(viewInfo, 1 /* VK_IMAGE_VIEW_TYPE_2D */);
        VkImageViewCreateInfo.format(viewInfo, 37 /* VK_FORMAT_R8G8B8A8_UNORM */);

        MemorySegment subresRange = VkImageViewCreateInfo.subresourceRange(viewInfo);
        VkImageSubresourceRange.aspectMask(subresRange, 1 /* COLOR */);
        VkImageSubresourceRange.baseMipLevel(subresRange, 0);
        VkImageSubresourceRange.levelCount(subresRange, 1);
        VkImageSubresourceRange.baseArrayLayer(subresRange, 0);
        VkImageSubresourceRange.layerCount(subresRange, 1);

        MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
        res = Vulkan.vkCreateImageView(device, viewInfo, vkAlloc, pView);
        if (res != Vulkan.VK_SUCCESS()) throw new IllegalStateException("vkCreateImageView failed: " + res);
        MemorySegment imageView = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0));

        // 4. Allocate Descriptor Set
        MemorySegment setAllocInfo = VkDescriptorSetAllocateInfo.allocate(arena);
        VkDescriptorSetAllocateInfo.sType(setAllocInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO());
        VkDescriptorSetAllocateInfo.pNext(setAllocInfo, MemorySegment.NULL);
        VkDescriptorSetAllocateInfo.descriptorPool(setAllocInfo, descriptorPool);
        VkDescriptorSetAllocateInfo.descriptorSetCount(setAllocInfo, 1);

        MemorySegment pLayouts = arena.allocate(ValueLayout.JAVA_LONG);
        pLayouts.set(ValueLayout.JAVA_LONG, 0, descriptorSetLayout.address());
        VkDescriptorSetAllocateInfo.pSetLayouts(setAllocInfo, pLayouts);

        MemorySegment pSet = arena.allocate(Vulkan.C_POINTER);
        res = Vulkan.vkAllocateDescriptorSets(device, setAllocInfo, pSet);
        if (res != Vulkan.VK_SUCCESS()) throw new IllegalStateException("vkAllocateDescriptorSets failed: " + res);
        MemorySegment descriptorSet = MemorySegment.ofAddress(pSet.get(ValueLayout.JAVA_LONG, 0));

        // 5. Write Descriptor Set (Combined Image Sampler)
        MemorySegment imgDesc = VkDescriptorImageInfo.allocate(arena);
        VkDescriptorImageInfo.sampler(imgDesc, defaultSampler);
        VkDescriptorImageInfo.imageView(imgDesc, imageView);
        VkDescriptorImageInfo.imageLayout(imgDesc, 5 /* VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL */);

        MemorySegment write = VkWriteDescriptorSet.allocate(arena);
        VkWriteDescriptorSet.sType(write, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
        VkWriteDescriptorSet.pNext(write, MemorySegment.NULL);
        VkWriteDescriptorSet.dstSet(write, descriptorSet);
        VkWriteDescriptorSet.dstBinding(write, 0);
        VkWriteDescriptorSet.dstArrayElement(write, 0);
        VkWriteDescriptorSet.descriptorCount(write, 1);
        VkWriteDescriptorSet.descriptorType(write, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
        VkWriteDescriptorSet.pImageInfo(write, imgDesc);

        Vulkan.vkUpdateDescriptorSets(device, 1, write, 0, MemorySegment.NULL);

        return new TextureEntry(id, width, height, image, memory, imageView, descriptorSet);
    }

    public synchronized void deleteTexture(int textureId) {
        TextureEntry entry = textures.remove(textureId);
        if (entry != null) {
            final TextureEntry toDelete = entry;
            VulkanContext.getInstance().deferCleanup(() -> destroyTextureEntry(toDelete));
        }
    }

    private void destroyTextureEntry(TextureEntry entry) {
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            if (!entry.imageView().equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyImageView(device, entry.imageView(), vkAlloc);
            }
            if (!entry.image().equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyImage(device, entry.image(), vkAlloc);
                Vulkan.vkFreeMemory(device, entry.memory(), vkAlloc);
            }
            if (!entry.descriptorSet().equals(MemorySegment.NULL)) {
                try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                    MemorySegment pSet = arena.allocate(ValueLayout.JAVA_LONG);
                    pSet.set(ValueLayout.JAVA_LONG, 0, entry.descriptorSet().address());
                    Vulkan.vkFreeDescriptorSets(device, descriptorPool, 1, pSet);
                } catch (Throwable ignored) {}
            }
        }
    }

    public boolean hasTexture(int textureId) {
        return textureId > 0 && textures.containsKey(textureId);
    }

    public MemorySegment getDescriptorSet(int textureId) {
        TextureEntry entry = textures.get(textureId);
        if (entry != null) {
            return entry.descriptorSet();
        }
        return (defaultWhiteTexture != null) ? defaultWhiteTexture.descriptorSet() : MemorySegment.NULL;
    }

    public MemorySegment getDefaultDescriptorSet() {
        return (defaultWhiteTexture != null) ? defaultWhiteTexture.descriptorSet() : MemorySegment.NULL;
    }

    public MemorySegment getDescriptorSetLayout() {
        return descriptorSetLayout;
    }

    public boolean isInitialized() {
        return initialized;
    }

    private void executeSingleTimeCommands(Consumer<MemorySegment> recorder) {
        if (transferCommandBuffer.equals(MemorySegment.NULL)) return;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            Vulkan.vkResetCommandBuffer(transferCommandBuffer, 0);

            MemorySegment beginInfo = VkCommandBufferBeginInfo.allocate(arena);
            VkCommandBufferBeginInfo.sType(beginInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO());
            VkCommandBufferBeginInfo.pNext(beginInfo, MemorySegment.NULL);
            VkCommandBufferBeginInfo.flags(beginInfo, 1 /* VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT */);
            VkCommandBufferBeginInfo.pInheritanceInfo(beginInfo, MemorySegment.NULL);

            Vulkan.vkBeginCommandBuffer(transferCommandBuffer, beginInfo);
            recorder.accept(transferCommandBuffer);
            Vulkan.vkEndCommandBuffer(transferCommandBuffer);

            MemorySegment submitInfo = VkSubmitInfo.allocate(arena);
            VkSubmitInfo.sType(submitInfo, Vulkan.VK_STRUCTURE_TYPE_SUBMIT_INFO());
            VkSubmitInfo.pNext(submitInfo, MemorySegment.NULL);
            VkSubmitInfo.commandBufferCount(submitInfo, 1);

            MemorySegment pCmd = arena.allocate(Vulkan.C_POINTER);
            pCmd.set(ValueLayout.JAVA_LONG, 0, transferCommandBuffer.address());
            VkSubmitInfo.pCommandBuffers(submitInfo, pCmd);

            synchronized (VulkanContext.QUEUE_LOCK) {
                Vulkan.vkQueueSubmit(graphicsQueue, 1, submitInfo, MemorySegment.NULL);
                Vulkan.vkQueueWaitIdle(graphicsQueue);
            }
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
        VkImageSubresourceRange.aspectMask(subres, 1 /* VK_IMAGE_ASPECT_COLOR_BIT */);
        VkImageSubresourceRange.baseMipLevel(subres, 0);
        VkImageSubresourceRange.levelCount(subres, 1);
        VkImageSubresourceRange.baseArrayLayer(subres, 0);
        VkImageSubresourceRange.layerCount(subres, 1);

        Vulkan.vkCmdPipelineBarrier(cmd, srcStage, dstStage, 0, 0, MemorySegment.NULL, 0, MemorySegment.NULL, 1, barrier);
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

    public synchronized void destroy() {
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            for (TextureEntry entry : textures.values()) {
                destroyTextureEntry(entry);
            }
            textures.clear();

            if (defaultWhiteTexture != null) {
                destroyTextureEntry(defaultWhiteTexture);
                defaultWhiteTexture = null;
            }

            destroyStagingBuffer();

            if (!defaultSampler.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySampler(device, defaultSampler, vkAlloc);
                defaultSampler = MemorySegment.NULL;
            }
            if (!descriptorPool.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyDescriptorPool(device, descriptorPool, vkAlloc);
                descriptorPool = MemorySegment.NULL;
            }
            if (!descriptorSetLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyDescriptorSetLayout(device, descriptorSetLayout, vkAlloc);
                descriptorSetLayout = MemorySegment.NULL;
            }
            if (!transferCommandPool.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyCommandPool(device, transferCommandPool, vkAlloc);
                transferCommandPool = MemorySegment.NULL;
                transferCommandBuffer = MemorySegment.NULL;
            }
            initialized = false;
        }
    }
}
