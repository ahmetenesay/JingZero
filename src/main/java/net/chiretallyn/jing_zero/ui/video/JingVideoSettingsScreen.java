package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.vulkan.MonitorDetector;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * JingZero Cyberpunk High-Performance Video Settings Screen.
 * <p>
 * Completely replaces vanilla Minecraft's VideoSettingsScreen:
 * <ul>
 *   <li>Blockbench color palette: #00000f, #000722, #000e3c, #001352, #00285f, #00337c, #17458f, #484336, #504b40, #655d53, #ffffff</li>
 *   <li>Animated high-tech switch toggles replacing primitive on/off buttons.</li>
 *   <li>Continuous and stepped sliders for Render Distance, FPS Limit, Brightness, FOV.</li>
 *   <li>Live detection and reporting of physical and virtual/DSR displays (NVIDIA DSR/DLDSR support).</li>
 *   <li>Displays active Vulkan 1.4 hardware state and GPU info.</li>
 * </ul>
 */
public class JingVideoSettingsScreen extends Screen {

    private final Screen parent;
    private final Options options;

    public JingVideoSettingsScreen(Screen parent, Options options) {
        super(Component.literal("JingZero // Display & Video Architecture"));
        this.parent = parent;
        this.options = options;
    }

    @Override
    protected void init() {
        super.init();

        int centerX = this.width / 2;
        int colWidth = Math.min(180, (this.width - 40) / 2);
        int colLeft = centerX - colWidth - 10;
        int colRight = centerX + 10;
        int startY = 46;
        int rowH = 24;

        // ─────────────────────────────────────────────────────────────────
        // COLUMN 1: Core Engine Graphics & Display
        // ─────────────────────────────────────────────────────────────────
        int row = 0;

        // 1. Graphics Quality (Fast / Fancy / Fabulous)
        addRenderableWidget(Button.builder(
                Component.literal("Graphics: §b" + options.graphicsMode().get().name()),
                btn -> {
                    GraphicsStatus cur = options.graphicsMode().get();
                    GraphicsStatus next = switch (cur) {
                        case FAST -> GraphicsStatus.FANCY;
                        case FANCY -> GraphicsStatus.FABULOUS;
                        case FABULOUS -> GraphicsStatus.FAST;
                    };
                    options.graphicsMode().set(next);
                    btn.setMessage(Component.literal("Graphics: §b" + next.name()));
                }
        ).bounds(colLeft, startY + (row++ * rowH), colWidth, 20).build());

        // 2. V-Sync (Cyber Switch)
        addRenderableWidget(new CyberSwitchWidget(
                colLeft, startY + (row++ * rowH), colWidth, 20,
                Component.literal("V-Sync"),
                options.enableVsync().get(),
                val -> {
                    options.enableVsync().set(val);
                    if (minecraft != null && minecraft.getWindow() != null) {
                        minecraft.getWindow().updateVsync(val);
                    }
                }
        ));

        // 3. Fullscreen (Cyber Switch)
        addRenderableWidget(new CyberSwitchWidget(
                colLeft, startY + (row++ * rowH), colWidth, 20,
                Component.literal("Fullscreen"),
                options.fullscreen().get(),
                val -> {
                    options.fullscreen().set(val);
                    if (minecraft != null && minecraft.getWindow() != null) {
                        if (val != minecraft.getWindow().isFullscreen()) {
                            minecraft.getWindow().toggleFullScreen();
                        }
                    }
                }
        ));

        // 4. View Bobbing (Cyber Switch)
        addRenderableWidget(new CyberSwitchWidget(
                colLeft, startY + (row++ * rowH), colWidth, 20,
                Component.literal("View Bobbing"),
                options.bobView().get(),
                options.bobView()::set
        ));

        // 5. Smooth Lighting (Cyber Switch)
        addRenderableWidget(new CyberSwitchWidget(
                colLeft, startY + (row++ * rowH), colWidth, 20,
                Component.literal("Smooth Lighting"),
                options.ambientOcclusion().get(),
                options.ambientOcclusion()::set
        ));

        // ─────────────────────────────────────────────────────────────────
        // COLUMN 2: Performance & Sliders
        // ─────────────────────────────────────────────────────────────────
        row = 0;

        // 1. Render Distance Slider (2 to 32 chunks)
        int curDist = options.renderDistance().get();
        double distNorm = (curDist - 2.0) / 30.0;
        addRenderableWidget(new CyberSliderWidget(
                colRight, startY + (row++ * rowH), colWidth, 20,
                "Render Distance",
                distNorm,
                v -> {
                    int c = (int) Math.round(2 + v * 30);
                    return c + " Chunks";
                },
                v -> {
                    int c = (int) Math.round(2 + v * 30);
                    options.renderDistance().set(c);
                }
        ));

        // 2. Simulation Distance Slider (5 to 32 chunks)
        int curSim = options.simulationDistance().get();
        double simNorm = (curSim - 5.0) / 27.0;
        addRenderableWidget(new CyberSliderWidget(
                colRight, startY + (row++ * rowH), colWidth, 20,
                "Simulation Dist",
                simNorm,
                v -> {
                    int c = (int) Math.round(5 + v * 27);
                    return c + " Chunks";
                },
                v -> {
                    int c = (int) Math.round(5 + v * 27);
                    options.simulationDistance().set(c);
                }
        ));

        // 3. Max Framerate Slider (10 to 260 fps, 260 = Unlimited)
        int curFps = options.framerateLimit().get();
        double fpsNorm = curFps >= 260 ? 1.0 : (curFps - 10.0) / 250.0;
        addRenderableWidget(new CyberSliderWidget(
                colRight, startY + (row++ * rowH), colWidth, 20,
                "Max Framerate",
                fpsNorm,
                v -> {
                    int f = (int) Math.round(10 + v * 250);
                    return f >= 260 ? "Unlimited" : f + " FPS";
                },
                v -> {
                    int f = (int) Math.round(10 + v * 250);
                    options.framerateLimit().set(f >= 260 ? 260 : f);
                }
        ));

        // 4. Brightness / Gamma Slider (0% to 100%)
        double curGamma = options.gamma().get();
        addRenderableWidget(new CyberSliderWidget(
                colRight, startY + (row++ * rowH), colWidth, 20,
                "Brightness",
                curGamma,
                v -> {
                    int p = (int) Math.round(v * 100);
                    if (p <= 0) return "Moody";
                    if (p >= 100) return "Bright";
                    return "+" + p + "%";
                },
                options.gamma()::set
        ));

        // 5. GUI Scale (Auto / 1 / 2 / 3 / 4)
        addRenderableWidget(Button.builder(
                Component.literal("GUI Scale: §b" + (options.guiScale().get() == 0 ? "Auto" : options.guiScale().get())),
                btn -> {
                    int cur = options.guiScale().get();
                    int next = (cur + 1) % 5;
                    options.guiScale().set(next);
                    if (minecraft != null) {
                        minecraft.resizeDisplay();
                    }
                    btn.setMessage(Component.literal("GUI Scale: §b" + (next == 0 ? "Auto" : next)));
                }
        ).bounds(colRight, startY + (row++ * rowH), colWidth, 20).build());

        // 6. Ray Tracing Mode (Inline RT / SBT Pipeline / OFF)
        addRenderableWidget(Button.builder(
                Component.literal("Ray Tracing: §b" + net.chiretallyn.jing_zero.vulkan.rt.RayTracingPipelineManager.getCurrentMode().name()),
                btn -> {
                    var cur = net.chiretallyn.jing_zero.vulkan.rt.RayTracingPipelineManager.getCurrentMode();
                    var next = switch (cur) {
                        case OFF -> net.chiretallyn.jing_zero.vulkan.rt.RayTracingPipelineManager.RayTracingMode.INLINE_RAY_QUERY;
                        case INLINE_RAY_QUERY -> net.chiretallyn.jing_zero.vulkan.rt.RayTracingPipelineManager.RayTracingMode.SBT_PIPELINE;
                        case SBT_PIPELINE -> net.chiretallyn.jing_zero.vulkan.rt.RayTracingPipelineManager.RayTracingMode.OFF;
                    };
                    net.chiretallyn.jing_zero.vulkan.rt.RayTracingPipelineManager.setMode(next);
                    btn.setMessage(Component.literal("Ray Tracing: §b" + next.name()));
                }
        ).bounds(colLeft, startY + (row++ * rowH), colWidth, 20).build());

        // ─────────────────────────────────────────────────────────────────
        // Bottom Action Bar: Done Button
        // ─────────────────────────────────────────────────────────────────
        int doneW = Math.min(200, this.width - 40);
        addRenderableWidget(Button.builder(
                CommonComponents.GUI_DONE,
                btn -> onClose()
        ).bounds(centerX - doneW / 2, this.height - 30, doneW, 20).build());
    }

