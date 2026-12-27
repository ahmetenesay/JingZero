package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.vulkan.VkBufferCreateInfo;
import net.chiretallyn.vulkan.VkMemoryAllocateFlagsInfo;
import net.chiretallyn.vulkan.VkMemoryAllocateInfo;
import net.chiretallyn.vulkan.VkMemoryRequirements;
import net.chiretallyn.vulkan.Vulkan;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure Panama FFM 64 MB Vulkan {@code VkDeviceMemory} Slab Sub-Allocator.
 * <p>
 * Eliminates thousands of individual {@code vkAllocateMemory} syscalls from chunk/entity
 * {@link net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS} builds without requiring an external
 * native VMA binary, preventing driver {@code maxMemoryAllocationCount} exhaustion (4096 limit).
 */
public final class VulkanSlabAllocator {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-SlabAlloc");
    private static final VulkanSlabAllocator INSTANCE = new VulkanSlabAllocator();

    public static final long DEFAULT_SLAB_BYTES = 64L * 1024L * 1024L;

    public static VulkanSlabAllocator getInstance() {
        return INSTANCE;
    }

    private record SlabKey(int memoryTypeIndex, boolean deviceAddress) {}

    private static final class FreeSpan {
        long offset;
        long size;

        FreeSpan(long offset, long size) {
            this.offset = offset;
            this.size = size;
        }
    }

    private static final class MemorySlab {
        final SlabKey key;
        final MemorySegment device;
        final long memoryHandle;
        final long totalSize;
        final List<FreeSpan> freeSpans = new ArrayList<>();
        boolean destroyed = false;

        MemorySlab(SlabKey key, MemorySegment device, long memoryHandle, long totalSize) {
            this.key = key;
            this.device = device;
            this.memoryHandle = memoryHandle;
            this.totalSize = totalSize;
            this.freeSpans.add(new FreeSpan(0L, totalSize));
        }

        long tryAllocAligned(long reqSize, long alignment) {
            long align = Math.max(256L, alignment);
            for (int i = 0; i < freeSpans.size(); i++) {
                FreeSpan span = freeSpans.get(i);
                long alignedOffset = (span.offset + align - 1L) & ~(align - 1L);
                long pad = alignedOffset - span.offset;
                if (pad + reqSize <= span.size) {
                    long tailOffset = alignedOffset + reqSize;
                    long tailSize = (span.offset + span.size) - tailOffset;
                    if (pad > 0L && tailSize > 0L) {
                        span.size = pad;
                        freeSpans.add(i + 1, new FreeSpan(tailOffset, tailSize));
                    } else if (pad > 0L) {
                        span.size = pad;
                    } else if (tailSize > 0L) {
                        span.offset = tailOffset;
                        span.size = tailSize;
                    } else {
                        freeSpans.remove(i);
                    }
                    return alignedOffset;
                }
            }
            return -1L;
        }

        void freeRegion(long offset, long size) {
            int insertIdx = 0;
            while (insertIdx < freeSpans.size() && freeSpans.get(insertIdx).offset < offset) {
                insertIdx++;
            }
            FreeSpan inserted = new FreeSpan(offset, size);
            freeSpans.add(insertIdx, inserted);

            if (insertIdx > 0) {
                FreeSpan prev = freeSpans.get(insertIdx - 1);
                if (prev.offset + prev.size == inserted.offset) {
                    prev.size += inserted.size;
                    freeSpans.remove(insertIdx);
                    inserted = prev;
                    insertIdx--;
                }
            }
            if (insertIdx + 1 < freeSpans.size()) {
                FreeSpan next = freeSpans.get(insertIdx + 1);
                if (inserted.offset + inserted.size == next.offset) {
                    inserted.size += next.size;
                    freeSpans.remove(insertIdx + 1);
                }
            }
        }

        boolean isCompletelyFree() {
            return freeSpans.size() == 1 && freeSpans.get(0).offset == 0L && freeSpans.get(0).size == totalSize;
        }
    }

    private final Map<SlabKey, List<MemorySlab>> pools = new HashMap<>();

    private VulkanSlabAllocator() {}

