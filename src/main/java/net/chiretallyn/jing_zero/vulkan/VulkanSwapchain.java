package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * Bare-Metal Vulkan Swapchain Subsystem.
 * <p>
 * Manages presentation buffers, double/triple buffering, surface capabilities,
 * format selection (B8G8R8A8_SRGB / UNORM), image views, and low-latency presentation
 * (MAILBOX / FIFO) synchronized with GLFW window updates.
 */
public final class VulkanSwapchain {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");

    private final MemorySegment device;
    private final MemorySegment physicalDevice;
    private final MemorySegment surface;
    private final int graphicsQueueFamily;
    private final int presentQueueFamily;
    private volatile boolean lowLatency2Enabled = false;
    private volatile boolean win32FullScreenExclusiveEnabled = false;

    private MemorySegment swapchain = MemorySegment.NULL;
    private int imageFormat;
    private int imageColorSpace;
    private int imageUsageFlags;
    private int width;
    private int height;
    private final List<MemorySegment> swapchainImages = new ArrayList<>();
    private final List<MemorySegment> swapchainImageViews = new ArrayList<>();
    private static final long ACQUIRE_TIMEOUT_NS = 100_000_000L; // 100 ms finite wait (never block DXGI forever)

    public VulkanSwapchain(
            MemorySegment device,
            MemorySegment physicalDevice,
            MemorySegment surface,
            int graphicsQueueFamily,
            int presentQueueFamily,
            int initialWidth,
            int initialHeight
    ) {
        this.device = device;
        this.physicalDevice = physicalDevice;
        this.surface = surface;
        this.graphicsQueueFamily = graphicsQueueFamily;
        this.presentQueueFamily = presentQueueFamily;

        recreate(initialWidth, initialHeight);
    }

    /**
     * Creates or recreates the swapchain and its image views for the given window dimensions.
     */
    public void setLowLatency2Enabled(boolean enabled) {
        this.lowLatency2Enabled = enabled;
    }

    /**
     * Enables Windows DXGI Independent Flip / MPO presentation control via
     * {@code VK_EXT_full_screen_exclusive} ({@code VK_FULL_SCREEN_EXCLUSIVE_DISALLOWED_EXT}).
     */
    public void setWin32FullScreenExclusiveEnabled(boolean enabled) {
        this.win32FullScreenExclusiveEnabled = enabled;
    }

