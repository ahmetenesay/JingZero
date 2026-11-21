package net.chiretallyn.jing_zero.ui;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.BlockHitResult;

import java.util.List;

/**
 * JingZero Dual-Pane F3 Telemetry & Live Hardware Monitor
 * Fully adapts the user's C# TelemetryOverlay (CSGL/GUnicall/D2D) into Java
 * Pure Project Panama FFM & Vulkan 2D pipeline (Zero LWJGL).
 */
public class F3Overlay {

    public static final ResourceLocation FRAME_TEXTURE_ID = ResourceLocation.fromNamespaceAndPath("jing_zero", "textures/gui_f3/telemetry_frame.png");
    public static final ResourceLocation OVERLAY_TEXTURE_ID = ResourceLocation.fromNamespaceAndPath("jing_zero", "textures/gui_f3/telemetry_content.png");

    private static int currentW = 0;
    private static int currentH = 0;
    private static TelemetryOverlay telemetryOverlay;
    private static SkiaTexture overlayTexture;
    private static long lastRenderTime = 0;

    private static void ensureResolution(Minecraft mc, int physW, int physH) {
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

            mc.getTextureManager().register(OVERLAY_TEXTURE_ID, overlayTexture);
        }
    }

    /**
     * Returns the current active {@link TelemetryOverlay} instance, or {@code null} if
     * it has not been initialised yet (before the first F3 render frame).
     *
     * <p>Used by {@link net.chiretallyn.jing_zero.font.SkiaTextRenderer} to draw
     * all in-game GUI text through the Skia pipeline.
     */
    public static TelemetryOverlay getTelemetryOverlay() {
        return telemetryOverlay;
    }

    public static void render(GuiGraphics guiGraphics, Font font, int screenWidth, int screenHeight) {
        render(guiGraphics, font, screenWidth, screenHeight, null, null);
    }

    public static void render(GuiGraphics guiGraphics, Font font, int screenWidth, int screenHeight, List<String> gameInfo, List<String> systemInfo) {
        Minecraft mc = Minecraft.getInstance();
        com.mojang.blaze3d.platform.Window window = mc.getWindow();
        if (window == null) return;

        double guiScale = window.getGuiScale();
        int physW = window.getWidth();
        int physH = window.getHeight();

        try {
            var vkCtx = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance();
            if (!vkCtx.isInitialized() && window.getWindow() != 0L) {
                vkCtx.init(window.getWindow(), physW, physH);
            }
        } catch (Throwable ignored) {}

        ensureResolution(mc, physW, physH);

        // Render synchronized with game render loop (unthrottled / 1ms response)
        {
            // 1. Populate TelemetryData with real physical runtime values
            TelemetryOverlay.TelemetryData data = new TelemetryOverlay.TelemetryData();
            data.screenWidth = physW;
            data.screenHeight = physH;
            data.physicalWidth = physW;
            data.physicalHeight = physH;
            data.fps = mc.getFps();

            // Forward real Minecraft F3 outputs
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
                    var key = net.minecraftforge.registries.ForgeRegistries.BLOCKS.getKey(level.getBlockState(bHit.getBlockPos()).getBlock());
                    data.activeBlockName = key != null ? key.toString() : "None";
                } else {
                    data.activeBlockName = "None";
                }
            }

            // 2. Render complete C# UI layout into off-screen buffer at native physical resolution (<1ms)
            telemetryOverlay.renderOverlay(data);

            // 3. Upload native off-heap pixels via Panama FFM + Vulkan 2D DMA (Zero LWJGL)
            overlayTexture.updateAndUpload(telemetryOverlay.getPixelBuffer());
        }

        // 4. Composite 1:1 onto screen completely decoupled from Minecraft's GUI scale
        guiGraphics.flush();

        PoseStack poseStack = guiGraphics.pose();
        poseStack.pushPose();

        float invScale = (float) (1.0 / guiScale);
        poseStack.scale(invScale, invScale, 1.0f);

        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        // 1. Blit Cyber Telemetry Frame background
        guiGraphics.blit(FRAME_TEXTURE_ID, 0, 0, physW, physH, 0.0f, 0.0f, 5504, 3072, 5504, 3072);

        // 2. Blit 100% transparent vector Skia HUD on top only once Vulkan descriptor is ready
        if (overlayTexture != null && overlayTexture.isInitialized()) {
            guiGraphics.blit(OVERLAY_TEXTURE_ID, 0, 0, physW, physH, 0.0f, 0.0f, physW, physH, physW, physH);
        }

        guiGraphics.flush();
        poseStack.popPose();

        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.disableBlend();
        RenderSystem.depthMask(true);
    }
}
