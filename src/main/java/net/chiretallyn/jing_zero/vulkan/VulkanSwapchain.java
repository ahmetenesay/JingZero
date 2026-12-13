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

    public synchronized void recreate(int newWidth, int newHeight) {
        if (newWidth <= 0 || newHeight <= 0) {
            LOGGER.debug("[VulkanSwapchain] Minimized or 0-size window ({}x{}), skipping swapchain recreate.", newWidth, newHeight);
            return;
        }

        // Wait for device to complete any pending work before modifying swapchain
        Vulkan.vkDeviceWaitIdle(device);

        MemorySegment oldSwapchain = this.swapchain;

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            // 1. Query Surface Capabilities
            MemorySegment capabilities = VkSurfaceCapabilitiesKHR.allocate(arena);
            int res = Vulkan.vkGetPhysicalDeviceSurfaceCapabilitiesKHR(physicalDevice, surface, capabilities);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("[VulkanSwapchain] Failed getting surface capabilities: " + res);
            }

            // 2. Choose Surface Format (Prefer B8G8R8A8_SRGB / UNORM with SRGB_NONLINEAR)
            chooseSurfaceFormat(arena);

            // 3. Choose Present Mode (Prefer MAILBOX for uncapped low latency, else FIFO)
            int presentMode = choosePresentMode(arena);

            // 4. Determine Extent
            determineExtent(capabilities, newWidth, newHeight);

            // 5. Image Count (min + 1 for triple buffering, bounded by max)
            int minImages = VkSurfaceCapabilitiesKHR.minImageCount(capabilities);
            int maxImages = VkSurfaceCapabilitiesKHR.maxImageCount(capabilities);
            int imageCount = minImages + 1;
            if (maxImages > 0 && imageCount > maxImages) {
                imageCount = maxImages;
            }

            LOGGER.info("[VulkanSwapchain] Creating Swapchain: {}x{} | Images: {} | Format: {} | PresentMode: {}",
                    this.width, this.height, imageCount, this.imageFormat,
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
            VkSwapchainCreateInfoKHR.imageFormat(createInfo, this.imageFormat);
            VkSwapchainCreateInfoKHR.imageColorSpace(createInfo, this.imageColorSpace);

            MemorySegment extent = VkSwapchainCreateInfoKHR.imageExtent(createInfo);
            VkExtent2D.width(extent, this.width);
            VkExtent2D.height(extent, this.height);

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
            this.imageUsageFlags = usage;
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
            res = Vulkan.vkCreateSwapchainKHR(device, createInfo, vkAlloc, pSwapchain);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("[VulkanSwapchain] Failed to create VkSwapchainKHR: " + res);
            }

            // Destroy previous image views and previous swapchain
            cleanupViews();
            if (!oldSwapchain.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroySwapchainKHR(device, oldSwapchain, vkAlloc);
            }

            this.swapchain = MemorySegment.ofAddress(pSwapchain.get(ValueLayout.JAVA_LONG, 0));

            // 8. Retrieve Swapchain Images
            MemorySegment pActualCount = arena.allocate(Vulkan.C_INT);
            Vulkan.vkGetSwapchainImagesKHR(device, this.swapchain, pActualCount, MemorySegment.NULL);
            int actualCount = pActualCount.get(ValueLayout.JAVA_INT, 0);

            MemorySegment pImages = arena.allocate(MemoryLayout.sequenceLayout(actualCount, Vulkan.C_POINTER));
            Vulkan.vkGetSwapchainImagesKHR(device, this.swapchain, pActualCount, pImages);

            swapchainImages.clear();
            for (int i = 0; i < actualCount; i++) {
                swapchainImages.add(pImages.getAtIndex(Vulkan.C_POINTER, i));
            }

            // 9. Create Image Views
            createImageViews(arena);
            LOGGER.info("[VulkanSwapchain] Swapchain ready: {} views created successfully.", swapchainImageViews.size());
        }
    }

    private void chooseSurfaceFormat(Arena arena) {
        MemorySegment pCount = arena.allocate(Vulkan.C_INT);
        Vulkan.vkGetPhysicalDeviceSurfaceFormatsKHR(physicalDevice, surface, pCount, MemorySegment.NULL);
        int count = pCount.get(ValueLayout.JAVA_INT, 0);

        MemorySegment pFormats = VkSurfaceFormatKHR.allocateArray(count, arena);
        Vulkan.vkGetPhysicalDeviceSurfaceFormatsKHR(physicalDevice, surface, pCount, pFormats);

        this.imageFormat = 44; // VK_FORMAT_B8G8R8A8_UNORM fallback
        this.imageColorSpace = 0; // VK_COLOR_SPACE_SRGB_NONLINEAR_KHR

        for (int i = 0; i < count; i++) {
            MemorySegment slice = VkSurfaceFormatKHR.asSlice(pFormats, i);
            int format = VkSurfaceFormatKHR.format(slice);
            int colorSpace = VkSurfaceFormatKHR.colorSpace(slice);

            // Prefer UNORM (44 = B8G8R8A8_UNORM, 37 = R8G8B8A8_UNORM) so already-sRGB
            // Minecraft textures, glyphs, and UI colors are not double-gamma-washed out.
            if (format == 44 /* VK_FORMAT_B8G8R8A8_UNORM */ && colorSpace == 0) {
                this.imageFormat = format;
                this.imageColorSpace = colorSpace;
                return;
            }
            if (format == 37 /* VK_FORMAT_R8G8B8A8_UNORM */ && colorSpace == 0) {
                this.imageFormat = format;
                this.imageColorSpace = colorSpace;
                return;
            }
        }
    }

    private int choosePresentMode(Arena arena) {
        MemorySegment pCount = arena.allocate(Vulkan.C_INT);
        Vulkan.vkGetPhysicalDeviceSurfacePresentModesKHR(physicalDevice, surface, pCount, MemorySegment.NULL);
        int count = pCount.get(ValueLayout.JAVA_INT, 0);

        MemorySegment pModes = arena.allocate(MemoryLayout.sequenceLayout(count, Vulkan.C_INT));
        Vulkan.vkGetPhysicalDeviceSurfacePresentModesKHR(physicalDevice, surface, pCount, pModes);

        int fallback = Vulkan.VK_PRESENT_MODE_FIFO_KHR();
        for (int i = 0; i < count; i++) {
            int mode = pModes.getAtIndex(ValueLayout.JAVA_INT, i);
            if (mode == Vulkan.VK_PRESENT_MODE_MAILBOX_KHR()) {
                return mode; // Uncapped lowest latency
            }
        }
        return fallback;
    }

    private void determineExtent(MemorySegment capabilities, int reqWidth, int reqHeight) {
        MemorySegment curExtent = VkSurfaceCapabilitiesKHR.currentExtent(capabilities);
        int curW = VkExtent2D.width(curExtent);
        int curH = VkExtent2D.height(curExtent);

        if (curW != 0xFFFFFFFF && curW > 0) {
            this.width = curW;
            this.height = curH;
        } else {
            MemorySegment minExtent = VkSurfaceCapabilitiesKHR.minImageExtent(capabilities);
            MemorySegment maxExtent = VkSurfaceCapabilitiesKHR.maxImageExtent(capabilities);

            int minW = VkExtent2D.width(minExtent);
            int maxW = VkExtent2D.width(maxExtent);
            int minH = VkExtent2D.height(minExtent);
            int maxH = VkExtent2D.height(maxExtent);

            this.width = Math.max(minW, Math.min(maxW, reqWidth));
            this.height = Math.max(minH, Math.min(maxH, reqHeight));
        }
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
                throw new IllegalStateException("[VulkanSwapchain] Failed to create VkImageView: " + res);
            }

            swapchainImageViews.add(MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0)));
        }
    }

    public int acquireNextImage(MemorySegment semaphore, MemorySegment fence, int[] outIndex) {
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment pIndex = arena.allocate(Vulkan.C_INT);
            int res = Vulkan.vkAcquireNextImageKHR(device, swapchain, -1L /* UINT64_MAX */, semaphore, fence, pIndex);
            if (res == Vulkan.VK_SUCCESS() || res == 1000001003 /* VK_SUBOPTIMAL_KHR */) {
                outIndex[0] = pIndex.get(ValueLayout.JAVA_INT, 0);
            }
            return res;
        }
    }

    public int present(MemorySegment queue, MemorySegment waitSemaphore, int imageIndex) {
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

            return Vulkan.vkQueuePresentKHR(queue, presentInfo);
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
            Vulkan.vkDestroySwapchainKHR(device, swapchain, net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment());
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
