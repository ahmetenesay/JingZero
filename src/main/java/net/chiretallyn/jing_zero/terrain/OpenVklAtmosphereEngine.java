package net.chiretallyn.jing_zero.terrain;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;
import net.chiretallyn.vkl.VKLNative;
import net.chiretallyn.vkl.VklLoader;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * <h1>OpenVklAtmosphereEngine</h1>
 * Low-frequency CPU + Intel OpenVKL 2.0 3D Atmospheric / Fog / Cloud Density Volume Engine.
 * <p>
 * Follows the JingZero Hybrid Golden Rule: runs asynchronously on a dedicated background thread
 * (zero Render Thread stalls, zero per-pixel CPU work) evaluating a camera-anchored
 * {@code 64x32x64} structured 3D volume ({@code R16_SFLOAT}, 256 KB) backed by a real
 * Intel OpenVKL structured-regular volume + sampler when {@code openvkl.dll} is available,
 * and uploads updated slices via a host-coherent staging buffer into a Vulkan 3D {@code VkImage}
 * sampled by GPU raygen volumetrics ({@code openVklVolumeSampler}, Set 0 Binding 22).
 */
public final class OpenVklAtmosphereEngine {

    public static final int VOL_X = 64;
    public static final int VOL_Y = 32;
    public static final int VOL_Z = 64;
    private static final Logger LOGGER = LogManager.getLogger("JingZero-OpenVKL");
    private static final OpenVklAtmosphereEngine INSTANCE = new OpenVklAtmosphereEngine();
    private static final int TOTAL_VOXELS = VOL_X * VOL_Y * VOL_Z; // 131,072 voxels
    private static final long STAGING_BYTES = (long) TOTAL_VOXELS * 2L; // R16_SFLOAT = 256 KB
    private final AtomicBoolean workerRunning = new AtomicBoolean(false);
    private final short[] readyHalfVoxels = new short[TOTAL_VOXELS];
    private final ExecutorService vklExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "JingZero-OpenVKL-Atmosphere");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private volatile int volumetricDeviceMode = 0; // 0=GPU only, 1=Hybrid GPU+OpenVKL, 2=CPU OpenVKL+TBB
    private volatile boolean vklNativeReady = false;
    private volatile boolean gpuVolumeReady = false;
    private volatile boolean uploadPending = false;
    private MemorySegment vklDevice = MemorySegment.NULL;
    private MemorySegment vklVolume = MemorySegment.NULL;
    private MemorySegment vklSampler = MemorySegment.NULL;
    private MemorySegment vklData = MemorySegment.NULL;
    private Arena vklArena = null;
    private MemorySegment vklHostFloats = MemorySegment.NULL;
    private MemorySegment vkDevice = MemorySegment.NULL;
    private MemorySegment volImage = MemorySegment.NULL;
    private MemorySegment volMemory = MemorySegment.NULL;
    private MemorySegment volImageView = MemorySegment.NULL;
    private MemorySegment volSampler = MemorySegment.NULL;
    private VulkanVramCleaner.VulkanBufferCarrier stagingBuffer = null;
    private MemorySegment mappedStaging = MemorySegment.NULL;
    private boolean volLayoutInitialized = false;
    private long lastDispatchFrame = -1000L;
    private float lastCamX = Float.NaN, lastCamY = Float.NaN, lastCamZ = Float.NaN;

    private OpenVklAtmosphereEngine() {
    }

    public static OpenVklAtmosphereEngine getInstance() {
        return INSTANCE;
    }

    public int getVolumetricDeviceMode() {
        return volumetricDeviceMode;
    }

    public void setVolumetricDeviceMode(int mode) {
        this.volumetricDeviceMode = Math.max(0, Math.min(2, mode));
    }

    public boolean isActive() {
        return volumetricDeviceMode != 0 && gpuVolumeReady;
    }

    public boolean isNativeVklActive() {
        return vklNativeReady;
    }

    public synchronized boolean ensureInitialized(VulkanContext ctx) {
        if (gpuVolumeReady) return true;
        if (ctx == null || !ctx.isInitialized()) return false;
        this.vkDevice = ctx.getDevice();
        if (vkDevice == null || vkDevice.equals(MemorySegment.NULL)) return false;

        // 1. Prime Intel OpenVKL 2.0 native CPU volume device + structuredRegular volume (non-fatal if DLL missing)
        if (!vklNativeReady && VklLoader.isAvailable()) {
            try {
                vklArena = TbbArena.ofShared();
                vklDevice = VKLNative.vklNewDevice(vklArena.allocateFrom("cpu"));
                if (!vklDevice.equals(MemorySegment.NULL)) {
                    VKLNative.vklCommitDevice(vklDevice);
                    vklHostFloats = vklArena.allocate((long) TOTAL_VOXELS * 4L, 16L);
                    vklVolume = VKLNative.vklNewVolume(vklArena, vklDevice, vklArena.allocateFrom("structuredRegular"));
                    VKLNative.vklSetVec3i(vklVolume, vklArena.allocateFrom("dimensions"), VOL_X, VOL_Y, VOL_Z);
                    VKLNative.vklSetVec3f(vklVolume, vklArena.allocateFrom("gridOrigin"), -128.0f, -64.0f, -128.0f);
                    VKLNative.vklSetVec3f(vklVolume, vklArena.allocateFrom("gridSpacing"), 4.0f, 4.0f, 4.0f);
                    vklData = VKLNative.vklNewData(vklArena, vklDevice, TOTAL_VOXELS,
                            VKLNative.VKL_FLOAT(), vklHostFloats, VKLNative.VKL_DATA_SHARED_BUFFER(), 4L);
                    VKLNative.vklSetData(vklVolume, vklArena.allocateFrom("data"), vklData);
                    VKLNative.vklCommit(vklVolume);
                    vklSampler = VKLNative.vklNewSampler(vklArena, vklVolume);
                    VKLNative.vklCommit(vklSampler);
                    vklNativeReady = true;
                    LOGGER.info("[OpenVklAtmosphereEngine] Intel OpenVKL 2.0 structuredRegular 64x32x64 volume armed.");
                }
            } catch (Throwable t) {
                LOGGER.warn("[OpenVklAtmosphereEngine] OpenVKL native init fallback ({}); using procedural 3D field.", t.getMessage());
                vklNativeReady = false;
            }
        }

        // 2. Create Vulkan 3D VkImage (64x32x64 R16_SFLOAT = 76) + VkImageView(3D) + Linear 3D VkSampler + 256KB staging buffer
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

            MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
            imgInfo.fill((byte) 0);
            VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
            VkImageCreateInfo.imageType(imgInfo, 2 /* VK_IMAGE_TYPE_3D */);
            VkImageCreateInfo.format(imgInfo, 76 /* VK_FORMAT_R16_SFLOAT */);
            MemorySegment ext = VkImageCreateInfo.extent(imgInfo);
            VkExtent3D.width(ext, VOL_X);
            VkExtent3D.height(ext, VOL_Y);
            VkExtent3D.depth(ext, VOL_Z);
            VkImageCreateInfo.mipLevels(imgInfo, 1);
            VkImageCreateInfo.arrayLayers(imgInfo, 1);
            VkImageCreateInfo.samples(imgInfo, 1);
            VkImageCreateInfo.tiling(imgInfo, 0 /* OPTIMAL */);
            VkImageCreateInfo.usage(imgInfo, 2 /* TRANSFER_DST */ | 4 /* SAMPLED */);
            VkImageCreateInfo.sharingMode(imgInfo, 0);
            VkImageCreateInfo.initialLayout(imgInfo, 0 /* UNDEFINED */);

            MemorySegment pImg = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateImage(vkDevice, imgInfo, vkAlloc, pImg) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            volImage = MemorySegment.ofAddress(pImg.get(ValueLayout.JAVA_LONG, 0L));

            MemorySegment reqs = VkMemoryRequirements.allocate(arena);
            Vulkan.vkGetImageMemoryRequirements(vkDevice, volImage, reqs);
            int memType = ctx.findMemoryType(VkMemoryRequirements.memoryTypeBits(reqs), 1 /* DEVICE_LOCAL */);
            if (memType < 0) memType = ctx.findMemoryType(VkMemoryRequirements.memoryTypeBits(reqs), 0);

            MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
            allocInfo.fill((byte) 0);
            VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
            VkMemoryAllocateInfo.allocationSize(allocInfo, VkMemoryRequirements.size(reqs));
            VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memType);

            MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkAllocateMemory(vkDevice, allocInfo, vkAlloc, pMem) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            volMemory = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0L));
            Vulkan.vkBindImageMemory(vkDevice, volImage, volMemory, 0L);

            MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
            viewInfo.fill((byte) 0);
            VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
            VkImageViewCreateInfo.image(viewInfo, volImage);
            VkImageViewCreateInfo.viewType(viewInfo, 2 /* VK_IMAGE_VIEW_TYPE_3D */);
            VkImageViewCreateInfo.format(viewInfo, 76 /* R16_SFLOAT */);
            MemorySegment sr = VkImageViewCreateInfo.subresourceRange(viewInfo);
            VkImageSubresourceRange.aspectMask(sr, 1 /* COLOR */);
            VkImageSubresourceRange.baseMipLevel(sr, 0);
            VkImageSubresourceRange.levelCount(sr, 1);
            VkImageSubresourceRange.baseArrayLayer(sr, 0);
            VkImageSubresourceRange.layerCount(sr, 1);

            MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateImageView(vkDevice, viewInfo, vkAlloc, pView) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            volImageView = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0L));

            MemorySegment sInfo = VkSamplerCreateInfo.allocate(arena);
            sInfo.fill((byte) 0);
            VkSamplerCreateInfo.sType(sInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
            VkSamplerCreateInfo.magFilter(sInfo, 1 /* LINEAR */);
            VkSamplerCreateInfo.minFilter(sInfo, 1 /* LINEAR */);
            VkSamplerCreateInfo.mipmapMode(sInfo, 0);
            VkSamplerCreateInfo.addressModeU(sInfo, 2 /* CLAMP_TO_EDGE */);
            VkSamplerCreateInfo.addressModeV(sInfo, 2);
            VkSamplerCreateInfo.addressModeW(sInfo, 2);
            VkSamplerCreateInfo.maxAnisotropy(sInfo, 1.0f);
            MemorySegment pSamp = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateSampler(vkDevice, sInfo, vkAlloc, pSamp) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            volSampler = MemorySegment.ofAddress(pSamp.get(ValueLayout.JAVA_LONG, 0L));

            stagingBuffer = ctx.allocateBuffer(STAGING_BYTES, 1 /* TRANSFER_SRC */, 2 | 4 /* HOST_VISIBLE | COHERENT */);
            MemorySegment pMap = arena.allocate(Vulkan.C_POINTER);
            VulkanFastCmd.mapMemory(vkDevice.address(), stagingBuffer.memory().address(), 0L, STAGING_BYTES, 0, pMap.address());
            mappedStaging = MemorySegment.ofAddress(pMap.get(ValueLayout.JAVA_LONG, 0L)).reinterpret(STAGING_BYTES);
            mappedStaging.fill((byte) 0);

            // One-time initial transition UNDEFINED -> SHADER_READ_ONLY_OPTIMAL so sampler3D is always valid!
            ctx.transitionSwapchainImage(volImage, 0, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                    0, Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT());
            volLayoutInitialized = true;
            gpuVolumeReady = true;
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[OpenVklAtmosphereEngine] 3D VkImage init warning: {}", t.getMessage());
            return false;
        }
    }

    /**
     * Schedules an asynchronous background 3D atmospheric density update when due, and records
     * a zero-stall {@code vkCmdCopyBufferToImage} onto {@code cmd} whenever a fresh volume is ready.
     */
    public void updateAndRecordUpload(
            MemorySegment cmd, Arena arena, long frameCounter,
            float camX, float camY, float camZ, float rainStrength, float cloudCoverage, float timeSec) {
        if (!gpuVolumeReady || volumetricDeviceMode == 0) {
            return;
        }

        // 1. If background worker completed a fresh 64x32x64 volume, upload non-blockingly via vkCmdCopyBufferToImage
        if (uploadPending && cmd != null && !cmd.equals(MemorySegment.NULL) && !mappedStaging.equals(MemorySegment.NULL)) {
            uploadPending = false;
            synchronized (readyHalfVoxels) {
                MemorySegment.copy(readyHalfVoxels, 0, mappedStaging, ValueLayout.JAVA_SHORT, 0L, TOTAL_VOXELS);
            }
            long cmdAddr = cmd.address();
            var sched = net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.getInstance();
            MemorySegment bar = sched.borrowImageBarrierArray(1);
            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(
                    bar, 0, volImage.address(),
                    volLayoutInitialized ? 5 : 0, 7 /* TRANSFER_DST */,
                    volLayoutInitialized ? Vulkan.VK_ACCESS_SHADER_READ_BIT() : 0, Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(),
                    1, 0, 1, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                    Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR(),
                    Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(),
                    0, 0, 0L, 0, 0L, 1, bar.address());

            MemorySegment region = VkBufferImageCopy.allocate(arena);
            region.fill((byte) 0);
            MemorySegment sub = VkBufferImageCopy.imageSubresource(region);
            VkImageSubresourceLayers.aspectMask(sub, 1);
            VkImageSubresourceLayers.mipLevel(sub, 0);
            VkImageSubresourceLayers.baseArrayLayer(sub, 0);
            VkImageSubresourceLayers.layerCount(sub, 1);
            MemorySegment ext = VkBufferImageCopy.imageExtent(region);
            VkExtent3D.width(ext, VOL_X);
            VkExtent3D.height(ext, VOL_Y);
            VkExtent3D.depth(ext, VOL_Z);
            Vulkan.vkCmdCopyBufferToImage(cmd, stagingBuffer.buffer(), volImage, 7 /* TRANSFER_DST */, 1, region);

            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(
                    bar, 0, volImage.address(),
                    7 /* TRANSFER_DST */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                    Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                    1, 0, 1, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                    Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR(),
                    0, 0, 0L, 0, 0L, 1, bar.address());
            volLayoutInitialized = true;
        }

        // 2. Schedule next async background volume evaluation according to HybridWorkloadScheduler cadence
        int interval = HybridWorkloadScheduler.getInstance().getRecommendedOpenVklUpdateIntervalFrames();
        float moveSq = Float.isNaN(lastCamX) ? 1e6f
                : ((camX - lastCamX) * (camX - lastCamX) + (camY - lastCamY) * (camY - lastCamY) + (camZ - lastCamZ) * (camZ - lastCamZ));
        if ((frameCounter - lastDispatchFrame >= interval || moveSq > 64.0f) && workerRunning.compareAndSet(false, true)) {
            lastDispatchFrame = frameCounter;
            lastCamX = camX;
            lastCamY = camY;
            lastCamZ = camZ;
            final float fCx = camX, fCy = camY, fCz = camZ;
            final float fRain = rainStrength, fCov = cloudCoverage, fTime = timeSec;
            vklExecutor.execute(() -> {
                try {
                    evaluateAtmosphereVolumeAsync(fCx, fCy, fCz, fRain, fCov, fTime);
                    uploadPending = true;
                } catch (Throwable ignored) {
                } finally {
                    workerRunning.set(false);
                }
            });
        }
    }

    private void evaluateAtmosphereVolumeAsync(
            float camX, float camY, float camZ, float rain, float coverage, float timeSec) {
        short[] localHalf = new short[TOTAL_VOXELS];
        float windX = timeSec * 1.4f;
        float windZ = timeSec * 0.6f;
        float rainBoost = 1.0f + rain * 1.65f;

        int idx = 0;
        for (int z = 0; z < VOL_Z; z++) {
            float wz = camZ + (z - VOL_Z * 0.5f) * 4.0f + windZ;
            for (int y = 0; y < VOL_Y; y++) {
                float wy = camY + (y - VOL_Y * 0.5f) * 4.0f;
                // Valley ground mist near sea level (y ~ 62..88) + mid-troposphere moist haze band
                float groundMist = (float) Math.exp(-Math.max(0.0, wy - 62.0) / 22.0) * 0.65f;
                float cloudBelt = (float) Math.exp(-Math.pow((wy - 196.0) / 36.0, 2.0)) * coverage * 1.25f;
                float altBase = groundMist + cloudBelt;
                for (int x = 0; x < VOL_X; x++) {
                    float wx = camX + (x - VOL_X * 0.5f) * 4.0f + windX;
                    float w1 = (float) (0.5 + 0.5 * Math.sin(wx * 0.031 + Math.cos(wz * 0.029) * 1.7) * Math.cos(wz * 0.037 + wy * 0.025));
                    float w2 = (float) (0.5 + 0.5 * Math.sin(wx * 0.083 - wz * 0.071 + wy * 0.041));
                    float dens = Math.max(0.0f, Math.min(2.5f, altBase * (0.35f + 0.65f * w1 * w2) * rainBoost));
                    if (vklNativeReady && vklHostFloats != null && !vklHostFloats.equals(MemorySegment.NULL)) {
                        vklHostFloats.setAtIndex(ValueLayout.JAVA_FLOAT, idx, dens);
                    }
                    localHalf[idx++] = Float.floatToFloat16(dens);
                }
            }
        }
        if (vklNativeReady && !vklVolume.equals(MemorySegment.NULL)) {
            try {
                VKLNative.vklCommit(vklVolume);
            } catch (Throwable ignored) {
            }
        }
        synchronized (readyHalfVoxels) {
            System.arraycopy(localHalf, 0, readyHalfVoxels, 0, TOTAL_VOXELS);
        }
    }

    public MemorySegment getVolumeImageView() {
        return volImageView;
    }

    public MemorySegment getVolumeSampler() {
        return volSampler;
    }

    public synchronized void destroy() {
        gpuVolumeReady = false;
        uploadPending = false;
        volLayoutInitialized = false;
        if (!vkDevice.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
            if (!volSampler.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySampler(vkDevice, volSampler, vkAlloc);
                volSampler = MemorySegment.NULL;
            }
            if (!volImageView.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyImageView(vkDevice, volImageView, vkAlloc);
                volImageView = MemorySegment.NULL;
            }
            if (!volImage.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyImage(vkDevice, volImage, vkAlloc);
                volImage = MemorySegment.NULL;
            }
            if (!volMemory.equals(MemorySegment.NULL)) {
                Vulkan.vkFreeMemory(vkDevice, volMemory, vkAlloc);
                volMemory = MemorySegment.NULL;
            }
            if (stagingBuffer != null) {
                if (!mappedStaging.equals(MemorySegment.NULL)) {
                    VulkanFastCmd.unmapMemory(vkDevice.address(), stagingBuffer.memory().address());
                    mappedStaging = MemorySegment.NULL;
                }
                stagingBuffer.close();
                stagingBuffer = null;
            }
        }
        vkDevice = MemorySegment.NULL;

        if (vklNativeReady) {
            try {
                if (!vklSampler.equals(MemorySegment.NULL)) VKLNative.vklRelease(vklSampler);
                if (!vklVolume.equals(MemorySegment.NULL)) VKLNative.vklRelease(vklVolume);
                if (!vklData.equals(MemorySegment.NULL)) VKLNative.vklRelease(vklData);
                if (!vklDevice.equals(MemorySegment.NULL)) VKLNative.vklReleaseDevice(vklDevice);
            } catch (Throwable ignored) {
            }
            vklSampler = MemorySegment.NULL;
            vklVolume = MemorySegment.NULL;
            vklData = MemorySegment.NULL;
            vklDevice = MemorySegment.NULL;
            vklNativeReady = false;
        }
        if (vklArena != null) {
            try {
                vklArena.close();
            } catch (Throwable ignored) {
            }
            vklArena = null;
            vklHostFloats = MemorySegment.NULL;
        }
    }
}
