package net.chiretallyn.jing_zero.ui;

import com.mojang.blaze3d.font.GlyphInfo;
import com.mojang.blaze3d.font.SheetGlyphInfo;
import com.mojang.blaze3d.platform.NativeImage;
import net.chiretallyn.jing_zero.font.SkiaFontSystem;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.skia.Skia;
import net.chiretallyn.skia.SkiaFastCanvas;
import net.chiretallyn.skia.SkiaLoader;
import net.chiretallyn.skia.core.SkCanvas_h;
import net.chiretallyn.skia.core.SkData_h;
import net.chiretallyn.skia.core.SkFontMgr_h;
import net.chiretallyn.skia.core.SkFont_h;
import net.chiretallyn.skia.core.SkImageInfo_h;
import net.chiretallyn.skia.core.SkPaint_h;
import net.chiretallyn.skia.core.SkSurface_h;
import net.chiretallyn.skia.core.SkTextBlob_h;
import net.chiretallyn.skia.core.SkTypeface_h;
import org.lwjgl.stb.STBTTFontinfo;
import org.lwjgl.system.MemoryUtil;

import java.io.ByteArrayOutputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;
import java.util.zip.Inflater;

/**
 * Pure Skia + Panama FFM + TBBMalloc replacement for {@code org.lwjgl.stb.STBImage},
 * {@code org.lwjgl.stb.STBTruetype}, and {@code org.lwjgl.stb.STBTTFontinfo} calls
 * inside {@code com.mojang.*} and {@code net.minecraft.*}.
 *
 * <p>Zero {@code lwjgl_stb.dll} native calls, zero {@code java.awt}, zero {@code javax.imageio}.
 */
public final class PanamaStbSkiaBridge {

    private static final int SK_TEXT_ENCODING_GLYPH_ID = 3;
    private static final LongAdder SKIA_FONT_CALLS = new LongAdder();
    private static final LongAdder SKIA_IMAGE_CALLS = new LongAdder();
    private static final Map<Long, SkiaFontEntry> FONT_REGISTRY = new ConcurrentHashMap<>();
    private static volatile String lastFailureReason = "";

    private PanamaStbSkiaBridge() {
    }

    public static long getSkiaFontCallCount() {
        return SKIA_FONT_CALLS.sum();
    }

    public static long getSkiaImageCallCount() {
        return SKIA_IMAGE_CALLS.sum();
    }

    public static STBTTFontinfo stbttFontinfoMalloc() {
        SKIA_FONT_CALLS.increment();
        long ptr = JZMemoryEngine.mallocRaw(STBTTFontinfo.SIZEOF);
        return STBTTFontinfo.create(ptr);
    }

    // =========================================================================
    // 1. STBTruetype & STBTTFontinfo -> Skia SkTypeface / SkFont / SkCanvas
    // =========================================================================

    public static STBTTFontinfo stbttFontinfoCalloc() {
        SKIA_FONT_CALLS.increment();
        long ptr = JZMemoryEngine.callocRaw(1L, STBTTFontinfo.SIZEOF);
        return STBTTFontinfo.create(ptr);
    }

    public static void stbttFontinfoFree(STBTTFontinfo info) {
        SKIA_FONT_CALLS.increment();
        if (info == null) return;
        long addr = info.address();
        if (addr != 0L) {
            SkiaFontEntry entry = FONT_REGISTRY.remove(addr);
            if (entry != null) {
                try {
                    entry.arena.close();
                } catch (Throwable ignored) {
                }
            }
            JZMemoryEngine.freeAddress(addr);
        }
    }

