package net.chiretallyn.jing_zero;

import net.chiretallyn.jing_zero.font.SkiaFontSystem;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.jing_zero.memory.TbbAllocator;
import net.chiretallyn.dlss.DlssLoader;
import net.chiretallyn.embree.EmbreeLoader;
import net.chiretallyn.jing_zero.audio.JZAudioConfig;
import net.chiretallyn.miniaudio.MiniaudioLoader;
import net.chiretallyn.mkl.MklLoader;
import net.chiretallyn.oidn.OidnLoader;
import net.chiretallyn.skia.SkiaLoader;
import net.chiretallyn.tbb.TbbLoader;
import net.chiretallyn.vkl.VklLoader;
import net.chiretallyn.vulkan.VulkanLoader;
import net.chiretallyn.xess.XessLoader;
import net.minecraft.client.Minecraft;
import net.chiretallyn.jing_zero.ui.F3Overlay;
import net.minecraftforge.client.event.CustomizeGuiOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;

@Mod("jing_zero")
public class JingZero {

    public static final String MOD_ID = "jing_zero";
    public static final Logger LOGGER = LogManager.getLogger(MOD_ID);

	// === JVMTI Agent Native Methods ===
	// These methods call directly into JZNativeJVMManipulator C++ agent.
	// The agent provides bytecode transformation, JVM telemetry, and off-heap memory tracking.

	private static native void installBytecodeTransformer(String[] classPatterns);
	private static native void removeBytecodeTransformer();
	private static native void startTelemetry(long intervalMs);
	private static native void stopTelemetry();
	private static native long[] getTelemetrySnapshot();

	private static volatile boolean nativeAgentLoaded = false;

