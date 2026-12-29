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
    private MemorySegment transferFence = MemorySegment.NULL;
    private final Object transferLock = new Object();

    private MemorySegment descriptorSetLayout = MemorySegment.NULL;
    private MemorySegment descriptorPool = MemorySegment.NULL;
    private MemorySegment defaultSampler = MemorySegment.NULL;
    private MemorySegment depthNearestSampler = MemorySegment.NULL;
    private volatile int samplerFilterMode = 2;   // 0=Nearest, 1=Bilinear, 2=Trilinear
    private volatile int samplerAnisotropy = 16;  // 1..16
    private volatile float samplerMipLodBias = 0.0f;

    private MemorySegment stagingBuffer = MemorySegment.NULL;
    private MemorySegment stagingMemory = MemorySegment.NULL;
    private MemorySegment mappedStaging = MemorySegment.NULL;
    private static final long INITIAL_SLOT_STAGING_BYTES = 16L * 1024L * 1024L;

    // Triple-buffered persistent upload staging ring (MAX_FRAMES_IN_FLIGHT + 1) so pre-beginFrame CPU writes
    // never race with in-flight GPU transfer reads
    private static final int UPLOAD_SLOTS = VulkanContext.MAX_FRAMES_IN_FLIGHT + 1;
    private long stagingCapacity = 8L * 1024L * 1024L; // 8 MB initial capacity (grows dynamically if needed)
    private final MemorySegment[] uploadStagingBuffers = new MemorySegment[UPLOAD_SLOTS];
    private final MemorySegment[] uploadStagingMemories = new MemorySegment[UPLOAD_SLOTS];
    private final MemorySegment[] uploadMappedStaging = new MemorySegment[UPLOAD_SLOTS];
    private final long[] uploadStagingCaps = new long[UPLOAD_SLOTS];
    private long activeStagingCursor = 0L;
    private int activeUploadSlot = 0;

    private record PendingSubImageCopy(
            long imageAddr,
            long bufferOffset,
            int xOffset,
            int yOffset,
            int width,
            int height,
            long byteSize
    ) {}

    private final java.util.List<PendingSubImageCopy> pendingUploads = new java.util.ArrayList<>(128);
    private final java.util.HashMap<PendingRegionKey, Integer> pendingRegionIndex = new java.util.HashMap<>(128);

    public synchronized void uploadSubImage(int textureId, int level, int xOffset, int yOffset, int width, int height, int glFormat, long pPixels) {
        if (!initialized || textureId <= 0 || pPixels == 0 || width <= 0 || height <= 0 || level > 0) {
            // Always clear GL_UNPACK_* state even on skipped mipmap levels (>0) so stale skipRows/rowLength
            // never leak into the next level-0 or Skia overlay upload and cause out-of-bounds reads!
            resetUnpackState();
            return;
        }

        TextureEntry entry = textures.get(textureId);
        int targetW = Math.max(width, xOffset + width);
        int targetH = Math.max(height, yOffset + height);

        boolean exactSkia = isExactSizeSkiaTexture(textureId);
        boolean needsPrepare = exactSkia
                ? (entry == null || entry.width() != width || entry.height() != height)
                : (entry == null || entry.width() < targetW || entry.height() < targetH);
        if (needsPrepare) {
            int allocW = exactSkia ? targetW : Math.max(targetW, 256);
            int allocH = exactSkia ? targetH : Math.max(targetH, 256);
            prepareTexture(textureId, allocW, allocH);
            entry = textures.get(textureId);
            if (entry == null) {
                resetUnpackState();
                return;
            }
        }

        int srcComponents = switch (glFormat) {
            case 6403 /* GL_RED */, 6409 /* GL_LUMINANCE */, 6406 /* GL_ALPHA */ -> 1;
            case 33319 /* GL_RG */, 6410 /* GL_LUMINANCE_ALPHA */ -> 2;
            case 6407 /* GL_RGB */, 32992 /* GL_BGR */ -> 3;
            default -> 4; // 6408 GL_RGBA, 32993 GL_BGRA
        };

        int rowPixels = (this.unpackRowLength > 0) ? this.unpackRowLength : width;
        int skipX = this.unpackSkipPixels;
        int skipY = this.unpackSkipRows;
        int align = Math.max(1, this.unpackAlignment);

        long unalignedRowBytes = (long) rowPixels * srcComponents;
        long srcRowStride = ((unalignedRowBytes + align - 1L) / align) * align;

        long dstBytesPerRow = (long) width * 4L;
        long requiredBytes = dstBytesPerRow * height;
        long imgAddr = entry.image().address();

        // Deduplicate identical dirty sub-image regions within the same frame in-place!
        // Animated Minecraft atlas sprites often submit the same (x,y,w,h) region 3-5x per frame
        // (75.5% duplicates in Frame 7117); overwriting the staging slot in-place eliminates redundant
        // staging writes, redundant VkBufferImageCopy regions, and mid-frame fence stalls!
        PendingRegionKey regionKey = new PendingRegionKey(imgAddr, xOffset, yOffset, width, height);
        Integer existingIdx = pendingRegionIndex.get(regionKey);
        if (existingIdx != null) {
            PendingSubImageCopy prev = pendingUploads.get(existingIdx);
            if (prev.byteSize() >= requiredBytes) {
                try {
                    long maxSrcBytes = (long) (skipY + height) * srcRowStride;
                    MemorySegment srcSeg = MemorySegment.ofAddress(pPixels).reinterpret(Math.max(maxSrcBytes, 1L));
                    net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.convertPixelsToRgba8(
                            srcSeg, srcRowStride, skipX, skipY,
                            uploadMappedStaging[activeUploadSlot], prev.bufferOffset(),
                            width, height, srcComponents, glFormat);
                } finally {
                    resetUnpackState();
                }
                return;
            }
        }

        long alignedCursor = (activeStagingCursor + 15L) & ~15L;

        // If the current frame upload slot is full or batch limit reached, drain accumulated copies in ONE transfer pass
        VulkanBatchCallScheduler scheduler = VulkanBatchCallScheduler.getInstance();
        boolean exceedsCap = (alignedCursor + requiredBytes > uploadStagingCaps[activeUploadSlot]);
        boolean exceedsBatchCount = (pendingUploads.size() >= scheduler.getMaxTextureUploadsPerFrame());
        if ((exceedsCap || exceedsBatchCount) && !pendingUploads.isEmpty()) {
            flushPendingUploadsOneShot();
            alignedCursor = 0L;
        }
        if (requiredBytes > uploadStagingCaps[activeUploadSlot]) {
            long newCap = Math.max(requiredBytes, uploadStagingCaps[activeUploadSlot] * 2L);
            // Defer old staging buffer safely so in-flight GPU frames never see freed memory
            final MemorySegment oldBuf = uploadStagingBuffers[activeUploadSlot];
            final MemorySegment oldMem = uploadStagingMemories[activeUploadSlot];
            final MemorySegment oldMap = uploadMappedStaging[activeUploadSlot];
            uploadStagingBuffers[activeUploadSlot] = MemorySegment.NULL;
            uploadStagingMemories[activeUploadSlot] = MemorySegment.NULL;
            uploadMappedStaging[activeUploadSlot] = MemorySegment.NULL;
            uploadStagingCaps[activeUploadSlot] = 0L;
            if (!oldBuf.equals(MemorySegment.NULL)) {
                final MemorySegment dev = this.device;
                VulkanContext.getInstance().deferCleanup(() -> {
                    MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
                    if (!oldMap.equals(MemorySegment.NULL)) VulkanFastCmd.unmapMemory(dev.address(), oldMem.address());
                    Vulkan.vkDestroyBuffer(dev, oldBuf, vkAlloc);
                    Vulkan.vkFreeMemory(dev, oldMem, vkAlloc);
                });
            }
            allocateUploadStagingSlot(activeUploadSlot, newCap);
            alignedCursor = 0L;
        }

        // Vector API + TBB accelerated pixel format conversion straight into persistent mapped staging ring
        try {
            long maxSrcBytes = (long) (skipY + height) * srcRowStride;
            MemorySegment srcSeg = MemorySegment.ofAddress(pPixels).reinterpret(Math.max(maxSrcBytes, 1L));
            net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.convertPixelsToRgba8(
                    srcSeg, srcRowStride, skipX, skipY,
                    uploadMappedStaging[activeUploadSlot], alignedCursor,
                    width, height, srcComponents, glFormat);
        } finally {
            resetUnpackState();
        }

        pendingRegionIndex.put(regionKey, pendingUploads.size());
        pendingUploads.add(new PendingSubImageCopy(
                imgAddr, alignedCursor, xOffset, yOffset, width, height, requiredBytes));
        activeStagingCursor = alignedCursor + requiredBytes;
    }
    private final Arena batchScratchArena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
    private MemorySegment regionScratchArray;
    private int regionScratchCap = 128;

    private TextureEntry defaultWhiteTexture = null;
    private final Map<Integer, TextureEntry> textures = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> offscreenTexFormats = new ConcurrentHashMap<>();
    private volatile int currentBoundTexture = 0;
    private final int[] boundTexturesByUnit = new int[16];
    private volatile int activeTextureUnit = 0;

    // Celestial texture tracking for solar/lunar shader rays & black-key transparency
    private volatile int sunTextureId = -1;
    private volatile int moonTextureId = -1;
    private final java.util.Set<Integer> glintTextureIds = java.util.concurrent.ConcurrentHashMap.newKeySet();

    // OpenGL pixelStore unpacking parameters
    private volatile int unpackRowLength = 0;
    private volatile int unpackSkipPixels = 0;
    private volatile int unpackSkipRows = 0;
    private volatile int unpackAlignment = 4;

    private boolean initialized = false;

    private VulkanTextureManager() {
        java.util.Arrays.fill(uploadStagingBuffers, MemorySegment.NULL);
        java.util.Arrays.fill(uploadStagingMemories, MemorySegment.NULL);
        java.util.Arrays.fill(uploadMappedStaging, MemorySegment.NULL);
        this.regionScratchArray = VkBufferImageCopy.allocateArray(regionScratchCap, batchScratchArena);
    }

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
            this.transferFence = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance().createFence(false);

            // 2. Create Descriptor Set Layout (Set 0, Binding 0: uTexture, Binding 1: uDepthTexture for HWRT Z-Buffer)
            MemorySegment bindings = VkDescriptorSetLayoutBinding.allocateArray(2, arena);
            MemorySegment b0 = VkDescriptorSetLayoutBinding.asSlice(bindings, 0);
            VkDescriptorSetLayoutBinding.binding(b0, 0);
            VkDescriptorSetLayoutBinding.descriptorType(b0, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
            VkDescriptorSetLayoutBinding.descriptorCount(b0, 1);
            VkDescriptorSetLayoutBinding.stageFlags(b0, 16 /* VK_SHADER_STAGE_FRAGMENT_BIT */);
            VkDescriptorSetLayoutBinding.pImmutableSamplers(b0, MemorySegment.NULL);

            MemorySegment b1 = VkDescriptorSetLayoutBinding.asSlice(bindings, 1);
            VkDescriptorSetLayoutBinding.binding(b1, 1);
            VkDescriptorSetLayoutBinding.descriptorType(b1, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
            VkDescriptorSetLayoutBinding.descriptorCount(b1, 1);
            VkDescriptorSetLayoutBinding.stageFlags(b1, 16 /* VK_SHADER_STAGE_FRAGMENT_BIT */);
            VkDescriptorSetLayoutBinding.pImmutableSamplers(b1, MemorySegment.NULL);

            MemorySegment layoutInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
            VkDescriptorSetLayoutCreateInfo.sType(layoutInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
            VkDescriptorSetLayoutCreateInfo.pNext(layoutInfo, MemorySegment.NULL);
            VkDescriptorSetLayoutCreateInfo.flags(layoutInfo, 0);
            VkDescriptorSetLayoutCreateInfo.bindingCount(layoutInfo, 2);
            VkDescriptorSetLayoutCreateInfo.pBindings(layoutInfo, bindings);

            MemorySegment pLayout = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkCreateDescriptorSetLayout(device, layoutInfo, vkAlloc, pLayout);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("Failed to create descriptor set layout: " + res);
            }
            this.descriptorSetLayout = MemorySegment.ofAddress(pLayout.get(ValueLayout.JAVA_LONG, 0));

            // 3. Create Descriptor Pool (Capable of 4096 textures x 2 bindings = 8192 descriptors)
            MemorySegment poolSize = VkDescriptorPoolSize.allocate(arena);
            VkDescriptorPoolSize.type(poolSize, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
            VkDescriptorPoolSize.descriptorCount(poolSize, 8192);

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

            // 4. Create Default Sampler (crisp pixel magFilter + user-configured min/mip & hardware Anisotropy)
            //    and Nearest/Clamp Depth Sampler (prevents edge halos when sampling HWRT R32F Z-Buffer)
            this.defaultSampler = createDefaultSamplerSegment(arena, vkAlloc, samplerFilterMode, samplerAnisotropy, samplerMipLodBias);
            this.depthNearestSampler = createDepthNearestSamplerSegment(arena, vkAlloc);

            // 5. Allocate Staging Buffers (one-shot clear staging + double-buffered batched frame upload ring)
            allocateStagingBuffer(stagingCapacity);
            for (int s = 0; s < UPLOAD_SLOTS; s++) {
                allocateUploadStagingSlot(s, INITIAL_SLOT_STAGING_BYTES);
            }
            this.activeUploadSlot = 0;
            this.activeStagingCursor = 0L;
            this.pendingUploads.clear();

            // 6. Create Default 1x1 White Texture (id = 0)
            createDefaultWhiteTexture(arena);

            this.initialized = true;
            LOGGER.info("[VulkanTextureManager] Initialized dedicated transfer pool, descriptor pool (4096 sets) and default sampler.");
        }
    }

    private void allocateStagingBuffer(long size) {
        destroyLegacyStagingBuffer();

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

    private void allocateUploadStagingSlot(int slot, long size) {
        destroyUploadStagingSlot(slot);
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
            if (res != Vulkan.VK_SUCCESS()) throw new IllegalStateException("vkCreateBuffer upload slot failed: " + res);
            uploadStagingBuffers[slot] = MemorySegment.ofAddress(pBuf.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
            Vulkan.vkGetBufferMemoryRequirements(device, uploadStagingBuffers[slot], memReqs);
            int memType = findMemoryType(VkMemoryRequirements.memoryTypeBits(memReqs), 2 | 4);

            MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
            VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
            VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkMemoryAllocateInfo.allocationSize(allocInfo, VkMemoryRequirements.size(memReqs));
            VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memType);

            MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
            if (res != Vulkan.VK_SUCCESS()) throw new IllegalStateException("vkAllocateMemory upload slot failed: " + res);
            uploadStagingMemories[slot] = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));

            Vulkan.vkBindBufferMemory(device, uploadStagingBuffers[slot], uploadStagingMemories[slot], 0L);

            MemorySegment pData = arena.allocate(Vulkan.C_POINTER);
            VulkanFastCmd.mapMemory(device.address(), uploadStagingMemories[slot].address(), 0L, size, 0, pData.address());
            uploadMappedStaging[slot] = MemorySegment.ofAddress(pData.get(ValueLayout.JAVA_LONG, 0)).reinterpret(size);
            uploadStagingCaps[slot] = size;
        }
    }

    private void destroyUploadStagingSlot(int slot) {
        if (device.equals(MemorySegment.NULL)) return;
        MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
        if (!uploadMappedStaging[slot].equals(MemorySegment.NULL)) {
            VulkanFastCmd.unmapMemory(device.address(), uploadStagingMemories[slot].address());
            uploadMappedStaging[slot] = MemorySegment.NULL;
        }
        if (!uploadStagingBuffers[slot].equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyBuffer(device, uploadStagingBuffers[slot], vkAlloc);
            Vulkan.vkFreeMemory(device, uploadStagingMemories[slot], vkAlloc);
            uploadStagingBuffers[slot] = MemorySegment.NULL;
            uploadStagingMemories[slot] = MemorySegment.NULL;
            uploadStagingCaps[slot] = 0L;
        }
    }

    private MemorySegment borrowBufferImageCopyArray(int required) {
        if (required > regionScratchCap) {
            regionScratchCap = Math.max(required, regionScratchCap * 2);
            regionScratchArray = VkBufferImageCopy.allocateArray(regionScratchCap, batchScratchArena);
        }
        return regionScratchArray;
    }

    private void destroyLegacyStagingBuffer() {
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

    private void destroyStagingBuffer() {
        destroyLegacyStagingBuffer();
        if (!device.equals(MemorySegment.NULL)) {
            for (int s = 0; s < UPLOAD_SLOTS; s++) {
                destroyUploadStagingSlot(s);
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
                        0, Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(),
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

                VulkanFastCmd.cmdCopyBufferToImage(cmd.address(), stagingBuffer.address(), entry.image().address(),
                        7 /* TRANSFER_DST_OPTIMAL */, 1, region.address());

                transitionImageLayout(cmd, entry.image(),
                        7 /* TRANSFER_DST_OPTIMAL */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                        Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                        4096 /* TRANSFER_BIT */, Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(), cmdArena);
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
        } else if (pname == 3317) { // GL_UNPACK_ALIGNMENT
            this.unpackAlignment = Math.max(1, param);
        }
    }

    public void tagCelestialTexture(String resourcePath, int texId) {
        if (resourcePath == null || texId <= 0) return;
        String lower = resourcePath.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("sun.png")) {
            this.sunTextureId = texId;
        } else if (lower.contains("moon")) {
            this.moonTextureId = texId;
        } else if (lower.contains("enchanted_glint") || lower.contains("enchanted_item_glint")) {
            this.glintTextureIds.add(texId);
        }
    }

    public boolean isGlintTexture(int textureId) {
        return textureId > 0 && this.glintTextureIds.contains(textureId);
    }

    public int resolveShaderMode(int textureId) {
        if (textureId >= KTX2_SLICE_TEX_BASE_ID && textureId < SKIA_IMAGE_TEX_BASE_ID) {
            return 4; // 1K KTX2 BC7_SRGB slice (linear -> IEC sRGB transfer for crisp breaking particles & 2D quads)
        }
        if (textureId > 0) {
            if (textureId == this.sunTextureId) return 1;  // Solar disc + corona rays
            if (textureId == this.moonTextureId) return 2; // Lunar phase + silver aureole
            if (this.glintTextureIds.contains(textureId)) return 6; // Procedural Storm-Vortex Electric Glint
        }
        return 0;
    }

    public void setBlockAtlasTextureId(int textureId) {
        if (textureId > 0) {
            this.blockAtlasTextureId = textureId;
        }
    }

    public int getBlockAtlasTextureId() {
        return this.blockAtlasTextureId;
    }

    public int getActiveTextureUnit() {
        return this.activeTextureUnit;
    }

    public void setActiveTextureUnit(int glTextureEnum) {
        int unit = glTextureEnum - 33984; // GL_TEXTURE0
        if (unit < 0 || unit >= boundTexturesByUnit.length) {
            unit = 0;
        }
        this.activeTextureUnit = unit;
    }

    public void bindTexture(int textureId) {
        int unit = this.activeTextureUnit;
        this.boundTexturesByUnit[unit] = textureId;
        this.currentBoundTexture = textureId;
    }

    public int getBoundTexture() {
        int unitTex = this.boundTexturesByUnit[this.activeTextureUnit];
        return unitTex > 0 ? unitTex : this.currentBoundTexture;
    }

    public int getUnit0BoundTexture() {
        return this.boundTexturesByUnit[0];
    }

    public synchronized void prepareOffscreenRenderTargetTexture(int textureId, int width, int height) {
        if (!initialized || textureId <= 0 || width <= 0 || height <= 0) return;
        TextureEntry existing = textures.get(textureId);
        int targetFmt = Math.max(37, net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance().getColorFormat());
        Integer existingOffFmt = offscreenTexFormats.get(textureId);
        if (existing != null && existingOffFmt != null && existingOffFmt == targetFmt
                && existing.width() == width && existing.height() == height) {
            return;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            if (existing != null) {
                final TextureEntry toDelete = existing;
                VulkanContext.getInstance().deferCleanup(() -> destroyTextureEntry(toDelete));
            }
            // TRANSFER_SRC (1) | TRANSFER_DST (2) | SAMPLED (4) | COLOR_ATTACHMENT (16)
            int usage = 1 | 2 | 4 | 16;
            TextureEntry newEntry = allocateTextureEntry(textureId, width, height, targetFmt, usage, arena);
            executeSingleTimeCommands(cmd -> {
                try (Arena cmdArena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                    transitionImageLayout(cmd, newEntry.image(),
                            0 /* UNDEFINED */, 7 /* TRANSFER_DST_OPTIMAL */,
                            0, Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(),
                            1 /* TOP_OF_PIPE */, 4096 /* TRANSFER_BIT */, cmdArena);
                    MemorySegment clearColor = VkClearColorValue.allocate(cmdArena);
                    VkClearColorValue.float32(clearColor, 0, 0.0f);
                    VkClearColorValue.float32(clearColor, 1, 0.0f);
                    VkClearColorValue.float32(clearColor, 2, 0.0f);
                    VkClearColorValue.float32(clearColor, 3, 0.0f);
                    MemorySegment clearRange = VkImageSubresourceRange.allocate(cmdArena);
                    VkImageSubresourceRange.aspectMask(clearRange, 1);
                    VkImageSubresourceRange.baseMipLevel(clearRange, 0);
                    VkImageSubresourceRange.levelCount(clearRange, 1);
                    VkImageSubresourceRange.baseArrayLayer(clearRange, 0);
                    VkImageSubresourceRange.layerCount(clearRange, 1);
                    VulkanFastCmd.cmdClearColorImage(cmd.address(), newEntry.image().address(),
                            7, clearColor.address(), 1, clearRange.address());
                    transitionImageLayout(cmd, newEntry.image(),
                            7 /* TRANSFER_DST_OPTIMAL */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                            Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                            4096, Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(), cmdArena);
                }
            });
            textures.put(textureId, newEntry);
            offscreenTexFormats.put(textureId, targetFmt);
        }
    }

    public MemorySegment getTextureImage(int textureId) {
        TextureEntry e = textures.get(textureId);
        return (e != null) ? e.image() : MemorySegment.NULL;
    }

    public MemorySegment getTextureImageView(int textureId) {
        TextureEntry e = textures.get(textureId);
        return (e != null) ? e.imageView() : MemorySegment.NULL;
    }

    public int getTextureWidth(int textureId) {
        TextureEntry e = textures.get(textureId);
        return (e != null) ? e.width() : 0;
    }

    public int getTextureHeight(int textureId) {
        TextureEntry e = textures.get(textureId);
        return (e != null) ? e.height() : 0;
    }

    public void recordImageBlit(
            MemorySegment cmd,
            int srcTexId, int sx0, int sy0, int sx1, int sy1,
            int dstTexId, int dx0, int dy0, int dx1, int dy1,
            boolean linearFilter) {
        if (!initialized || cmd == null || cmd.equals(MemorySegment.NULL)) return;
        TextureEntry src = textures.get(srcTexId);
        TextureEntry dst = textures.get(dstTexId);
        if (src == null || dst == null || sx0 == sx1 || sy0 == sy1 || dx0 == dx1 || dy0 == dy1) return;
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            var sched = net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.getInstance();
            MemorySegment pre = sched.borrowImageBarrierArray(2);
            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(
                    pre, 0, src.image().address(), 5, 6 /* TRANSFER_SRC_OPTIMAL */,
                    Vulkan.VK_ACCESS_SHADER_READ_BIT(), Vulkan.VK_ACCESS_TRANSFER_READ_BIT(), 1, 0, 1, 0, 1);
            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(
                    pre, 1, dst.image().address(), 5, 7 /* TRANSFER_DST_OPTIMAL */,
                    Vulkan.VK_ACCESS_SHADER_READ_BIT(), Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), 1, 0, 1, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmd.address(),
                    Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(), 4096 /* TRANSFER */,
                    0, 0, 0L, 0, 0L, 2, pre.address());

            MemorySegment blit = VkImageBlit.allocate(arena);
            blit.fill((byte) 0);
            MemorySegment ss = VkImageBlit.srcSubresource(blit);
            VkImageSubresourceLayers.aspectMask(ss, 1);
            VkImageSubresourceLayers.mipLevel(ss, 0);
            VkImageSubresourceLayers.baseArrayLayer(ss, 0);
            VkImageSubresourceLayers.layerCount(ss, 1);
            VkOffset3D.x(VkImageBlit.srcOffsets(blit, 0), Math.max(0, Math.min(src.width(), sx0)));
            VkOffset3D.y(VkImageBlit.srcOffsets(blit, 0), Math.max(0, Math.min(src.height(), sy0)));
            VkOffset3D.z(VkImageBlit.srcOffsets(blit, 0), 0);
            VkOffset3D.x(VkImageBlit.srcOffsets(blit, 1), Math.max(0, Math.min(src.width(), sx1)));
            VkOffset3D.y(VkImageBlit.srcOffsets(blit, 1), Math.max(0, Math.min(src.height(), sy1)));
            VkOffset3D.z(VkImageBlit.srcOffsets(blit, 1), 1);

            MemorySegment ds = VkImageBlit.dstSubresource(blit);
            VkImageSubresourceLayers.aspectMask(ds, 1);
            VkImageSubresourceLayers.mipLevel(ds, 0);
            VkImageSubresourceLayers.baseArrayLayer(ds, 0);
            VkImageSubresourceLayers.layerCount(ds, 1);
            VkOffset3D.x(VkImageBlit.dstOffsets(blit, 0), Math.max(0, Math.min(dst.width(), dx0)));
            VkOffset3D.y(VkImageBlit.dstOffsets(blit, 0), Math.max(0, Math.min(dst.height(), dy0)));
            VkOffset3D.z(VkImageBlit.dstOffsets(blit, 0), 0);
            VkOffset3D.x(VkImageBlit.dstOffsets(blit, 1), Math.max(0, Math.min(dst.width(), dx1)));
            VkOffset3D.y(VkImageBlit.dstOffsets(blit, 1), Math.max(0, Math.min(dst.height(), dy1)));
            VkOffset3D.z(VkImageBlit.dstOffsets(blit, 1), 1);

            Vulkan.vkCmdBlitImage(cmd, src.image(), 6, dst.image(), 7, 1, blit,
                    linearFilter ? Vulkan.VK_FILTER_LINEAR() : 0);

            MemorySegment post = sched.borrowImageBarrierArray(2);
            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(
                    post, 0, src.image().address(), 6, 5,
                    Vulkan.VK_ACCESS_TRANSFER_READ_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(), 1, 0, 1, 0, 1);
            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(
                    post, 1, dst.image().address(), 7, 5,
                    Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(), 1, 0, 1, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmd.address(),
                    4096, Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                    0, 0, 0L, 0, 0L, 2, post.address());
        }
    }

    public synchronized void prepareTexture(int textureId, int width, int height) {
        if (!initialized || textureId <= 0 || width <= 0 || height <= 0) return;

        TextureEntry existing = textures.get(textureId);
        boolean exactMatch = isExactSizeSkiaTexture(textureId)
                ? (existing != null && existing.width() == width && existing.height() == height)
                : (existing != null && existing.width() >= width && existing.height() >= height);
        if (exactMatch) {
            return;
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            if (existing != null) {
                if (defaultWhiteTexture != null && !defaultWhiteTexture.imageView().equals(MemorySegment.NULL)
                        && !defaultSampler.equals(MemorySegment.NULL)) {
                    VulkanPbrMaterialManager.getInstance().updateBindlessTexture(
                            textureId, defaultWhiteTexture.imageView(), defaultSampler);
                }
                // Defer destruction safely so GPU in-flight frames don't crash with DEVICE_LOST
                final TextureEntry toDelete = existing;
                VulkanContext.getInstance().deferCleanup(() -> destroyTextureEntry(toDelete));
                offscreenTexFormats.remove(textureId);
            }
            TextureEntry newEntry = allocateTextureEntry(textureId, width, height, arena);

            // Zero-initialize entire image directly on GPU via vkCmdClearColorImage (zero staging buffer churn!)
            executeSingleTimeCommands(cmd -> {
                try (Arena cmdArena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                    transitionImageLayout(cmd, newEntry.image(),
                            0 /* UNDEFINED */, 7 /* TRANSFER_DST_OPTIMAL */,
                            0, Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(),
                            1 /* TOP_OF_PIPE */, 4096 /* TRANSFER_BIT */, cmdArena);

                    MemorySegment clearColor = VkClearColorValue.allocate(cmdArena);
                    VkClearColorValue.float32(clearColor, 0, 0.0f);
                    VkClearColorValue.float32(clearColor, 1, 0.0f);
                    VkClearColorValue.float32(clearColor, 2, 0.0f);
                    VkClearColorValue.float32(clearColor, 3, 0.0f);

                    MemorySegment clearRange = VkImageSubresourceRange.allocate(cmdArena);
                    VkImageSubresourceRange.aspectMask(clearRange, 1 /* COLOR */);
                    VkImageSubresourceRange.baseMipLevel(clearRange, 0);
                    VkImageSubresourceRange.levelCount(clearRange, 1);
                    VkImageSubresourceRange.baseArrayLayer(clearRange, 0);
                    VkImageSubresourceRange.layerCount(clearRange, 1);

                    VulkanFastCmd.cmdClearColorImage(cmd.address(), newEntry.image().address(),
                            7 /* TRANSFER_DST_OPTIMAL */, clearColor.address(), 1, clearRange.address());

                    int shaderReadStages = Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT()
                            | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT();
                    if (VulkanContext.getInstance().isHardwareRayTracingSupported()) {
                        shaderReadStages |= Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR();
                    }
                    transitionImageLayout(cmd, newEntry.image(),
                            7 /* TRANSFER_DST_OPTIMAL */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                            Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                            4096 /* TRANSFER_BIT */, shaderReadStages, cmdArena);
                }
            });

            textures.put(textureId, newEntry);
        }
    }

    public synchronized void uploadSubImage(int textureId, int level, int xOffset, int yOffset, int width, int height, long pPixels) {
        uploadSubImage(textureId, level, xOffset, yOffset, width, height, 6408 /* GL_RGBA */, pPixels);
    }

    public void resetUnpackState() {
        this.unpackRowLength = 0;
        this.unpackSkipPixels = 0;
        this.unpackSkipRows = 0;
        this.unpackAlignment = 4;
    }

    public synchronized boolean hasPendingUploads() {
        return !pendingUploads.isEmpty();
    }

    /**
     * Records ALL pending texture sub-image uploads onto the active frame command buffer in ONE
     * batched pass (1 pre-barrier + 1 {@code cmdCopyBufferToImage} per unique target image + 1 post-barrier)
     * with ZERO CPU-GPU fence stalls! Invoked once per frame inside {@link VulkanContext#endFrame(int)}.
     */
    public synchronized int recordPendingUploads(MemorySegment cmd) {
        if (!initialized || cmd == null || cmd.equals(MemorySegment.NULL) || pendingUploads.isEmpty()) {
            return 0;
        }
        int count = recordBatchedUploadsInternal(cmd.address(), uploadStagingBuffers[activeUploadSlot].address());
        pendingUploads.clear();
        pendingRegionIndex.clear();
        activeStagingCursor = 0L;
        activeUploadSlot = (activeUploadSlot + 1) % UPLOAD_SLOTS;
        return count;
    }

    /**
     * Fallback flush used only when staging ring overflows during massive startup atlas loads.
     */
    private void flushPendingUploadsOneShot() {
        if (pendingUploads.isEmpty()) return;
        final long stagingAddr = uploadStagingBuffers[activeUploadSlot].address();
        executeSingleTimeCommands(cmd -> recordBatchedUploadsInternal(cmd.address(), stagingAddr));
        pendingUploads.clear();
        pendingRegionIndex.clear();
        activeStagingCursor = 0L;
    }

    private record PendingRegionKey(
            long imageAddr,
            int xOffset,
            int yOffset,
            int width,
            int height
    ) {
    }

    private int recordBatchedUploadsInternal(long cmdAddr, long stagingBufAddr) {
        int count = pendingUploads.size();
        if (count == 0) return 0;

        // 1. Collect unique target VkImage handles so N animated sprites on 1 atlas need only 1 barrier!
        long[] uniqueImages = new long[count];
        int uniqueCount = 0;
        long totalBytes = 0L;
        for (int i = 0; i < count; i++) {
            PendingSubImageCopy copy = pendingUploads.get(i);
            totalBytes += copy.byteSize();
            long img = copy.imageAddr();
            boolean seen = false;
            for (int u = 0; u < uniqueCount; u++) {
                if (uniqueImages[u] == img) {
                    seen = true;
                    break;
                }
            }
            if (!seen) {
                uniqueImages[uniqueCount++] = img;
            }
        }

        VulkanBatchCallScheduler scheduler = VulkanBatchCallScheduler.getInstance();
        MemorySegment barriers = scheduler.borrowImageBarrierArray(uniqueCount);

        int shaderReadStages = Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT()
                | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT();
        if (VulkanContext.getInstance().isHardwareRayTracingSupported()) {
            shaderReadStages |= Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR();
        }

        // 2. ONE batched pre-barrier: SHADER_READ_ONLY_OPTIMAL -> TRANSFER_DST_OPTIMAL for all unique images
        for (int u = 0; u < uniqueCount; u++) {
            VulkanBatchCallScheduler.writeImageBarrier(
                    barriers, u, uniqueImages[u],
                    5 /* SHADER_READ_ONLY_OPTIMAL */, 7 /* TRANSFER_DST_OPTIMAL */,
                    Vulkan.VK_ACCESS_SHADER_READ_BIT(), Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(),
                    1 /* COLOR */, 0, 1, 0, 1);
        }
        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                shaderReadStages,
                4096 /* VK_PIPELINE_STAGE_TRANSFER_BIT */,
                0, 0, 0L, 0, 0L, uniqueCount, barriers.address());
        scheduler.recordBarrierBatch(uniqueCount);

        // 3. Group all PendingSubImageCopy regions per unique VkImage -> 1 cmdCopyBufferToImage FFM call per image!
        MemorySegment regions = borrowBufferImageCopyArray(count);
        int copyCalls = 0;
        for (int u = 0; u < uniqueCount; u++) {
            long targetImg = uniqueImages[u];
            int regCount = 0;
            for (int i = 0; i < count; i++) {
                PendingSubImageCopy c = pendingUploads.get(i);
                if (c.imageAddr() != targetImg) continue;
                MemorySegment r = VkBufferImageCopy.asSlice(regions, regCount++);
                VkBufferImageCopy.bufferOffset(r, c.bufferOffset());
                VkBufferImageCopy.bufferRowLength(r, 0);
                VkBufferImageCopy.bufferImageHeight(r, 0);
                MemorySegment sub = VkBufferImageCopy.imageSubresource(r);
                VkImageSubresourceLayers.aspectMask(sub, 1 /* COLOR */);
                VkImageSubresourceLayers.mipLevel(sub, 0);
                VkImageSubresourceLayers.baseArrayLayer(sub, 0);
                VkImageSubresourceLayers.layerCount(sub, 1);
                MemorySegment off = VkBufferImageCopy.imageOffset(r);
                VkOffset3D.x(off, c.xOffset());
                VkOffset3D.y(off, c.yOffset());
                VkOffset3D.z(off, 0);
                MemorySegment ext = VkBufferImageCopy.imageExtent(r);
                VkExtent3D.width(ext, c.width());
                VkExtent3D.height(ext, c.height());
                VkExtent3D.depth(ext, 1);
            }
            if (regCount > 0) {
                VulkanFastCmd.cmdCopyBufferToImage(cmdAddr, stagingBufAddr, targetImg,
                        7 /* TRANSFER_DST_OPTIMAL */, regCount, regions.address());
                copyCalls++;
            }
        }

        // 4. ONE batched post-barrier: TRANSFER_DST_OPTIMAL -> SHADER_READ_ONLY_OPTIMAL for all unique images
        for (int u = 0; u < uniqueCount; u++) {
            VulkanBatchCallScheduler.writeImageBarrier(
                    barriers, u, uniqueImages[u],
                    7 /* TRANSFER_DST_OPTIMAL */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                    Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                    1 /* COLOR */, 0, 1, 0, 1);
        }
        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                4096 /* VK_PIPELINE_STAGE_TRANSFER_BIT */,
                shaderReadStages,
                0, 0, 0L, 0, 0L, uniqueCount, barriers.address());
        scheduler.recordBarrierBatch(uniqueCount);
        scheduler.recordTextureBatch(count, totalBytes, copyCalls + 2);
        return count;
    }

    private TextureEntry allocateTextureEntry(int id, int width, int height, Arena arena) {
        return allocateTextureEntry(id, width, height, 37 /* VK_FORMAT_R8G8B8A8_UNORM */, 2 | 4, arena);
    }

    private TextureEntry allocateTextureEntry(int id, int width, int height, int vkFormat, int usageFlags, Arena arena) {
        MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

        // 1. Create VkImage
        MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
        VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
        VkImageCreateInfo.pNext(imgInfo, MemorySegment.NULL);
        VkImageCreateInfo.flags(imgInfo, 0);
        VkImageCreateInfo.imageType(imgInfo, 1 /* VK_IMAGE_TYPE_2D */);
        VkImageCreateInfo.format(imgInfo, vkFormat);

        MemorySegment extent = VkImageCreateInfo.extent(imgInfo);
        VkExtent3D.width(extent, width);
        VkExtent3D.height(extent, height);
        VkExtent3D.depth(extent, 1);

        VkImageCreateInfo.mipLevels(imgInfo, 1);
        VkImageCreateInfo.arrayLayers(imgInfo, 1);
        VkImageCreateInfo.samples(imgInfo, 1 /* VK_SAMPLE_COUNT_1_BIT */);
        VkImageCreateInfo.tiling(imgInfo, 0 /* VK_IMAGE_TILING_OPTIMAL */);
        VkImageCreateInfo.usage(imgInfo, usageFlags);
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
        VkImageViewCreateInfo.format(viewInfo, vkFormat);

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

        // 5. Write Descriptor Set (Binding 0: Texture, Binding 1: Default/Dummy 1.0 Depth)
        MemorySegment imgDesc = VkDescriptorImageInfo.allocateArray(2, arena);
        MemorySegment i0 = VkDescriptorImageInfo.asSlice(imgDesc, 0);
        VkDescriptorImageInfo.sampler(i0, defaultSampler);
        VkDescriptorImageInfo.imageView(i0, imageView);
        VkDescriptorImageInfo.imageLayout(i0, 5 /* VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL */);

        MemorySegment dummyDepthView = (defaultWhiteTexture != null && !defaultWhiteTexture.imageView().equals(MemorySegment.NULL))
                ? defaultWhiteTexture.imageView() : imageView;
        MemorySegment i1 = VkDescriptorImageInfo.asSlice(imgDesc, 1);
        VkDescriptorImageInfo.sampler(i1, !depthNearestSampler.equals(MemorySegment.NULL) ? depthNearestSampler : defaultSampler);
        VkDescriptorImageInfo.imageView(i1, dummyDepthView);
        VkDescriptorImageInfo.imageLayout(i1, 5 /* VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL */);

        MemorySegment writes = VkWriteDescriptorSet.allocateArray(2, arena);
        MemorySegment w0 = VkWriteDescriptorSet.asSlice(writes, 0);
        VkWriteDescriptorSet.sType(w0, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
        VkWriteDescriptorSet.pNext(w0, MemorySegment.NULL);
        VkWriteDescriptorSet.dstSet(w0, descriptorSet);
        VkWriteDescriptorSet.dstBinding(w0, 0);
        VkWriteDescriptorSet.dstArrayElement(w0, 0);
        VkWriteDescriptorSet.descriptorCount(w0, 1);
        VkWriteDescriptorSet.descriptorType(w0, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
        VkWriteDescriptorSet.pImageInfo(w0, i0);

        MemorySegment w1 = VkWriteDescriptorSet.asSlice(writes, 1);
        VkWriteDescriptorSet.sType(w1, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
        VkWriteDescriptorSet.pNext(w1, MemorySegment.NULL);
        VkWriteDescriptorSet.dstSet(w1, descriptorSet);
        VkWriteDescriptorSet.dstBinding(w1, 1);
        VkWriteDescriptorSet.dstArrayElement(w1, 0);
        VkWriteDescriptorSet.descriptorCount(w1, 1);
        VkWriteDescriptorSet.descriptorType(w1, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
        VkWriteDescriptorSet.pImageInfo(w1, i1);

        VulkanFastCmd.updateDescriptorSets(device.address(), 2, writes.address(), 0, 0L);
        VulkanPbrMaterialManager.getInstance().updateBindlessTexture(id, imageView, defaultSampler);

        return new TextureEntry(id, width, height, image, memory, imageView, descriptorSet);
    }

    public synchronized void deleteTexture(int textureId) {
        TextureEntry entry = textures.remove(textureId);
        offscreenTexFormats.remove(textureId);
        if (entry != null) {
            // Rebind globalTextures[textureId] to default white fallback immediately so no shader
            // samples a dangling destroyed VkImageView while deferred destruction waits for fences!
            if (defaultWhiteTexture != null && !defaultWhiteTexture.imageView().equals(MemorySegment.NULL)
                    && !defaultSampler.equals(MemorySegment.NULL)) {
                VulkanPbrMaterialManager.getInstance().updateBindlessTexture(
                        textureId, defaultWhiteTexture.imageView(), defaultSampler);
            }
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
        if (textureId >= SKIA_GANESH_OVERLAY_TEX_BASE && textureId < SKIA_GANESH_OVERLAY_TEX_BASE + SKIA_GANESH_OVERLAY_SLOTS) {
            MemorySegment s = skiaGaneshDescriptorSets[textureId - SKIA_GANESH_OVERLAY_TEX_BASE];
            return s != null && !s.equals(MemorySegment.NULL);
        }
        return textureId > 0 && (textures.containsKey(textureId) || ktx2SliceDescriptorSets.containsKey(textureId));
    }

    public static final int RT_COMPOSITE_TEX_ID = 4095;
    public static final int MOON_CUSTOM_TEX_ID = 4094;
    public static final int SKIA_2D_OVERLAY_TEX_ID = 4093;
    public static final int SKIA_GANESH_OVERLAY_TEX_BASE = 4090;
    public static final int SKIA_GANESH_OVERLAY_SLOTS = VulkanContext.MAX_FRAMES_IN_FLIGHT;
    private final MemorySegment[] skiaGaneshDescriptorSets = new MemorySegment[SKIA_GANESH_OVERLAY_SLOTS];
    public static final int KTX2_SLICE_TEX_BASE_ID = 100_000;
    public static final int SKIA_IMAGE_TEX_BASE_ID = 200_000;
    public static final int SKIA_IMAGE_TEX_MAX_ID = 299_999;
    private final java.util.concurrent.atomic.AtomicInteger nextSkiaImageTexId =
            new java.util.concurrent.atomic.AtomicInteger(SKIA_IMAGE_TEX_BASE_ID);

    public int allocateSkiaImageTextureId() {
        int id = nextSkiaImageTexId.getAndIncrement();
        if (id >= SKIA_IMAGE_TEX_MAX_ID) {
            nextSkiaImageTexId.set(SKIA_IMAGE_TEX_BASE_ID);
            id = nextSkiaImageTexId.getAndIncrement();
        }
        return id;
    }

    public static boolean isExactSizeSkiaTexture(int textureId) {
        return textureId == SKIA_2D_OVERLAY_TEX_ID
                || (textureId >= SKIA_IMAGE_TEX_BASE_ID && textureId <= SKIA_IMAGE_TEX_MAX_ID);
    }
    private volatile int blockAtlasTextureId = -1;
    private final Map<Integer, MemorySegment> ktx2SliceDescriptorSets = new ConcurrentHashMap<>();
    private volatile MemorySegment rtCompositeDescriptorSet = MemorySegment.NULL;
    private volatile MemorySegment moonCustomDescriptorSet = MemorySegment.NULL;

    /**
     * Binds a zero-copy 2D layer VkImageView from the 1K KTX2 BlockTextures array so breaking particles
     * ({@code TerrainParticle}) and 2D block quads render directly with 1024x1024 KTX2 textures.
     */
    public synchronized int bindKtx2DiffuseSlice(int slice, MemorySegment imageView, MemorySegment sampler) {
        if (slice <= 0 || imageView == null || imageView.equals(MemorySegment.NULL)) return 0;
        int texId = KTX2_SLICE_TEX_BASE_ID + slice;
        MemorySegment existing = ktx2SliceDescriptorSets.get(texId);
        if (existing != null && !existing.equals(MemorySegment.NULL)) {
            return texId;
        }
        MemorySegment created = bindExternalImageDescriptor(
                MemorySegment.NULL,
                imageView,
                sampler,
                (defaultWhiteTexture != null) ? defaultWhiteTexture.imageView() : MemorySegment.NULL);
        if (created != null && !created.equals(MemorySegment.NULL)) {
            ktx2SliceDescriptorSets.put(texId, created);
            return texId;
        }
        return 0;
    }

    public synchronized void bindRtCompositeView(MemorySegment imageView, MemorySegment sampler) {
        bindRtCompositeView(imageView, sampler,
                (defaultWhiteTexture != null) ? defaultWhiteTexture.imageView() : MemorySegment.NULL);
    }

    public synchronized void bindRtCompositeView(MemorySegment imageView, MemorySegment sampler, MemorySegment depthImageView) {
        MemorySegment depthView = (depthImageView != null && !depthImageView.equals(MemorySegment.NULL))
                ? depthImageView
                : ((defaultWhiteTexture != null) ? defaultWhiteTexture.imageView() : MemorySegment.NULL);
        MemorySegment updated = bindExternalImageDescriptor(rtCompositeDescriptorSet, imageView, sampler, depthView);
        if (!updated.equals(MemorySegment.NULL)) {
            rtCompositeDescriptorSet = updated;
        }
    }

    /**
     * Binds the custom 2K BC6H single Full Moon {@code VkImageView} so 2D sky draws sample {@code moon.ktx2}.
     */
    public synchronized void bindMoonCustomView(MemorySegment imageView, MemorySegment sampler) {
        MemorySegment fallbackDepth = (defaultWhiteTexture != null) ? defaultWhiteTexture.imageView() : MemorySegment.NULL;
        MemorySegment updated = bindExternalImageDescriptor(moonCustomDescriptorSet, imageView, sampler, fallbackDepth);
        if (!updated.equals(MemorySegment.NULL)) {
            moonCustomDescriptorSet = updated;
        }
    }

    /**
     * Binds a double-buffered GPU Ganesh offscreen {@code VkImageView} for zero-stall Skia UI overlay compositing.
     */
    public synchronized int bindSkiaGaneshOverlayView(int slot, MemorySegment imageView) {
        if (!initialized || imageView == null || imageView.equals(MemorySegment.NULL)) {
            return 0;
        }
        int idx = Math.floorMod(slot, SKIA_GANESH_OVERLAY_SLOTS);
        MemorySegment existing = (skiaGaneshDescriptorSets[idx] != null)
                ? skiaGaneshDescriptorSets[idx] : MemorySegment.NULL;
        MemorySegment fallbackDepth = (defaultWhiteTexture != null) ? defaultWhiteTexture.imageView() : MemorySegment.NULL;
        MemorySegment updated = bindExternalImageDescriptor(existing, imageView, defaultSampler, fallbackDepth);
        if (updated != null && !updated.equals(MemorySegment.NULL)) {
            skiaGaneshDescriptorSets[idx] = updated;
            return SKIA_GANESH_OVERLAY_TEX_BASE + idx;
        }
        return 0;
    }

    /**
     * Replays all previously registered 2D textures into {@link VulkanPbrMaterialManager}'s Set 1 bindless array
     * so textures uploaded before {@code ShaderSystem.init()} are never missing from HWRT shaders.
     */
    public synchronized void replayBindlessTextures() {
        if (!initialized || defaultSampler.equals(MemorySegment.NULL)) {
            return;
        }
        VulkanPbrMaterialManager pbr = VulkanPbrMaterialManager.getInstance();
        for (TextureEntry entry : textures.values()) {
            if (entry != null && !entry.imageView().equals(MemorySegment.NULL)) {
                pbr.updateBindlessTexture(entry.id(), entry.imageView(), defaultSampler);
            }
        }
    }

    /**
     * Dynamically updates the default sampler with user filtering mode, hardware
     * Anisotropic Filtering (1x–16x), and Mipmap LOD Bias, rebinding all loaded descriptors.
     */
    public synchronized void updateSamplerSettings(int filterMode, int anisotropy, float mipLodBias) {
        int clampedFilter = Math.max(0, Math.min(2, filterMode));
        int clampedAniso = Math.max(1, Math.min(16, anisotropy));
        float clampedBias = Math.max(-1.0f, Math.min(1.0f, mipLodBias));

        if (clampedFilter == samplerFilterMode
                && clampedAniso == samplerAnisotropy
                && Math.abs(clampedBias - samplerMipLodBias) < 1e-4f
                && !defaultSampler.equals(MemorySegment.NULL)) {
            return;
        }

        this.samplerFilterMode = clampedFilter;
        this.samplerAnisotropy = clampedAniso;
        this.samplerMipLodBias = clampedBias;

        if (!initialized || device.equals(MemorySegment.NULL)) {
            return;
        }

        MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
        MemorySegment nextSampler;
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            nextSampler = createDefaultSamplerSegment(arena, vkAlloc, clampedFilter, clampedAniso, clampedBias);
        } catch (Throwable t) {
            return;
        }

        MemorySegment oldSampler = this.defaultSampler;
        this.defaultSampler = nextSampler;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            java.util.List<TextureEntry> valid = new java.util.ArrayList<>(textures.size());
            for (TextureEntry entry : textures.values()) {
                if (entry != null && !entry.descriptorSet().equals(MemorySegment.NULL)
                        && !entry.imageView().equals(MemorySegment.NULL)) {
                    valid.add(entry);
                }
            }
            int writeCount = valid.size();
            if (writeCount > 0) {
                MemorySegment imgDescs = VkDescriptorImageInfo.allocateArray(writeCount, arena);
                MemorySegment writes = VkWriteDescriptorSet.allocateArray(writeCount, arena);
                for (int i = 0; i < writeCount; i++) {
                    TextureEntry entry = valid.get(i);
                    MemorySegment imgDesc = VkDescriptorImageInfo.asSlice(imgDescs, i);
                    VkDescriptorImageInfo.sampler(imgDesc, nextSampler);
                    VkDescriptorImageInfo.imageView(imgDesc, entry.imageView());
                    VkDescriptorImageInfo.imageLayout(imgDesc, 5 /* VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL */);

                    MemorySegment write = VkWriteDescriptorSet.asSlice(writes, i);
                    VkWriteDescriptorSet.sType(write, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                    VkWriteDescriptorSet.pNext(write, MemorySegment.NULL);
                    VkWriteDescriptorSet.dstSet(write, entry.descriptorSet());
                    VkWriteDescriptorSet.dstBinding(write, 0);
                    VkWriteDescriptorSet.dstArrayElement(write, 0);
                    VkWriteDescriptorSet.descriptorCount(write, 1);
                    VkWriteDescriptorSet.descriptorType(write, Vulkan.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER());
                    VkWriteDescriptorSet.pImageInfo(write, imgDesc);
                    VkWriteDescriptorSet.pBufferInfo(write, MemorySegment.NULL);
                    VkWriteDescriptorSet.pTexelBufferView(write, MemorySegment.NULL);
                }
                // ONE single batched vkUpdateDescriptorSets FFM call for all textures!
                VulkanFastCmd.updateDescriptorSets(device.address(), writeCount, writes.address(), 0, 0L);
            }
        }
        replayBindlessTextures();

        if (!oldSampler.equals(MemorySegment.NULL)) {
            final MemorySegment dev = this.device;
            VulkanContext.getInstance().deferCleanup(() -> {
                if (!dev.equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroySampler(dev, oldSampler, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment());
                }
            });
        }
    }

    private MemorySegment createDefaultSamplerSegment(Arena arena, MemorySegment vkAlloc, int filterMode, int anisotropy, float mipLodBias) {
        int minFilter = (filterMode == 0) ? 0 /* VK_FILTER_NEAREST */ : 1 /* VK_FILTER_LINEAR */;
        int mipMode = (filterMode == 2) ? 1 /* VK_SAMPLER_MIPMAP_MODE_LINEAR */ : 0 /* VK_SAMPLER_MIPMAP_MODE_NEAREST */;
        int anisoEnable = (anisotropy > 1 && filterMode > 0) ? 1 : 0;

        MemorySegment samplerInfo = VkSamplerCreateInfo.allocate(arena);
        VkSamplerCreateInfo.sType(samplerInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
        VkSamplerCreateInfo.pNext(samplerInfo, MemorySegment.NULL);
        VkSamplerCreateInfo.flags(samplerInfo, 0);
        VkSamplerCreateInfo.magFilter(samplerInfo, 0 /* Keep crisp NEAREST pixel-art magnification for UI & vanilla sprites */);
        VkSamplerCreateInfo.minFilter(samplerInfo, minFilter);
        VkSamplerCreateInfo.mipmapMode(samplerInfo, mipMode);
        VkSamplerCreateInfo.addressModeU(samplerInfo, 0 /* VK_SAMPLER_ADDRESS_MODE_REPEAT */);
        VkSamplerCreateInfo.addressModeV(samplerInfo, 0 /* VK_SAMPLER_ADDRESS_MODE_REPEAT */);
        VkSamplerCreateInfo.addressModeW(samplerInfo, 0 /* VK_SAMPLER_ADDRESS_MODE_REPEAT */);
        VkSamplerCreateInfo.mipLodBias(samplerInfo, mipLodBias);
        VkSamplerCreateInfo.anisotropyEnable(samplerInfo, anisoEnable);
        VkSamplerCreateInfo.maxAnisotropy(samplerInfo, (float) Math.max(1, Math.min(16, anisotropy)));
        VkSamplerCreateInfo.compareEnable(samplerInfo, 0);
        VkSamplerCreateInfo.compareOp(samplerInfo, 0 /* VK_COMPARE_OP_NEVER */);
        VkSamplerCreateInfo.minLod(samplerInfo, 0.0f);
        VkSamplerCreateInfo.maxLod(samplerInfo, 16.0f);
        VkSamplerCreateInfo.borderColor(samplerInfo, 0 /* VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK */);
        VkSamplerCreateInfo.unnormalizedCoordinates(samplerInfo, 0);

        MemorySegment pSampler = arena.allocate(Vulkan.C_POINTER);
        int res = Vulkan.vkCreateSampler(device, samplerInfo, vkAlloc, pSampler);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("Failed to create sampler: " + res);
        }
        return MemorySegment.ofAddress(pSampler.get(ValueLayout.JAVA_LONG, 0));
    }

    private MemorySegment createDepthNearestSamplerSegment(Arena arena, MemorySegment vkAlloc) {
        MemorySegment samplerInfo = VkSamplerCreateInfo.allocate(arena);
        VkSamplerCreateInfo.sType(samplerInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
        VkSamplerCreateInfo.pNext(samplerInfo, MemorySegment.NULL);
        VkSamplerCreateInfo.flags(samplerInfo, 0);
        VkSamplerCreateInfo.magFilter(samplerInfo, 0 /* VK_FILTER_NEAREST */);
        VkSamplerCreateInfo.minFilter(samplerInfo, 0 /* VK_FILTER_NEAREST */);
        VkSamplerCreateInfo.mipmapMode(samplerInfo, 0 /* VK_SAMPLER_MIPMAP_MODE_NEAREST */);
        VkSamplerCreateInfo.addressModeU(samplerInfo, 2 /* VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE */);
        VkSamplerCreateInfo.addressModeV(samplerInfo, 2 /* VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE */);
        VkSamplerCreateInfo.addressModeW(samplerInfo, 2 /* VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE */);
        VkSamplerCreateInfo.mipLodBias(samplerInfo, 0.0f);
        VkSamplerCreateInfo.anisotropyEnable(samplerInfo, 0);
        VkSamplerCreateInfo.maxAnisotropy(samplerInfo, 1.0f);
        VkSamplerCreateInfo.compareEnable(samplerInfo, 0);
        VkSamplerCreateInfo.compareOp(samplerInfo, 0 /* VK_COMPARE_OP_NEVER */);
        VkSamplerCreateInfo.minLod(samplerInfo, 0.0f);
        VkSamplerCreateInfo.maxLod(samplerInfo, 0.0f);
        VkSamplerCreateInfo.borderColor(samplerInfo, Vulkan.VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE());
        VkSamplerCreateInfo.unnormalizedCoordinates(samplerInfo, 0);

        MemorySegment pSampler = arena.allocate(Vulkan.C_POINTER);
        int res = Vulkan.vkCreateSampler(device, samplerInfo, vkAlloc, pSampler);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("Failed to create depth nearest sampler: " + res);
        }
        return MemorySegment.ofAddress(pSampler.get(ValueLayout.JAVA_LONG, 0));
    }

    private MemorySegment bindExternalImageDescriptor(
            MemorySegment existingSet, MemorySegment imageView, MemorySegment sampler, MemorySegment depthView) {
        if (!initialized || device.equals(MemorySegment.NULL) || imageView == null || imageView.equals(MemorySegment.NULL)) {
            return MemorySegment.NULL;
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment targetSet = existingSet;
            if (targetSet == null || targetSet.equals(MemorySegment.NULL)) {
                MemorySegment allocInfo = VkDescriptorSetAllocateInfo.allocate(arena);
                VkDescriptorSetAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO());
                VkDescriptorSetAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
                VkDescriptorSetAllocateInfo.descriptorPool(allocInfo, descriptorPool);
                VkDescriptorSetAllocateInfo.descriptorSetCount(allocInfo, 1);
                MemorySegment pLayout = arena.allocateFrom(ValueLayout.JAVA_LONG, descriptorSetLayout.address());
                VkDescriptorSetAllocateInfo.pSetLayouts(allocInfo, pLayout);

                MemorySegment pSet = arena.allocate(Vulkan.C_POINTER);
                if (Vulkan.vkAllocateDescriptorSets(device, allocInfo, pSet) != Vulkan.VK_SUCCESS()) {
                    return MemorySegment.NULL;
                }
                targetSet = MemorySegment.ofAddress(pSet.get(ValueLayout.JAVA_LONG, 0));
            }
            MemorySegment effectiveDepth = (depthView != null && !depthView.equals(MemorySegment.NULL))
                    ? depthView : imageView;
            MemorySegment imgInfos = VkDescriptorImageInfo.allocateArray(2, arena);
            MemorySegment i0 = VkDescriptorImageInfo.asSlice(imgInfos, 0);
            VkDescriptorImageInfo.sampler(i0, (sampler != null && !sampler.equals(MemorySegment.NULL)) ? sampler : defaultSampler);
            VkDescriptorImageInfo.imageView(i0, imageView);
            VkDescriptorImageInfo.imageLayout(i0, 5 /* VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL */);

            MemorySegment i1 = VkDescriptorImageInfo.asSlice(imgInfos, 1);
            VkDescriptorImageInfo.sampler(i1, !depthNearestSampler.equals(MemorySegment.NULL) ? depthNearestSampler : defaultSampler);
            VkDescriptorImageInfo.imageView(i1, effectiveDepth);
            VkDescriptorImageInfo.imageLayout(i1, 5 /* VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL */);

            MemorySegment writes = VkWriteDescriptorSet.allocateArray(2, arena);
            for (int b = 0; b < 2; b++) {
                MemorySegment w = VkWriteDescriptorSet.asSlice(writes, b);
                VkWriteDescriptorSet.sType(w, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                VkWriteDescriptorSet.pNext(w, MemorySegment.NULL);
                VkWriteDescriptorSet.dstSet(w, targetSet);
                VkWriteDescriptorSet.dstBinding(w, b);
                VkWriteDescriptorSet.dstArrayElement(w, 0);
                VkWriteDescriptorSet.descriptorCount(w, 1);
                VkWriteDescriptorSet.descriptorType(w, 1 /* VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER */);
                VkWriteDescriptorSet.pImageInfo(w, b == 0 ? i0 : i1);
                VkWriteDescriptorSet.pBufferInfo(w, MemorySegment.NULL);
                VkWriteDescriptorSet.pTexelBufferView(w, MemorySegment.NULL);
            }
            VulkanFastCmd.updateDescriptorSets(device.address(), 2, writes.address(), 0, 0L);
            return targetSet;
        }
    }

    public boolean hasMoonCustomDescriptor() {
        return !moonCustomDescriptorSet.equals(MemorySegment.NULL);
    }

    public MemorySegment getMoonDescriptorSet() {
        return moonCustomDescriptorSet;
    }

    public MemorySegment getDescriptorSet(int textureId) {
        if (textureId == RT_COMPOSITE_TEX_ID && !rtCompositeDescriptorSet.equals(MemorySegment.NULL)) {
            return rtCompositeDescriptorSet;
        }
        if ((textureId == MOON_CUSTOM_TEX_ID || textureId == this.moonTextureId)
                && !moonCustomDescriptorSet.equals(MemorySegment.NULL)) {
            return moonCustomDescriptorSet;
        }
        if (textureId >= SKIA_GANESH_OVERLAY_TEX_BASE && textureId < SKIA_GANESH_OVERLAY_TEX_BASE + SKIA_GANESH_OVERLAY_SLOTS) {
            MemorySegment gSet = skiaGaneshDescriptorSets[textureId - SKIA_GANESH_OVERLAY_TEX_BASE];
            if (gSet != null && !gSet.equals(MemorySegment.NULL)) {
                return gSet;
            }
        }
        if (textureId >= KTX2_SLICE_TEX_BASE_ID) {
            MemorySegment ktxSet = ktx2SliceDescriptorSets.get(textureId);
            if (ktxSet != null && !ktxSet.equals(MemorySegment.NULL)) {
                return ktxSet;
            }
        }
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

    private volatile boolean transferCmdInFlight = false;

    private void executeSingleTimeCommands(Consumer<MemorySegment> recorder) {
        if (transferCommandBuffer.equals(MemorySegment.NULL)) return;

        synchronized (transferLock) {
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isDeviceLost()) return;
            if (transferCmdInFlight) {
                try (Arena waitArena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                    MemorySegment pFence = waitArena.allocateFrom(ValueLayout.JAVA_LONG, transferFence.address());
                    int wRes = Vulkan.vkWaitForFences(device, 1, pFence, Vulkan.VK_TRUE(), 5_000_000_000L);
                    if (wRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
                        ctx.markDeviceLost("VulkanTextureManager prior transfer fence returned VK_ERROR_DEVICE_LOST");
                        return;
                    }
                    if (wRes != Vulkan.VK_SUCCESS()) {
                        LOGGER.warn("[VulkanTextureManager] Prior transfer still in-flight (res={}); deferring upload safely.", wRes);
                        return;
                    }
                    transferCmdInFlight = false;
                }
            }
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                long cmdAddr = transferCommandBuffer.address();
                VulkanFastCmd.resetCommandBuffer(cmdAddr, 0);

                MemorySegment beginInfo = VkCommandBufferBeginInfo.allocate(arena);
                VkCommandBufferBeginInfo.sType(beginInfo, Vulkan.VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO());
                VkCommandBufferBeginInfo.pNext(beginInfo, MemorySegment.NULL);
                VkCommandBufferBeginInfo.flags(beginInfo, 1 /* VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT */);
                VkCommandBufferBeginInfo.pInheritanceInfo(beginInfo, MemorySegment.NULL);

                VulkanFastCmd.beginCommandBuffer(cmdAddr, beginInfo.address());
                recorder.accept(transferCommandBuffer);
                VulkanFastCmd.endCommandBuffer(cmdAddr);

                MemorySegment submitInfo = VkSubmitInfo.allocate(arena);
                VkSubmitInfo.sType(submitInfo, Vulkan.VK_STRUCTURE_TYPE_SUBMIT_INFO());
                VkSubmitInfo.pNext(submitInfo, MemorySegment.NULL);
                VkSubmitInfo.commandBufferCount(submitInfo, 1);

                MemorySegment pCmd = arena.allocate(Vulkan.C_POINTER);
                pCmd.set(ValueLayout.JAVA_LONG, 0, cmdAddr);
                VkSubmitInfo.pCommandBuffers(submitInfo, pCmd);

                boolean retired = VulkanContext.getInstance().submitAndWaitFence(graphicsQueue, submitInfo, transferFence, arena);
                if (!retired && !VulkanContext.getInstance().isDeviceLost()) {
                    transferCmdInFlight = true;
                    LOGGER.warn("[VulkanTextureManager] Transfer fence still in-flight after wait; guarding command buffer from premature reset.");
                } else {
                    transferCmdInFlight = false;
                }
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

        VulkanFastCmd.cmdPipelineBarrier(cmd.address(), srcStage, dstStage, 0, 0, 0L, 0, 0L, 1, barrier.address());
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
            offscreenTexFormats.clear();

            if (defaultWhiteTexture != null) {
                destroyTextureEntry(defaultWhiteTexture);
                defaultWhiteTexture = null;
            }

            destroyStagingBuffer();

            if (!defaultSampler.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySampler(device, defaultSampler, vkAlloc);
                defaultSampler = MemorySegment.NULL;
            }
            if (!depthNearestSampler.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySampler(device, depthNearestSampler, vkAlloc);
                depthNearestSampler = MemorySegment.NULL;
            }
            if (!descriptorPool.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyDescriptorPool(device, descriptorPool, vkAlloc);
                descriptorPool = MemorySegment.NULL;
            }
            rtCompositeDescriptorSet = MemorySegment.NULL;
            moonCustomDescriptorSet = MemorySegment.NULL;
            java.util.Arrays.fill(skiaGaneshDescriptorSets, MemorySegment.NULL);
            ktx2SliceDescriptorSets.clear();
            if (!descriptorSetLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyDescriptorSetLayout(device, descriptorSetLayout, vkAlloc);
                descriptorSetLayout = MemorySegment.NULL;
            }
            if (!transferFence.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyFence(device, transferFence, vkAlloc);
                transferFence = MemorySegment.NULL;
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
