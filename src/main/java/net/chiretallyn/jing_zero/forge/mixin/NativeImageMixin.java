package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

@Mixin(value = NativeImage.class, remap = false)
public abstract class NativeImageMixin {

    @Shadow(aliases = {"f_84964_", "pixels"}) private long pixels;
    @Shadow(aliases = {"m_84982_", "getWidth"}) public abstract int getWidth();
    @Shadow(aliases = {"m_85084_", "getHeight"}) public abstract int getHeight();

    @Redirect(
            method = "<init>(Lcom/mojang/blaze3d/platform/NativeImage$Format;IIZ)V",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/system/MemoryUtil;nmemCalloc(JJ)J"),
            require = 0
    )
    private long redirectCallocPixels(long num, long size) {
        return JZMemoryEngine.callocRaw(num, size);
    }

    @Redirect(
            method = "<init>(Lcom/mojang/blaze3d/platform/NativeImage$Format;IIZ)V",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/system/MemoryUtil;nmemAlloc(J)J"),
            require = 0
    )
    private long redirectAllocPixels(long size) {
        return JZMemoryEngine.mallocRaw(size);
    }

    @Redirect(
            method = "close",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/system/MemoryUtil;nmemFree(J)V"),
            require = 0
    )
    private void redirectFreePixels(long address) {
        JZMemoryEngine.freeAddress(address);
    }

    @Redirect(
            method = "close",
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/stb/STBImage;nstbi_image_free(J)V"),
            require = 0
    )
    private void redirectStbFreePixels(long address) {
        JZMemoryEngine.freeAddress(address);
    }

    @Redirect(
            method = {"copyFrom", "m_85055_"},
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/system/MemoryUtil;memCopy(JJJ)V"),
            require = 0
    )
    private void redirectMemCopy(long src, long dst, long bytes) {
        JZMemoryEngine.copyMemory(src, dst, bytes);
    }

    @Inject(method = {"copyFromFont", "m_85068_"}, at = @At("TAIL"), require = 0)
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
            //    silky-smooth vector anti-aliasing curves.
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