    public static boolean stbtt_InitFont(STBTTFontinfo info, ByteBuffer data) {
        SKIA_FONT_CALLS.increment();
        if (info == null || data == null || !data.hasRemaining()) {
            return false;
        }
        try {
            SkiaLoader.load();
            MemorySegment fontMgr = SkiaFontSystem.getFontMgrHandle();
            if (fontMgr == null || fontMgr.equals(MemorySegment.NULL)) {
                return false;
            }
            int len = data.remaining();
            byte[] bytes = new byte[len];
            int pos = data.position();
            data.get(bytes);
            data.position(pos);

            Arena arena = Arena.ofShared();
            MemorySegment raw = arena.allocate(len);
            MemorySegment.copy(bytes, 0, raw, ValueLayout.JAVA_BYTE, 0, len);
            MemorySegment skData = SkData_h.SkData_MakeWithCopy(raw, len);
            if (skData == null || skData.equals(MemorySegment.NULL)) {
                arena.close();
                return false;
            }
            MemorySegment typeface;
            try {
                typeface = SkFontMgr_h.SkFontMgr_makeFromData(fontMgr, skData, 0);
            } finally {
                SkiaFastCanvas.skDataUnref(skData.address());
            }
            if (typeface == null || typeface.equals(MemorySegment.NULL)) {
                arena.close();
                return false;
            }

            int upem = SkTypeface_h.SkTypeface_getUnitsPerEm(typeface);
            if (upem <= 0) {
                upem = 1000;
            }
            MemorySegment font = arena.allocate(128L, 16L);
            Skia.SkFont_setTypeface(font, typeface);
            Skia.SkFont_setSize(font, (float) upem);
            Skia.SkFont_setScaleX(font, 1.0f);
            Skia.SkFont_setSubpixel(font, true);
            Skia.SkFont_setBaselineSnap(font, false);
            Skia.SkFont_setLinearMetrics(font, true);
            SkFont_h.SkFont_setEdging(font, 1); // kAntiAlias

            MemorySegment metrics = arena.allocate(128);
            SkFont_h.SkFont_getMetrics(font, metrics);
            float fAscent = metrics.get(ValueLayout.JAVA_FLOAT, 8L);
            float fDescent = metrics.get(ValueLayout.JAVA_FLOAT, 12L);
            float fLeading = metrics.get(ValueLayout.JAVA_FLOAT, 20L);

            // In Skia, fAscent is negative and fDescent is positive.
            // In stbtt, ascent is positive, descent is negative.
            int ascent = Math.max(1, Math.round(-fAscent));
            int descent = Math.min(0, -Math.round(fDescent));
            int lineGap = Math.max(0, Math.round(fLeading));

            FONT_REGISTRY.put(info.address(), new SkiaFontEntry(arena, typeface, font, upem, ascent, descent, lineGap));
            return true;
        } catch (Throwable t) {
            lastFailureReason = t.getMessage();
            return false;
        }
    }

    public static void stbtt_GetFontVMetrics(STBTTFontinfo info, IntBuffer ascent, IntBuffer descent, IntBuffer lineGap) {
        SKIA_FONT_CALLS.increment();
        SkiaFontEntry entry = info == null ? null : FONT_REGISTRY.get(info.address());
        if (entry == null) return;
        if (ascent != null && ascent.remaining() > 0) ascent.put(ascent.position(), entry.ascentUnits);
        if (descent != null && descent.remaining() > 0) descent.put(descent.position(), entry.descentUnits);
        if (lineGap != null && lineGap.remaining() > 0) lineGap.put(lineGap.position(), entry.lineGapUnits);
    }

    public static float stbtt_ScaleForPixelHeight(STBTTFontinfo info, float pixels) {
        SKIA_FONT_CALLS.increment();
        SkiaFontEntry entry = info == null ? null : FONT_REGISTRY.get(info.address());
        if (entry == null) return pixels / 1000.0f;
        int totalHeight = Math.max(1, entry.ascentUnits - entry.descentUnits);
        return pixels / (float) totalHeight;
    }

    public static int stbtt_FindGlyphIndex(STBTTFontinfo info, int unicodeCodepoint) {
        SKIA_FONT_CALLS.increment();
        SkiaFontEntry entry = info == null ? null : FONT_REGISTRY.get(info.address());
        if (entry == null) return 0;
        synchronized (entry) {
            return SkFont_h.SkFont_unicharToGlyph(entry.font, unicodeCodepoint) & 0xFFFF;
        }
    }

    public static void stbtt_GetGlyphHMetrics(STBTTFontinfo info, int glyphIndex, IntBuffer advanceWidth, IntBuffer leftSideBearing) {
        SKIA_FONT_CALLS.increment();
        SkiaFontEntry entry = info == null ? null : FONT_REGISTRY.get(info.address());
        if (entry == null) return;
        synchronized (entry) {
            Skia.SkFont_setSize(entry.font, (float) entry.unitsPerEm);
            short gid = (short) (glyphIndex & 0xFFFF);
            float adv = SkFont_h.SkFont_getWidth(entry.font, gid);
            float lsb = 0.0f;
            try (Arena tmp = Arena.ofConfined()) {
                MemorySegment gBuf = tmp.allocate(ValueLayout.JAVA_SHORT, gid);
                MemorySegment bounds = tmp.allocate(16);
                SkFont_h.SkFont_measureText(entry.font, gBuf, 2L, SK_TEXT_ENCODING_GLYPH_ID, bounds);
                lsb = bounds.get(ValueLayout.JAVA_FLOAT, 0L);
            }
            if (advanceWidth != null && advanceWidth.remaining() > 0) {
                advanceWidth.put(advanceWidth.position(), Math.round(adv));
            }
            if (leftSideBearing != null && leftSideBearing.remaining() > 0) {
                leftSideBearing.put(leftSideBearing.position(), Math.round(lsb));
            }
        }
    }

