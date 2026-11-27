package net.chiretallyn.jing_zero.ui;

import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.chiretallyn.jing_zero.ui.video.JZVideoPalette;
import net.chiretallyn.jing_zero.vulkan.VulkanCapabilityLadder;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;

/**
 * Pure Skia 2D + Vulkan 1.4 Mojang Studios Splash Screen Renderer.
 * <p>
 * Replaces legacy OpenGL/DisplayWindow early splash draws during startup and
 * resource reloads with crisp Gaussian-feathered Skia vectors rendered into
 * {@link Skia2DRenderer} using the strict 31-color Acacia Bark &amp; Dark Diamond Blue {@link JZVideoPalette}.
 * Zero {@code org.lwjgl}, zero {@code org.joml}, zero {@code java.awt}.
 */
public final class JingZeroSplashRenderer {

    private static float smoothedProgress = 0.0f;

    private JingZeroSplashRenderer() {}

    public static void resetProgress() {
        smoothedProgress = 0.0f;
    }

    /**
     * Renders the Skia + Vulkan Mojang Studios splash screen.
     *
     * @return {@code true} if Skia + Vulkan rendered the frame cleanly
     */
    public static boolean renderMojangSplash(int guiW, int guiH, float targetProgress, float fadeAlpha, boolean isForgeStartup) {
        if (guiW <= 0 || guiH <= 0 || fadeAlpha <= 0.01f) {
            return false;
        }
        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (!skia.isVectorUiReady() || !VulkanContext.getInstance().isInitialized()) {
            return false;
        }

        float clampedTarget = Math.max(0.0f, Math.min(1.0f, targetProgress));
        if (clampedTarget < smoothedProgress * 0.25f) {
            smoothedProgress = clampedTarget;
        } else {
            smoothedProgress += (clampedTarget - smoothedProgress) * 0.20f;
        }
        float displayProgress = Math.max(0.0f, Math.min(1.0f, Math.max(clampedTarget * 0.92f, smoothedProgress)));

        // 1. Full-screen Acacia dark bark backdrop modulated cleanly by fade alpha
        skia.drawVectorRect(0.0f, 0.0f, guiW, guiH, scaleAlpha(JZVideoPalette.PALETTE_484336, fadeAlpha));

        float cx = guiW * 0.5f;
        float cy = guiH * 0.5f;

        // 2. Ambient Diamond-Blue Gaussian glow behind the center Mojang Studios card
        float haloW = Math.min(guiW * 0.78f, 380.0f);
        float haloH = 112.0f;
        skia.drawVectorGaussianBlurBox(
                cx - haloW * 0.5f, cy - 64.0f, haloW, haloH, 14.0f,
                scaleAlpha(JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_000F5C, 190), fadeAlpha),
                20.0f);

