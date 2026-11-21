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
 * Adaptive Vulkan Capability Ladder & Downward-Scanning Fallback Engine.
 * <p>
 * Evaluates hardware capabilities across Vulkan 1.1 to 1.4 for the entire
 * Minecraft player base, modeling strict hardware/extension dependency chains
 * (e.g. HWRT requiring Buffer Device Address & Acceleration Structures).
 * Gracefully cascades down from Tier 4 (Cutting-edge HWRT + Meshlets) to Tier 1
 * (Universal Legacy / Intel HD compatibility).
 */
public final class VulkanCapabilityLadder {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Ladder");

    public enum HardwareTier {
        /**
         * Tier 4: Ultra Modern Hardware Ray Tracing (RTX 20/30/40/50, RX 6000/7000/9000, Intel Arc).
         * Vulkan 1.2–1.4 Core + HWRT (SBT/Inline) + Bindless + 64-bit BDA + Async Timeline DMA (+ optional Mesh Shaders / ReBAR).
         */
        TIER_4_ULTRA_MODERN(4, "Tier 4: Ultra Modern (Vulkan 1.2-1.4 + HWRT + Async DMA)"),

        /**
         * Tier 3: High-End Compute & Raster (GTX 10/16, RX 580/Vega/RDNA 1, Apple Silicon, Steam Deck).
         * Vulkan 1.2–1.4 Core, Software Ray Marching (Hi-Z SSR, SSGI, GTAO, PCSS), Compute Culling, FSR/TAAU.
         */
        TIER_3_HIGH_END_RASTER(3, "Tier 3: High-End Raster & Compute (Vulkan 1.2-1.4 Core)"),

        /**
         * Tier 2: Standard Desktop & Modern Integrated (Intel Iris Xe, GTX 900, Radeon Vega APUs).
         * Vulkan 1.2 Core, SSAO, Prefiltered IBL, PCF Shadow Maps, Traditional RenderPasses.
         */
        TIER_2_STANDARD_DESKTOP(2, "Tier 2: Standard Desktop / Modern Integrated (Vulkan 1.2)"),

        /**
         * Tier 1: Universal Baseline Compatibility (Intel HD 520/620, Mobile GPUs, Legacy PCs).
         * Vulkan 1.1, Fast Forward Passes, FXAA/SMAA, Low-overhead Blinn-Phong/Lambert.
         */
        TIER_1_BASELINE_COMPATIBILITY(1, "Tier 1: Baseline Compatibility (Vulkan 1.1)");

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