    public static void stbtt_GetGlyphBitmapBoxSubpixel(
            STBTTFontinfo info, int glyph, float scaleX, float scaleY, float shiftX, float shiftY,
            IntBuffer ix0, IntBuffer iy0, IntBuffer ix1, IntBuffer iy1) {
        SKIA_FONT_CALLS.increment();
        SkiaFontEntry entry = info == null ? null : FONT_REGISTRY.get(info.address());
        if (entry == null) return;
        synchronized (entry) {
            float pxSize = Math.max(0.01f, entry.unitsPerEm * scaleY);
            Skia.SkFont_setSize(entry.font, pxSize);
            Skia.SkFont_setScaleX(entry.font, scaleY > 0.0f ? (scaleX / scaleY) : 1.0f);
            short gid = (short) (glyph & 0xFFFF);
            try (Arena tmp = Arena.ofConfined()) {
                MemorySegment gBuf = tmp.allocate(ValueLayout.JAVA_SHORT, gid);
                MemorySegment bounds = tmp.allocate(16);
                SkFont_h.SkFont_measureText(entry.font, gBuf, 2L, SK_TEXT_ENCODING_GLYPH_ID, bounds);
                float left = bounds.get(ValueLayout.JAVA_FLOAT, 0L);
                float top = bounds.get(ValueLayout.JAVA_FLOAT, 4L);
                float right = bounds.get(ValueLayout.JAVA_FLOAT, 8L);
                float bottom = bounds.get(ValueLayout.JAVA_FLOAT, 12L);
                if (ix0 != null && ix0.remaining() > 0) ix0.put(ix0.position(), (int) Math.floor(left + shiftX));
                if (iy0 != null && iy0.remaining() > 0) iy0.put(iy0.position(), (int) Math.floor(top + shiftY));
                if (ix1 != null && ix1.remaining() > 0) ix1.put(ix1.position(), (int) Math.ceil(right + shiftX));
                if (iy1 != null && iy1.remaining() > 0) iy1.put(iy1.position(), (int) Math.ceil(bottom + shiftY));
            }
        }
    }

    public static void copyFromFont(
            STBTTFontinfo info, long dstAddr, int outW, int outH, int outStride,
            float scaleX, float scaleY, float shiftX, float shiftY, int glyph) {
        if (info == null || dstAddr == 0L || outW <= 0 || outH <= 0) return;
        ByteBuffer outBuf = MemoryUtil.memByteBuffer(dstAddr, Math.max(outW, outStride) * outH);
        stbtt_MakeGlyphBitmapSubpixel(info, outBuf, outW, outH, outStride, scaleX, scaleY, shiftX, shiftY, glyph);
    }

    public static void nstbtt_MakeGlyphBitmapSubpixel(
            long infoAddr, long outputAddr, int outW, int outH, int outStride,
            float scaleX, float scaleY, float shiftX, float shiftY, int glyph) {
        if (infoAddr == 0L || outputAddr == 0L || outW <= 0 || outH <= 0) return;
        ByteBuffer outBuf = MemoryUtil.memByteBuffer(outputAddr, Math.max(outW, outStride) * outH);
        stbtt_MakeGlyphBitmapSubpixel(STBTTFontinfo.create(infoAddr), outBuf, outW, outH, outStride, scaleX, scaleY, shiftX, shiftY, glyph);
    }

