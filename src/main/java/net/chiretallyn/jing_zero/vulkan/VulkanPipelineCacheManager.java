package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;
import net.chiretallyn.vulkan.VkPipelineCacheCreateInfo;
import net.chiretallyn.vulkan.Vulkan;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Manages a persistent on-disk VkPipelineCache across graphics, compute, and RT pipelines.
 * Eliminates cold-start PSO/shader compilation hitches across game launches.
 */
public final class VulkanPipelineCacheManager {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-PipelineCache");
    private static final VulkanPipelineCacheManager INSTANCE = new VulkanPipelineCacheManager();
    private static final String CACHE_FILE_NAME = "jingzero_vk_pipeline.cache";
    private static final long MAX_CACHE_FILE_BYTES = 64L * 1024L * 1024L;

    private MemorySegment pipelineCache = MemorySegment.NULL;
    private MemorySegment ownerDevice = MemorySegment.NULL;
    private boolean dirty = false;

    private VulkanPipelineCacheManager() {
    }

    public static VulkanPipelineCacheManager getInstance() {
        return INSTANCE;
    }

    private static byte[] loadExistingCacheBytes(Path cachePath) {
        try {
            if (!Files.isRegularFile(cachePath)) {
                return null;
            }
            long size = Files.size(cachePath);
            if (size < 16 || size > MAX_CACHE_FILE_BYTES) {
                return null;
            }
            return Files.readAllBytes(cachePath);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Path resolveCachePath() {
        try {
            return net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get().resolve(CACHE_FILE_NAME);
        } catch (Throwable ignored) {
            return Path.of("config", CACHE_FILE_NAME);
        }
    }

    public synchronized MemorySegment getOrCreateCache(MemorySegment device) {
        if (device == null || device.equals(MemorySegment.NULL)) {
            return MemorySegment.NULL;
        }
        if (!pipelineCache.equals(MemorySegment.NULL) && ownerDevice.equals(device)) {
            return pipelineCache;
        }
        if (!pipelineCache.equals(MemorySegment.NULL) && !ownerDevice.equals(MemorySegment.NULL)) {
            saveAndDestroy(ownerDevice);
        }

        Path cachePath = resolveCachePath();
        byte[] initialBytes = loadExistingCacheBytes(cachePath);
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment info = VkPipelineCacheCreateInfo.allocate(arena);
            info.fill((byte) 0);
            VkPipelineCacheCreateInfo.sType(info, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO());
            VkPipelineCacheCreateInfo.pNext(info, MemorySegment.NULL);
            VkPipelineCacheCreateInfo.flags(info, 0);

            if (initialBytes != null && initialBytes.length > 0) {
                MemorySegment blob = arena.allocate(initialBytes.length);
                MemorySegment.copy(initialBytes, 0, blob, ValueLayout.JAVA_BYTE, 0, initialBytes.length);
                VkPipelineCacheCreateInfo.initialDataSize(info, initialBytes.length);
                VkPipelineCacheCreateInfo.pInitialData(info, blob);
            } else {
                VkPipelineCacheCreateInfo.initialDataSize(info, 0L);
                VkPipelineCacheCreateInfo.pInitialData(info, MemorySegment.NULL);
            }

            MemorySegment pCache = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreatePipelineCache(device, info, vkAlloc, pCache);
            if (res != Vulkan.VK_SUCCESS() && initialBytes != null) {
                LOGGER.warn("[PipelineCache] Existing cache rejected by driver (err={}), recreating empty cache.", res);
                VkPipelineCacheCreateInfo.initialDataSize(info, 0L);
                VkPipelineCacheCreateInfo.pInitialData(info, MemorySegment.NULL);
                res = Vulkan.vkCreatePipelineCache(device, info, vkAlloc, pCache);
            }
            if (res != Vulkan.VK_SUCCESS()) {
                LOGGER.warn("[PipelineCache] vkCreatePipelineCache failed ({}); proceeding without disk cache.", res);
                return MemorySegment.NULL;
            }

            this.pipelineCache = MemorySegment.ofAddress(pCache.get(ValueLayout.JAVA_LONG, 0));
            this.ownerDevice = device;
            this.dirty = true;
            LOGGER.info("[PipelineCache] Ready ({}, seeded {} bytes).",
                    cachePath, initialBytes != null ? initialBytes.length : 0);
            return this.pipelineCache;
        } catch (Throwable t) {
            LOGGER.warn("[PipelineCache] Failed to initialize VkPipelineCache: {}", t.getMessage());
            return MemorySegment.NULL;
        }
    }

    public synchronized void markDirty() {
        this.dirty = true;
    }

    public synchronized void saveToDisk() {
        if (pipelineCache.equals(MemorySegment.NULL) || ownerDevice.equals(MemorySegment.NULL) || !dirty) {
            return;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment pSize = arena.allocate(ValueLayout.JAVA_LONG);
            int res = Vulkan.vkGetPipelineCacheData(ownerDevice, pipelineCache, pSize, MemorySegment.NULL);
            if (res != Vulkan.VK_SUCCESS()) {
                return;
            }
            long dataSize = pSize.get(ValueLayout.JAVA_LONG, 0);
            if (dataSize <= 0 || dataSize > MAX_CACHE_FILE_BYTES) {
                return;
            }
            MemorySegment dataBuf = arena.allocate(dataSize);
            res = Vulkan.vkGetPipelineCacheData(ownerDevice, pipelineCache, pSize, dataBuf);
            long writtenSize = pSize.get(ValueLayout.JAVA_LONG, 0);
            if ((res != Vulkan.VK_SUCCESS() && res != 5 /* VK_INCOMPLETE */) || writtenSize <= 0) {
                return;
            }
            byte[] bytes = new byte[(int) Math.min(writtenSize, dataSize)];
            MemorySegment.copy(dataBuf, ValueLayout.JAVA_BYTE, 0, bytes, 0, bytes.length);

            Path cachePath = resolveCachePath();
            if (cachePath.getParent() != null) {
                Files.createDirectories(cachePath.getParent());
            }
            Path tmp = cachePath.resolveSibling(CACHE_FILE_NAME + ".tmp");
            Files.write(tmp, bytes);
            Files.move(tmp, cachePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            this.dirty = false;
            LOGGER.info("[PipelineCache] Saved {} bytes to {}.", bytes.length, cachePath);
        } catch (Throwable t) {
            LOGGER.warn("[PipelineCache] Failed saving cache to disk: {}", t.getMessage());
        }
    }

    public synchronized void saveAndDestroy(MemorySegment device) {
        if (pipelineCache.equals(MemorySegment.NULL)) {
            return;
        }
        MemorySegment targetDevice = (device != null && !device.equals(MemorySegment.NULL)) ? device : ownerDevice;
        if (targetDevice != null && !targetDevice.equals(MemorySegment.NULL)) {
            saveToDisk();
            Vulkan.vkDestroyPipelineCache(targetDevice, pipelineCache, TbbVulkanCallbacks.callbacksSegment());
        }
        pipelineCache = MemorySegment.NULL;
        ownerDevice = MemorySegment.NULL;
        dirty = false;
    }
}
