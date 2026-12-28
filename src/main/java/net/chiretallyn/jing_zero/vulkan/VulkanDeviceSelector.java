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

                // 1. Query device properties, vendorID, name & Vulkan API version
                MemorySegment props = VkPhysicalDeviceProperties.allocate(arena);
                Vulkan.vkGetPhysicalDeviceProperties(device, props);
                String name = VkPhysicalDeviceProperties.deviceName(props).getString(0);
                int vendorId = VkPhysicalDeviceProperties.vendorID(props);
                int deviceId = VkPhysicalDeviceProperties.deviceID(props);
                int type = VkPhysicalDeviceProperties.deviceType(props);
                int apiVersion = VkPhysicalDeviceProperties.apiVersion(props);
                int apiMajor = (apiVersion >> 22) & 0x7F;
                int apiMinor = (apiVersion >> 12) & 0x3FF;
                boolean isDiscrete = (type == Vulkan.VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU());
                boolean isUnifiedMemory = probeUnifiedMemory(device, isDiscrete, arena);
                int subgroupSize = probeSubgroupSize(device, arena);
                var gpuVendor = net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.GpuVendor
                        .fromVendorIdOrName(vendorId, name);

                // 2. Query features (e.g. Sampler Anisotropy)
                MemorySegment features = VkPhysicalDeviceFeatures.allocate(arena);
                Vulkan.vkGetPhysicalDeviceFeatures(device, features);
                boolean samplerAnisotropy = (VkPhysicalDeviceFeatures.samplerAnisotropy(features) == Vulkan.VK_TRUE());

                // 3. Query queue families (Graphics, Present, Dedicated Async DMA Copy Engine)
                MemorySegment pQueueCount = arena.allocate(Vulkan.C_INT);
                Vulkan.vkGetPhysicalDeviceQueueFamilyProperties(device, pQueueCount, MemorySegment.NULL);
                int qCount = pQueueCount.get(ValueLayout.JAVA_INT, 0);

                MemorySegment qProps = VkQueueFamilyProperties.allocateArray(qCount, arena);
                Vulkan.vkGetPhysicalDeviceQueueFamilyProperties(device, pQueueCount, qProps);

                int graphicsFamily = -1;
                int presentFamily = -1;
                int pureTransferFamily = -1;
                int asyncTransferFamily = -1;
                int pureComputeFamily = -1;
                int videoDecodeFamily = -1;
                MemorySegment pSupported = arena.allocate(Vulkan.C_INT);

                for (int q = 0; q < qCount; q++) {
                    MemorySegment slice = VkQueueFamilyProperties.asSlice(qProps, q);
                    int flags = VkQueueFamilyProperties.queueFlags(slice);

                    if ((flags & 0x00000020 /* VK_QUEUE_VIDEO_DECODE_BIT_KHR */) != 0) {
                        if (videoDecodeFamily == -1) videoDecodeFamily = q;
                    }

                    if ((flags & Vulkan.VK_QUEUE_GRAPHICS_BIT()) != 0) {
                        if (graphicsFamily == -1) graphicsFamily = q;
                    } else if ((flags & Vulkan.VK_QUEUE_COMPUTE_BIT()) != 0) {
                        if (pureComputeFamily == -1) pureComputeFamily = q;
                        if (asyncTransferFamily == -1 && (flags & Vulkan.VK_QUEUE_TRANSFER_BIT()) != 0) {
                            asyncTransferFamily = q;
                        }
                    } else if ((flags & Vulkan.VK_QUEUE_TRANSFER_BIT()) != 0) {
                        if (pureTransferFamily == -1) pureTransferFamily = q;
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

                int transferFamily = (pureTransferFamily != -1) ? pureTransferFamily
                        : ((asyncTransferFamily != -1) ? asyncTransferFamily : graphicsFamily);
                boolean dedicatedTransfer = (transferFamily != -1 && transferFamily != graphicsFamily);
                int computeFamily = (pureComputeFamily != -1) ? pureComputeFamily : graphicsFamily;
                boolean dedicatedCompute = (computeFamily != -1 && computeFamily != graphicsFamily);

                // 4. Verify Swapchain extension support & probe optional ReBAR aperture
                boolean hasSwapchain = checkDeviceExtensionSupport(device, arena);
                long rebarHeapBytes = probeRebarHeapBytes(device, arena);

                boolean meetsVulkan14 = isVulkan14OrHigher(apiMajor, apiMinor);

                LOGGER.info("[VulkanDeviceSelector] Candidate GPU [{}]: \"{}\" (Vendor={} 0x{}, Vulkan {}.{}) | Discrete: {} | UMA: {} | Subgroup: {} | GraphicsQ: {} | PresentQ: {} | ComputeQ: {} (Dedicated={}) | TransferQ: {} (Dedicated={}) | ReBAR: {} MB | Swapchain: {} | MinVk1.4: {}",
                        i, name, gpuVendor.displayName, Integer.toHexString(vendorId), apiMajor, apiMinor,
                        isDiscrete, isUnifiedMemory, subgroupSize, graphicsFamily, presentFamily,
                        computeFamily, dedicatedCompute, transferFamily, dedicatedTransfer,
                        rebarHeapBytes / (1024L * 1024L), hasSwapchain, meetsVulkan14);

                if (!meetsVulkan14) {
                    LOGGER.warn("[VulkanDeviceSelector] Rejecting GPU [{}] \"{}\": Vulkan {}.{} is below JingZero's minimum required Vulkan 1.4.",
                            i, name, apiMajor, apiMinor);
                    continue;
                }

                if (graphicsFamily != -1 && presentFamily != -1 && hasSwapchain) {
                    candidates.add(new PhysicalDeviceInfo(
                            device, name, vendorId, deviceId, type, graphicsFamily, presentFamily,
                            transferFamily, dedicatedTransfer,
                            computeFamily, dedicatedCompute,
                            videoDecodeFamily,
                            rebarHeapBytes, apiMajor, apiMinor, isDiscrete, samplerAnisotropy,
                            isUnifiedMemory, subgroupSize
                    ));
                }
            }

            if (candidates.isEmpty()) {
                throw new IllegalStateException("[VulkanDeviceSelector] No GPU meets the minimum JingZero requirements (Vulkan >= 1.4 + Graphics + Present + Swapchain)!");
            }

            // Prefer discrete GPUs over integrated, then unified queue family over split, then dedicated transfer
            candidates.sort((a, b) -> {
                int scoreA = (a.isDiscrete() ? 10000 : 1000)
                        + (a.graphicsQueueFamily() == a.presentQueueFamily() ? 500 : 0)
                        + (a.dedicatedTransferQueue() ? 100 : 0);
                int scoreB = (b.isDiscrete() ? 10000 : 1000)
                        + (b.graphicsQueueFamily() == b.presentQueueFamily() ? 500 : 0)
                        + (b.dedicatedTransferQueue() ? 100 : 0);
                return Integer.compare(scoreB, scoreA);
            });

            PhysicalDeviceInfo best = candidates.get(0);
            net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.getInstance().bindGpuProfile(
                    best.vendorId(), best.name(), best.isDiscrete(),
                    best.isUnifiedMemory(), best.subgroupSize(), best.rebarHeapBytes()
            );
            LOGGER.info("[VulkanDeviceSelector] >>> Selected Primary Bare-Metal GPU: \"{}\" (Vendor=0x{}, Vulkan {}.{}, Subgroup={}, UMA={}, GraphicsQ={}, TransferQ={}, ReBAR={} MB) <<<",
                    best.name(), Integer.toHexString(best.vendorId()), best.apiMajor(), best.apiMinor(),
                    best.subgroupSize(), best.isUnifiedMemory(), best.graphicsQueueFamily(),
                    best.transferQueueFamily(), best.rebarHeapBytes() / (1024L * 1024L));
            return best;
        }
    }

    private VulkanDeviceSelector() {}

    public static boolean isVulkan14OrHigher(int apiMajor, int apiMinor) {
        return apiMajor > 1 || (apiMajor == 1 && apiMinor >= 4);
    }

    private static boolean probeUnifiedMemory(MemorySegment physicalDevice, boolean isDiscrete, Arena arena) {
        if (isDiscrete || physicalDevice == null || physicalDevice.equals(MemorySegment.NULL)) {
            return false;
        }
        try {
            MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(arena);
            Vulkan.vkGetPhysicalDeviceMemoryProperties(physicalDevice, memProps);
            int typeCount = VkPhysicalDeviceMemoryProperties.memoryTypeCount(memProps);
            MemorySegment memTypes = VkPhysicalDeviceMemoryProperties.memoryTypes(memProps);
            final int umaFlags = 1 /* DEVICE_LOCAL */ | 2 /* HOST_VISIBLE */;
            for (int i = 0; i < typeCount; i++) {
                int fl = VkMemoryType.propertyFlags(VkMemoryType.asSlice(memTypes, i));
                if ((fl & umaFlags) == umaFlags) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static int probeSubgroupSize(MemorySegment physicalDevice, Arena arena) {
        try {
            MemorySegment subProps = VkPhysicalDeviceSubgroupProperties.allocate(arena);
            VkPhysicalDeviceSubgroupProperties.sType(subProps, Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_PROPERTIES());
            VkPhysicalDeviceSubgroupProperties.pNext(subProps, MemorySegment.NULL);
            MemorySegment props2 = VkPhysicalDeviceProperties2.allocate(arena);
            VkPhysicalDeviceProperties2.sType(props2, Vulkan.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2());
            VkPhysicalDeviceProperties2.pNext(props2, subProps);
            Vulkan.vkGetPhysicalDeviceProperties2(physicalDevice, props2);
            return Math.max(4, VkPhysicalDeviceSubgroupProperties.subgroupSize(subProps));
        } catch (Throwable ignored) {
            return 32;
        }
    }

    public record PhysicalDeviceInfo(
            MemorySegment device,
            String name,
            int vendorId,
            int deviceId,
            int type,
            int graphicsQueueFamily,
            int presentQueueFamily,
            int transferQueueFamily,
            boolean dedicatedTransferQueue,
            int computeQueueFamily,
            boolean dedicatedComputeQueue,
            int videoDecodeQueueFamily,
            long rebarHeapBytes,
            int apiMajor,
            int apiMinor,
            boolean isDiscrete,
            boolean supportsAnisotropy,
            boolean isUnifiedMemory,
            int subgroupSize
    ) {
        public PhysicalDeviceInfo(MemorySegment device, String name, int type,
                                  int graphicsQueueFamily, int presentQueueFamily,
                                  boolean isDiscrete, boolean supportsAnisotropy) {
            this(device, name, 0, 0, type, graphicsQueueFamily, presentQueueFamily,
                    graphicsQueueFamily, false, graphicsQueueFamily, false, -1,
                    0L, 1, 4, isDiscrete, supportsAnisotropy, !isDiscrete, 32);
        }

        public PhysicalDeviceInfo(MemorySegment device, String name, int type,
                                  int graphicsQueueFamily, int presentQueueFamily,
                                  int transferQueueFamily, boolean dedicatedTransferQueue,
                                  long rebarHeapBytes, int apiMajor, int apiMinor,
                                  boolean isDiscrete, boolean supportsAnisotropy) {
            this(device, name, 0, 0, type, graphicsQueueFamily, presentQueueFamily,
                    transferQueueFamily, dedicatedTransferQueue, graphicsQueueFamily, false, -1,
                    rebarHeapBytes, apiMajor, apiMinor, isDiscrete, supportsAnisotropy, !isDiscrete, 32);
        }

        public net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.GpuVendor gpuVendor() {
            return net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.GpuVendor
                    .fromVendorIdOrName(vendorId, name);
        }
    }

    /**
     * Probes the largest device-local heap that is also CPU host-visible & coherent (Resizable BAR / SAM).
     * Returns 0 if unavailable; callers treat ReBAR strictly as an optional acceleration path.
     */
    public static long probeRebarHeapBytes(MemorySegment physicalDevice, Arena arena) {
        if (physicalDevice == null || physicalDevice.equals(MemorySegment.NULL)) return 0L;
        MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(arena);
        Vulkan.vkGetPhysicalDeviceMemoryProperties(physicalDevice, memProps);

        int typeCount = VkPhysicalDeviceMemoryProperties.memoryTypeCount(memProps);
        int heapCount = VkPhysicalDeviceMemoryProperties.memoryHeapCount(memProps);
        MemorySegment memTypes = VkPhysicalDeviceMemoryProperties.memoryTypes(memProps);

        final int requiredFlags = 1 /* DEVICE_LOCAL */ | 2 /* HOST_VISIBLE */ | 4 /* HOST_COHERENT */;
        long maxRebarHeap = 0L;
        for (int i = 0; i < typeCount; i++) {
            MemorySegment typeSlice = VkMemoryType.asSlice(memTypes, i);
            int flags = VkMemoryType.propertyFlags(typeSlice);
            if ((flags & requiredFlags) == requiredFlags) {
                int heapIdx = VkMemoryType.heapIndex(typeSlice);
                if (heapIdx >= 0 && heapIdx < heapCount) {
                    MemorySegment heapSlice = VkPhysicalDeviceMemoryProperties.memoryHeaps(memProps, heapIdx);
                    int heapFlags = VkMemoryHeap.flags(heapSlice);
                    if ((heapFlags & 1 /* VK_MEMORY_HEAP_DEVICE_LOCAL_BIT */) != 0) {
                        maxRebarHeap = Math.max(maxRebarHeap, VkMemoryHeap.size(heapSlice));
                    }
                }
            }
        }
        return maxRebarHeap;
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