    public static void stbtt_MakeGlyphBitmapSubpixel(
            STBTTFontinfo info, ByteBuffer output, int outW, int outH, int outStride,
            float scaleX, float scaleY, float shiftX, float shiftY, int glyph) {
        SKIA_FONT_CALLS.increment();
        SkiaFontEntry entry = info == null ? null : FONT_REGISTRY.get(info.address());
        if (entry == null || output == null || outW <= 0 || outH <= 0) return;

        synchronized (entry) {
            float pxSize = Math.max(0.01f, entry.unitsPerEm * scaleY);
            Skia.SkFont_setSize(entry.font, pxSize);
            Skia.SkFont_setScaleX(entry.font, scaleY > 0.0f ? (scaleX / scaleY) : 1.0f);
            short gid = (short) (glyph & 0xFFFF);

            try (Arena tmp = Arena.ofConfined()) {
                MemorySegment gBuf = tmp.allocate(ValueLayout.JAVA_SHORT, gid);
                MemorySegment bounds = tmp.allocate(16);
                SkFont_h.SkFont_measureText(entry.font, gBuf, 2L, SK_TEXT_ENCODING_GLYPH_ID, bounds);
                int boxX0 = (int) Math.floor(bounds.get(ValueLayout.JAVA_FLOAT, 0L) + shiftX);
                int boxY0 = (int) Math.floor(bounds.get(ValueLayout.JAVA_FLOAT, 4L) + shiftY);

                // Build 24-byte SkImageInfo POD struct on confined arena (zero C++ SkImageInfo_Make heap leak):
                //   [0..7]  sk_sp<SkColorSpace> fColorSpace = nullptr
                //   [8..11] SkColorType         fColorType  = kRGBA_8888 (4)
                //   [12..15] SkAlphaType        fAlphaType  = kPremul    (2)
                //   [16..19] int32_t            fWidth      = outW
                //   [20..23] int32_t            fHeight     = outH
                MemorySegment imgInfo = tmp.allocate(24L, 8L);
                imgInfo.set(ValueLayout.JAVA_LONG, 0L, 0L);
                imgInfo.set(ValueLayout.JAVA_INT, 8L, 4 /* kRGBA_8888_SkColorType */);
                imgInfo.set(ValueLayout.JAVA_INT, 12L, 2 /* kPremul_SkAlphaType */);
                imgInfo.set(ValueLayout.JAVA_INT, 16L, outW);
                imgInfo.set(ValueLayout.JAVA_INT, 20L, outH);
                MemorySegment surface = SkSurface_h.SkSurfaces_Raster(imgInfo, (long) outW * 4L, MemorySegment.NULL);
                if (surface == null || surface.equals(MemorySegment.NULL)) {
                    return;
                }
                try {
                    MemorySegment canvas = SkSurface_h.SkSurface_getCanvas(surface);
                    SkCanvas_h.SkCanvas_clear(canvas, 0);

                    // SkPaint is ~80 bytes on x64 (6x sk_sp + SkColor4f + floats + bitfields);
                    // allocate 128 bytes 16-byte aligned and reset cleanly before use.
                    MemorySegment paint = tmp.allocate(128L, 16L);
                    SkiaFastCanvas.paintReset(paint.address());
                    SkPaint_h.SkPaint_setColor(paint, 0xFFFFFFFF);
                    SkPaint_h.SkPaint_setAntiAlias(paint, true);

                    MemorySegment blob = SkTextBlob_h.SkTextBlob_MakeFromText(gBuf, 2L, entry.font, SK_TEXT_ENCODING_GLYPH_ID);
                    if (blob != null && !blob.equals(MemorySegment.NULL)) {
                        try {
                            SkCanvas_h.SkCanvas_drawTextBlob(canvas, blob, shiftX - boxX0, shiftY - boxY0, paint);
                        } finally {
                            // CRITICAL ABI FIX: SkTextBlob inherits non-virtual SkNVRefCnt<SkTextBlob>
                            // (fRefCnt at +0, fBounds at +4..+19). Calling virtual SkRefCntBase_unref
                            // corrupted offset +8 and triggered SK_ABORT (__fastfail 0xc0000409) on tooltips!
                            SkiaFastCanvas.textBlobUnref(blob.address());
                        }
                    }

                    long pixelBytes = (long) outW * (long) outH * 4L;
                    MemorySegment dstPixels = tmp.allocate(pixelBytes);
                    if (SkSurface_h.SkSurface_readPixels_2(surface, imgInfo, dstPixels, (long) outW * 4L, 0, 0)) {
                        int basePos = output.position();
                        for (int y = 0; y < outH; y++) {
                            for (int x = 0; x < outW; x++) {
                                byte alpha = dstPixels.get(ValueLayout.JAVA_BYTE, ((long) y * outW + x) * 4L + 3L);
                                output.put(basePos + y * outStride + x, alpha);
                            }
                        }
                    }
                } finally {
                    SkiaFastCanvas.refCntUnref(surface.address());
                }
            } catch (Throwable ignored) {
            }
        }
    }

