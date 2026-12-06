package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.vulkan.VkExtensionProperties;
import net.chiretallyn.vulkan.VkPhysicalDeviceProperties;
import net.chiretallyn.vulkan.Vulkan;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Vulkan 1.4 Capability Ladder & Hardware Tier Evaluator.
 * <p>
 * Strictly requires Vulkan 1.4+ GPUs and models hardware/extension dependency chains
 * (e.g. HWRT requiring Buffer Device Address &amp; Acceleration Structures), selecting between
 * Tier 4 (Vulkan 1.4 + HWRT + Meshlets) and Tier 3 (Vulkan 1.4 Core Raster &amp; Compute).
 */
public final class VulkanCapabilityLadder {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Ladder");

    /**
     * Probes the physical device properties and extensions, enforces the dependency DAG,
     * and cascades down to the optimal supported hardware tier.
     */
    public static synchronized CapabilityReport evaluate(MemorySegment physicalDevice) {
        if (physicalDevice == null || physicalDevice.equals(MemorySegment.NULL)) {
            throw new IllegalStateException("[VulkanCapabilityLadder] Null physical device provided; minimum Vulkan 1.4 GPU is required.");
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            // 1. Query API Version and enforce strict Vulkan 1.4 minimum
            MemorySegment props = VkPhysicalDeviceProperties.allocate(arena);
            Vulkan.vkGetPhysicalDeviceProperties(physicalDevice, props);
            String gpuName = VkPhysicalDeviceProperties.deviceName(props).getString(0);
            int apiVersion = VkPhysicalDeviceProperties.apiVersion(props);
            int major = (apiVersion >> 22) & 0x7F;
            int minor = (apiVersion >> 12) & 0x3FF;
            int patch = apiVersion & 0xFFF;

            LOGGER.info("[VulkanCapabilityLadder] Probing GPU: {} (Driver Vulkan Version: {}.{}.{})",
                    gpuName, major, minor, patch);
            if (!supportsVulkan14Core(major, minor)) {
                throw new IllegalStateException("[VulkanCapabilityLadder] GPU '" + gpuName + "' reports Vulkan "
                        + major + "." + minor + "." + patch + "; minimum Vulkan 1.4 is required by JingZero.");
            }

            // 2. Query Available Device Extensions
            MemorySegment pCount = arena.allocate(Vulkan.C_INT);
            Vulkan.vkEnumerateDeviceExtensionProperties(physicalDevice, MemorySegment.NULL, pCount, MemorySegment.NULL);
            int extCount = pCount.get(ValueLayout.JAVA_INT, 0);

            Set<String> supportedExts = new HashSet<>();
            if (extCount > 0) {
                MemorySegment pExts = VkExtensionProperties.allocateArray(extCount, arena);
                Vulkan.vkEnumerateDeviceExtensionProperties(physicalDevice, MemorySegment.NULL, pCount, pExts);
                for (int i = 0; i < extCount; i++) {
                    MemorySegment slice = VkExtensionProperties.asSlice(pExts, i);
                    supportedExts.add(VkExtensionProperties.extensionName(slice).getString(0));
                }
            }

            List<String> eliminationReasons = new ArrayList<>();

            // 3. Evaluate Atomic Capabilities (Vulkan 1.4 Core features are guaranteed)
            boolean rawBDA = true;
            boolean rawAS = supportedExts.contains("VK_KHR_acceleration_structure");
            boolean rawDHO = supportedExts.contains("VK_KHR_deferred_host_operations");
            boolean rawRTPipeline = supportedExts.contains("VK_KHR_ray_tracing_pipeline");
            boolean rawRayQuery = supportedExts.contains("VK_KHR_ray_query");
            boolean rawMeshShader = supportedExts.contains("VK_EXT_mesh_shader") || supportedExts.contains("VK_NV_mesh_shader");
            boolean rawDynRender = true;
            boolean rawBindless = true;
            boolean rawSync2 = true;
            boolean rawFloat16 = true;
            boolean rawTimeline = true;
            long rebarHeapBytes = VulkanDeviceSelector.probeRebarHeapBytes(physicalDevice, arena);

            // =========================================================================
            // 4. Enforce Cascading Dependency Chains (The "X depends on Y" DAG)
            // =========================================================================

            // Rule 1: HWRT Pipeline requires (BDA AND AS AND DHO)
            boolean finalHWRT;
            if (!rawBDA) {
                finalHWRT = false;
                eliminationReasons.add("HWRT disabled: Missing 64-bit Buffer Device Address (VK_KHR_buffer_device_address)");
            } else if (!rawAS) {
                finalHWRT = false;
                eliminationReasons.add("HWRT disabled: Missing Acceleration Structure support (VK_KHR_acceleration_structure)");
            } else if (!rawDHO) {
                finalHWRT = false;
                eliminationReasons.add("HWRT disabled: Missing Deferred Host Operations (VK_KHR_deferred_host_operations)");
            } else {
                finalHWRT = rawRTPipeline;
                if (!rawRTPipeline) {
                    eliminationReasons.add("HWRT SBT Pipeline disabled: Driver lacks VK_KHR_ray_tracing_pipeline");
                }
            }

            // Rule 2: Inline Ray Query requires (BDA AND AS)
            boolean finalRayQuery = rawBDA && rawAS && rawRayQuery;
            if (rawRayQuery && (!rawBDA || !rawAS)) {
                eliminationReasons.add("Inline Ray Query disabled: Missing BDA or Acceleration Structure prerequisite");
            }

            // Rule 3: Meshlet geometry requires Mesh Shading
            boolean finalMeshShader = rawMeshShader;
            if (!finalMeshShader) {
                eliminationReasons.add("Meshlet Pipeline disabled: GPU lacks VK_EXT_mesh_shader. Falling back to Indexed Vertex + GPU Culling");
            }

            // Rule 4: Dynamic Rendering fallback
            boolean finalDynRender = rawDynRender;
            if (!finalDynRender) {
                eliminationReasons.add("Dynamic Rendering disabled: Vulkan < 1.3 without extension. Falling back to standard VkRenderPass");
            }

            if (rebarHeapBytes <= 0L) {
                eliminationReasons.add("ReBAR inactive or BIOS-disabled: Using Async Staging Ring DMA -> DEVICE_LOCAL fallback");
            }

            // 5. Vulkan 1.4 Hardware Tier Selection (HWRT Tier 4 vs Raster+Compute Tier 3)
            HardwareTier selectedTier = finalHWRT
                    ? HardwareTier.TIER_4_ULTRA_MODERN
                    : HardwareTier.TIER_3_HIGH_END_RASTER;

            LOGGER.info("[VulkanCapabilityLadder] >>> SELECTED RENDER TIER: {} (ReBAR: {} MB, TimelineDMA=true) <<<",
                    selectedTier.getDescription(), rebarHeapBytes / (1024L * 1024L));
            for (String reason : eliminationReasons) {
                LOGGER.info("[VulkanCapabilityLadder]   [Info] {}", reason);
            }

            // 6. Generate Active GLSL Shader Macros
            List<String> macros = new ArrayList<>();
            macros.add("-DVULKAN_VERSION_MAJOR=" + major);
            macros.add("-DVULKAN_VERSION_MINOR=" + minor);
            macros.add("-DVULKAN_TIER=" + selectedTier.getLevel());

            if (selectedTier == HardwareTier.TIER_4_ULTRA_MODERN) {
                macros.add("-DTIER_4_ULTRA_MODERN=1");
                macros.add("-DSUPPORT_HWRT=1");
                macros.add("-DSUPPORT_HWRT_PIPELINE=1");
                macros.add("-DSUPPORT_RAY_QUERY=" + (finalRayQuery ? 1 : 0));
                macros.add("-DSUPPORT_MESH_SHADER=" + (finalMeshShader ? 1 : 0));
                macros.add("-DSUPPORT_BINDLESS=1");
                macros.add("-DSUPPORT_DYNAMIC_RENDERING=1");
            } else {
                macros.add("-DTIER_3_HIGH_END_RASTER=1");
                macros.add("-DFALLBACK_SOFTWARE_RAYMARCH=1");
                macros.add("-DFALLBACK_HIZ_SSR=1");
                macros.add("-DFALLBACK_SSGI=1");
                macros.add("-DFALLBACK_VERTEX_INDIRECT=1");
                macros.add("-DSUPPORT_BINDLESS=1");
                macros.add("-DSUPPORT_DYNAMIC_RENDERING=1");
            }

            macros.add("-DSUPPORT_FLOAT16=1");
            macros.add("-DSUPPORT_SYNC2=1");
            macros.add("-DSUPPORT_TIMELINE_DMA=1");
            if (rebarHeapBytes > 0L) macros.add("-DSUPPORT_REBAR=1");

            activeReport = new CapabilityReport(
                    major, minor, patch,
                    selectedTier,
                    true, rawAS, finalHWRT, finalRayQuery,
                    finalMeshShader, true, true,
                    true, true, true, rebarHeapBytes,
                    eliminationReasons, macros
            );

            return activeReport;
        } catch (IllegalStateException ise) {
            throw ise;
        } catch (Throwable t) {
            throw new IllegalStateException("[VulkanCapabilityLadder] Vulkan 1.4 capability probe failed: " + t.getMessage(), t);
        }
    }

