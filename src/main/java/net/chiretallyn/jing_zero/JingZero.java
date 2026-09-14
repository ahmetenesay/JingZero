package net.chiretallyn.jing_zero;

import net.chiretallyn.computesimd.ComputeSIMDLoader;
import net.chiretallyn.dlss.DlssLoader;
import net.chiretallyn.jing_zero.ui.F3Overlay;
import net.chiretallyn.skia.SkiaLoader;
import net.chiretallyn.vulkan.VulkanLoader;
import net.chiretallyn.xess.XessLoader;
import net.minecraft.client.Minecraft;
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

        // 1. Skia 2D Native Vector & Text Rendering Subsystem (Core UI Requirement)
        try {
            SkiaLoader.load();
            net.chiretallyn.jing_zero.font.SkiaFontSystem.init();
            LOGGER.info("[JingZero] Skia 2D Bare-Metal Pipeline & Font System initialized successfully.");
        } catch (Throwable t) {
            LOGGER.error("[JingZero] Failed initializing Skia 2D native library / fonts", t);
        }

        // 2. ComputeSIMD Math & Physics Engine
        try {
            ComputeSIMDLoader.load();
            LOGGER.info("[JingZero] ComputeSIMD Bare-Metal AVX-512/AVX2/NEON Engine linked successfully.");
        } catch (Throwable t) {
            LOGGER.warn("[JingZero] ComputeSIMD native acceleration unavailable: {}", t.getMessage());
        }

        // 3. 3D Graphics Hardware Backend (Vulkan 1.4 Bare-Metal)

        try {
            VulkanLoader.load();
            LOGGER.info("[JingZero] Vulkan 1.4 Bare-Metal runtime linked successfully.");
        } catch (Throwable t) {
            LOGGER.warn("[JingZero] Vulkan native runtime unavailable: {}", t.getMessage());
        }

        // 4. AI Super-Resolution Backends (NVIDIA DLSS Streamline & Intel XeSS)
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