    public static int stbtt_GetCodepointKernAdvance(STBTTFontinfo info, int ch1, int ch2) {
        SKIA_FONT_CALLS.increment();
        return 0;
    }

    public static int stbtt_GetGlyphKernAdvance(STBTTFontinfo info, int g1, int g2) {
        SKIA_FONT_CALLS.increment();
        return 0;
    }

    public static GlyphInfo createTrueTypeGlyph(
            STBTTFontinfo fontInfo, int glyphIndex, int width, int height,
            int x0, int y0, float scale, float shiftX, float shiftY,
            float oversample, float ascent, float advance) {
        return new GlyphInfo() {
            @Override
            public float getAdvance() {
                return advance;
            }

            @Override
            public BakedGlyph bake(Function<SheetGlyphInfo, BakedGlyph> glyphBaker) {
                return glyphBaker.apply(new SheetGlyphInfo() {
                    @Override
                    public int getPixelWidth() {
                        return width;
                    }

                    @Override
                    public int getPixelHeight() {
                        return height;
                    }

                    @Override
                    public float getOversample() {
                        return oversample;
                    }

                    @Override
                    public float getBearingX() {
                        return (float) x0 / oversample + shiftX / oversample;
                    }

                    @Override
                    public float getBearingY() {
                        // ascent is scaled by oversample (e.g. 7px * 6x = 42), and Skia's y0 is
                        // top-down negative above baseline; divide the entire expression by oversample
                        // and add Minecraft's +3.0 baseline offset so BakedGlyph.up - 3.0 lands on the
                        // exact line box instead of overflowing ~35px below tooltips!
                        return (ascent + (float) y0 + shiftY) / oversample + 3.0f;
                    }

                    @Override
                    public void upload(int xOffset, int yOffset) {
                        NativeImage img = new NativeImage(NativeImage.Format.LUMINANCE, width, height, false);
                        img.copyFromFont(fontInfo, glyphIndex, width, height, scale, scale, shiftX, shiftY, 0, 0);
                        img.upload(0, xOffset, yOffset, 0, 0, width, height, false, true);
                    }

                    @Override
                    public boolean isColored() {
                        return false;
                    }
                });
            }
        };
    }

    public static String stbi_failure_reason() {
        return lastFailureReason;
    }

    // =========================================================================
    // 2. STBImage -> Pure java.base PNG Decoder + TBBMalloc (Zero lwjgl_stb)
    // =========================================================================

    public static void stbi_image_free(ByteBuffer retvalFromStbiLoad) {
        SKIA_IMAGE_CALLS.increment();
        if (retvalFromStbiLoad != null) {
            long addr = MemoryUtil.memAddress(retvalFromStbiLoad);
            if (addr != 0L) {
                JZMemoryEngine.freeAddress(addr);
            }
        }
    }

    public static boolean stbi_info_from_memory(ByteBuffer buffer, IntBuffer x, IntBuffer y, IntBuffer comp) {
        SKIA_IMAGE_CALLS.increment();
        if (buffer == null || buffer.remaining() < 26) return false;
        int pos = buffer.position();
        if (isPngHeader(buffer, pos)) {
            int w = readIntBE(buffer, pos + 16);
            int h = readIntBE(buffer, pos + 20);
            int colorType = buffer.get(pos + 25) & 0xFF;
            int channels = switch (colorType) {
                case 0 -> 1;
                case 2 -> 3;
                case 3 -> 4;
                case 4 -> 2;
                case 6 -> 4;
                default -> 4;
            };
            if (x != null && x.remaining() > 0) x.put(x.position(), w);
            if (y != null && y.remaining() > 0) y.put(y.position(), h);
            if (comp != null && comp.remaining() > 0) comp.put(comp.position(), channels);
            return true;
        }
        return false;
    }

    public static ByteBuffer stbi_load_from_memory(
            ByteBuffer buffer, IntBuffer x, IntBuffer y, IntBuffer channelsInFile, int desiredChannels) {
        SKIA_IMAGE_CALLS.increment();
        if (buffer == null || buffer.remaining() < 24) {
            lastFailureReason = "Empty or truncated image buffer";
            return null;
        }
        int pos = buffer.position();
        int len = buffer.remaining();
        byte[] encoded = new byte[len];
        buffer.get(encoded);
        buffer.position(pos);

        if (isPngBytes(encoded)) {
            try {
                return decodePngToTbb(encoded, x, y, channelsInFile, desiredChannels);
            } catch (Throwable t) {
                lastFailureReason = "PNG decode failed: " + t.getMessage();
                return null;
            }
        }
        lastFailureReason = "Unsupported non-PNG image format";
        return null;
    }