    /**
     * Allocates a Vulkan buffer bound cleanly inside a shared 64 MB {@code VkDeviceMemory} slab.
     * Should be used for device-local GPU buffers that do not require simultaneous {@code vkMapMemory}.
     */
    public synchronized VulkanVramCleaner.VulkanBufferCarrier allocateDeviceBuffer(
            VulkanContext ctx,
            MemorySegment device,
            long sizeBytes,
            int usageFlags,
            int propertyFlags,
            boolean concurrentTransferGraphics) {
        if (ctx == null || ctx.isDeviceLost() || device == null || device.equals(MemorySegment.NULL) || sizeBytes <= 0L) {
            throw new IllegalArgumentException("[VulkanSlabAllocator] Invalid allocation parameters or GPU device lost.");
        }

        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
            MemorySegment bufInfo = VkBufferCreateInfo.allocate(arena);
            VkBufferCreateInfo.sType(bufInfo, Vulkan.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO());
            VkBufferCreateInfo.pNext(bufInfo, MemorySegment.NULL);
            VkBufferCreateInfo.flags(bufInfo, 0);
            VkBufferCreateInfo.size(bufInfo, sizeBytes);
            VkBufferCreateInfo.usage(bufInfo, usageFlags);

            var phys = ctx.getPhysicalDeviceInfo();
            var dma = ctx.getDmaEngine();
            int gFam = (phys != null) ? phys.graphicsQueueFamily() : 0;
            int tFam = (phys != null) ? phys.transferQueueFamily() : -1;
            int cFam = (phys != null && phys.dedicatedComputeQueue()) ? phys.computeQueueFamily() : -1;
            int[] fams = new int[3];
            int famCount = 0;
            fams[famCount++] = gFam;
            if (concurrentTransferGraphics && dma.isInitialized() && dma.isDedicatedTransferQueue()
                    && tFam >= 0 && tFam != gFam) {
                fams[famCount++] = tFam;
            }
            if (concurrentTransferGraphics && cFam >= 0 && cFam != gFam && cFam != tFam) {
                fams[famCount++] = cFam;
            }
            if (famCount >= 2) {
                MemorySegment pFamilies = arena.allocate(ValueLayout.JAVA_INT, famCount);
                for (int fi = 0; fi < famCount; fi++) {
                    pFamilies.setAtIndex(ValueLayout.JAVA_INT, fi, fams[fi]);
                }
                VkBufferCreateInfo.sharingMode(bufInfo, 1 /* CONCURRENT */);
                VkBufferCreateInfo.queueFamilyIndexCount(bufInfo, famCount);
                VkBufferCreateInfo.pQueueFamilyIndices(bufInfo, pFamilies);
            } else {
                VkBufferCreateInfo.sharingMode(bufInfo, 0 /* EXCLUSIVE */);
                VkBufferCreateInfo.queueFamilyIndexCount(bufInfo, 0);
                VkBufferCreateInfo.pQueueFamilyIndices(bufInfo, MemorySegment.NULL);
            }

            MemorySegment pBuf = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateBuffer(device, bufInfo, vkAlloc, pBuf);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("[VulkanSlabAllocator] vkCreateBuffer failed: " + res);
            }
            long bufferHandle = pBuf.get(ValueLayout.JAVA_LONG, 0);
            MemorySegment bufSeg = MemorySegment.ofAddress(bufferHandle);

            MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
            Vulkan.vkGetBufferMemoryRequirements(device, bufSeg, memReqs);
            long reqSize = VkMemoryRequirements.size(memReqs);
            long alignment = Math.max(256L, VkMemoryRequirements.alignment(memReqs));
            int typeFilter = VkMemoryRequirements.memoryTypeBits(memReqs);

            int memTypeIdx = ctx.findMemoryType(typeFilter, propertyFlags);
            if (memTypeIdx == -1) {
                Vulkan.vkDestroyBuffer(device, bufSeg, vkAlloc);
                throw new IllegalStateException("[VulkanSlabAllocator] No matching memoryTypeIndex for buffer.");
            }

            boolean needsDeviceAddr = (usageFlags & 0x00020000 /* SHADER_DEVICE_ADDRESS */) != 0;
            SlabKey key = new SlabKey(memTypeIdx, needsDeviceAddr);
            List<MemorySlab> list = pools.computeIfAbsent(key, k -> new ArrayList<>());

            MemorySlab chosenSlab = null;
            long chosenOffset = -1L;
            for (MemorySlab slab : list) {
                if (slab.destroyed) continue;
                long off = slab.tryAllocAligned(reqSize, alignment);
                if (off >= 0L) {
                    chosenSlab = slab;
                    chosenOffset = off;
                    break;
                }
            }

            if (chosenSlab == null) {
                long dynamicSlabBytes = VulkanVramCleaner.computeDynamicSlabBytes();
                long slabSize = Math.max(dynamicSlabBytes, (reqSize + alignment) & ~(alignment - 1L));
                chosenSlab = allocateNewSlab(device, key, slabSize, arena, vkAlloc);
                if (chosenSlab == null && slabSize > reqSize) {
                    // Driver tight on contiguous VRAM: fallback to exact-sized slab before failing
                    chosenSlab = allocateNewSlab(device, key, Math.max(reqSize, alignment), arena, vkAlloc);
                }
                if (chosenSlab == null) {
                    Vulkan.vkDestroyBuffer(device, bufSeg, vkAlloc);
                    throw new IllegalStateException("[VulkanSlabAllocator] Out of device memory allocating slab.");
                }
                list.add(chosenSlab);
                chosenOffset = chosenSlab.tryAllocAligned(reqSize, alignment);
                if (chosenOffset < 0L) {
                    Vulkan.vkDestroyBuffer(device, bufSeg, vkAlloc);
                    throw new IllegalStateException("[VulkanSlabAllocator] Fresh slab failed alignment allocation.");
                }
            }

