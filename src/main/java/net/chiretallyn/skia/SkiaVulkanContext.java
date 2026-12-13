package net.chiretallyn.skia;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.skia.gpu.SkVulkanBridge;
import net.chiretallyn.skia.gpu.SkVulkanGetProcFn;
import net.chiretallyn.vulkan.Vulkan;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.List;

/**
 * Panama FFM bridge for Skia Ganesh Vulkan ({@code GrDirectContexts_MakeVulkan_C}) sharing
 * JingZero's live {@code VkInstance}, {@code VkPhysicalDevice}, {@code VkDevice}, and {@code VkQueue},
 * and wrapping Vulkan swapchain {@code VkImage} handles via {@code GrBackendRenderTargets_MakeVk_C}
 * and {@code SkSurfaces_WrapBackendRenderTarget}.
 */
public final class SkiaVulkanContext {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-SkiaVk");
    private static final int VK_IMAGE_TILING_OPTIMAL = 0;
    private static final int VK_IMAGE_LAYOUT_UNDEFINED = 0;
    private static final int VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL = 2;
    private static final int VK_IMAGE_LAYOUT_PRESENT_SRC_KHR = 1000001002;
    private static final int K_TOP_LEFT_GR_SURFACE_ORIGIN = 0;
    private static final int K_RGBA_8888_SK_COLOR_TYPE = 4;
    private static final int K_BGRA_8888_SK_COLOR_TYPE = 6;

    private static volatile MemorySegment grDirectContext = MemorySegment.NULL;
    private static volatile Arena contextArena;
    private static volatile MemorySegment getProcStub = MemorySegment.NULL;

    private static volatile MemorySegment[] swapchainImages = new MemorySegment[0];
    private static volatile int swapchainWidth;
    private static volatile int swapchainHeight;
    private static volatile int swapchainFormat;
    private static volatile int swapchainUsage;
    private static volatile int swapchainQueueFamily;
    private static volatile int swapchainSampleCount = 1;
    private static volatile boolean useBackendTextureWrap = false;
    private static volatile SkiaSurface pendingSwapchainOverlay;

    private SkiaVulkanContext() {
    }

    public static int mapVkFormatToSkColorType(int vkFormat) {
        // 44 = VK_FORMAT_B8G8R8A8_UNORM, 50 = VK_FORMAT_B8G8R8A8_SRGB
        if (vkFormat == 44 || vkFormat == 50) {
            return K_BGRA_8888_SK_COLOR_TYPE;
        }
        return K_RGBA_8888_SK_COLOR_TYPE;
    }

    public static synchronized boolean initFromVulkan(
            MemorySegment vkInstance,
            MemorySegment vkPhysicalDevice,
            MemorySegment vkDevice,
            MemorySegment vkQueue,
            int graphicsQueueFamilyIndex) {
        if (!grDirectContext.equals(MemorySegment.NULL)) {
            return true;
        }
        if (vkInstance == null || vkInstance.equals(MemorySegment.NULL)
                || vkPhysicalDevice == null || vkPhysicalDevice.equals(MemorySegment.NULL)
                || vkDevice == null || vkDevice.equals(MemorySegment.NULL)
                || vkQueue == null || vkQueue.equals(MemorySegment.NULL)) {
            return false;
        }
        Arena arena = null;
        try {
            SkiaLoader.load();
            arena = TbbArena.ofShared();
            MemorySegment stub = SkVulkanGetProcFn.allocate(SkiaVulkanContext::vkGetProc, arena);
            MemorySegment ctx = SkVulkanBridge.GrDirectContexts_MakeVulkan_C(
                    vkInstance,
                    vkPhysicalDevice,
                    vkDevice,
                    vkQueue,
                    graphicsQueueFamilyIndex,
                    Vulkan.VK_API_VERSION_1_3(),
                    stub,
                    false
            );
            if (ctx == null || ctx.equals(MemorySegment.NULL)) {
                arena.close();
                LOGGER.warn("[SkiaVulkanContext] GrDirectContexts_MakeVulkan_C returned NULL; keeping raster bridge.");
                return false;
            }
            grDirectContext = ctx;
            contextArena = arena;
            getProcStub = stub;
            long skiaCacheBytes = net.chiretallyn.jing_zero.memory.VulkanVramCleaner.computeDynamicSkiaGaneshCacheBytes();
            try {
                Skia.GrDirectContext_setResourceCacheLimit(grDirectContext, skiaCacheBytes);
            } catch (Throwable ignored) {
            }
            LOGGER.info("[SkiaVulkanContext] Skia Ganesh Vulkan GrDirectContext active (shared VkDevice=0x{}, queueFamily={}, resourceCacheLimit={} MB).",
                    Long.toHexString(vkDevice.address()), graphicsQueueFamilyIndex, skiaCacheBytes / (1024L * 1024L));
            return true;
        } catch (Throwable t) {
            if (arena != null) {
                try {
                    arena.close();
                } catch (Throwable ignored) {
                }
            }
            LOGGER.warn("[SkiaVulkanContext] Skia Ganesh Vulkan init skipped: {}", t.getMessage());
            return false;
        }
    }