        // Subtle architectural top & bottom framing hairlines
        float lineSpan = Math.min(guiW * 0.62f, 320.0f);
        skia.drawVectorLine(cx - lineSpan * 0.5f, cy - 72.0f, cx + lineSpan * 0.5f, cy - 72.0f,
                scaleAlpha(JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_655D53, 180), fadeAlpha), 1.0f);
        skia.drawVectorLine(cx - lineSpan * 0.5f, cy + 56.0f, cx + lineSpan * 0.5f, cy + 56.0f,
                scaleAlpha(JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_655D53, 180), fadeAlpha), 1.0f);

        // 3. Center Mojang Studios Brand Card
        float cardW = Math.min(guiW * 0.68f, 310.0f);
        float cardH = 66.0f;
        float cardX = cx - cardW * 0.5f;
        float cardY = cy - 54.0f;
        skia.drawVectorCard(
                cardX, cardY, cardW, cardH, 8.0f,
                scaleAlpha(JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_504B40, 232), fadeAlpha),
                scaleAlpha(JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_003D7C, 220), fadeAlpha),
                1.2f, true);

        // Stylized geometric vector emblem inside left of brand card
        float embX = cardX + 16.0f;
        float embY = cardY + 15.0f;
        skia.drawVectorCard(embX, embY, 22.0f, 22.0f, 4.0f,
                scaleAlpha(JZVideoPalette.PALETTE_000F5C, fadeAlpha),
                scaleAlpha(JZVideoPalette.PALETTE_17458F, fadeAlpha), 1.0f, false);
        skia.drawVectorCard(embX + 10.0f, embY + 10.0f, 22.0f, 22.0f, 4.0f,
                scaleAlpha(JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_003D7C, 220), fadeAlpha),
                scaleAlpha(JZVideoPalette.PALETTE_8D8477, fadeAlpha), 0.9f, false);

        // Brand Typography
        float textX = embX + 44.0f;
        skia.drawText("MOJANG STUDIOS", textX, cardY + 14.0f,
                scaleAlpha(JZVideoPalette.PALETTE_8D8477, fadeAlpha), true, true);

        skia.drawVectorCard(textX, cardY + 30.0f, 152.0f, 14.0f, 3.0f,
                scaleAlpha(JZVideoPalette.PALETTE_000F5C, fadeAlpha),
                scaleAlpha(JZVideoPalette.PALETTE_17458F, fadeAlpha), 0.8f, false);
        skia.drawText("JINGZERO · VULKAN 1.4", textX + 7.0f, cardY + 32.5f,
                scaleAlpha(JZVideoPalette.PALETTE_8D8477, fadeAlpha), true, false);

        String stageText = isForgeStartup ? "Kaynaklar & Native Motor Hazırlanıyor..." : "Kaynak Paketleri Yeniden Yükleniyor...";
        skia.drawText(stageText, textX, cardY + 49.0f,
                scaleAlpha(JZVideoPalette.PALETTE_7B7368, fadeAlpha), false, true);

        // 4. Smooth Progress Bar + Percentage
        float barW = Math.min(guiW * 0.64f, 300.0f);
        float barH = 12.0f;
        float barX = cx - barW * 0.5f;
        float barY = cy + 26.0f;

        skia.drawVectorCard(
                barX, barY, barW, barH, 4.0f,
                scaleAlpha(JZVideoPalette.PALETTE_524C40, fadeAlpha),
                scaleAlpha(JZVideoPalette.PALETTE_655D53, fadeAlpha), 1.0f, false);

        float innerW = Math.max(0.0f, (barW - 4.0f) * displayProgress);
        if (innerW >= 3.0f) {
            skia.drawVectorRoundRect(
                    barX + 2.0f, barY + 2.0f, innerW, barH - 4.0f, 3.0f,
                    scaleAlpha(JZVideoPalette.PALETTE_003D7C, fadeAlpha));
            skia.drawVectorRoundRect(
                    barX + 2.0f, barY + 2.0f, innerW, Math.max(2.0f, (barH - 4.0f) * 0.45f), 2.0f,
                    scaleAlpha(JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_17458F, 210), fadeAlpha));
        }

        String pctText = Math.round(displayProgress * 100.0f) + "%";
        float pctW = skia.measureTextWidth(pctText);
        skia.drawText(pctText, cx - pctW * 0.5f, barY + barH + 5.0f,
                scaleAlpha(JZVideoPalette.PALETTE_8D8477, fadeAlpha), true, true);

        // 5. Live Vulkan / ICD / Shaderc Status Footer
        String footer = buildVulkanTelemetryLine();
        float footerW = skia.measureTextWidth(footer);
        skia.drawText(footer, cx - footerW * 0.5f, guiH - 22.0f,
                scaleAlpha(JZVideoPalette.PALETTE_7A7164, fadeAlpha), false, true);

        return true;
    }

    private static String buildVulkanTelemetryLine() {
        VulkanContext ctx = VulkanContext.getInstance();
        String gpu = (ctx.getPhysicalDeviceInfo() != null)
                ? ctx.getPhysicalDeviceInfo().name()
                : "Vulkan Device";
        if (gpu.length() > 36) {
            gpu = gpu.substring(0, 33) + "...";
        }
        var report = VulkanCapabilityLadder.getActiveReport();
        String tierStr = (report != null) ? ("Tier " + report.activeTier().getLevel()) : "Vulkan";
        String shaderStr = (JZVideoConfig.getInstance().shaderCompileType == 1) ? "Shaderc JIT" : "SPV";
        int icdCount = VulkanFastCmd.getDirectIcdBoundCount();
        return gpu + "  |  " + tierStr + "  |  ICD Fast-Path (" + icdCount + ")  |  " + shaderStr;
    }

    private static int scaleAlpha(int argb, float fade) {
        int a = (argb >>> 24) & 0xFF;
        int scaledA = Math.max(0, Math.min(255, Math.round(a * Math.max(0.0f, Math.min(1.0f, fade)))));
        return (scaledA << 24) | (argb & 0x00FFFFFF);
    }
}