    public synchronized boolean recreate(int newWidth, int newHeight) {
        if (newWidth <= 0 || newHeight <= 0) {
            LOGGER.debug("[VulkanSwapchain] Minimized or 0-size window ({}x{}), skipping swapchain recreate.", newWidth, newHeight);
            return false;
        }
        if (VulkanContext.getInstance().isDeviceLost() || device.equals(MemorySegment.NULL) || surface.equals(MemorySegment.NULL)) {
            return false;
        }

        // Wait for device to complete any pending work before modifying swapchain
        int idleRes = Vulkan.vkDeviceWaitIdle(device);
        if (idleRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
            VulkanContext.getInstance().markDeviceLost("vkDeviceWaitIdle in VulkanSwapchain.recreate returned VK_ERROR_DEVICE_LOST");
            return false;
        }
        if (idleRes != Vulkan.VK_SUCCESS()) {
            LOGGER.warn("[VulkanSwapchain] vkDeviceWaitIdle returned {} during recreate; deferring.", idleRes);
            return false;
        }

        MemorySegment oldSwapchain = this.swapchain;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            // 1. Query Surface Capabilities
            MemorySegment capabilities = VkSurfaceCapabilitiesKHR.allocate(arena);
            int res = Vulkan.vkGetPhysicalDeviceSurfaceCapabilitiesKHR(physicalDevice, surface, capabilities);
            if (res == Vulkan.VK_ERROR_DEVICE_LOST()) {
                VulkanContext.getInstance().markDeviceLost("vkGetPhysicalDeviceSurfaceCapabilitiesKHR returned VK_ERROR_DEVICE_LOST");
                return false;
            }
            if (res != Vulkan.VK_SUCCESS()) {
                LOGGER.warn("[VulkanSwapchain] Failed getting surface capabilities (res={}); deferring recreate.", res);
                return false;
            }

            // 2. Determine Extent (do NOT mutate live width/height until swapchain creation succeeds)
            int[] targetExtent = computeExtent(capabilities, newWidth, newHeight);
            int targetWidth = targetExtent[0];
            int targetHeight = targetExtent[1];
            if (targetWidth <= 0 || targetHeight <= 0) {
                LOGGER.debug("[VulkanSwapchain] Surface extent is {}x{} (minimized/transitioning); deferring recreate.", targetWidth, targetHeight);
                return false;
            }

            // 3. Choose Surface Format (Prefer B8G8R8A8_UNORM / R8G8B8A8_UNORM with SRGB_NONLINEAR)
            int[] chosenFormat = chooseSurfaceFormat(arena);
            int targetFormat = chosenFormat[0];
            int targetColorSpace = chosenFormat[1];

            // 4. Choose Present Mode (Prefer MAILBOX for uncapped low latency, else FIFO)
            int presentMode = choosePresentMode(arena);

            // 5. Image Count (min + 1 for triple buffering, bounded by max)
            int minImages = Math.max(1, VkSurfaceCapabilitiesKHR.minImageCount(capabilities));
            int maxImages = VkSurfaceCapabilitiesKHR.maxImageCount(capabilities);
            int imageCount = minImages + 1;
            if (maxImages > 0 && imageCount > maxImages) {
                imageCount = maxImages;
            }

            LOGGER.info("[VulkanSwapchain] Creating Swapchain: {}x{} | Images: {} | Format: {} | PresentMode: {}",
                    targetWidth, targetHeight, imageCount, targetFormat,
                    (presentMode == Vulkan.VK_PRESENT_MODE_MAILBOX_KHR() ? "MAILBOX (Fastest)" : "FIFO (V-Sync)"));

            // 6. Fill Swapchain Create Info (chain OS/Vendor presentation extensions cleanly via pNext)
            MemorySegment createInfo = VkSwapchainCreateInfoKHR.allocate(arena);
            VkSwapchainCreateInfoKHR.sType(createInfo, Vulkan.VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR());
            MemorySegment swapPNext = MemorySegment.NULL;
            if (win32FullScreenExclusiveEnabled
                    && net.chiretallyn.jing_zero.hardware.HardwareMonitor.IS_WINDOWS) {
                // Windows DXGI Independent Flip / MPO low-latency borderless bypass (zero alt-tab blackscreen)
                MemorySegment fseInfo = VkSurfaceFullScreenExclusiveInfoEXT.allocate(arena);
                VkSurfaceFullScreenExclusiveInfoEXT.sType(fseInfo,
                        Vulkan.VK_STRUCTURE_TYPE_SURFACE_FULL_SCREEN_EXCLUSIVE_INFO_EXT());
                VkSurfaceFullScreenExclusiveInfoEXT.pNext(fseInfo, swapPNext);
                VkSurfaceFullScreenExclusiveInfoEXT.fullScreenExclusive(fseInfo,
                        Vulkan.VK_FULL_SCREEN_EXCLUSIVE_DISALLOWED_EXT());
                swapPNext = fseInfo;
            }
            if (lowLatency2Enabled) {
                MemorySegment latencyInfo = VkSwapchainLatencyCreateInfoNV.allocate(arena);
                VkSwapchainLatencyCreateInfoNV.sType(latencyInfo, Vulkan.VK_STRUCTURE_TYPE_SWAPCHAIN_LATENCY_CREATE_INFO_NV());
                VkSwapchainLatencyCreateInfoNV.pNext(latencyInfo, swapPNext);
                VkSwapchainLatencyCreateInfoNV.latencyModeEnable(latencyInfo, Vulkan.VK_TRUE());
                swapPNext = latencyInfo;
            }
            VkSwapchainCreateInfoKHR.pNext(createInfo, swapPNext);
            VkSwapchainCreateInfoKHR.flags(createInfo, 0);
            VkSwapchainCreateInfoKHR.surface(createInfo, surface);
            VkSwapchainCreateInfoKHR.minImageCount(createInfo, imageCount);
            VkSwapchainCreateInfoKHR.imageFormat(createInfo, targetFormat);
            VkSwapchainCreateInfoKHR.imageColorSpace(createInfo, targetColorSpace);

            MemorySegment extent = VkSwapchainCreateInfoKHR.imageExtent(createInfo);
            VkExtent2D.width(extent, targetWidth);
            VkExtent2D.height(extent, targetHeight);

            VkSwapchainCreateInfoKHR.imageArrayLayers(createInfo, 1);
            int usage = Vulkan.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT();
            int supportedUsage = VkSurfaceCapabilitiesKHR.supportedUsageFlags(capabilities);
            if ((supportedUsage & 1 /* VK_IMAGE_USAGE_TRANSFER_SRC_BIT */) != 0) {
                usage |= 1;
            }
            if ((supportedUsage & 2 /* VK_IMAGE_USAGE_TRANSFER_DST_BIT */) != 0) {
                usage |= 2;
            }
            if ((supportedUsage & 4 /* VK_IMAGE_USAGE_SAMPLED_BIT */) != 0) {
                usage |= 4;
            }
            // Enable STORAGE_BIT on UNORM swapchains when supported so post-tonemap LDR DeepDVC runs directly in-place!
            if ((supportedUsage & 8 /* VK_IMAGE_USAGE_STORAGE_BIT */) != 0
                    && (targetFormat == 44 /* B8G8R8A8_UNORM */ || targetFormat == 37 /* R8G8B8A8_UNORM */)) {
                usage |= 8;
            }
            VkSwapchainCreateInfoKHR.imageUsage(createInfo, usage);

            if (graphicsQueueFamily != presentQueueFamily) {
                VkSwapchainCreateInfoKHR.imageSharingMode(createInfo, 1); // VK_SHARING_MODE_CONCURRENT
                VkSwapchainCreateInfoKHR.queueFamilyIndexCount(createInfo, 2);
                MemorySegment qIndices = arena.allocate(MemoryLayout.sequenceLayout(2, Vulkan.C_INT));
                qIndices.setAtIndex(ValueLayout.JAVA_INT, 0, graphicsQueueFamily);
                qIndices.setAtIndex(ValueLayout.JAVA_INT, 1, presentQueueFamily);
                VkSwapchainCreateInfoKHR.pQueueFamilyIndices(createInfo, qIndices);
            } else {
                VkSwapchainCreateInfoKHR.imageSharingMode(createInfo, 0); // VK_SHARING_MODE_EXCLUSIVE
                VkSwapchainCreateInfoKHR.queueFamilyIndexCount(createInfo, 0);
                VkSwapchainCreateInfoKHR.pQueueFamilyIndices(createInfo, MemorySegment.NULL);
            }

            VkSwapchainCreateInfoKHR.preTransform(createInfo, VkSurfaceCapabilitiesKHR.currentTransform(capabilities));
            VkSwapchainCreateInfoKHR.compositeAlpha(createInfo, 1); // VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR
            VkSwapchainCreateInfoKHR.presentMode(createInfo, presentMode);
            VkSwapchainCreateInfoKHR.clipped(createInfo, Vulkan.VK_TRUE());
            VkSwapchainCreateInfoKHR.oldSwapchain(createInfo, oldSwapchain);

            // 7. Create Native Swapchain
            MemorySegment pSwapchain = arena.allocate(Vulkan.C_POINTER);
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            res = VulkanDlssUpscaler.getInstance().invokeInterposedCreateSwapchainKHR(device, createInfo, vkAlloc, pSwapchain);
            if (res == Vulkan.VK_ERROR_DEVICE_LOST()) {
                VulkanContext.getInstance().markDeviceLost("vkCreateSwapchainKHR returned VK_ERROR_DEVICE_LOST");
                return false;
            }
            if (res != Vulkan.VK_SUCCESS()) {
                LOGGER.warn("[VulkanSwapchain] vkCreateSwapchainKHR failed ({} / {}) for {}x{}; keeping oldSwapchain for retry.",
                        VulkanException.describeVkResult(res), res, targetWidth, targetHeight);
                if (VulkanException.isFatalVkResult(res) && VulkanContext.isFailFastEnabled()) {
                    throw VulkanContext.getInstance().failFatalVkCall(res, "vkCreateSwapchainKHR",
                            "extent=" + targetWidth + "x" + targetHeight);
                }
                return false;
            }

            MemorySegment newSwapchain = MemorySegment.ofAddress(pSwapchain.get(ValueLayout.JAVA_LONG, 0));

            // 8. Retrieve Swapchain Images BEFORE committing / destroying old swapchain
            MemorySegment pActualCount = arena.allocate(Vulkan.C_INT);
            int imgRes = Vulkan.vkGetSwapchainImagesKHR(device, newSwapchain, pActualCount, MemorySegment.NULL);
            int actualCount = (imgRes == Vulkan.VK_SUCCESS()) ? pActualCount.get(ValueLayout.JAVA_INT, 0) : 0;
            if (imgRes != Vulkan.VK_SUCCESS() || actualCount <= 0) {
                LOGGER.warn("[VulkanSwapchain] vkGetSwapchainImagesKHR count failed (res={}, count={}).", imgRes, actualCount);
                VulkanDlssUpscaler.getInstance().invokeInterposedDestroySwapchainKHR(device, newSwapchain, vkAlloc);
                if (!oldSwapchain.equals(MemorySegment.NULL)) {
                    cleanupViews();
                    VulkanDlssUpscaler.getInstance().invokeInterposedDestroySwapchainKHR(device, oldSwapchain, vkAlloc);
                }
                this.swapchain = MemorySegment.NULL;
                swapchainImages.clear();
                return false;
            }

            MemorySegment pImages = arena.allocate(MemoryLayout.sequenceLayout(actualCount, Vulkan.C_POINTER));
            imgRes = Vulkan.vkGetSwapchainImagesKHR(device, newSwapchain, pActualCount, pImages);
            if (imgRes != Vulkan.VK_SUCCESS()) {
                LOGGER.warn("[VulkanSwapchain] vkGetSwapchainImagesKHR fetch failed (res={}).", imgRes);
                VulkanDlssUpscaler.getInstance().invokeInterposedDestroySwapchainKHR(device, newSwapchain, vkAlloc);
                if (!oldSwapchain.equals(MemorySegment.NULL)) {
                    cleanupViews();
                    VulkanDlssUpscaler.getInstance().invokeInterposedDestroySwapchainKHR(device, oldSwapchain, vkAlloc);
                }
                this.swapchain = MemorySegment.NULL;
                swapchainImages.clear();
                return false;
            }

            // Destroy previous image views and retired old swapchain now that newSwapchain is live
            cleanupViews();
            if (!oldSwapchain.equals(MemorySegment.NULL)) {
                VulkanDlssUpscaler.getInstance().invokeInterposedDestroySwapchainKHR(device, oldSwapchain, vkAlloc);
            }

            this.swapchain = newSwapchain;
            this.width = targetWidth;
            this.height = targetHeight;
            this.imageFormat = targetFormat;
            this.imageColorSpace = targetColorSpace;
            this.imageUsageFlags = usage;

            swapchainImages.clear();
            for (int i = 0; i < actualCount; i++) {
                swapchainImages.add(pImages.getAtIndex(Vulkan.C_POINTER, i));
            }

            // 9. Create Image Views
            try {
                createImageViews(arena);
            } catch (Throwable t) {
                LOGGER.warn("[VulkanSwapchain] Failed creating swapchain image views: {}", t.getMessage());
                cleanupViews();
                if (!this.swapchain.equals(MemorySegment.NULL)) {
                    VulkanDlssUpscaler.getInstance().invokeInterposedDestroySwapchainKHR(device, this.swapchain, vkAlloc);
                    this.swapchain = MemorySegment.NULL;
                }
                swapchainImages.clear();
                return false;
            }
            LOGGER.info("[VulkanSwapchain] Swapchain ready: {} views created successfully.", swapchainImageViews.size());
            return true;
        }
    }

    private int[] chooseSurfaceFormat(Arena arena) {
        int fallbackFormat = 44; // VK_FORMAT_B8G8R8A8_UNORM fallback
        int fallbackColorSpace = 0; // VK_COLOR_SPACE_SRGB_NONLINEAR_KHR

        MemorySegment pCount = arena.allocate(Vulkan.C_INT);
        int res = Vulkan.vkGetPhysicalDeviceSurfaceFormatsKHR(physicalDevice, surface, pCount, MemorySegment.NULL);
        int count = (res == Vulkan.VK_SUCCESS()) ? pCount.get(ValueLayout.JAVA_INT, 0) : 0;
        if (count <= 0) {
            return new int[]{fallbackFormat, fallbackColorSpace};
        }

        MemorySegment pFormats = VkSurfaceFormatKHR.allocateArray(count, arena);
        res = Vulkan.vkGetPhysicalDeviceSurfaceFormatsKHR(physicalDevice, surface, pCount, pFormats);
        if (res != Vulkan.VK_SUCCESS()) {
            return new int[]{fallbackFormat, fallbackColorSpace};
        }

        for (int i = 0; i < count; i++) {
            MemorySegment slice = VkSurfaceFormatKHR.asSlice(pFormats, i);
            int format = VkSurfaceFormatKHR.format(slice);
            int colorSpace = VkSurfaceFormatKHR.colorSpace(slice);

            // Prefer UNORM (44 = B8G8R8A8_UNORM, 37 = R8G8B8A8_UNORM) so already-sRGB
            // Minecraft textures, glyphs, and UI colors are not double-gamma-washed out.
            if (format == 44 /* VK_FORMAT_B8G8R8A8_UNORM */ && colorSpace == 0) {
                return new int[]{format, colorSpace};
            }
            if (format == 37 /* VK_FORMAT_R8G8B8A8_UNORM */ && colorSpace == 0) {
                return new int[]{format, colorSpace};
            }
        }
        return new int[]{fallbackFormat, fallbackColorSpace};
    }

    private int choosePresentMode(Arena arena) {
        int fallback = Vulkan.VK_PRESENT_MODE_FIFO_KHR();
        MemorySegment pCount = arena.allocate(Vulkan.C_INT);
        int res = Vulkan.vkGetPhysicalDeviceSurfacePresentModesKHR(physicalDevice, surface, pCount, MemorySegment.NULL);
        int count = (res == Vulkan.VK_SUCCESS()) ? pCount.get(ValueLayout.JAVA_INT, 0) : 0;
        if (count <= 0) {
            return fallback;
        }

        MemorySegment pModes = arena.allocate(MemoryLayout.sequenceLayout(count, Vulkan.C_INT));
        res = Vulkan.vkGetPhysicalDeviceSurfacePresentModesKHR(physicalDevice, surface, pCount, pModes);
        if (res != Vulkan.VK_SUCCESS()) {
            return fallback;
        }

        for (int i = 0; i < count; i++) {
            int mode = pModes.getAtIndex(ValueLayout.JAVA_INT, i);
            if (mode == Vulkan.VK_PRESENT_MODE_MAILBOX_KHR()) {
                return mode; // Uncapped lowest latency
            }
        }
        return fallback;
    }

    private int[] computeExtent(MemorySegment capabilities, int reqWidth, int reqHeight) {
        MemorySegment curExtent = VkSurfaceCapabilitiesKHR.currentExtent(capabilities);
        int curW = VkExtent2D.width(curExtent);
        int curH = VkExtent2D.height(curExtent);

        if (curW != 0xFFFFFFFF) {
            if (curW <= 0 || curH <= 0) {
                return new int[]{0, 0};
            }
            return new int[]{curW, curH};
        }
        MemorySegment minExtent = VkSurfaceCapabilitiesKHR.minImageExtent(capabilities);
        MemorySegment maxExtent = VkSurfaceCapabilitiesKHR.maxImageExtent(capabilities);

        int minW = VkExtent2D.width(minExtent);
        int maxW = VkExtent2D.width(maxExtent);
        int minH = VkExtent2D.height(minExtent);
        int maxH = VkExtent2D.height(maxExtent);

        if (maxW <= 0 || maxH <= 0) {
            return new int[]{0, 0};
        }
        int w = Math.max(minW, Math.min(maxW, reqWidth));
        int h = Math.max(minH, Math.min(maxH, reqHeight));
        return new int[]{w, h};
    }

    private void createImageViews(Arena arena) {
        swapchainImageViews.clear();

        for (MemorySegment image : swapchainImages) {
            MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
            VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
            VkImageViewCreateInfo.pNext(viewInfo, MemorySegment.NULL);
            VkImageViewCreateInfo.flags(viewInfo, 0);
            VkImageViewCreateInfo.image(viewInfo, image);
            VkImageViewCreateInfo.viewType(viewInfo, Vulkan.VK_IMAGE_VIEW_TYPE_2D());
            VkImageViewCreateInfo.format(viewInfo, this.imageFormat);

            MemorySegment range = VkImageViewCreateInfo.subresourceRange(viewInfo);
            VkImageSubresourceRange.aspectMask(range, Vulkan.VK_IMAGE_ASPECT_COLOR_BIT());
            VkImageSubresourceRange.baseMipLevel(range, 0);
            VkImageSubresourceRange.levelCount(range, 1);
            VkImageSubresourceRange.baseArrayLayer(range, 0);
            VkImageSubresourceRange.layerCount(range, 1);

            MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateImageView(device, viewInfo, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment(), pView);
            if (res != Vulkan.VK_SUCCESS()) {
                throw VulkanContext.getInstance().failFatalVkCall(res, "vkCreateImageView(swapchain)",
                        "format=" + this.imageFormat);
            }

            swapchainImageViews.add(MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0)));
        }
    }

    public synchronized int acquireNextImage(MemorySegment semaphore, MemorySegment fence, int[] outIndex) {
        if (VulkanContext.getInstance().isDeviceLost()) {
            return Vulkan.VK_ERROR_DEVICE_LOST();
        }
        if (swapchain == null || swapchain.equals(MemorySegment.NULL) || device.equals(MemorySegment.NULL)) {
            return Vulkan.VK_ERROR_OUT_OF_DATE_KHR();
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment pIndex = arena.allocate(Vulkan.C_INT);
            int res = Vulkan.vkAcquireNextImageKHR(device, swapchain, ACQUIRE_TIMEOUT_NS, semaphore, fence, pIndex);
            if (res == Vulkan.VK_SUCCESS() || res == Vulkan.VK_SUBOPTIMAL_KHR()) {
                outIndex[0] = pIndex.get(ValueLayout.JAVA_INT, 0);
            }
            return res;
        }
    }

    public synchronized int present(MemorySegment queue, MemorySegment waitSemaphore, int imageIndex) {
        if (VulkanContext.getInstance().isDeviceLost()) {
            return Vulkan.VK_ERROR_DEVICE_LOST();
        }
        if (swapchain == null || swapchain.equals(MemorySegment.NULL) || queue == null || queue.equals(MemorySegment.NULL)) {
            return Vulkan.VK_ERROR_OUT_OF_DATE_KHR();
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment presentInfo = VkPresentInfoKHR.allocate(arena);
            VkPresentInfoKHR.sType(presentInfo, Vulkan.VK_STRUCTURE_TYPE_PRESENT_INFO_KHR());
            VkPresentInfoKHR.pNext(presentInfo, MemorySegment.NULL);

            if (!waitSemaphore.equals(MemorySegment.NULL)) {
                VkPresentInfoKHR.waitSemaphoreCount(presentInfo, 1);
                MemorySegment pWait = arena.allocate(Vulkan.C_POINTER);
                pWait.set(ValueLayout.JAVA_LONG, 0, waitSemaphore.address());
                VkPresentInfoKHR.pWaitSemaphores(presentInfo, pWait);
            } else {
                VkPresentInfoKHR.waitSemaphoreCount(presentInfo, 0);
                VkPresentInfoKHR.pWaitSemaphores(presentInfo, MemorySegment.NULL);
            }

            VkPresentInfoKHR.swapchainCount(presentInfo, 1);
            MemorySegment pSwapchains = arena.allocate(Vulkan.C_POINTER);
            pSwapchains.set(ValueLayout.JAVA_LONG, 0, swapchain.address());
            VkPresentInfoKHR.pSwapchains(presentInfo, pSwapchains);

            MemorySegment pIndices = arena.allocate(Vulkan.C_INT);
            pIndices.set(ValueLayout.JAVA_INT, 0, imageIndex);
            VkPresentInfoKHR.pImageIndices(presentInfo, pIndices);
            VkPresentInfoKHR.pResults(presentInfo, MemorySegment.NULL);

            return VulkanDlssUpscaler.getInstance().invokeInterposedQueuePresent(queue, presentInfo);
        }
    }

    private void cleanupViews() {
        MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
        for (MemorySegment view : swapchainImageViews) {
            if (!view.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyImageView(device, view, vkAlloc);
            }
        }
        swapchainImageViews.clear();
    }

    public synchronized void destroy() {
        cleanupViews();
        if (!swapchain.equals(MemorySegment.NULL)) {
            VulkanDlssUpscaler.getInstance().invokeInterposedDestroySwapchainKHR(device, swapchain, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment());
            swapchain = MemorySegment.NULL;
        }
        LOGGER.info("[VulkanSwapchain] Swapchain destroyed successfully.");
    }

    public MemorySegment getSwapchain() { return swapchain; }
    public int getImageFormat() { return imageFormat; }

    public int getImageUsageFlags() {
        return imageUsageFlags;
    }

    public int getGraphicsQueueFamily() {
        return graphicsQueueFamily;
    }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public List<MemorySegment> getImageViews() { return swapchainImageViews; }
    public List<MemorySegment> getImages() { return swapchainImages; }

    public MemorySegment getImage(int index) {
        return (index >= 0 && index < swapchainImages.size()) ? swapchainImages.get(index) : MemorySegment.NULL;
    }
}