    public JingZero() {
        LOGGER.info("[JingZero] Initializing JingZero Bare-Metal Engine (Panama FFM + Native Pipelines)...");
        me.steinborn.krypton.mod.shared.KryptonSharedInitializer.init();
        MinecraftForge.EVENT_BUS.register(ClientEvents.class);
        MinecraftForge.EVENT_BUS.register(PhysicsEvents.class);
        MinecraftForge.EVENT_BUS.register(net.chiretallyn.jing_zero.profiler.JzProfilerCommand.class);

        // 0. Intel oneTBB & tbbmalloc C2-Critical Memory & Threading Engine (Foundation for all native modules)
        try {
            TbbLoader.load();
            JZMemoryEngine.init();
            net.chiretallyn.jing_zero.threading.TbbThreadingBridge.init();
            NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.TBB, true,
                    "Intel oneTBB & tbbmalloc Bare-Metal Memory & Task Arenas active (C2-critical=" + TbbAllocator.isCriticalActive() + ")");
        } catch (Throwable t) {
            NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.TBB, false, t.getMessage());
            LOGGER.error("[JingZero] Failed initializing Intel oneTBB / tbbmalloc engine", t);
        }

        // 0.25. Unified Profiling Runtime (Intel VTune ITT + Intel Advisor + NVIDIA NVTX v3 + CLI Session Controller)
        try {
            net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance().init();
        } catch (Throwable t) {
            LOGGER.warn("[JingZero] Profiler initialization warning: {}", t.getMessage());
        }

        // 0.5. JZNativeJVMManipulator — JVMTI Agent (Bytecode Transform + Telemetry)
        // The agent is loaded at JVM startup via -agentlib:jz_jvm_manipulator
        // If the agent is loaded, we can use native bytecode transformation and telemetry
        try {
            // Check if native methods are available (agent loaded)
            nativeAgentLoaded = net.chiretallyn.jing_zero.threading.TbbThreadingBridge.isNativeAgentActive();
            if (nativeAgentLoaded) {
                LOGGER.info("[JingZero] JVMTI Native Agent detected — installing bytecode transformer");
                // Install bytecode transformer for critical Minecraft classes
                installBytecodeTransformer(new String[]{
                        "net/minecraft/client/",           // Client rendering
                        "net/minecraft/world/",            // World generation
                        "net/minecraft/util/",             // Utility classes
                        "net/minecraft/network/",          // Network handling
                        "com/mojang/blaze3d/"              // Graphics pipeline
                });
                // Start JVM telemetry (10ms intervals)
                startTelemetry(10);
                LOGGER.info("[JingZero] JVMTI Bytecode Transformer + Telemetry active");
            } else {
                LOGGER.info("[JingZero] JVMTI Native Agent not loaded — bytecode transform disabled (add -agentlib:jz_jvm_manipulator)");
            }
        } catch (Throwable t) {
            LOGGER.warn("[JingZero] JVMTI agent initialization failed: {}", t.getMessage());
            nativeAgentLoaded = false;
        }

        // 1. 3D Graphics Hardware Backend (Vulkan 1.4 Bare-Metal Core)
        try {
            VulkanLoader.load();
            NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.VULKAN, true,
                    "Vulkan 1.4 Bare-Metal runtime linked successfully");
        } catch (Throwable t) {
            NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.VULKAN, false, t.getMessage());
            LOGGER.warn("[JingZero] Vulkan native runtime unavailable: {}", t.getMessage());
        }

        // 2. Skia 2D Native Vector & Text Rendering Subsystem (Core UI & Typography)
        try {
            SkiaLoader.load();
            SkiaFontSystem.init();
            NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.SKIA, true,
                    "Skia 2D GPU Vector Engine & DirectWrite font pipeline active");
        } catch (Throwable t) {
            NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.SKIA, false, t.getMessage());
            LOGGER.error("[JingZero] Failed initializing Skia 2D native library / fonts", t);
        }

        // 3. Intel oneMKL Math Kernel Subsystem (Tier 0 oneMKL x64 -> Tier 2 JDK 25 Vector API NEON/SVE/AVX)
        var mklRes = net.chiretallyn.jing_zero.platform.FallbackLadder.resolveSingle(
                "mkl",
                "oneMKL",
                net.chiretallyn.jing_zero.platform.PlatformConstants.ALLOW_MKL,
                () -> {
                    MklLoader.load();
                    return MklLoader.isLoaded();
                },
                "Intel oneMKL AVX-512/AVX2 BLAS SIMD Math Engine active",
                net.chiretallyn.jing_zero.platform.FallbackLadder.TIER_VECTOR_OR_SHADER,
                "JDK25-VectorAPI",
                net.chiretallyn.jing_zero.math.MklVectorFallback.getActiveSimdDescription()
        );
        NativeAPIEventHandler.recordResolution(NativeAPIEventHandler.NativeAPI.MKL, mklRes);

        // 4. Intel Embree 4 Ray Tracing Engine (Tier 0 Embree 4 -> Tier 2 Java-BVH-VectorAPI)
        var embreeRes = net.chiretallyn.jing_zero.platform.FallbackLadder.resolveSingle(
                "embree",
                "Embree4",
                net.chiretallyn.jing_zero.platform.PlatformConstants.ALLOW_EMBREE,
                () -> {
                    EmbreeLoader.load();
                    return EmbreeLoader.isLoaded();
                },
                "Intel Embree 4 Ray Tracing BVH Acceleration active",
                net.chiretallyn.jing_zero.platform.FallbackLadder.TIER_VECTOR_OR_SHADER,
                "Java-BVH-VectorAPI",
                "Pure Java slab-intersection BVH fallback active"
        );
        NativeAPIEventHandler.recordResolution(NativeAPIEventHandler.NativeAPI.EMBREE, embreeRes);

        // 5. Intel Open VKL Volume Kernel Subsystem (Tier 0 OpenVKL 2 -> Tier 2 GPU-3D-Volume)
        var vklRes = net.chiretallyn.jing_zero.platform.FallbackLadder.resolveSingle(
                "vkl",
                "OpenVKL2",
                net.chiretallyn.jing_zero.platform.PlatformConstants.ALLOW_VKL,
                () -> {
                    VklLoader.load();
                    return VklLoader.isLoaded();
                },
                "Intel Open VKL Volume Voxel Traversal & Sampling active",
                net.chiretallyn.jing_zero.platform.FallbackLadder.TIER_VECTOR_OR_SHADER,
                "GPU-3D-Volume",
                "Procedural GPU 3D volume / analytic fog fallback active"
        );
        NativeAPIEventHandler.recordResolution(NativeAPIEventHandler.NativeAPI.VKL, vklRes);

        // 6. Intel Open Image Denoise (OIDN) AI Filtering Subsystem (Tier 1 OIDN -> Tier 2 GPU-A-SVGF)
        var oidnRes = net.chiretallyn.jing_zero.platform.FallbackLadder.resolve(
                "oidn",
                java.util.List.of(
                        net.chiretallyn.jing_zero.platform.FallbackLadder.Candidate.of(
                                net.chiretallyn.jing_zero.platform.FallbackLadder.TIER_NATIVE_ALT,
                                "OIDN",
                                net.chiretallyn.jing_zero.platform.PlatformConstants.ALLOW_OIDN,
                                () -> {
                                    OidnLoader.load();
                                    return OidnLoader.isLoaded();
                                },
                                "Intel Open Image Denoise (OIDN) Engine linked"
                        ),
                        net.chiretallyn.jing_zero.platform.FallbackLadder.Candidate.fallback(
                                net.chiretallyn.jing_zero.platform.FallbackLadder.TIER_VECTOR_OR_SHADER,
                                "GPU-A-SVGF",
                                "Built-in Vulkan SPIR-V A-SVGF denoiser active"
                        )
                )
        );
        LOGGER.info("[JingZero] Denoiser selected: {} {}", oidnRes.badge(), oidnRes.detail());

        // 7. AI Super-Resolution Backends (Tier 0 NVIDIA DLSS / Tier 1 Intel XeSS -> Tier 2 SPIR-V-Upscale)
        var dlssRes = net.chiretallyn.jing_zero.platform.FallbackLadder.resolveSingle(
                "dlss",
                "NVIDIA-DLSS",
                net.chiretallyn.jing_zero.platform.PlatformConstants.ALLOW_DLSS,
                () -> {
                    DlssLoader.load();
                    return DlssLoader.isLoaded();
                },
                "NVIDIA DLSS / Streamline SDK linked successfully",
                net.chiretallyn.jing_zero.platform.FallbackLadder.TIER_VECTOR_OR_SHADER,
                "SPIR-V-Upscale",
                "Cross-vendor Vulkan SPIR-V upscaler/CAS active"
        );
        NativeAPIEventHandler.recordResolution(NativeAPIEventHandler.NativeAPI.DLSS, dlssRes);

        var xessRes = net.chiretallyn.jing_zero.platform.FallbackLadder.resolveSingle(
                "xess",
                "Intel-XeSS",
                net.chiretallyn.jing_zero.platform.PlatformConstants.ALLOW_XESS,
                () -> {
                    XessLoader.load();
                    return XessLoader.isLoaded();
                },
                "Intel XeSS Super Sampling SDK linked successfully",
                net.chiretallyn.jing_zero.platform.FallbackLadder.TIER_VECTOR_OR_SHADER,
                "SPIR-V-Upscale",
                "Cross-vendor Vulkan SPIR-V upscaler/CAS active"
        );
        NativeAPIEventHandler.recordResolution(NativeAPIEventHandler.NativeAPI.XESS, xessRes);

        // 8. Boot VKL-Vulkan-MKL Terrain & 3-Library World Engine (oneMKL + oneTBB + Embree 4)
        try {
            net.chiretallyn.jing_zero.world.WorldEngineCoordinator.init();
            net.chiretallyn.jing_zero.terrain.TerrainRenderEngine.getInstance().init();
        } catch (Throwable t) {
            LOGGER.error("[JingZero] Failed booting World / TerrainRenderEngine:", t);
        }

        // 9. Miniaudio 0.11.26 Bare-Metal Multichannel Audio Engine (100% OpenAL Replacement)
        try {
            MiniaudioLoader.load();
            JZAudioConfig.getInstance();
            NativeAPIEventHandler.recordInit(NativeAPIEventHandler.NativeAPI.MINIAUDIO, true,
                    "Miniaudio 0.11.26 Multichannel Audio & Embree 4 CPU ART ready (OpenAL disabled)");
        } catch (Throwable t) {
            NativeAPIEventHandler.recordUnavailable(NativeAPIEventHandler.NativeAPI.MINIAUDIO, t.getMessage());
            LOGGER.warn("[JingZero] Miniaudio native runtime unavailable: {}", t.getMessage());
        }

        // 9.5. Windows AMSI (amsi.dll FFM) & Cross-Platform Multi-Vector Security Shield
        try {
            net.chiretallyn.jing_zero.safety.security.SecurityScanService.getInstance().init();
        } catch (Throwable t) {
            LOGGER.warn("[JingZero] Security Shield initialization warning: {}", t.getMessage());
        }

        // 10. Print unified Cross-Platform Capability Matrix for instant diagnostics
        net.chiretallyn.jing_zero.platform.FallbackLadder.logCapabilityMatrix();
    }

    public static class PhysicsEvents {
        @SubscribeEvent
        public static void onLevelTick(net.minecraftforge.event.TickEvent.LevelTickEvent event) {
            if (event.phase == net.minecraftforge.event.TickEvent.Phase.END
                    && event.level != null && !event.level.isClientSide()) {
                var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
                long t0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_PHYSICS, "BepuPhysics::tickServer");
                try {
                    net.chiretallyn.jing_zero.physics.BepuPhysicsEngine.getInstance().tickServer(event.level);
                } finally {
                    prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_PHYSICS, t0, "BepuPhysics::tickServer");
                }
            }
        }

        @SubscribeEvent
        public static void onClientTick(net.minecraftforge.event.TickEvent.ClientTickEvent event) {
            if (event.phase == net.minecraftforge.event.TickEvent.Phase.END) {
                Minecraft mc = Minecraft.getInstance();
                if (mc != null && mc.level != null) {
                    var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
                    long t0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_PHYSICS, "BepuPhysics::tickClient");
                    try {
                        net.chiretallyn.jing_zero.physics.BepuPhysicsEngine.getInstance().tickClient(mc.level);
                    } finally {
                        prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_PHYSICS, t0, "BepuPhysics::tickClient");
                    }
                }
            }
        }

        @SubscribeEvent
        public static void onLevelUnload(net.minecraftforge.event.level.LevelEvent.Unload event) {
            if (event.getLevel() instanceof net.minecraft.world.level.Level level) {
                net.chiretallyn.jing_zero.physics.BepuPhysicsEngine.getInstance().onWorldUnload(level);
            }
        }

        @SubscribeEvent
        public static void onServerStopped(net.minecraftforge.event.server.ServerStoppedEvent event) {
            net.chiretallyn.jing_zero.physics.BepuPhysicsEngine.getInstance().shutdown();
        }
    }

    public static class ClientEvents {
        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void onCustomizeDebugText(CustomizeGuiOverlayEvent.DebugText event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.options.renderDebug) {
                // 1. Capture the game's actual F3 outputs (both left and right lists)
                List<String> gameInfo = new ArrayList<>(event.getLeft());
                List<String> systemInfo = new ArrayList<>(event.getRight());

                // 2. Clear vanilla's text lists completely so ForgeGui renders NOTHING (100% bypass)
                event.getLeft().clear();
                event.getRight().clear();

                // 3. Render our custom futuristic dual-pane HUD with the captured game telemetry
                int width = event.getWindow().getGuiScaledWidth();
                int height = event.getWindow().getGuiScaledHeight();
                net.chiretallyn.jing_zero.ui.JZTelemetryController.markOverlayRenderedThisFrame();
                var f3Prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
                long tF3 = f3Prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_UI_SKIA, "2D::F3Overlay::render");
                try {
                    F3Overlay.render(event.getGuiGraphics(), mc.font, width, height, gameInfo, systemInfo);
                } finally {
                    f3Prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_UI_SKIA, tF3, "2D::F3Overlay::render");
                }
            }
        }

        @SubscribeEvent
        public static void onRenderGuiOverlayPost(net.minecraftforge.client.event.RenderGuiOverlayEvent.Post event) {
            if (!"minecraft:debug_text".equals(event.getOverlay().id().toString())
                    && !"minecraft:hotbar".equals(event.getOverlay().id().toString())) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getWindow() == null) return;
            if ("minecraft:hotbar".equals(event.getOverlay().id().toString())) {
                net.chiretallyn.jing_zero.ui.JZTelemetryController.beginRenderTick();
                net.chiretallyn.jing_zero.ui.JZTelemetryController.tick(mc.options.renderDebug);
                if (!mc.options.renderDebug
                        && net.chiretallyn.jing_zero.ui.JZTelemetryController.shouldRenderOverlay()
                        && !net.chiretallyn.jing_zero.ui.JZTelemetryController.wasOverlayRenderedThisFrame()) {
                    net.chiretallyn.jing_zero.ui.JZTelemetryController.markOverlayRenderedThisFrame();
                    int width = event.getWindow().getGuiScaledWidth();
                    int height = event.getWindow().getGuiScaledHeight();
                    var f3Prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
                    long tF3 = f3Prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_UI_SKIA, "2D::F3Overlay::render");
                    try {
                        F3Overlay.render(event.getGuiGraphics(), mc.font, width, height, null, null);
                    } finally {
                        f3Prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_UI_SKIA, tF3, "2D::F3Overlay::render");
                    }
                }
            }
        }
    }
}
