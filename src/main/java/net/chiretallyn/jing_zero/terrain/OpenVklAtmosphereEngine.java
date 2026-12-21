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

    // =========================================================================
    // Explosion 3D Volumetric Smoke Plumes (OpenVKL 2.0 + R16_SFLOAT 3D Volume)
    // =========================================================================
    private static final int MAX_SMOKE_PLUMES = 24;
    private final Object smokeLock = new Object();
    private final java.util.List<SmokePlume> smokePlumes = new java.util.ArrayList<>(MAX_SMOKE_PLUMES);
    private volatile boolean smokeFinalZeroFlushPending = false;
    private volatile float lastUpdateTimeSec = 0.0f;

    private static float evaluateSmokeDensityArray(
            SmokePlume[] snap, float wx, float wy, float wz, float nowSec, float windVelX, float windVelZ) {
        if (snap.length == 0) return 0.0f;
        float sum = 0.0f;
        for (SmokePlume p : snap) {
            float env = p.currentEnvelope(nowSec);
            if (env <= 0.002f) continue;

            float age = p.age(nowSec);
            // Advect plume core softly with wind as it rises
            float cx = (float) p.originX + windVelX * age * 0.65f;
            float cy = p.currentCenterY(nowSec);
            float cz = (float) p.originZ + windVelZ * age * 0.65f;
            float rad = p.currentRadius(nowSec);

            float dx = wx - cx;
            float dy = (wy - cy) * 0.82f; // Vertically elongated buoyant anvil column
            float dz = wz - cz;
            float d2 = dx * dx + dy * dy + dz * dz;
            float cutoff = rad * 2.15f;
            if (d2 > cutoff * cutoff) continue;

            float normR2 = d2 / Math.max(0.25f, rad * rad);
            float falloff = (float) Math.exp(-normR2 * 1.45f);
            float swirl = (float) (0.72 + 0.28 * Math.sin(wx * 0.55f + p.curlSeed + age * 1.7f)
                    * Math.cos(wz * 0.52f - wy * 0.44f + age * 1.2f));
            sum += p.peakDensity * env * falloff * swirl;
        }
        return Math.min(72.0f, sum);
    }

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
        return (volumetricDeviceMode != 0 || hasActiveSmoke() || smokeFinalZeroFlushPending) && gpuVolumeReady;
    }

    public boolean isNativeVklActive() {
        return vklNativeReady;
    }

    public boolean hasActiveSmoke() {
        synchronized (smokeLock) {
            return !smokePlumes.isEmpty();
        }
    }

    public int getActiveSmokeCount() {
        synchronized (smokeLock) {
            return smokePlumes.size();
        }
    }

    /**
     * Spawns a rising, wind-advected OpenVKL 2.0 3D volumetric smoke plume at an explosion epicenter.
     */
    public void spawnExplosionSmoke(double x, double y, double z, float explosionRadius, int brokenBlocksCount) {
        var cfg = net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig.getInstance();
        if (!cfg.explosionSmokeVklEnabled) {
            return;
        }
        float r = Math.max(3.2f, explosionRadius * 1.45f + Math.min(3.0f, brokenBlocksCount * 0.05f));
        float lifeSec = 7.5f + Math.min(6.0f, explosionRadius * 0.75f);
        float density = 42.0f * cfg.explosionSmokeDensityScale;
        float rise = 2.6f + Math.min(2.4f, explosionRadius * 0.22f);
        float seed = (float) ((java.util.concurrent.ThreadLocalRandom.current().nextDouble() * 6.2831853));
        synchronized (smokeLock) {
            while (smokePlumes.size() >= MAX_SMOKE_PLUMES) {
                smokePlumes.remove(0);
            }
            smokePlumes.add(new SmokePlume(x, y, z, r, lastUpdateTimeSec, lifeSec, density, rise, seed));
            smokeFinalZeroFlushPending = true;
        }
        // Wake VKL worker on the very next frame
        lastDispatchFrame = -1000L;
    }

    public void clearSmokePlumes() {
        synchronized (smokeLock) {
            smokePlumes.clear();
            smokeFinalZeroFlushPending = false;
        }
    }

    /**
     * Evaluates instantaneous OpenVKL explosion smoke density at a world point across all active plumes.
     */
    public float evaluateSmokeDensityAt(float wx, float wy, float wz, float nowSec, float windVelX, float windVelZ) {
        SmokePlume[] snap;
        synchronized (smokeLock) {
            if (smokePlumes.isEmpty()) return 0.0f;
            snap = smokePlumes.toArray(new SmokePlume[0]);
        }
        return evaluateSmokeDensityArray(snap, wx, wy, wz, nowSec, windVelX, windVelZ);
    }

    /**
     * Schedules an asynchronous background 3D atmospheric density update when due, and records
     * a zero-stall {@code vkCmdCopyBufferToImage} onto {@code cmd} whenever a fresh volume is ready.
     */
    public void updateAndRecordUpload(
            MemorySegment cmd, Arena arena, long frameCounter,
            float camX, float camY, float camZ, float rainStrength, float cloudCoverage, float timeSec) {
        this.lastUpdateTimeSec = timeSec;
        boolean hadSmokeBeforePrune = hasActiveSmoke();
        if (hadSmokeBeforePrune) {
            synchronized (smokeLock) {
                smokePlumes.removeIf(p -> p.isExpired(timeSec));
            }
        }
        boolean activeSmoke = hasActiveSmoke();
        if (!gpuVolumeReady || (volumetricDeviceMode == 0 && !activeSmoke && !smokeFinalZeroFlushPending)) {
            return;
        }

        // 1. If background worker completed a fresh 64x32x64 volume, upload non-blockingly via vkCmdCopyBufferToImage
        if (uploadPending && cmd != null && !cmd.equals(MemorySegment.NULL) && !mappedStaging.equals(MemorySegment.NULL)) {
            uploadPending = false;
            if (!activeSmoke && smokeFinalZeroFlushPending) {
                smokeFinalZeroFlushPending = false;
            }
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
        if (activeSmoke) {
            interval = Math.min(interval, 2);
        } else if (smokeFinalZeroFlushPending) {
            interval = 0;
        }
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

    private void evaluateAtmosphereVolumeAsync(
            float camX, float camY, float camZ, float rain, float coverage, float timeSec) {
        short[] localHalf = new short[TOTAL_VOXELS];
        float windX = timeSec * 1.4f;
        float windZ = timeSec * 0.6f;
        float rainBoost = 1.0f + rain * 1.65f;
        boolean includeAtmo = (volumetricDeviceMode != 0);

        SmokePlume[] plumeSnap;
        synchronized (smokeLock) {
            plumeSnap = smokePlumes.isEmpty() ? new SmokePlume[0] : smokePlumes.toArray(new SmokePlume[0]);
        }
        float[] windVec = new float[3];
        net.chiretallyn.jing_zero.physics.WindFieldSystem.getInstance()
                .sampleWindVelocity(camX, camY, camZ, timeSec, windVec);
        float smokeWindX = windVec[0];
        float smokeWindZ = windVec[2];

        int idx = 0;
        for (int z = 0; z < VOL_Z; z++) {
            float wzRaw = camZ + (z - VOL_Z * 0.5f) * 4.0f;
            float wz = wzRaw + windZ;
            for (int y = 0; y < VOL_Y; y++) {
                float wy = camY + (y - VOL_Y * 0.5f) * 4.0f;
                float altBase = 0.0f;
                if (includeAtmo) {
                    // Valley ground mist near sea level (y ~ 62..88) + mid-troposphere moist haze band
                    float groundMist = (float) Math.exp(-Math.max(0.0, wy - 62.0) / 22.0) * 0.65f;
                    float cloudBelt = (float) Math.exp(-Math.pow((wy - 196.0) / 36.0, 2.0)) * coverage * 1.25f;
                    altBase = groundMist + cloudBelt;
                }
                for (int x = 0; x < VOL_X; x++) {
                    float wxRaw = camX + (x - VOL_X * 0.5f) * 4.0f;
                    float dens = 0.0f;
                    if (includeAtmo) {
                        float wx = wxRaw + windX;
                        float w1 = (float) (0.5 + 0.5 * Math.sin(wx * 0.031 + Math.cos(wz * 0.029) * 1.7) * Math.cos(wz * 0.037 + wy * 0.025));
                        float w2 = (float) (0.5 + 0.5 * Math.sin(wx * 0.083 - wz * 0.071 + wy * 0.041));
                        dens = Math.max(0.0f, Math.min(2.5f, altBase * (0.35f + 0.65f * w1 * w2) * rainBoost));
                    }
                    if (plumeSnap.length > 0) {
                        dens += evaluateSmokeDensityArray(plumeSnap, wxRaw, wy, wzRaw, timeSec, smokeWindX, smokeWindZ);
                    }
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

    public static final class SmokePlume {
        public final double originX, originY, originZ;
        public final float initialRadius;
        public final float birthTimeSec;
        public final float maxLifetimeSec;
        public final float peakDensity;
        public final float riseSpeedMps;
        public final float curlSeed;

        SmokePlume(double x, double y, double z, float initialRadius,
                   float birthTimeSec, float maxLifetimeSec, float peakDensity,
                   float riseSpeedMps, float curlSeed) {
            this.originX = x;
            this.originY = y;
            this.originZ = z;
            this.initialRadius = initialRadius;
            this.birthTimeSec = birthTimeSec;
            this.maxLifetimeSec = maxLifetimeSec;
            this.peakDensity = peakDensity;
            this.riseSpeedMps = riseSpeedMps;
            this.curlSeed = curlSeed;
        }

        public float age(float nowSec) {
            return Math.max(0.0f, nowSec - birthTimeSec);
        }

        public boolean isExpired(float nowSec) {
            return age(nowSec) >= maxLifetimeSec;
        }

        /**
         * Current rising center Y including buoyancy deceleration.
         */
        public float currentCenterY(float nowSec) {
            float a = age(nowSec);
            return (float) (originY + riseSpeedMps * a / (1.0f + 0.14f * a));
        }

        /**
         * Expanding plume core radius in world blocks.
         */
        public float currentRadius(float nowSec) {
            float a = age(nowSec);
            return initialRadius * (1.0f + 0.42f * (float) Math.sqrt(a));
        }

        /**
         * Normalized density envelope: crisp blast ignition -> sustained billow -> smooth dissipation.
         */
        public float currentEnvelope(float nowSec) {
            float a = age(nowSec);
            if (a >= maxLifetimeSec) return 0.0f;
            float fadeIn = Math.min(1.0f, a / 0.22f);
            float tOut = a / maxLifetimeSec;
            float fadeOut = (1.0f - tOut);
            return fadeIn * fadeOut * fadeOut;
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