    private static MemorySegment vkGetProc(MemorySegment pName, MemorySegment instance, MemorySegment device) {
        if (device != null && !device.equals(MemorySegment.NULL)) {
            MemorySegment addr = Vulkan.vkGetDeviceProcAddr(device, pName);
            if (addr != null && !addr.equals(MemorySegment.NULL)) {
                return addr;
            }
        }
        return Vulkan.vkGetInstanceProcAddr(instance != null ? instance : MemorySegment.NULL, pName);
    }

    /**
     * Registers current swapchain VkImages and verifies that {@code GrBackendRenderTargets_MakeVk_C} +
     * {@code SkSurfaces_WrapBackendRenderTarget} succeed on image #0.
     */
    public static synchronized boolean wrapSwapchainTargets(
            List<MemorySegment> images,
            int width,
            int height,
            int vkFormat,
            int vkImageUsage,
            int graphicsQueueFamily) {
        releaseSwapchainTargets();
        if (!isAvailable() || images == null || images.isEmpty() || width <= 0 || height <= 0) {
            return false;
        }
        try {
            MemorySegment probeImg = images.get(0);
            if (probeImg == null || probeImg.equals(MemorySegment.NULL)) {
                return false;
            }
            int colorType = mapVkFormatToSkColorType(vkFormat);
            boolean valid = false;
            int chosenSamples = 1;
            boolean chosenTexWrap = false;

            for (int sc : new int[]{1, 0}) {
                MemorySegment rt = SkVulkanBridge.GrBackendRenderTargets_MakeVk_C(
                        width, height, probeImg.address(),
                        VK_IMAGE_TILING_OPTIMAL,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                        vkFormat,
                        vkImageUsage,
                        sc, 1,
                        graphicsQueueFamily,
                        false
                );
                if (rt != null && !rt.equals(MemorySegment.NULL)) {
                    MemorySegment surf = SkVulkanBridge.SkSurfaces_WrapBackendRenderTarget(
                            grDirectContext, rt, K_TOP_LEFT_GR_SURFACE_ORIGIN, colorType,
                            MemorySegment.NULL, MemorySegment.NULL
                    );
                    if (surf != null && !surf.equals(MemorySegment.NULL)) {
                        Skia.SkRefCntBase_unref(surf);
                        SkVulkanBridge.SkBackendSurface_delete_RenderTarget(rt);
                        valid = true;
                        chosenSamples = sc;
                        chosenTexWrap = false;
                        break;
                    }
                    SkVulkanBridge.SkBackendSurface_delete_RenderTarget(rt);
                }
            }

            if (!valid) {
                MemorySegment tex = SkVulkanBridge.GrBackendTextures_MakeVk_C(
                        width, height, probeImg.address(),
                        VK_IMAGE_TILING_OPTIMAL,
                        VK_IMAGE_LAYOUT_UNDEFINED,
                        vkFormat,
                        vkImageUsage,
                        1, 1,
                        graphicsQueueFamily,
                        false
                );
                if (tex != null && !tex.equals(MemorySegment.NULL)) {
                    MemorySegment surf = SkVulkanBridge.SkSurfaces_WrapBackendTexture(
                            grDirectContext, tex, K_TOP_LEFT_GR_SURFACE_ORIGIN, 1, colorType,
                            MemorySegment.NULL, MemorySegment.NULL
                    );
                    if (surf != null && !surf.equals(MemorySegment.NULL)) {
                        Skia.SkRefCntBase_unref(surf);
                        valid = true;
                        chosenSamples = 1;
                        chosenTexWrap = true;
                    }
                    SkVulkanBridge.SkBackendSurface_delete_Texture(tex);
                }
            }

            if (!valid) {
                LOGGER.warn("[SkiaVulkanContext] SkSurfaces_WrapBackendRenderTarget/Texture probe returned NULL for vkFormat={}, usage=0x{}.",
                        vkFormat, Integer.toHexString(vkImageUsage));
                return false;
            }

            swapchainImages = images.toArray(new MemorySegment[0]);
            swapchainWidth = width;
            swapchainHeight = height;
            swapchainFormat = vkFormat;
            swapchainUsage = vkImageUsage;
            swapchainQueueFamily = graphicsQueueFamily;
            swapchainSampleCount = chosenSamples;
            useBackendTextureWrap = chosenTexWrap;
            LOGGER.info("[SkiaVulkanContext] Wrapped {} Vulkan swapchain VkImages ({}x{}, format={}, mode={}, samples={}) for Ganesh rendering.",
                    swapchainImages.length, width, height, vkFormat,
                    chosenTexWrap ? "BackendTexture" : "BackendRenderTarget", chosenSamples);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[SkiaVulkanContext] Failed verifying swapchain VkImage wrap: {}", t.getMessage());
            releaseSwapchainTargets();
            return false;
        }
    }

