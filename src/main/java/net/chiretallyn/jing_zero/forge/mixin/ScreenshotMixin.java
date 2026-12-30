package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import net.chiretallyn.jing_zero.shader.OidnPhotoDenoiser;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.minecraft.client.Screenshot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * <h1>ScreenshotMixin</h1>
 * Replaces Minecraft's OpenGL {@code _readPixels} / {@code downloadTexture} screenshot path
 * (which returns an all-black buffer in Pure Vulkan 1.4 bare-metal mode) with a direct
 * Vulkan swapchain readback via {@link VulkanContext#captureLastPresentedFrameAbgr(int[])}.
 * <p>
 * When {@link OidnPhotoDenoiser} Photo Mode is enabled ({@code denoiserDevice == 1}),
 * Intel OIDN {@code "RT"} runs strictly <b>ON TOP OF</b> the already GPU-denoised frame
 * (never on raw 1-SPP noisy frames).
 */
@Mixin(value = Screenshot.class, remap = false)
public abstract class ScreenshotMixin {

    @Inject(method = {"takeScreenshot", "m_92281_"}, at = @At("HEAD"), cancellable = true)
    private static void jingZero$captureVulkanScreenshot(
            RenderTarget renderTarget,
            CallbackInfoReturnable<NativeImage> cir) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized()) {
            return;
        }
        int[] dims = new int[2];
        int[] abgr = ctx.captureLastPresentedFrameAbgr(dims);
        if (abgr == null || dims[0] <= 0 || dims[1] <= 0) {
            return;
        }
        int w = dims[0];
        int h = dims[1];

        // Optional Intel OIDN "RT" post-refinement strictly ON TOP of the GPU-denoised image
        OidnPhotoDenoiser oidn = OidnPhotoDenoiser.getInstance();
        if (oidn.isPhotoModeEnabled()) {
            long oidnStart = System.nanoTime();
            int count = w * h;
            float[] linearIn = new float[count * 3];
            float[] linearOut = new float[count * 3];
            for (int i = 0; i < count; i++) {
                int p = abgr[i];
                float r = (p & 0xFF) / 255.0f;
                float g = ((p >>> 8) & 0xFF) / 255.0f;
                float b = ((p >>> 16) & 0xFF) / 255.0f;
                int o = i * 3;
                linearIn[o] = srgbToLinear(r);
                linearIn[o + 1] = srgbToLinear(g);
                linearIn[o + 2] = srgbToLinear(b);
            }
            if (oidn.denoiseHdrRgb32(linearIn, linearOut, w, h)) {
                double ms = (System.nanoTime() - oidnStart) * 1.0e-6;
                org.apache.logging.log4j.LogManager.getLogger("JingZero-OIDN")
                        .info("[ScreenshotMixin] OIDN {} ({}) denoised {}x{} screenshot in {} ms.",
                                OidnPhotoDenoiser.deviceTypeLabel(oidn.getActiveDeviceType()),
                                oidn.getActiveDeviceName(), w, h, String.format(java.util.Locale.ROOT, "%.1f", ms));
                for (int i = 0; i < count; i++) {
                    int o = i * 3;
                    int r = Math.max(0, Math.min(255, Math.round(linearToSrgb(linearOut[o]) * 255.0f)));
                    int g = Math.max(0, Math.min(255, Math.round(linearToSrgb(linearOut[o + 1]) * 255.0f)));
                    int b = Math.max(0, Math.min(255, Math.round(linearToSrgb(linearOut[o + 2]) * 255.0f)));
                    abgr[i] = (0xFF << 24) | (b << 16) | (g << 8) | r;
                }
            }
        }

        NativeImage img = new NativeImage(NativeImage.Format.RGBA, w, h, false);
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                img.setPixelRGBA(x, y, abgr[row + x]);
            }
        }
        cir.setReturnValue(img);
    }

    private static float srgbToLinear(float c) {
        return (c <= 0.04045f) ? (c / 12.92f) : (float) Math.pow((c + 0.055f) / 1.055f, 2.4);
    }

    private static float linearToSrgb(float c) {
        float v = Math.max(0.0f, Math.min(1.0f, c));
        return (v <= 0.0031308f) ? (v * 12.92f) : (1.055f * (float) Math.pow(v, 1.0 / 2.4) - 0.055f);
    }
}
