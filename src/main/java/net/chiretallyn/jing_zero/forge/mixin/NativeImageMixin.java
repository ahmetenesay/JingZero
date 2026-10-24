package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Direct bare-metal memory management and Skia contrast enhancement for NativeImage.
 * Zero external library imports or references.
 */
@Mixin(value = NativeImage.class, remap = false)
public abstract class NativeImageMixin {

    @Shadow(aliases = {"f_84964_", "pixels"}) private long pixels;
    @Shadow(aliases = {"m_84982_", "getWidth"}) public abstract int getWidth();
    @Shadow(aliases = {"m_85084_", "getHeight"}) public abstract int getHeight();
    @Shadow(aliases = {"f_84961_", "format"}) private NativeImage.Format format;

    @Unique
    private java.lang.ref.Cleaner.Cleanable cleaner;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void onInit(CallbackInfo ci) {
        if (this.pixels != 0L && this.cleaner == null) {
            int comp = (this.format != null) ? this.format.components() : 4;
            long size = (long) this.getWidth() * this.getHeight() * comp;
            this.cleaner = net.chiretallyn.jing_zero.memory.VulkanVramCleaner.registerOffHeap(this, this.pixels, size);
        }
    }

    @Inject(method = "close", at = @At("HEAD"), cancellable = true)
    private void onClose(CallbackInfo ci) {
        if (this.cleaner != null) {
            this.cleaner.clean();
            this.cleaner = null;
            this.pixels = 0L;
        } else if (this.pixels != 0L) {
            JZMemoryEngine.freeAddress(this.pixels);
            this.pixels = 0L;
        }
        ci.cancel();
    }

    @Inject(method = {"copyFrom", "m_85055_"}, at = @At("HEAD"), cancellable = true)
    private void onCopyFrom(NativeImage other, CallbackInfo ci) {
        ci.cancel();
        if (other == null) return;
        int w = Math.min(this.getWidth(), other.getWidth());
        int h = Math.min(this.getHeight(), other.getHeight());
        int comp = (this.format != null) ? this.format.components() : 4;
        long bytesPerRow = (long) w * comp;
        long srcStride = (long) other.getWidth() * comp;
        long dstStride = (long) this.getWidth() * comp;
        for (int y = 0; y < h; y++) {
            JZMemoryEngine.copyMemory(((NativeImageMixin) (Object) other).pixels + y * srcStride, this.pixels + y * dstStride, bytesPerRow);
        }
    }

    @Inject(method = {"copyFromFont", "m_85068_"}, at = @At("TAIL"))
    private void onCopyFromFont(@Coerce Object fontInfo, int glyphIndex, int width, int height,
                                float scaleX, float scaleY, float shiftX, float shiftY,
                                int x, int y, CallbackInfo ci) {
        if (this.pixels == 0 || width <= 0 || height <= 0) return;

        try {
            int stride = this.getWidth();
            MemorySegment seg = MemorySegment.ofAddress(this.pixels)
                .reinterpret((long) stride * (y + height));

            // Skia Native Adaptive Contrast Calibration:
            // 1. Noise Floor Threshold (<18): Clamps stray subpixel alpha to 0, completely
            //    eliminating fuzzy halos and ugly background color bleeding.
            // 2. High-Opacity Core (>=225): Snaps glyph stems to 255 for razor-sharp, punchy legibility.
            // 3. Skia High-Contrast Gamma Curve (0.72 power): Enhances edge contrast while maintaining
            //    silky-smooth vector antialiasing curves.
            for (int r = 0; r < height; r++) {
                long rowOffset = (long) (y + r) * stride + x;
                for (int c = 0; c < width; c++) {
                    long pixelOffset = rowOffset + c;
                    int val = seg.get(ValueLayout.JAVA_BYTE, pixelOffset) & 0xFF;

                    if (val == 0) continue;

                    if (val < 18) {
                        seg.set(ValueLayout.JAVA_BYTE, pixelOffset, (byte) 0);
                    } else if (val >= 225) {
                        seg.set(ValueLayout.JAVA_BYTE, pixelOffset, (byte) 255);
                    } else {
                        double norm = (val - 18.0) / (225.0 - 18.0);
                        double enhanced = Math.pow(norm, 0.72);
                        int finalVal = (int) Math.round(enhanced * 255.0);
                        if (finalVal > 255) finalVal = 255;
                        if (finalVal < 0) finalVal = 0;
                        seg.set(ValueLayout.JAVA_BYTE, pixelOffset, (byte) finalVal);
                    }
                }
            }
        } catch (Throwable ignored) {}
    }
}
