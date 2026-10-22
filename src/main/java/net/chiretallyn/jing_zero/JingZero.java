package net.chiretallyn.jing_zero;

import net.chiretallyn.jing_zero.font.SkiaFontSystem;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.jing_zero.memory.TbbAllocator;
import net.chiretallyn.dlss.DlssLoader;
import net.chiretallyn.embree.EmbreeLoader;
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

    public JingZero() {
        LOGGER.info("[JingZero] Initializing JingZero Bare-Metal Engine (Panama FFM + Native Pipelines)...");
        MinecraftForge.EVENT_BUS.register(ClientEvents.class);

        // 0. Intel oneTBB & tbbmalloc C2-Critical Memory Engine (Foundation for all native modules)
        try {
            TbbLoader.load();
            JZMemoryEngine.init();
            LOGGER.info("[JingZero] Intel oneTBB & tbbmalloc Bare-Metal Memory Engine initialized (C2-critical={}).",
                    TbbAllocator.isCriticalActive());
        } catch (Throwable t) {
            LOGGER.error("[JingZero] Failed initializing Intel oneTBB / tbbmalloc engine", t);
        }

        // 1. 3D Graphics Hardware Backend (Vulkan 1.4 Bare-Metal Core)
        try {
            VulkanLoader.load();
            LOGGER.info("[JingZero] Vulkan 1.4 Bare-Metal runtime linked successfully.");
        } catch (Throwable t) {
            LOGGER.warn("[JingZero] Vulkan native runtime unavailable: {}", t.getMessage());
        }

        // 2. Skia 2D Native Vector & Text Rendering Subsystem (Core UI & Typography)
        try {
            SkiaLoader.load();
            SkiaFontSystem.init();
            LOGGER.info("[JingZero] Skia 2D Bare-Metal Pipeline & Font System initialized successfully.");
        } catch (Throwable t) {
            LOGGER.error("[JingZero] Failed initializing Skia 2D native library / fonts", t);
        }

        // 3. Intel oneMKL Math Kernel Subsystem (BLAS, LAPACK, DFT, RNG - strictly x64)
        try {
            MklLoader.load();
            LOGGER.info("[JingZero] Intel oneMKL Bare-Metal SIMD Math Engine linked successfully.");
        } catch (Throwable t) {
            LOGGER.warn("[JingZero] Intel oneMKL native acceleration unavailable: {}", t.getMessage());
        }

        // 4. Intel Embree 4 Ray Tracing Engine
        try {
            EmbreeLoader.load();
            LOGGER.info("[JingZero] Intel Embree 4 Ray Tracing Engine linked successfully.");
        } catch (Throwable t) {
            LOGGER.warn("[JingZero] Intel Embree 4 native runtime unavailable: {}", t.getMessage());
        }

        // 5. Intel Open VKL Volume Kernel Subsystem (depends on TBB and Embree)
        try {
            VklLoader.load();
            LOGGER.info("[JingZero] Intel Open VKL Volume Kernel Engine linked successfully.");
        } catch (Throwable t) {
            LOGGER.warn("[JingZero] Intel Open VKL native runtime unavailable: {}", t.getMessage());
        }

        // 6. Intel Open Image Denoise (OIDN) AI Filtering Subsystem (depends on TBB)
        try {
            OidnLoader.load();
            LOGGER.info("[JingZero] Intel Open Image Denoise (OIDN) Engine linked successfully.");
        } catch (Throwable t) {
            LOGGER.warn("[JingZero] Intel Open Image Denoise native runtime unavailable: {}", t.getMessage());
        }

        // 8. AI Super-Resolution Backends (NVIDIA DLSS Streamline & Intel XeSS)
        try {
            DlssLoader.load();
            LOGGER.info("[JingZero] NVIDIA DLSS / Streamline SDK linked successfully.");
        } catch (Throwable t) {
            LOGGER.warn("[JingZero] NVIDIA DLSS runtime unavailable (non-NVIDIA or missing DLLs): {}", t.getMessage());
        }

        try {
            XessLoader.load();
            LOGGER.info("[JingZero] Intel XeSS SDK linked successfully.");
        } catch (Throwable t) {
            LOGGER.warn("[JingZero] Intel XeSS runtime unavailable: {}", t.getMessage());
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
                F3Overlay.render(event.getGuiGraphics(), mc.font, width, height, gameInfo, systemInfo);
            }
        }
    }
}
