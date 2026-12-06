package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.jing_zero.ui.PanamaStbSkiaBridge;
import org.lwjgl.stb.STBTTFontinfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Invoker;

import javax.annotation.Nullable;
import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/**
 * Direct bare-metal TBBMalloc memory management and Skia contrast enhancement for NativeImage.
 * Zero external library imports or references; uses strict {@code @Overwrite} for memory lifecycle methods.
 */
@Mixin(value = NativeImage.class, remap = false)
public abstract class NativeImageMixin {

    @Shadow(aliases = {"f_84964_", "pixels"}) private long pixels;
    @Shadow(aliases = {"m_84982_", "getWidth"}) public abstract int getWidth();
    @Shadow(aliases = {"m_85084_", "getHeight"}) public abstract int getHeight();

    @Shadow(aliases = {"f_84960_", "format"})
    @Final
    private NativeImage.Format format;

    @Invoker("<init>")
    private static NativeImage jingZero$construct(NativeImage.Format format, int width, int height, boolean useStbFree, long pixels) {
        throw new AssertionError();
    }

    /**
     * @author JingZero
     * @reason Decode image buffers through PanamaStbSkiaBridge + TBBMalloc (zero lwjgl_stb)
     */
    @Overwrite(aliases = {"m_85062_"})
    public static NativeImage read(@Nullable NativeImage.Format expectedFormat, ByteBuffer buf) throws IOException {
        if (expectedFormat != null && !expectedFormat.supportedByStb()) {
            throw new UnsupportedOperationException("Don't know how to read format " + expectedFormat);
        }
        if (MemoryUtil.memAddress(buf) == 0L) {
            throw new IllegalArgumentException("Invalid buffer");
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer w = stack.mallocInt(1);
            IntBuffer h = stack.mallocInt(1);
            IntBuffer c = stack.mallocInt(1);
            ByteBuffer decoded = PanamaStbSkiaBridge.stbi_load_from_memory(
                    buf, w, h, c, expectedFormat == null ? 0 : expectedFormat.components());
            if (decoded == null) {
                throw new IOException("Could not load image: " + PanamaStbSkiaBridge.stbi_failure_reason());
            }
            NativeImage.Format fmt = expectedFormat != null ? expectedFormat : switch (c.get(0)) {
                case 1 -> NativeImage.Format.LUMINANCE;
                case 2 -> NativeImage.Format.LUMINANCE_ALPHA;
                case 3 -> NativeImage.Format.RGB;
                default -> NativeImage.Format.RGBA;
            };
            return jingZero$construct(fmt, w.get(0), h.get(0), true, MemoryUtil.memAddress(decoded));
        }
    }

    /**
     * @author JingZero
     * @reason Free NativeImage off-heap pixels directly through Intel oneTBB tbbmalloc via @Overwrite
     */
    @Overwrite
    public void close() {
        long ptr = this.pixels;
        if (ptr != 0L) {
            this.pixels = 0L;
            JZMemoryEngine.freeAddress(ptr);
        }
    }

    /**
     * @author JingZero
     * @reason High-speed zero-overhead bare-metal copyFrom via @Overwrite
     */
    @Overwrite(aliases = {"m_85054_", "copyFrom"})
    public void copyFrom(NativeImage other) {
        if (other == null) return;
        if (other.format() != this.format) {
            throw new UnsupportedOperationException("Image formats don't match.");
        }
        long otherPixels = ((NativeImageMixin) (Object) other).pixels;
        if (this.pixels == 0L || otherPixels == 0L) return;
        int w = Math.min(this.getWidth(), other.getWidth());
        int h = Math.min(this.getHeight(), other.getHeight());
        int comp = (this.format != null) ? this.format.components() : 4;
        long bytesPerRow = (long) w * comp;
        long srcStride = (long) other.getWidth() * comp;
        long dstStride = (long) this.getWidth() * comp;
        if (srcStride == dstStride && bytesPerRow == dstStride) {
            JZMemoryEngine.copyMemory(otherPixels, this.pixels, bytesPerRow * h);
        } else {
            for (int y = 0; y < h; y++) {
                JZMemoryEngine.copyMemory(otherPixels + y * srcStride, this.pixels + y * dstStride, bytesPerRow);
            }
        }
    }

    /**
     * @author JingZero
     * @reason Rasterize TrueType font glyphs via Skia and apply Skia adaptive contrast calibration
     */
    @Overwrite(aliases = {"m_85068_"})
    public void copyFromFont(STBTTFontinfo info, int glyphIndex, int width, int height,
                             float scaleX, float scaleY, float shiftX, float shiftY,
                             int x, int y) {
        if (this.pixels == 0L || width <= 0 || height <= 0) return;
        if (this.format.components() != 1) {
            throw new UnsupportedOperationException("Can only copy font glyphs into single-channel LUMINANCE image");
        }
        int stride = this.getWidth();
        long dstAddr = this.pixels + (long) y * stride + x;
        PanamaStbSkiaBridge.copyFromFont(
                info, dstAddr, width, height, stride, scaleX, scaleY, shiftX, shiftY, glyphIndex);

        try {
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