    /**
     * Probes the physical device properties and extensions, enforces the dependency DAG,
     * and cascades down to the optimal supported hardware tier.
     */
    public static synchronized CapabilityReport evaluate(MemorySegment physicalDevice) {
        if (physicalDevice == null || physicalDevice.equals(MemorySegment.NULL)) {
            LOGGER.warn("[VulkanCapabilityLadder] Null physical device provided, defaulting to Tier 1.");
            return createFallbackReport(1, 1, 0, HardwareTier.TIER_1_BASELINE_COMPATIBILITY);
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            // 1. Query API Version
            MemorySegment props = VkPhysicalDeviceProperties.allocate(arena);
            Vulkan.vkGetPhysicalDeviceProperties(physicalDevice, props);
            int apiVersion = VkPhysicalDeviceProperties.apiVersion(props);
            int major = (apiVersion >> 22) & 0x7F;
            int minor = (apiVersion >> 12) & 0x3FF;
            int patch = apiVersion & 0xFFF;

            LOGGER.info("[VulkanCapabilityLadder] Probing GPU: {} (Driver Vulkan Version: {}.{}.{})",
                    VkPhysicalDeviceProperties.deviceName(props).getString(0), major, minor, patch);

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

            // 3. Evaluate Atomic Capabilities (Considering Vulkan Core promotions)
            boolean v13OrHigher = (major > 1) || (major == 1 && minor >= 3);
            boolean v12OrHigher = (major > 1) || (major == 1 && minor >= 2);

            // Buffer Device Address (Prerequisite for HWRT)
            boolean rawBDA = v12OrHigher || supportedExts.contains("VK_KHR_buffer_device_address") || supportedExts.contains("VK_EXT_buffer_device_address");
            // Acceleration Structure
            boolean rawAS = supportedExts.contains("VK_KHR_acceleration_structure");
            // Deferred Host Operations
            boolean rawDHO = supportedExts.contains("VK_KHR_deferred_host_operations");
            // Ray Tracing Pipeline (SBT)
            boolean rawRTPipeline = supportedExts.contains("VK_KHR_ray_tracing_pipeline");
            // Ray Query (Inline RT)
            boolean rawRayQuery = supportedExts.contains("VK_KHR_ray_query");
            // Mesh Shading
            boolean rawMeshShader = supportedExts.contains("VK_EXT_mesh_shader") || supportedExts.contains("VK_NV_mesh_shader");
            // Dynamic Rendering (Vulkan 1.3 Core or Ext)
            boolean rawDynRender = v13OrHigher || supportedExts.contains("VK_KHR_dynamic_rendering");
            // Descriptor Indexing / Bindless (Vulkan 1.2 Core or Ext)
            boolean rawBindless = v12OrHigher || supportedExts.contains("VK_EXT_descriptor_indexing");
            // Synchronization2 (Vulkan 1.3 Core or Ext)
            boolean rawSync2 = v13OrHigher || supportedExts.contains("VK_KHR_synchronization2");
            // Float16 / Half precision (Vulkan 1.2 Core)
            boolean rawFloat16 = v12OrHigher || supportedExts.contains("VK_KHR_shader_float16_int8");
            // Timeline Semaphores (Vulkan 1.2 Core or Ext) for Async DMA Transfers
            boolean rawTimeline = v12OrHigher || supportedExts.contains("VK_KHR_timeline_semaphore");
            // Optional Resizable BAR / Direct Host-Visible VRAM aperture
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

            // =========================================================================
            // 5. Downward-Scanning Adaptive Tier Selection (Vulkan 1.2 - 1.4 Full Span)
            // =========================================================================
            HardwareTier selectedTier;
            if (v12OrHigher && finalHWRT && rawBindless) {
                selectedTier = HardwareTier.TIER_4_ULTRA_MODERN;
            } else if (v12OrHigher && rawBindless) {
                selectedTier = HardwareTier.TIER_3_HIGH_END_RASTER;
            } else if (v12OrHigher) {
                selectedTier = HardwareTier.TIER_2_STANDARD_DESKTOP;
            } else {
                selectedTier = HardwareTier.TIER_1_BASELINE_COMPATIBILITY;
            }

            LOGGER.info("[VulkanCapabilityLadder] >>> SELECTED RENDER TIER: {} (ReBAR: {} MB, TimelineDMA={}) <<<",
                    selectedTier.getDescription(), rebarHeapBytes / (1024L * 1024L), rawTimeline);
            for (String reason : eliminationReasons) {
                LOGGER.info("[VulkanCapabilityLadder]   [Fallback] {}", reason);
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
                macros.add("-DSUPPORT_DYNAMIC_RENDERING=" + (finalDynRender ? 1 : 0));
            } else if (selectedTier == HardwareTier.TIER_3_HIGH_END_RASTER) {
                macros.add("-DTIER_3_HIGH_END_RASTER=1");
                macros.add("-DFALLBACK_SOFTWARE_RAYMARCH=1");
                macros.add("-DFALLBACK_HIZ_SSR=1");
                macros.add("-DFALLBACK_SSGI=1");
                macros.add("-DFALLBACK_VERTEX_INDIRECT=1");
                macros.add("-DSUPPORT_BINDLESS=" + (rawBindless ? 1 : 0));
                macros.add("-DSUPPORT_DYNAMIC_RENDERING=" + (finalDynRender ? 1 : 0));
            } else if (selectedTier == HardwareTier.TIER_2_STANDARD_DESKTOP) {
                macros.add("-DTIER_2_STANDARD_DESKTOP=1");
                macros.add("-DFALLBACK_SSAO=1");
                macros.add("-DFALLBACK_PREFILTERED_IBL=1");
                macros.add("-DFALLBACK_PCF_SHADOWS=1");
                macros.add("-DFALLBACK_STATIC_DESCRIPTORS=1");
            } else {
                macros.add("-DTIER_1_BASELINE_COMPATIBILITY=1");
                macros.add("-DFALLBACK_FORWARD_PASS=1");
                macros.add("-DFALLBACK_FXAA=1");
                macros.add("-DFALLBACK_VANILLA_LIGHTMAP=1");
            }

            if (rawFloat16) macros.add("-DSUPPORT_FLOAT16=1");
            if (rawSync2) macros.add("-DSUPPORT_SYNC2=1");
            if (rawTimeline) macros.add("-DSUPPORT_TIMELINE_DMA=1");
            if (rebarHeapBytes > 0L) macros.add("-DSUPPORT_REBAR=1");

            activeReport = new CapabilityReport(
                    major, minor, patch,
                    selectedTier,
                    rawBDA, rawAS, finalHWRT, finalRayQuery,
                    finalMeshShader, finalDynRender, rawBindless,
                    rawSync2, rawFloat16, rawTimeline, rebarHeapBytes,
                    eliminationReasons, macros
            );

            return activeReport;
        } catch (Throwable t) {
            LOGGER.error("[VulkanCapabilityLadder] Probing failed, falling back to Tier 1:", t);
            return createFallbackReport(1, 1, 0, HardwareTier.TIER_1_BASELINE_COMPATIBILITY);
        }
    }

    public static CapabilityReport getActiveReport() {
        return activeReport;
    }

    public static HardwareTier getActiveTier() {
        return (activeReport != null) ? activeReport.activeTier() : HardwareTier.TIER_1_BASELINE_COMPATIBILITY;
    }

    public static boolean supportsVulkan12Core(int major, int minor) {
        return (major > 1) || (major == 1 && minor >= 2);
    }

    private static CapabilityReport createFallbackReport(int major, int minor, int patch, HardwareTier tier) {
        List<String> macros = List.of("-DVULKAN_VERSION_MAJOR=1", "-DVULKAN_VERSION_MINOR=1", "-DVULKAN_TIER=1", "-DTIER_1_BASELINE_COMPATIBILITY=1");
        activeReport = new CapabilityReport(
                major, minor, patch, tier,
                false, false, false, false,
                false, false, false, false, false, false, 0L,
                List.of("Fallback due to probe initialization failure"),
                macros
        );
        return activeReport;
    }
}