    public record CapabilityReport(
            int apiVersionMajor,
            int apiVersionMinor,
            int apiVersionPatch,
            HardwareTier activeTier,
            boolean hasBufferDeviceAddress,
            boolean hasAccelerationStructure,
            boolean hasRayTracingPipeline,
            boolean hasRayQuery,
            boolean hasMeshShader,
            boolean hasDynamicRendering,
            boolean hasDescriptorIndexing,
            boolean hasSynchronization2,
            boolean hasFloat16,
            boolean hasTimelineSemaphore,
            long rebarHeapBytes,
            List<String> eliminationReasons,
            List<String> activeShaderMacros
    ) {}

    private static CapabilityReport activeReport = null;

    private VulkanCapabilityLadder() {}

    public static HardwareTier getActiveTier() {
        return (activeReport != null) ? activeReport.activeTier() : HardwareTier.TIER_3_HIGH_END_RASTER;
    }

    public static CapabilityReport getActiveReport() {
        return activeReport;
    }

    public static boolean supportsVulkan14Core(int major, int minor) {
        return (major > 1) || (major == 1 && minor >= 4);
    }

    public static boolean supportsVulkan12Core(int major, int minor) {
        return (major > 1) || (major == 1 && minor >= 2);
    }

    public enum HardwareTier {
        /**
         * Tier 4: Ultra Modern Hardware Ray Tracing (RTX 20/30/40/50, RX 6000/7000/9000, Intel Arc).
         * Vulkan 1.4 Core + HWRT (SBT/Inline) + Bindless + 64-bit BDA + Async Timeline DMA (+ optional Mesh Shaders / ReBAR).
         */
        TIER_4_ULTRA_MODERN(4, "Tier 4: Ultra Modern (Vulkan 1.4 + HWRT + Async DMA)"),

        /**
         * Tier 3: High-End Compute & Raster (GT 1030 / GTX 10 / 16+, RDNA+, modern iGPUs on Vulkan 1.4 drivers).
         * Vulkan 1.4 Core, Software Ray Marching (Hi-Z SSR, SSGI, GTAO, PCSS), Compute Culling, Dynamic Rendering.
         */
        TIER_3_HIGH_END_RASTER(3, "Tier 3: High-End Raster & Compute (Vulkan 1.4 Core)");

        private final int level;
        private final String description;

        HardwareTier(int level, String description) {
            this.level = level;
            this.description = description;
        }

        public int getLevel() {
            return level;
        }

        public String getDescription() {
            return description;
        }
    }
}
