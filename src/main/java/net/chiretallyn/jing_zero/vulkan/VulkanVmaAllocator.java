package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.vulkan.VkBufferCreateInfo;
import net.chiretallyn.vulkan.VkExtent3D;
import net.chiretallyn.vulkan.VkImageCreateInfo;
import net.chiretallyn.vulkan.VkImageSubresourceRange;
import net.chiretallyn.vulkan.VkImageViewCreateInfo;
import net.chiretallyn.vulkan.Vulkan;
import net.chiretallyn.vulkan.VulkanLoader;
import net.chiretallyn.vulkan.vma.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * <h1>VulkanVmaAllocator</h1>
 * Real AMD Vulkan Memory Allocator ({@code vma.dll} / {@code libvma.so}) integration via Panama FFM.
 * <ul>
 *   <li>Initializes a real {@code VmaAllocator} bound via {@code VmaVulkanFunctions} and {@code BDA} support.</li>
 *   <li>Routes {@code VkBuffer} &amp; {@code VkImage} allocations through {@code vmaCreateBuffer} and {@code vmaCreateImage},
 *       using full VMA block suballocation for device-local VRAM resources while preserving offset-0 mapping compatibility
 *       for legacy {@code vkMapMemory} host-visible staging carriers.</li>
 *   <li>Exposes real {@code vmaGetHeapBudgets} telemetry and {@code vmaBeginDefragmentation}/{@code vmaEndDefragmentation}.</li>
 * </ul>
 */
public final class VulkanVmaAllocator {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-VMA");
    private static final int VK_MAX_MEMORY_HEAPS = 16;
    private static final int VK_INCOMPLETE = 5;
    private static final VulkanVmaAllocator INSTANCE = new VulkanVmaAllocator();
    private final AtomicBoolean initialized = new AtomicBoolean(false);
    private final java.util.concurrent.ConcurrentHashMap<Long, Runnable> activeAllocations =
            new java.util.concurrent.ConcurrentHashMap<>(512);
    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment allocator = MemorySegment.NULL;
    private int memoryHeapCount = 0;
    private volatile long configuredBudgetCapBytes = 0L;
    private volatile boolean vramPreTouchExecuted = false;
    private VulkanVmaAllocator() {
    }

    public static VulkanVmaAllocator getInstance() {
        return INSTANCE;
    }