    public static synchronized void releaseSwapchainTargets() {
        swapchainImages = new MemorySegment[0];
        swapchainWidth = 0;
        swapchainHeight = 0;
        pendingSwapchainOverlay = null;
    }

    public static boolean isSwapchainWrapped(int imageIndex) {
        MemorySegment[] imgs = swapchainImages;
        return isAvailable() && imageIndex >= 0 && imageIndex < imgs.length
                && imgs[imageIndex] != null && !imgs[imageIndex].equals(MemorySegment.NULL);
    }

    public static boolean hasPendingSwapchainOverlay() {
        return pendingSwapchainOverlay != null;
    }

    public static void setPendingSwapchainOverlay(SkiaSurface overlay) {
        pendingSwapchainOverlay = overlay;
    }

    public static SkiaSurface consumePendingSwapchainOverlay() {
        SkiaSurface s = pendingSwapchainOverlay;
        pendingSwapchainOverlay = null;
        return s;
    }

    /**
     * Composites the GPU-backed Skia 2D UI surface directly onto the acquired Vulkan swapchain VkImage
     * using {@code GrBackendRenderTargets_MakeVk_C}, {@code SkSurfaces_WrapBackendRenderTarget},
     * {@code SkSurface_draw_2}, and {@code GrDirectContext_flushAndSubmit(ctx, 1)}.
     *
     * @return true if Ganesh submitted GPU work onto the swapchain image (which is left in
     * {@code VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL} and must be transitioned to {@code PRESENT_SRC_KHR}).
     */
    public static synchronized boolean compositeSwapchainFrame(int imageIndex, SkiaSurface overlaySurface) {
        if (!isSwapchainWrapped(imageIndex) || overlaySurface == null
                || overlaySurface.getSurfaceHandle() == null
                || overlaySurface.getSurfaceHandle().equals(MemorySegment.NULL)) {
            return false;
        }
        MemorySegment vkImage = swapchainImages[imageIndex];
        MemorySegment backendObj = MemorySegment.NULL;
        MemorySegment swapSurf = MemorySegment.NULL;
        boolean texWrap = useBackendTextureWrap;
        try {
            if (texWrap) {
                backendObj = SkVulkanBridge.GrBackendTextures_MakeVk_C(
                        swapchainWidth, swapchainHeight, vkImage.address(),
                        VK_IMAGE_TILING_OPTIMAL,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                        swapchainFormat,
                        swapchainUsage,
                        1, 1,
                        swapchainQueueFamily,
                        false
                );
                if (backendObj == null || backendObj.equals(MemorySegment.NULL)) {
                    return false;
                }
                swapSurf = SkVulkanBridge.SkSurfaces_WrapBackendTexture(
                        grDirectContext,
                        backendObj,
                        K_TOP_LEFT_GR_SURFACE_ORIGIN,
                        1,
                        mapVkFormatToSkColorType(swapchainFormat),
                        MemorySegment.NULL,
                        MemorySegment.NULL
                );
            } else {
                backendObj = SkVulkanBridge.GrBackendRenderTargets_MakeVk_C(
                        swapchainWidth, swapchainHeight, vkImage.address(),
                        VK_IMAGE_TILING_OPTIMAL,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                        swapchainFormat,
                        swapchainUsage,
                        swapchainSampleCount, 1,
                        swapchainQueueFamily,
                        false
                );
                if (backendObj == null || backendObj.equals(MemorySegment.NULL)) {
                    return false;
                }
                swapSurf = SkVulkanBridge.SkSurfaces_WrapBackendRenderTarget(
                        grDirectContext,
                        backendObj,
                        K_TOP_LEFT_GR_SURFACE_ORIGIN,
                        mapVkFormatToSkColorType(swapchainFormat),
                        MemorySegment.NULL,
                        MemorySegment.NULL
                );
            }
            if (swapSurf == null || swapSurf.equals(MemorySegment.NULL)) {
                return false;
            }
            MemorySegment swapCanvas = Skia.SkSurface_getCanvas(swapSurf);
            if (swapCanvas == null || swapCanvas.equals(MemorySegment.NULL)) {
                return false;
            }
            Skia.SkSurface_draw_2(overlaySurface.getSurfaceHandle(), swapCanvas, 0.0f, 0.0f, MemorySegment.NULL);
            Skia.GrDirectContext_flushAndSubmit(grDirectContext, 1 /* kYes_GrSyncCpu */);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[SkiaVulkanContext] Ganesh swapchain composite failed on image {}: {}", imageIndex, t.getMessage());
            return false;
        } finally {
            if (swapSurf != null && !swapSurf.equals(MemorySegment.NULL)) {
                try {
                    Skia.SkRefCntBase_unref(swapSurf);
                } catch (Throwable ignored) {
                }
            }
            if (backendObj != null && !backendObj.equals(MemorySegment.NULL)) {
                try {
                    if (texWrap) {
                        SkVulkanBridge.SkBackendSurface_delete_Texture(backendObj);
                    } else {
                        SkVulkanBridge.SkBackendSurface_delete_RenderTarget(backendObj);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /**
     * Zero-Stall Pipelined Ganesh Offscreen Overlay Composite:
     * Renders the GPU-backed Skia 2D UI surface into a double-buffered offscreen Vulkan VkImage
     * (already in {@code VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL}) and submits asynchronously to
     * Queue 0 via {@code GrDirectContext_flushAndSubmit(ctx, 0 /* kNo_GrSyncCpu *\/)} BEFORE the
     * main frame command buffer is submitted.
     * <p>
     * Eliminates post-submit {@code vkWaitForFences}, {@code syncCpu=1}, and one-shot swapchain
     * layout transitions so full {@code MAX_FRAMES_IN_FLIGHT} CPU-GPU pipelining is preserved!
     */
    public static synchronized boolean compositeOffscreenFrame(
            MemorySegment offscreenVkImage,
            int width,
            int height,
            int vkFormat,
            int vkImageUsage,
            int queueFamily,
            SkiaSurface overlaySurface) {
        if (!isAvailable()
                || offscreenVkImage == null || offscreenVkImage.equals(MemorySegment.NULL)
                || width <= 0 || height <= 0
                || overlaySurface == null
                || overlaySurface.getSurfaceHandle() == null
                || overlaySurface.getSurfaceHandle().equals(MemorySegment.NULL)) {
            return false;
        }
        MemorySegment backendObj = MemorySegment.NULL;
        MemorySegment targetSurf = MemorySegment.NULL;
        boolean texWrap = useBackendTextureWrap;
        int colorType = mapVkFormatToSkColorType(vkFormat);
        try {
            if (texWrap) {
                backendObj = SkVulkanBridge.GrBackendTextures_MakeVk_C(
                        width, height, offscreenVkImage.address(),
                        VK_IMAGE_TILING_OPTIMAL,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                        vkFormat,
                        vkImageUsage,
                        1, 1,
                        queueFamily,
                        false
                );
                if (backendObj == null || backendObj.equals(MemorySegment.NULL)) {
                    return false;
                }
                targetSurf = SkVulkanBridge.SkSurfaces_WrapBackendTexture(
                        grDirectContext,
                        backendObj,
                        K_TOP_LEFT_GR_SURFACE_ORIGIN,
                        1,
                        colorType,
                        MemorySegment.NULL,
                        MemorySegment.NULL
                );
            } else {
                backendObj = SkVulkanBridge.GrBackendRenderTargets_MakeVk_C(
                        width, height, offscreenVkImage.address(),
                        VK_IMAGE_TILING_OPTIMAL,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                        vkFormat,
                        vkImageUsage,
                        swapchainSampleCount, 1,
                        queueFamily,
                        false
                );
                if (backendObj == null || backendObj.equals(MemorySegment.NULL)) {
                    return false;
                }
                targetSurf = SkVulkanBridge.SkSurfaces_WrapBackendRenderTarget(
                        grDirectContext,
                        backendObj,
                        K_TOP_LEFT_GR_SURFACE_ORIGIN,
                        colorType,
                        MemorySegment.NULL,
                        MemorySegment.NULL
                );
            }
            if (targetSurf == null || targetSurf.equals(MemorySegment.NULL)) {
                return false;
            }
            MemorySegment targetCanvas = Skia.SkSurface_getCanvas(targetSurf);
            if (targetCanvas == null || targetCanvas.equals(MemorySegment.NULL)) {
                return false;
            }
            SkiaFastCanvas.clear(targetCanvas.address(), 0x00000000);
            Skia.SkSurface_draw_2(overlaySurface.getSurfaceHandle(), targetCanvas, 0.0f, 0.0f, MemorySegment.NULL);
            // Non-blocking GPU submit onto shared graphicsQueue (Queue 0) — ZERO CPU fence stall!
            Skia.GrDirectContext_flushAndSubmit(grDirectContext, 0 /* kNo_GrSyncCpu */);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[SkiaVulkanContext] Ganesh offscreen overlay composite failed: {}", t.getMessage());
            return false;
        } finally {
            if (targetSurf != null && !targetSurf.equals(MemorySegment.NULL)) {
                try {
                    Skia.SkRefCntBase_unref(targetSurf);
                } catch (Throwable ignored) {
                }
            }
            if (backendObj != null && !backendObj.equals(MemorySegment.NULL)) {
                try {
                    if (texWrap) {
                        SkVulkanBridge.SkBackendSurface_delete_Texture(backendObj);
                    } else {
                        SkVulkanBridge.SkBackendSurface_delete_RenderTarget(backendObj);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static void flushAndSubmit(boolean syncCpu) {
        if (!grDirectContext.equals(MemorySegment.NULL)) {
            Skia.GrDirectContext_flushAndSubmit(grDirectContext, syncCpu ? 1 : 0);
        }
    }

    public static boolean isAvailable() {
        return !grDirectContext.equals(MemorySegment.NULL);
    }

    public static MemorySegment getGrDirectContext() {
        return grDirectContext;
    }

    public static synchronized void destroy() {
        releaseSwapchainTargets();
        if (!grDirectContext.equals(MemorySegment.NULL)) {
            try {
                Skia.GrDirectContext_flushAndSubmit(grDirectContext, 1);
            } catch (Throwable ignored) {
            }
            try {
                Skia.GrDirectContext_releaseResourcesAndAbandonContext(grDirectContext);
            } catch (Throwable ignored) {
            }
            grDirectContext = MemorySegment.NULL;
        }
        getProcStub = MemorySegment.NULL;
        if (contextArena != null) {
            try {
                contextArena.close();
            } catch (Throwable ignored) {
            }
            contextArena = null;
        }
    }
}
