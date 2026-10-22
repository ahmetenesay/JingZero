package net.chiretallyn.jing_zero.vulkan.rt;

import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.vulkan.Vulkan;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * JingZero Hardware Ray Tracing (HWRT) Manager.
 * <p>
 * Manages two modern hardware ray tracing architectures:
 * <ul>
 *   <li><b>Inline Ray Tracing:</b> Computes ray queries directly inside compute/fragment shaders via {@code VK_KHR_ray_query}.
 *       Lightweight, ultra-low overhead, optimal for shadows, ambient occlusion, and single-bounce reflections.</li>
 *   <li><b>SBT (Shader Binding Table):</b> Dedicated ray tracing pipeline via {@code VK_KHR_ray_tracing_pipeline}.
 *       Full multi-bounce path tracing, handling hit, any-hit, miss, and callable shader stages.</li>
 * </ul>
 * Users can toggle between Inline RT and Full SBT in the JingZero Video Architecture menu.
 */
public final class RayTracingPipelineManager {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-HWRT");

    public enum RayTracingMode {
        OFF,
        INLINE_RAY_QUERY,
        SBT_PIPELINE
    }

    private static RayTracingMode currentMode = RayTracingMode.INLINE_RAY_QUERY;
    private static boolean hardwareSupported = false;
    private static boolean rayQuerySupported = false;
    private static boolean rayTracingPipelineSupported = false;

    private RayTracingPipelineManager() {}

    /**
     * Queries physical device extensions and properties for Hardware Ray Tracing support.
     */
    public static synchronized void probeCapabilities(MemorySegment physicalDevice, MemorySegment instance) {
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment pExtCount = arena.allocate(Vulkan.C_INT);
            int res = Vulkan.vkEnumerateDeviceExtensionProperties(physicalDevice, MemorySegment.NULL, pExtCount, MemorySegment.NULL);
            if (res != Vulkan.VK_SUCCESS()) return;

            int count = pExtCount.get(ValueLayout.JAVA_INT, 0);
            MemorySegment pExts = net.chiretallyn.vulkan.VkExtensionProperties.allocateArray(count, arena);
            Vulkan.vkEnumerateDeviceExtensionProperties(physicalDevice, MemorySegment.NULL, pExtCount, pExts);

            boolean hasAccelStruct = false;
            boolean hasRayQuery = false;
            boolean hasRTPipeline = false;

            for (int i = 0; i < count; i++) {
                MemorySegment extSlice = net.chiretallyn.vulkan.VkExtensionProperties.asSlice(pExts, i);
                String extName = net.chiretallyn.vulkan.VkExtensionProperties.extensionName(extSlice).getString(0);

                if ("VK_KHR_acceleration_structure".equals(extName)) hasAccelStruct = true;
                if ("VK_KHR_ray_query".equals(extName)) hasRayQuery = true;
                if ("VK_KHR_ray_tracing_pipeline".equals(extName)) hasRTPipeline = true;
            }

            rayQuerySupported = hasAccelStruct && hasRayQuery;
            rayTracingPipelineSupported = hasAccelStruct && hasRTPipeline;
            hardwareSupported = rayQuerySupported || rayTracingPipelineSupported;

            LOGGER.info("[HWRT] Hardware Ray Tracing probe results: AccelerationStructure={}, RayQuery(Inline)={}, RayTracingPipeline(SBT)={}",
                    hasAccelStruct, rayQuerySupported, rayTracingPipelineSupported);
        } catch (Throwable t) {
            LOGGER.warn("[HWRT] Failed probing ray tracing extensions:", t);
        }
    }

    public static boolean isHardwareSupported() {
        return hardwareSupported;
    }

    public static boolean isRayQuerySupported() {
        return rayQuerySupported;
    }

    public static boolean isRayTracingPipelineSupported() {
        return rayTracingPipelineSupported;
    }

    public static RayTracingMode getCurrentMode() {
        return currentMode;
    }

    public static void setMode(RayTracingMode mode) {
        currentMode = mode;
        LOGGER.info("[HWRT] Active Ray Tracing Mode switched to: {}", mode);
    }
}