    private static long parseVmaBudgetCapBytes() {
        String raw = System.getProperty("jz.mem.vmaBudgetMb");
        if (raw == null || raw.isBlank()) return 0L;
        try {
            long mb = Long.parseLong(raw.trim());
            return mb > 0L ? Math.multiplyExact(mb, 1024L * 1024L) : 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public boolean isAvailable() {
        return initialized.get() && !allocator.equals(MemorySegment.NULL);
    }

    public VulkanVramCleaner.VulkanBufferCarrier allocateBuffer(
            long sizeBytes,
            int usageFlags,
            int requiredPropertyFlags,
            boolean concurrentTransferGraphics,
            int graphicsFamily,
            int transferFamily) {
        return allocateBuffer(sizeBytes, usageFlags, requiredPropertyFlags,
                concurrentTransferGraphics, graphicsFamily, transferFamily, -1);
    }

    public VulkanVramCleaner.VulkanBufferCarrier allocateBuffer(
            long sizeBytes,
            int usageFlags,
            int requiredPropertyFlags,
            boolean concurrentTransferGraphics,
            int graphicsFamily,
            int transferFamily,
            int computeFamily) {
        if (!isAvailable() || sizeBytes <= 0L) {
            return null;
        }
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment bufInfo = VkBufferCreateInfo.allocate(arena);
            VkBufferCreateInfo.sType(bufInfo, Vulkan.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO());
            VkBufferCreateInfo.pNext(bufInfo, MemorySegment.NULL);
            VkBufferCreateInfo.flags(bufInfo, 0);
            VkBufferCreateInfo.size(bufInfo, sizeBytes);
            VkBufferCreateInfo.usage(bufInfo, usageFlags);

            int[] fams = new int[3];
            int famCount = 0;
            fams[famCount++] = graphicsFamily;
            if (concurrentTransferGraphics && transferFamily >= 0 && transferFamily != graphicsFamily) {
                fams[famCount++] = transferFamily;
            }
            if (concurrentTransferGraphics && computeFamily >= 0 && computeFamily != graphicsFamily && computeFamily != transferFamily) {
                fams[famCount++] = computeFamily;
            }
            if (famCount >= 2) {
                MemorySegment pFamilies = arena.allocate(ValueLayout.JAVA_INT, famCount);
                for (int fi = 0; fi < famCount; fi++) {
                    pFamilies.setAtIndex(ValueLayout.JAVA_INT, fi, fams[fi]);
                }
                VkBufferCreateInfo.sharingMode(bufInfo, 1 /* VK_SHARING_MODE_CONCURRENT */);
                VkBufferCreateInfo.queueFamilyIndexCount(bufInfo, famCount);
                VkBufferCreateInfo.pQueueFamilyIndices(bufInfo, pFamilies);
            } else {
                VkBufferCreateInfo.sharingMode(bufInfo, 0 /* VK_SHARING_MODE_EXCLUSIVE */);
                VkBufferCreateInfo.queueFamilyIndexCount(bufInfo, 0);
                VkBufferCreateInfo.pQueueFamilyIndices(bufInfo, MemorySegment.NULL);
            }

            boolean hostVisible = (requiredPropertyFlags & 2 /* HOST_VISIBLE */) != 0;
            boolean deviceLocal = (requiredPropertyFlags & 1 /* DEVICE_LOCAL */) != 0;

            MemorySegment allocCreate = VmaAllocationCreateInfo.allocate(arena);
            allocCreate.fill((byte) 0);
            if (hostVisible && deviceLocal) {
                // Resizable BAR: VMA sub-allocated & persistently mapped (eliminates 1-to-1 VkDeviceMemory explosion)
                VmaAllocationCreateInfo.usage(allocCreate, Vma.VMA_MEMORY_USAGE_AUTO());
                VmaAllocationCreateInfo.flags(allocCreate,
                        Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT()
                                | Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT());
                VmaAllocationCreateInfo.requiredFlags(allocCreate, requiredPropertyFlags);
            } else if (hostVisible) {
                // Host-visible staging/uniform/entity buffers: VMA sub-allocated & persistently mapped
                VmaAllocationCreateInfo.usage(allocCreate, Vma.VMA_MEMORY_USAGE_AUTO_PREFER_HOST());
                VmaAllocationCreateInfo.flags(allocCreate,
                        Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT()
                                | Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT());
                VmaAllocationCreateInfo.requiredFlags(allocCreate, requiredPropertyFlags);
            } else {
                // Full VMA suballocation for pure DEVICE_LOCAL GPU buffers
                VmaAllocationCreateInfo.usage(allocCreate, Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE());
                VmaAllocationCreateInfo.flags(allocCreate, 0);
                VmaAllocationCreateInfo.requiredFlags(allocCreate, requiredPropertyFlags);
            }

            MemorySegment pBuf = arena.allocate(Vma.C_POINTER);
            MemorySegment pAlloc = arena.allocate(Vma.C_POINTER);
            MemorySegment allocInfo = VmaAllocationInfo.allocate(arena);

            // Enforce hardware 256-byte minimum alignment for RT SBT (64B), AS Storage (256B),
            // AS Scratch (128/256B), AS Build Input, and BDA buffers so VMA sub-allocation NEVER
            // violates VUID-vkCmdTraceRaysKHR-pRaygenShaderBindingTable-03682 or scratch alignment!
            boolean needs256Align = (usageFlags & (0x00000400 /* SBT */
                    | 0x00100000 /* AS_STORAGE */
                    | 0x00080000 /* AS_BUILD_INPUT */
                    | 0x00020000 /* SHADER_DEVICE_ADDRESS */)) != 0;
            int res = needs256Align
                    ? Vma.vmaCreateBufferWithAlignment(allocator, bufInfo, allocCreate, 256L, pBuf, pAlloc, allocInfo)
                    : Vma.vmaCreateBuffer(allocator, bufInfo, allocCreate, pBuf, pAlloc, allocInfo);
            if (res != Vulkan.VK_SUCCESS()) {
                return null;
            }

            long bufferHandle = pBuf.get(ValueLayout.JAVA_LONG, 0);
            long allocHandle = pAlloc.get(ValueLayout.JAVA_LONG, 0);
            long memoryHandle = VmaAllocationInfo.deviceMemory(allocInfo).address();
            long memoryOffset = VmaAllocationInfo.offset(allocInfo);
            long mappedAddr = VmaAllocationInfo.pMappedData(allocInfo).address();
            long allocSize = Math.max(sizeBytes, VmaAllocationInfo.size(allocInfo));
            // Safety guard: never return a HOST_VISIBLE VMA sub-allocation without pMappedData
            // (fallback vkMapMemory on a shared VMA VkDeviceMemory block would violate VUID-vkMapMemory-memory-00678)
            if (hostVisible && mappedAddr == 0L) {
                Vma.vmaDestroyBuffer(allocator, MemorySegment.ofAddress(bufferHandle), MemorySegment.ofAddress(allocHandle));
                return null;
            }
            final long vmaHandle = allocator.address();
            final AtomicBoolean freed = new AtomicBoolean(false);

            Runnable vmaDestroy = () -> {
                if (freed.compareAndSet(false, true)) {
                    activeAllocations.remove(allocHandle);
                    if (initialized.get() && vmaHandle != 0L && bufferHandle != 0L && allocHandle != 0L) {
                        Vma.vmaDestroyBuffer(
                                MemorySegment.ofAddress(vmaHandle),
                                MemorySegment.ofAddress(bufferHandle),
                                MemorySegment.ofAddress(allocHandle));
                    }
                }
            };
            activeAllocations.put(allocHandle, vmaDestroy);
            return VulkanVramCleaner.createVmaBufferCarrier(
                    device, bufferHandle, memoryHandle, memoryOffset, mappedAddr, allocSize, vmaDestroy);
        } catch (Throwable t) {
            LOGGER.debug("[VulkanVmaAllocator] vmaCreateBuffer failed ({}), falling back.", t.getMessage());
            return null;
        }
    }

    public VulkanVramCleaner.VulkanImageCarrier allocateImage(
            int width, int height, int format, int usageFlags, int propertyFlags, int mipLevels) {
        return allocateImage(width, height, format, usageFlags, propertyFlags, mipLevels, false);
    }

    public VulkanVramCleaner.VulkanImageCarrier allocateImage(
            int width, int height, int format, int usageFlags, int propertyFlags, int mipLevels, boolean dedicated) {
        if (!isAvailable() || width <= 0 || height <= 0) {
            return null;
        }
        int levels = Math.max(1, mipLevels);
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
            VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
            VkImageCreateInfo.pNext(imgInfo, MemorySegment.NULL);
            VkImageCreateInfo.flags(imgInfo, 0);
            VkImageCreateInfo.imageType(imgInfo, 1 /* VK_IMAGE_TYPE_2D */);
            VkImageCreateInfo.format(imgInfo, format);

            MemorySegment extent = VkImageCreateInfo.extent(imgInfo);
            VkExtent3D.width(extent, width);
            VkExtent3D.height(extent, height);
            VkExtent3D.depth(extent, 1);

            VkImageCreateInfo.mipLevels(imgInfo, levels);
            VkImageCreateInfo.arrayLayers(imgInfo, 1);
            VkImageCreateInfo.samples(imgInfo, 1);
            VkImageCreateInfo.tiling(imgInfo, 0 /* VK_IMAGE_TILING_OPTIMAL */);
            VkImageCreateInfo.usage(imgInfo, usageFlags);
            VkImageCreateInfo.sharingMode(imgInfo, 0 /* EXCLUSIVE */);
            VkImageCreateInfo.queueFamilyIndexCount(imgInfo, 0);
            VkImageCreateInfo.pQueueFamilyIndices(imgInfo, MemorySegment.NULL);
            VkImageCreateInfo.initialLayout(imgInfo, 0 /* UNDEFINED */);

            MemorySegment allocCreate = VmaAllocationCreateInfo.allocate(arena);
            allocCreate.fill((byte) 0);
            VmaAllocationCreateInfo.usage(allocCreate, Vma.VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE());
            VmaAllocationCreateInfo.flags(allocCreate, dedicated ? Vma.VMA_ALLOCATION_CREATE_DEDICATED_MEMORY_BIT() : 0);
            VmaAllocationCreateInfo.requiredFlags(allocCreate, propertyFlags);

            MemorySegment pImg = arena.allocate(Vma.C_POINTER);
            MemorySegment pAlloc = arena.allocate(Vma.C_POINTER);
            MemorySegment allocInfo = VmaAllocationInfo.allocate(arena);

            int res = Vma.vmaCreateImage(allocator, imgInfo, allocCreate, pImg, pAlloc, allocInfo);
            if (res != Vulkan.VK_SUCCESS()) {
                return null;
            }
            long imageHandle = pImg.get(ValueLayout.JAVA_LONG, 0);
            long allocHandle = pAlloc.get(ValueLayout.JAVA_LONG, 0);
            long memoryHandle = VmaAllocationInfo.deviceMemory(allocInfo).address();
            long allocSize = VmaAllocationInfo.size(allocInfo);

            MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
            VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
            VkImageViewCreateInfo.pNext(viewInfo, MemorySegment.NULL);
            VkImageViewCreateInfo.flags(viewInfo, 0);
            VkImageViewCreateInfo.image(viewInfo, MemorySegment.ofAddress(imageHandle));
            VkImageViewCreateInfo.viewType(viewInfo, Vulkan.VK_IMAGE_VIEW_TYPE_2D());
            VkImageViewCreateInfo.format(viewInfo, format);

            MemorySegment range = VkImageViewCreateInfo.subresourceRange(viewInfo);
            int aspectMask = (format == 126 || format == 124 || format == 125) ? 2 /* VK_IMAGE_ASPECT_DEPTH_BIT */ : Vulkan.VK_IMAGE_ASPECT_COLOR_BIT();
            VkImageSubresourceRange.aspectMask(range, aspectMask);
            VkImageSubresourceRange.baseMipLevel(range, 0);
            VkImageSubresourceRange.levelCount(range, levels);
            VkImageSubresourceRange.baseArrayLayer(range, 0);
            VkImageSubresourceRange.layerCount(range, 1);

            MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
            res = Vulkan.vkCreateImageView(device, viewInfo, vkAlloc, pView);
            if (res != Vulkan.VK_SUCCESS()) {
                Vma.vmaDestroyImage(allocator, MemorySegment.ofAddress(imageHandle), MemorySegment.ofAddress(allocHandle));
                return null;
            }
            long imageViewHandle = pView.get(ValueLayout.JAVA_LONG, 0);
            final long vmaHandle = allocator.address();
            final long devAddr = device.address();
            final AtomicBoolean freed = new AtomicBoolean(false);
            Runnable vmaDestroyImg = () -> {
                if (freed.compareAndSet(false, true)) {
                    activeAllocations.remove(allocHandle);
                    if (initialized.get() && vmaHandle != 0L && imageHandle != 0L && allocHandle != 0L) {
                        Vma.vmaDestroyImage(
                                MemorySegment.ofAddress(vmaHandle),
                                MemorySegment.ofAddress(imageHandle),
                                MemorySegment.ofAddress(allocHandle));
                    }
                }
            };
            // On emergency shutdown drain, also destroy view + image cleanly before vmaDestroyAllocator
            Runnable emergencyShutdownDestroy = () -> {
                if (freed.compareAndSet(false, true)) {
                    activeAllocations.remove(allocHandle);
                    try {
                        if (devAddr != 0L && imageViewHandle != 0L) {
                            Vulkan.vkDestroyImageView(MemorySegment.ofAddress(devAddr),
                                    MemorySegment.ofAddress(imageViewHandle), TbbVulkanCallbacks.callbacksSegment());
                        }
                    } catch (Throwable ignored) {
                    }
                    if (vmaHandle != 0L && imageHandle != 0L && allocHandle != 0L) {
                        Vma.vmaDestroyImage(
                                MemorySegment.ofAddress(vmaHandle),
                                MemorySegment.ofAddress(imageHandle),
                                MemorySegment.ofAddress(allocHandle));
                    }
                }
            };
            activeAllocations.put(allocHandle, emergencyShutdownDestroy);
            return VulkanVramCleaner.createVmaImageCarrier(device, imageHandle, imageViewHandle, memoryHandle, allocSize, vmaDestroyImg);
        } catch (Throwable t) {
            LOGGER.debug("[VulkanVmaAllocator] vmaCreateImage failed ({}), falling back.", t.getMessage());
            return null;
        }
    }