    private static boolean isPngHeader(ByteBuffer buf, int pos) {
        return (buf.get(pos) & 0xFF) == 0x89
                && buf.get(pos + 1) == 'P'
                && buf.get(pos + 2) == 'N'
                && buf.get(pos + 3) == 'G';
    }

    private static boolean isPngBytes(byte[] b) {
        return b.length >= 24
                && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G'
                && b[4] == 0x0D && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A;
    }

    private static int readIntBE(ByteBuffer buf, int off) {
        return ((buf.get(off) & 0xFF) << 24)
                | ((buf.get(off + 1) & 0xFF) << 16)
                | ((buf.get(off + 2) & 0xFF) << 8)
                | (buf.get(off + 3) & 0xFF);
    }

    private static int readIntBE(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24)
                | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8)
                | (b[off + 3] & 0xFF);
    }

    private static ByteBuffer decodePngToTbb(
            byte[] data, IntBuffer xOut, IntBuffer yOut, IntBuffer compOut, int desiredChannels) throws Exception {
        int width = 0, height = 0, bitDepth = 0, colorType = 0, interlace = 0;
        byte[] palette = null;
        byte[] trns = null;
        ByteArrayOutputStream idat = new ByteArrayOutputStream(Math.max(256, data.length));

        int off = 8;
        while (off + 8 <= data.length) {
            int chunkLen = readIntBE(data, off);
            int type = readIntBE(data, off + 4);
            off += 8;
            if (chunkLen < 0 || off + chunkLen > data.length) break;

            if (type == 0x49484452) { // IHDR
                width = readIntBE(data, off);
                height = readIntBE(data, off + 4);
                bitDepth = data[off + 8] & 0xFF;
                colorType = data[off + 9] & 0xFF;
                interlace = data[off + 12] & 0xFF;
            } else if (type == 0x504C5445) { // PLTE
                palette = new byte[chunkLen];
                System.arraycopy(data, off, palette, 0, chunkLen);
            } else if (type == 0x74524E53) { // tRNS
                trns = new byte[chunkLen];
                System.arraycopy(data, off, trns, 0, chunkLen);
            } else if (type == 0x49444154) { // IDAT
                idat.write(data, off, chunkLen);
            } else if (type == 0x49454E44) { // IEND
                break;
            }
            off += chunkLen + 4; // skip CRC
        }

        if (width <= 0 || height <= 0) {
            throw new IllegalStateException("Invalid PNG dimensions");
        }

        int srcChannels = switch (colorType) {
            case 0 -> 1;
            case 2 -> 3;
            case 3 -> 1;
            case 4 -> 2;
            case 6 -> 4;
            default -> throw new IllegalStateException("Unsupported PNG colorType=" + colorType);
        };
        int fileChannels = (colorType == 3) ? (trns != null ? 4 : 3) : ((trns != null && (colorType == 0 || colorType == 2)) ? srcChannels + 1 : srcChannels);
        int outChannels = desiredChannels > 0 ? desiredChannels : fileChannels;

        byte[] compressed = idat.toByteArray();
        Inflater inflater = new Inflater();
        inflater.setInput(compressed);
        ByteArrayOutputStream rawStream = new ByteArrayOutputStream(width * height * srcChannels + height);
        byte[] tmpBuf = new byte[8192];
        while (!inflater.finished()) {
            int n = inflater.inflate(tmpBuf);
            if (n == 0) {
                if (inflater.needsInput()) break;
                if (inflater.needsDictionary()) break;
            } else {
                rawStream.write(tmpBuf, 0, n);
            }
        }
        inflater.end();
        byte[] raw = rawStream.toByteArray();

        int bitsPerPixel = srcChannels * bitDepth;
        int bytesPerPixelFilter = Math.max(1, (bitsPerPixel + 7) / 8);

        byte[] rgba = new byte[width * height * 4];
        if (interlace == 0) {
            decodePass(raw, 0, width, height, 0, 0, 1, 1, bitDepth, colorType, srcChannels, bytesPerPixelFilter, palette, trns, rgba, width);
        } else {
            int[] startX = {0, 4, 0, 2, 0, 1, 0};
            int[] startY = {0, 0, 4, 0, 2, 0, 1};
            int[] stepX = {8, 8, 4, 4, 2, 2, 1};
            int[] stepY = {8, 8, 8, 4, 4, 2, 2};
            int rawOff = 0;
            for (int p = 0; p < 7; p++) {
                int pw = (width - startX[p] + stepX[p] - 1) / stepX[p];
                int ph = (height - startY[p] + stepY[p] - 1) / stepY[p];
                if (pw > 0 && ph > 0) {
                    rawOff = decodePass(raw, rawOff, pw, ph, startX[p], startY[p], stepX[p], stepY[p],
                            bitDepth, colorType, srcChannels, bytesPerPixelFilter, palette, trns, rgba, width);
                }
            }
        }

        if (xOut != null && xOut.remaining() > 0) xOut.put(xOut.position(), width);
        if (yOut != null && yOut.remaining() > 0) yOut.put(yOut.position(), height);
        if (compOut != null && compOut.remaining() > 0) compOut.put(compOut.position(), fileChannels);

        long outSize = (long) width * (long) height * (long) outChannels;
        long nativePtr = JZMemoryEngine.mallocRaw(outSize);
        MemorySegment outSeg = MemorySegment.ofAddress(nativePtr).reinterpret(outSize);

        if (outChannels == 4) {
            MemorySegment.copy(rgba, 0, outSeg, ValueLayout.JAVA_BYTE, 0, (int) outSize);
        } else {
            byte[] packed = new byte[(int) outSize];
            int totalPx = width * height;
            for (int i = 0; i < totalPx; i++) {
                int s = i * 4;
                int d = i * outChannels;
                if (outChannels == 1) {
                    packed[d] = rgba[s];
                } else if (outChannels == 2) {
                    packed[d] = rgba[s];
                    packed[d + 1] = rgba[s + 3];
                } else if (outChannels == 3) {
                    packed[d] = rgba[s];
                    packed[d + 1] = rgba[s + 1];
                    packed[d + 2] = rgba[s + 2];
                }
            }
            MemorySegment.copy(packed, 0, outSeg, ValueLayout.JAVA_BYTE, 0, (int) outSize);
        }

        return MemoryUtil.memByteBuffer(nativePtr, (int) outSize);
    }

    private static int decodePass(
            byte[] raw, int rawOff, int pw, int ph, int x0, int y0, int dx, int dy,
            int bitDepth, int colorType, int srcChannels, int bpp,
            byte[] palette, byte[] trns, byte[] rgba, int fullWidth) {
        int stride = (pw * srcChannels * bitDepth + 7) / 8;
        byte[] prev = new byte[stride];
        byte[] curr = new byte[stride];

        for (int y = 0; y < ph; y++) {
            if (rawOff >= raw.length) break;
            int filter = raw[rawOff++] & 0xFF;
            int copyLen = Math.min(stride, raw.length - rawOff);
            System.arraycopy(raw, rawOff, curr, 0, copyLen);
            rawOff += copyLen;

            switch (filter) {
                case 0 -> {
                }
                case 1 -> {
                    for (int i = bpp; i < stride; i++) {
                        curr[i] = (byte) ((curr[i] & 0xFF) + (curr[i - bpp] & 0xFF));
                    }
                }
                case 2 -> {
                    for (int i = 0; i < stride; i++) {
                        curr[i] = (byte) ((curr[i] & 0xFF) + (prev[i] & 0xFF));
                    }
                }
                case 3 -> {
                    for (int i = 0; i < stride; i++) {
                        int a = i >= bpp ? (curr[i - bpp] & 0xFF) : 0;
                        int b = prev[i] & 0xFF;
                        curr[i] = (byte) ((curr[i] & 0xFF) + ((a + b) >>> 1));
                    }
                }
                case 4 -> {
                    for (int i = 0; i < stride; i++) {
                        int a = i >= bpp ? (curr[i - bpp] & 0xFF) : 0;
                        int b = prev[i] & 0xFF;
                        int c = i >= bpp ? (prev[i - bpp] & 0xFF) : 0;
                        curr[i] = (byte) ((curr[i] & 0xFF) + paeth(a, b, c));
                    }
                }
                default -> {
                }
            }

            int dstY = y0 + y * dy;
            for (int x = 0; x < pw; x++) {
                int dstX = x0 + x * dx;
                int dstIdx = (dstY * fullWidth + dstX) * 4;
                writePixelRgba(curr, x, bitDepth, colorType, palette, trns, rgba, dstIdx);
            }

            byte[] swap = prev;
            prev = curr;
            curr = swap;
        }
        return rawOff;
    }

    private static int paeth(int a, int b, int c) {
        int p = a + b - c;
        int pa = Math.abs(p - a);
        int pb = Math.abs(p - b);
        int pc = Math.abs(p - c);
        if (pa <= pb && pa <= pc) return a;
        if (pb <= pc) return b;
        return c;
    }

    private static int sampleAt(byte[] row, int idx, int bitDepth) {
        if (bitDepth == 8) return row[idx] & 0xFF;
        if (bitDepth == 16) return row[idx * 2] & 0xFF;
        int bitsPerByte = 8 / bitDepth;
        int byteIdx = idx / bitsPerByte;
        int shift = 8 - bitDepth * ((idx % bitsPerByte) + 1);
        int mask = (1 << bitDepth) - 1;
        int v = (row[byteIdx] >> shift) & mask;
        return (v * 255) / mask;
    }

    private static void writePixelRgba(
            byte[] row, int x, int bitDepth, int colorType,
            byte[] palette, byte[] trns, byte[] rgba, int dstIdx) {
        switch (colorType) {
            case 0 -> { // Grayscale
                int g = sampleAt(row, x, bitDepth);
                int a = 255;
                if (trns != null && trns.length >= 2) {
                    int key = ((trns[0] & 0xFF) << 8) | (trns[1] & 0xFF);
                    int rawVal = bitDepth == 8 ? (row[x] & 0xFF) : (bitDepth == 16 ? (((row[x * 2] & 0xFF) << 8) | (row[x * 2 + 1] & 0xFF)) : g);
                    if (rawVal == key) a = 0;
                }
                rgba[dstIdx] = (byte) g;
                rgba[dstIdx + 1] = (byte) g;
                rgba[dstIdx + 2] = (byte) g;
                rgba[dstIdx + 3] = (byte) a;
            }
            case 2 -> { // RGB
                int r = sampleAt(row, x * 3, bitDepth);
                int g = sampleAt(row, x * 3 + 1, bitDepth);
                int b = sampleAt(row, x * 3 + 2, bitDepth);
                int a = 255;
                if (trns != null && trns.length >= 6 && bitDepth == 8) {
                    if (r == (trns[1] & 0xFF) && g == (trns[3] & 0xFF) && b == (trns[5] & 0xFF)) a = 0;
                }
                rgba[dstIdx] = (byte) r;
                rgba[dstIdx + 1] = (byte) g;
                rgba[dstIdx + 2] = (byte) b;
                rgba[dstIdx + 3] = (byte) a;
            }
            case 3 -> { // Indexed palette
                int bitsPerByte = 8 / bitDepth;
                int idx = bitDepth == 8 ? (row[x] & 0xFF)
                        : ((row[x / bitsPerByte] >> (8 - bitDepth * ((x % bitsPerByte) + 1))) & ((1 << bitDepth) - 1));
                int pIdx = idx * 3;
                if (palette != null && pIdx + 2 < palette.length) {
                    rgba[dstIdx] = palette[pIdx];
                    rgba[dstIdx + 1] = palette[pIdx + 1];
                    rgba[dstIdx + 2] = palette[pIdx + 2];
                }
                rgba[dstIdx + 3] = (trns != null && idx < trns.length) ? trns[idx] : (byte) 255;
            }
            case 4 -> { // Grayscale + Alpha
                int g = sampleAt(row, x * 2, bitDepth);
                int a = sampleAt(row, x * 2 + 1, bitDepth);
                rgba[dstIdx] = (byte) g;
                rgba[dstIdx + 1] = (byte) g;
                rgba[dstIdx + 2] = (byte) g;
                rgba[dstIdx + 3] = (byte) a;
            }
            case 6 -> { // RGBA
                rgba[dstIdx] = (byte) sampleAt(row, x * 4, bitDepth);
                rgba[dstIdx + 1] = (byte) sampleAt(row, x * 4 + 1, bitDepth);
                rgba[dstIdx + 2] = (byte) sampleAt(row, x * 4 + 2, bitDepth);
                rgba[dstIdx + 3] = (byte) sampleAt(row, x * 4 + 3, bitDepth);
            }
            default -> {
            }
        }
    }

    private record SkiaFontEntry(Arena arena, MemorySegment typeface, MemorySegment font, int unitsPerEm,
                                 int ascentUnits, int descentUnits, int lineGapUnits) {
    }
}