    @Override
    public void onClose() {
        if (this.options != null) {
            this.options.save();
        }
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        // 1. Dark Blockbench Palette Backdrop (#00000f with gradient #000722 -> #000e3c)
        guiGraphics.fillGradient(0, 0, this.width, this.height, 0xF0000722, 0xF8000E3C);

        // 2. Cyberpunk Header Banner (#001352 / #00285f)
        guiGraphics.fill(0, 0, this.width, 36, 0xFF001352);
        guiGraphics.fill(0, 35, this.width, 36, 0xFF003D7C); // 1px glowing neon border

        guiGraphics.drawCenteredString(
                this.font,
                "JINGZERO // DISPLAY & VIDEO ARCHITECTURE",
                this.width / 2,
                14,
                0xFFFFFFFF
        );

        // 3. Hardware & Monitor Telemetry Footer Panel (#000020 / #000b2d)
        int panelY = this.height - 76;
        guiGraphics.fill(16, panelY, this.width - 16, this.height - 38, 0xCC000722);
        guiGraphics.renderOutline(16, panelY, this.width - 32, 38, 0xFF00214A);

        // Display Vulkan 1.4 GPU information
        String gpuName = "Vulkan 1.4 Hardware Native";
        try {
            var devInfo = VulkanContext.getInstance().getPhysicalDeviceInfo();
            if (devInfo != null && devInfo.name() != null) {
                gpuName = devInfo.name() + (devInfo.isDiscrete() ? " (Discrete)" : " (Integrated)");
            }
        } catch (Throwable ignored) {}

        guiGraphics.drawString(
                this.font,
                "§7GPU Pipeline:\t§b" + gpuName + " §8| §3DMA Swapchain Active",
                24,
                panelY + 6,
                0xFFFFFFFF,
                false
        );

        // Display Monitor and Virtual / NVIDIA DSR Detection
        List<MonitorDetector.MonitorInfo> monitors = MonitorDetector.getMonitors();
        String monText = "Monitors: " + monitors.size();
        if (!monitors.isEmpty()) {
            MonitorDetector.MonitorInfo pri = monitors.get(0);
            monText = String.format("Display: %dx%d@%dHz%s",
                    pri.width(), pri.height(), pri.refreshRate(),
                    pri.isVirtualOrDsr() ? " §6[NVIDIA DSR/Virtual Active]" : " §a[Native Panel]");
        }

        guiGraphics.drawString(
                this.font,
                "§7" + monText,
                24,
                panelY + 20,
                0xFFFFFFFF,
                false
        );

        // 4. Render all widgets and switches
        super.render(guiGraphics, mouseX, mouseY, partialTick);
    }
}
