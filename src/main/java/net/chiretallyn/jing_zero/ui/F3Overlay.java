package net.chiretallyn.jing_zero.ui;

import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.BlockHitResult;

import java.util.List;

/**
 * JingZero Dual-Pane F3 Telemetry &amp; Live Hardware Monitor.
 * <p>
 * 100% Pure Skia + Vulkan 1.4 pipeline:
 * <ul>
 *   <li>{@code telemetry_frame.png} (5504x3072) is decoded &amp; pre-baked by native Skia
 *       ({@link SkiaImagePipeline}) inside {@link TelemetryOverlay} with 16x Anisotropic sampling.</li>
 *   <li>All telemetry graphs, vector panels, and League Spartan typography render directly on top of
 *       the Skia-baked frame into the SAME off-heap {@link net.chiretallyn.skia.SkiaSurface}.</li>
 *   <li>The unified Skia buffer uploads via zero-stall batched Vulkan DMA and composites in a SINGLE
 *       {@link VulkanDrawBridge#recordSkiaTexturedQuad} call — ZERO {@code guiGraphics.blit}, ZERO
 *       Blaze3D {@code PoseStack} or OpenGL state calls.</li>
 * </ul>
 */
public class F3Overlay {

    public static final ResourceLocation FRAME_TEXTURE_ID = ResourceLocation.fromNamespaceAndPath("jing_zero", "textures/gui_f3/telemetry_frame.png");
    public static final ResourceLocation OVERLAY_TEXTURE_ID = ResourceLocation.fromNamespaceAndPath("jing_zero", "textures/gui_f3/telemetry_content.png");

    private static int currentW = 0;
    private static int currentH = 0;
    private static TelemetryOverlay telemetryOverlay;
    private static SkiaTexture overlayTexture;

    private static void ensureResolution(int physW, int physH) {
        if (telemetryOverlay == null || overlayTexture == null || currentW != physW || currentH != physH) {
            if (telemetryOverlay != null) {
                try { telemetryOverlay.close(); } catch (Throwable ignored) {}
            }
            if (overlayTexture != null) {
                try { overlayTexture.close(); } catch (Throwable ignored) {}
            }

            currentW = physW;
            currentH = physH;
            telemetryOverlay = new TelemetryOverlay(physW, physH);
            overlayTexture = new SkiaTexture(physW, physH);
        }
    }

    /**
     * Returns the current active {@link TelemetryOverlay} instance, or {@code null} if
     * it has not been initialised yet (before the first F3 render frame).
     */
    public static TelemetryOverlay getTelemetryOverlay() {
        return telemetryOverlay;
    }

    public static void render(GuiGraphics guiGraphics, Font font, int screenWidth, int screenHeight) {
        render(guiGraphics, font, screenWidth, screenHeight, null, null);
    }

    public static void render(GuiGraphics guiGraphics, Font font, int screenWidth, int screenHeight,
                              List<String> gameInfo, List<String> systemInfo) {
        Minecraft mc = Minecraft.getInstance();
        com.mojang.blaze3d.platform.Window window = mc.getWindow();
        if (window == null) return;

        int physW = window.getWidth();
        int physH = window.getHeight();
        if (physW <= 0 || physH <= 0) return;

        JZTelemetryController.tick(mc.options.renderDebug);
        if (!JZTelemetryController.shouldRenderOverlay()) return;

        try {
            VulkanContext vkCtx = VulkanContext.getInstance();
            if (!vkCtx.isInitialized() && window.getWindow() != 0L) {
                vkCtx.init(window.getWindow(), physW, physH);
            }
        } catch (Throwable ignored) {}

        ensureResolution(physW, physH);

        // 1. Populate TelemetryData with live hardware & Minecraft runtime values
        TelemetryOverlay.TelemetryData data = new TelemetryOverlay.TelemetryData();
        data.screenWidth = physW;
        data.screenHeight = physH;
        data.physicalWidth = physW;
        data.physicalHeight = physH;
        data.fps = mc.getFps();

        if (gameInfo != null) data.gameInfo.addAll(gameInfo);
        if (systemInfo != null) data.systemInfo.addAll(systemInfo);

        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;

        if (player != null && level != null) {
            data.playerX = player.getX();
            data.playerY = player.getY();
            data.playerZ = player.getZ();
            data.yaw = Math.toRadians(player.getYRot());
            data.pitch = Math.toRadians(player.getXRot());
            data.flyMode = player.getAbilities().flying;
            data.flySpeed = player.getAbilities().getFlyingSpeed();
            data.isSpectator = player.isSpectator();
            data.selectedSlot = player.getInventory().selected;
            data.chunkX = player.chunkPosition().x;
            data.chunkZ = player.chunkPosition().z;
            data.timeOfDay = (level.getDayTime() % 24000L) / 24000.0f;
            data.moonPhase = level.getMoonPhase() % 8;

            if (mc.hitResult instanceof BlockHitResult bHit && bHit.getType() == BlockHitResult.Type.BLOCK) {
                var key = net.minecraftforge.registries.ForgeRegistries.BLOCKS.getKey(
                        level.getBlockState(bHit.getBlockPos()).getBlock());
                data.activeBlockName = key != null ? key.toString() : "None";
            } else {
                data.activeBlockName = "None";
            }
        }

        // 2. Render unified Skia telemetry_frame.png + live vector HUD into off-heap SkiaSurface
        telemetryOverlay.renderOverlay(data);

        // 3. Upload native off-heap Skia pixels via zero-stall batched Vulkan DMA
        overlayTexture.updateAndUpload(telemetryOverlay.getPixelBuffer());

        // 4. Composite directly via Bare-Metal Vulkan quad (ZERO guiGraphics.blit, ZERO Blaze3D)
        if (overlayTexture.isInitialized()) {
            if (guiGraphics != null) {
                guiGraphics.flush();
            }
            VulkanDrawBridge.getInstance().recordSkiaTexturedQuad(
                    overlayTexture.getVulkanTextureId(),
                    0.0f, 0.0f,
                    (float) screenWidth, (float) screenHeight,
                    screenWidth, screenHeight);
        }
    }
}