            res = Vulkan.vkBindBufferMemory(device, bufSeg, MemorySegment.ofAddress(chosenSlab.memoryHandle), chosenOffset);
            if (res != Vulkan.VK_SUCCESS()) {
                chosenSlab.freeRegion(chosenOffset, reqSize);
                Vulkan.vkDestroyBuffer(device, bufSeg, vkAlloc);
                throw new IllegalStateException("[VulkanSlabAllocator] vkBindBufferMemory failed: " + res);
            }

            final MemorySlab ownerSlab = chosenSlab;
            final long boundOffset = chosenOffset;
            return VulkanVramCleaner.createSuballocatedBufferCarrier(
                    device,
                    bufferHandle,
                    ownerSlab.memoryHandle,
                    reqSize,
                    () -> releaseRegion(ownerSlab, boundOffset, reqSize)
            );
        }
    }

    private MemorySlab allocateNewSlab(
            MemorySegment device, SlabKey key, long slabSize, Arena arena, MemorySegment vkAlloc) {
        MemorySegment allocPNext = MemorySegment.NULL;
        if (key.deviceAddress()) {
            MemorySegment flagsInfo = VkMemoryAllocateFlagsInfo.allocate(arena);
            VkMemoryAllocateFlagsInfo.sType(flagsInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_FLAGS_INFO_KHR());
            VkMemoryAllocateFlagsInfo.pNext(flagsInfo, MemorySegment.NULL);
            VkMemoryAllocateFlagsInfo.flags(flagsInfo, Vulkan.VK_MEMORY_ALLOCATE_DEVICE_ADDRESS_BIT());
            VkMemoryAllocateFlagsInfo.deviceMask(flagsInfo, 0);
            allocPNext = flagsInfo;
        }

        MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
        VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
        VkMemoryAllocateInfo.pNext(allocInfo, allocPNext);
        VkMemoryAllocateInfo.allocationSize(allocInfo, slabSize);
        VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, key.memoryTypeIndex());

        MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
        int res = Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem);
        if (res != Vulkan.VK_SUCCESS()) {
            LOGGER.warn("[VulkanSlabAllocator] vkAllocateMemory failed for {} MB slab (code={}).",
                    slabSize / (1024L * 1024L), res);
            return null;
        }

        long memHandle = pMem.get(ValueLayout.JAVA_LONG, 0);
        VulkanVramCleaner.onVramAllocated(slabSize);
        LOGGER.info("[VulkanSlabAllocator] Allocated new {} MB slab (memType={}, BDA={}, totalSlabs={}).",
                slabSize / (1024L * 1024L), key.memoryTypeIndex(), key.deviceAddress(), countSlabsLocked() + 1);
        return new MemorySlab(key, device, memHandle, slabSize);
    }

    private synchronized void releaseRegion(MemorySlab slab, long offset, long size) {
        if (slab == null || slab.destroyed) return;
        slab.freeRegion(offset, size);
        // Keep slabs warm & resident in VRAM while safely inside aggressive 85% budget;
        // only release completely empty oversized slabs immediately once approaching the budget ceiling.
        if (slab.isCompletelyFree() && !VulkanVramCleaner.shouldRetainWarmVramPool()
                && slab.totalSize > VulkanVramCleaner.computeDynamicSlabBytes()) {
            freeSlabNative(slab);
            List<MemorySlab> list = pools.get(slab.key);
            if (list != null) list.remove(slab);
        }
    }

    private void freeSlabNative(MemorySlab slab) {
        if (slab.destroyed) return;
        slab.destroyed = true;
        try {
            Vulkan.vkFreeMemory(slab.device, MemorySegment.ofAddress(slab.memoryHandle), TbbVulkanCallbacks.callbacksSegment());
        } catch (Throwable ignored) {}
        VulkanVramCleaner.onVramFreed(slab.totalSize);
    }

    private int countSlabsLocked() {
        int count = 0;
        for (List<MemorySlab> l : pools.values()) count += l.size();
        return count;
    }

    public synchronized void destroyAll() {
        int freed = 0;
        for (List<MemorySlab> list : pools.values()) {
            for (MemorySlab slab : list) {
                freeSlabNative(slab);
                freed++;
            }
        }
        pools.clear();
        if (freed > 0) {
            LOGGER.info("[VulkanSlabAllocator] Released {} Vulkan device memory slab(s).", freed);
        }
    }
}