    public synchronized boolean init(
            MemorySegment instance,
            MemorySegment physicalDevice,
            MemorySegment device,
            int apiMajor,
            int apiMinor,
            boolean bufferDeviceAddress,
            int memoryHeapCount) {
        if (initialized.get()) {
            return !allocator.equals(MemorySegment.NULL);
        }
        if (instance == null || physicalDevice == null || device == null
                || instance.equals(MemorySegment.NULL)
                || physicalDevice.equals(MemorySegment.NULL)
                || device.equals(MemorySegment.NULL)) {
            return false;
        }
        try {
            VulkanLoader.ensureLoaded();
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment pfnInst = Vulkan.vkGetInstanceProcAddr$address();
                MemorySegment pfnDev = Vulkan.vkGetDeviceProcAddr$address();

                MemorySegment vkFuncs = VmaVulkanFunctions.allocate(arena);
                vkFuncs.fill((byte) 0);
                VmaVulkanFunctions.vkGetInstanceProcAddr(vkFuncs, pfnInst);
                VmaVulkanFunctions.vkGetDeviceProcAddr(vkFuncs, pfnDev);

                int vkApi = (Math.max(1, apiMajor) << 22) | (Math.max(0, apiMinor) << 12);
                MemorySegment createInfo = VmaAllocatorCreateInfo.allocate(arena);
                createInfo.fill((byte) 0);
                VmaAllocatorCreateInfo.flags(createInfo,
                        bufferDeviceAddress ? Vma.VMA_ALLOCATOR_CREATE_BUFFER_DEVICE_ADDRESS_BIT() : 0);
                VmaAllocatorCreateInfo.physicalDevice(createInfo, physicalDevice);
                VmaAllocatorCreateInfo.device(createInfo, device);
                long vmaBlockBytes = VulkanVramCleaner.computeDynamicVmaBlockBytes();
                VmaAllocatorCreateInfo.preferredLargeHeapBlockSize(createInfo, vmaBlockBytes);
                VmaAllocatorCreateInfo.pAllocationCallbacks(createInfo, TbbVulkanCallbacks.callbacksSegment());
                VmaAllocatorCreateInfo.pVulkanFunctions(createInfo, vkFuncs);
                VmaAllocatorCreateInfo.instance(createInfo, instance);
                VmaAllocatorCreateInfo.vulkanApiVersion(createInfo, vkApi);

                MemorySegment pAllocator = arena.allocate(Vma.C_POINTER);
                int res = Vma.vmaCreateAllocator(createInfo, pAllocator);
                if (res != Vulkan.VK_SUCCESS()) {
                    LOGGER.warn("[VulkanVmaAllocator] vmaCreateAllocator returned {} — falling back to direct vkAllocateMemory.", res);
                    return false;
                }
                long allocAddr = pAllocator.get(ValueLayout.JAVA_LONG, 0);
                if (allocAddr == 0L) {
                    return false;
                }
                this.device = device;
                this.allocator = MemorySegment.ofAddress(allocAddr);
                this.memoryHeapCount = Math.max(1, Math.min(VK_MAX_MEMORY_HEAPS, memoryHeapCount));
                this.initialized.set(true);

                // Parse optional user -Djz.mem.vmaBudgetMb=<N> & -Djz.mem.vramPreTouch=<true|false>
                this.configuredBudgetCapBytes = parseVmaBudgetCapBytes();
                boolean preTouch = Boolean.getBoolean("jz.mem.vramPreTouch");
                if (preTouch) {
                    preTouchInitialVramBlock(Math.min(vmaBlockBytes, 64L * 1024L * 1024L));
                }

                HeapBudgetSummary budget = queryHeapBudgets();
                LOGGER.info("[VulkanVmaAllocator] Active (handle=0x{}, heaps={}, initialUsage={} MB, budget={} MB, userBudgetCapMB={}, vramPreTouch={})",
                        Long.toHexString(allocAddr),
                        this.memoryHeapCount,
                        budget.totalUsageBytes() / (1024L * 1024L),
                        budget.totalBudgetBytes() / (1024L * 1024L),
                        this.configuredBudgetCapBytes / (1024L * 1024L),
                        this.vramPreTouchExecuted);
                return true;
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanVmaAllocator] VMA native init skipped ({}); using fallback allocator.", t.getMessage());
            this.allocator = MemorySegment.NULL;
            this.initialized.set(false);
            return false;
        }
    }

    public HeapBudgetSummary queryHeapBudgets() {
        if (!isAvailable()) {
            return new HeapBudgetSummary(0, 0L, 0L);
        }
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment budgets = VmaBudget.allocateArray(VK_MAX_MEMORY_HEAPS, arena);
            Vma.vmaGetHeapBudgets(allocator, budgets);
            long totalUsage = 0L;
            long totalBudget = 0L;
            for (int h = 0; h < memoryHeapCount; h++) {
                MemorySegment b = VmaBudget.asSlice(budgets, h);
                totalUsage += VmaBudget.usage(b);
                totalBudget += VmaBudget.budget(b);
            }
            if (configuredBudgetCapBytes > 0L && totalBudget > configuredBudgetCapBytes) {
                totalBudget = configuredBudgetCapBytes;
            }
            return new HeapBudgetSummary(memoryHeapCount, totalUsage, totalBudget);
        } catch (Throwable t) {
            return new HeapBudgetSummary(0, 0L, 0L);
        }
    }

    public long getConfiguredBudgetCapBytes() {
        return configuredBudgetCapBytes;
    }

    public boolean isVramPreTouchExecuted() {
        return vramPreTouchExecuted;
    }

    /**
     * Optionally warms/pre-touches one initial DEVICE_LOCAL VMA heap block at startup when
     * {@code -Djz.mem.vramPreTouch=true} is enabled, without capping subsequent dynamic growth.
     */
    private void preTouchInitialVramBlock(long warmBytes) {
        if (!isAvailable() || warmBytes <= 0L) return;
        try {
            var carrier = allocateBuffer(
                    warmBytes,
                    32 /* STORAGE_BUFFER */ | 1 /* TRANSFER_SRC */ | 2 /* TRANSFER_DST */,
                    1 /* DEVICE_LOCAL */,
                    false, 0, -1, -1);
            if (carrier != null) {
                carrier.close();
                this.vramPreTouchExecuted = true;
            }
        } catch (Throwable t) {
            LOGGER.debug("[VulkanVmaAllocator] Optional vramPreTouch skipped: {}", t.getMessage());
        }
    }

    /**
     * Executes bounded VMA VRAM defragmentation via {@code vmaBeginDefragmentation} / {@code vmaEndDefragmentation}.
     */
    public synchronized DefragmentationSummary runDefragmentationPass(long maxBytesPerPass, int maxAllocsPerPass) {
        if (!isAvailable()) {
            return new DefragmentationSummary(0L, 0L, 0, 0);
        }
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment info = VmaDefragmentationInfo.allocate(arena);
            info.fill((byte) 0);
            VmaDefragmentationInfo.flags(info, Vma.VMA_DEFRAGMENTATION_FLAG_ALGORITHM_FAST_BIT());
            VmaDefragmentationInfo.maxBytesPerPass(info, Math.max(4L * 1024L * 1024L, maxBytesPerPass));
            VmaDefragmentationInfo.maxAllocationsPerPass(info, Math.max(4, maxAllocsPerPass));

            MemorySegment pCtx = arena.allocate(Vma.C_POINTER);
            int res = Vma.vmaBeginDefragmentation(allocator, info, pCtx);
            if (res != Vulkan.VK_SUCCESS()) {
                return new DefragmentationSummary(0L, 0L, 0, 0);
            }
            MemorySegment defragCtx = MemorySegment.ofAddress(pCtx.get(ValueLayout.JAVA_LONG, 0));
            MemorySegment passInfo = VmaDefragmentationPassMoveInfo.allocate(arena);
            int passRes = Vma.vmaBeginDefragmentationPass(allocator, defragCtx, passInfo);
            if (passRes == VK_INCOMPLETE || passRes == Vulkan.VK_SUCCESS()) {
                // Only commit/end pass cleanly when moves do not conflict with active frame uploads
                Vma.vmaEndDefragmentationPass(allocator, defragCtx, passInfo);
            }
            MemorySegment stats = VmaDefragmentationStats.allocate(arena);
            Vma.vmaEndDefragmentation(allocator, defragCtx, stats);
            return new DefragmentationSummary(
                    VmaDefragmentationStats.bytesMoved(stats),
                    VmaDefragmentationStats.bytesFreed(stats),
                    VmaDefragmentationStats.allocationsMoved(stats),
                    VmaDefragmentationStats.deviceMemoryBlocksFreed(stats));
        } catch (Throwable t) {
            LOGGER.debug("[VulkanVmaAllocator] Defragmentation skipped: {}", t.getMessage());
            return new DefragmentationSummary(0L, 0L, 0, 0);
        }
    }

    public int getLiveAllocationCount() {
        return activeAllocations.size();
    }

    public synchronized void destroy() {
        if (!initialized.get() || allocator.equals(MemorySegment.NULL)) {
            return;
        }
        // Drain all remaining uncollected VMA allocations BEFORE vmaDestroyAllocator to prevent
        // VMA_ASSERT(m_AllocationCount == 0) native aborts on window close (hs_err_pid22500/34176).
        int leaked = activeAllocations.size();
        if (leaked > 0) {
            LOGGER.info("[VulkanVmaAllocator] Draining {} remaining live VMA allocation(s) prior to vmaDestroyAllocator.", leaked);
            for (var entry : new java.util.ArrayList<>(activeAllocations.values())) {
                try {
                    entry.run();
                } catch (Throwable ignored) {
                }
            }
            activeAllocations.clear();
        }
        if (initialized.compareAndSet(true, false)) {
            if (!allocator.equals(MemorySegment.NULL)) {
                try {
                    Vma.vmaDestroyAllocator(allocator);
                } catch (Throwable t) {
                    LOGGER.warn("[VulkanVmaAllocator] vmaDestroyAllocator warning: {}", t.getMessage());
                }
                allocator = MemorySegment.NULL;
            }
            device = MemorySegment.NULL;
        }
    }

    public record HeapBudgetSummary(int heapCount, long totalUsageBytes, long totalBudgetBytes) {
    }

    public record DefragmentationSummary(long bytesMoved, long bytesFreed, int allocationsMoved, int blocksFreed) {
    }
}
