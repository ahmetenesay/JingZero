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
 * Bare-Metal Vulkan Physical Device (GPU) Enumerator and Selector.
 * <p>
 * Automatically ranks all GPUs installed on the system (NVIDIA, AMD, Intel, Apple Silicon)
 * prioritizing discrete GPUs with unified graphics and presentation queue family support
 * and hardware swapchain capability.
 */
public final class VulkanDeviceSelector {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");

    public record PhysicalDeviceInfo(
            MemorySegment device,
            String name,
            int type,
            int graphicsQueueFamily,
            int presentQueueFamily,
            boolean isDiscrete,
            boolean supportsAnisotropy
    ) {}

    private VulkanDeviceSelector() {}

    /**
     * Enumerates and selects the highest performing GPU supporting the given surface.
     */
    public static PhysicalDeviceInfo selectBestDevice(MemorySegment instance, MemorySegment surface) {
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment pDeviceCount = arena.allocate(Vulkan.C_INT);
            int res = Vulkan.vkEnumeratePhysicalDevices(instance, pDeviceCount, MemorySegment.NULL);
            if (res != Vulkan.VK_SUCCESS()) {
                throw new IllegalStateException("[VulkanDeviceSelector] Failed to enumerate physical devices: " + res);
            }

            int count = pDeviceCount.get(ValueLayout.JAVA_INT, 0);
            if (count == 0) {
                throw new IllegalStateException("[VulkanDeviceSelector] No Vulkan-compatible GPUs found on this machine!");
            }

            LOGGER.info("[VulkanDeviceSelector] Found {} physical GPU(s). Evaluating capabilities...", count);

            MemorySegment pDevices = arena.allocate(MemoryLayout.sequenceLayout(count, Vulkan.C_POINTER));
            Vulkan.vkEnumeratePhysicalDevices(instance, pDeviceCount, pDevices);

            List<PhysicalDeviceInfo> candidates = new ArrayList<>();

            for (int i = 0; i < count; i++) {
                MemorySegment device = pDevices.getAtIndex(Vulkan.C_POINTER, i);

                // 1. Query device properties & name
                MemorySegment props = VkPhysicalDeviceProperties.allocate(arena);
                Vulkan.vkGetPhysicalDeviceProperties(device, props);
                String name = VkPhysicalDeviceProperties.deviceName(props).getString(0);
                int type = VkPhysicalDeviceProperties.deviceType(props);
                boolean isDiscrete = (type == Vulkan.VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU());

                // 2. Query features (e.g. Sampler Anisotropy)
                MemorySegment features = VkPhysicalDeviceFeatures.allocate(arena);
                Vulkan.vkGetPhysicalDeviceFeatures(device, features);
                boolean samplerAnisotropy = (VkPhysicalDeviceFeatures.samplerAnisotropy(features) == Vulkan.VK_TRUE());

                // 3. Query queue families
                MemorySegment pQueueCount = arena.allocate(Vulkan.C_INT);
                Vulkan.vkGetPhysicalDeviceQueueFamilyProperties(device, pQueueCount, MemorySegment.NULL);
                int qCount = pQueueCount.get(ValueLayout.JAVA_INT, 0);

                MemorySegment qProps = VkQueueFamilyProperties.allocateArray(qCount, arena);
                Vulkan.vkGetPhysicalDeviceQueueFamilyProperties(device, pQueueCount, qProps);

                int graphicsFamily = -1;
                int presentFamily = -1;
                MemorySegment pSupported = arena.allocate(Vulkan.C_INT);

                for (int q = 0; q < qCount; q++) {
                    MemorySegment slice = VkQueueFamilyProperties.asSlice(qProps, q);
                    int flags = VkQueueFamilyProperties.queueFlags(slice);

                    if ((flags & Vulkan.VK_QUEUE_GRAPHICS_BIT()) != 0) {
                        if (graphicsFamily == -1) graphicsFamily = q;
                    }

                    Vulkan.vkGetPhysicalDeviceSurfaceSupportKHR(device, q, surface, pSupported);
                    if (pSupported.get(ValueLayout.JAVA_INT, 0) == Vulkan.VK_TRUE()) {
                        if (presentFamily == -1) presentFamily = q;
                        // Ideally find a single family that supports BOTH graphics and present
                        if ((flags & Vulkan.VK_QUEUE_GRAPHICS_BIT()) != 0) {
                            graphicsFamily = q;
                            presentFamily = q;
                        }
                    }
                }

                // 4. Verify Swapchain extension support
                boolean hasSwapchain = checkDeviceExtensionSupport(device, arena);

                LOGGER.info("[VulkanDeviceSelector] Candidate GPU [{}]: \"{}\" | Discrete: {} | GraphicsQueue: {} | PresentQueue: {} | Swapchain: {}",
                        i, name, isDiscrete, graphicsFamily, presentFamily, hasSwapchain);

                if (graphicsFamily != -1 && presentFamily != -1 && hasSwapchain) {
                    candidates.add(new PhysicalDeviceInfo(
                            device, name, type, graphicsFamily, presentFamily, isDiscrete, samplerAnisotropy
                    ));
                }
            }

            if (candidates.isEmpty()) {
                throw new IllegalStateException("[VulkanDeviceSelector] No GPU meets the requirements (Graphics + Present + Swapchain)!");
            }

            // Prefer discrete GPUs over integrated, then unified queue family over split
            candidates.sort((a, b) -> {
                int scoreA = (a.isDiscrete() ? 10000 : 1000) + (a.graphicsQueueFamily() == a.presentQueueFamily() ? 500 : 0);
                int scoreB = (b.isDiscrete() ? 10000 : 1000) + (b.graphicsQueueFamily() == b.presentQueueFamily() ? 500 : 0);
                return Integer.compare(scoreB, scoreA);
            });

            PhysicalDeviceInfo best = candidates.get(0);
            LOGGER.info("[VulkanDeviceSelector] >>> Selected Primary Bare-Metal GPU: \"{}\" (Queue Family: {}) <<<",
                    best.name(), best.graphicsQueueFamily());
            return best;
        }
    }

    private static boolean checkDeviceExtensionSupport(MemorySegment device, Arena arena) {
        MemorySegment pExtCount = arena.allocate(Vulkan.C_INT);
        int res = Vulkan.vkEnumerateDeviceExtensionProperties(device, MemorySegment.NULL, pExtCount, MemorySegment.NULL);
        if (res != Vulkan.VK_SUCCESS()) return false;

        int extCount = pExtCount.get(ValueLayout.JAVA_INT, 0);
        MemorySegment pExtensions = VkExtensionProperties.allocateArray(extCount, arena);
        Vulkan.vkEnumerateDeviceExtensionProperties(device, MemorySegment.NULL, pExtCount, pExtensions);

        String required = "VK_KHR_swapchain";
        for (int i = 0; i < extCount; i++) {
            MemorySegment extSlice = VkExtensionProperties.asSlice(pExtensions, i);
            String extName = VkExtensionProperties.extensionName(extSlice).getString(0);
            if (required.equals(extName)) {
                return true;
            }
        }
        return false;
    }
}
