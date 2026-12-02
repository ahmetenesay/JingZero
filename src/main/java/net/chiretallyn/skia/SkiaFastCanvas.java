package net.chiretallyn.skia;

import net.chiretallyn.jing_zero.memory.TbbArena;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * Bare-Metal Panama FFM Critical Fast-Path for leaf {@code SkCanvas}, {@code SkRect},
 * {@code SkPaint}, {@code SkFont}, {@code SkTextBlob}, {@code SkImage}, and {@code SkSurface}
 * operations ({@link Linker.Option#critical(false)} + primitive {@code long}).
 * <p>
 * HotSpot C2 Optimizations:
 * <ul>
 *   <li>All handles are {@code static final MethodHandle} bound directly to {@code skia_java_bridge.dll}
 *       with {@link Linker.Option#critical(false)} (zero safepoint polls, zero {@link MemorySegment}
 *       boxing, direct C2 register-to-register native stub emission).</li>
 *   <li>Zero-allocation ThreadLocal TBBMalloc 32-byte {@code SkRect} scratch pair
 *       ({@code float fLeft, fTop, fRight, fBottom}) eliminates every per-draw {@code SkRect_MakeLTRB}
 *       FFM downcall and C++ native heap allocation/leak, cutting rectangle/image FFM transitions in half.</li>
 * </ul>
 */
public final class SkiaFastCanvas {

    private static final Linker LINKER = Linker.nativeLinker();
    private static final Linker.Option CRITICAL = Linker.Option.critical(false);

    // Persistent TBBMalloc arena for tiny thread-local 32-byte SkRect pairs (2 x 16B)
    private static final Arena RECT_SCRATCH_ARENA = TbbArena.ofShared();

    private static final class ThreadRectScratch {
        final MemorySegment seg;
        final long rect0Addr;
        final long rect1Addr;

        ThreadRectScratch() {
            this.seg = RECT_SCRATCH_ARENA.allocate(32L, 16L);
            this.rect0Addr = seg.address();
            this.rect1Addr = rect0Addr + 16L;
        }

        long setRect0(float l, float t, float r, float b) {
            seg.set(ValueLayout.JAVA_FLOAT, 0L, l);
            seg.set(ValueLayout.JAVA_FLOAT, 4L, t);
            seg.set(ValueLayout.JAVA_FLOAT, 8L, r);
            seg.set(ValueLayout.JAVA_FLOAT, 12L, b);
            return rect0Addr;
        }

        long setRect1(float l, float t, float r, float b) {
            seg.set(ValueLayout.JAVA_FLOAT, 16L, l);
            seg.set(ValueLayout.JAVA_FLOAT, 20L, t);
            seg.set(ValueLayout.JAVA_FLOAT, 24L, r);
            seg.set(ValueLayout.JAVA_FLOAT, 28L, b);
            return rect1Addr;
        }
    }

    private static final ThreadLocal<ThreadRectScratch> TL_RECT_SCRATCH =
            ThreadLocal.withInitial(ThreadRectScratch::new);

    private static MethodHandle bindCritical(MemorySegment addr, FunctionDescriptor desc) {
        if (addr == null || addr.equals(MemorySegment.NULL)) {
            throw new IllegalStateException("Null Skia symbol address for critical fast-path");
        }
        return LINKER.downcallHandle(addr, desc, CRITICAL);
    }

    // ─── SkRect ───────────────────────────────────────────────────────────────

    private static final MethodHandle MH_RECT_MAKE_LTRB = bindCritical(
            Skia.SkRect_MakeLTRB$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));

    private static final MethodHandle MH_RECT_SET_LTRB = bindCritical(
            Skia.SkRect_setLTRB$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));

    // ─── SkCanvas core drawing & state ────────────────────────────────────────

    private static final MethodHandle MH_CANVAS_CLEAR = bindCritical(
            Skia.SkCanvas_clear$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_CANVAS_SAVE = bindCritical(
            Skia.SkCanvas_save$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CANVAS_RESTORE = bindCritical(
            Skia.SkCanvas_restore$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CANVAS_CLIP_RECT3 = bindCritical(
            Skia.SkCanvas_clipRect_3$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_BOOLEAN));

    private static final MethodHandle MH_CANVAS_DRAW_LINE = bindCritical(
            Skia.SkCanvas_drawLine$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT,
                    ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CANVAS_DRAW_RECT = bindCritical(
            Skia.SkCanvas_drawRect$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CANVAS_DRAW_CIRCLE = bindCritical(
            Skia.SkCanvas_drawCircle$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CANVAS_DRAW_ROUND_RECT = bindCritical(
            Skia.SkCanvas_drawRoundRect$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CANVAS_DRAW_TEXT_BLOB = bindCritical(
            Skia.SkCanvas_drawTextBlob$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CANVAS_DRAW_IMAGE = bindCritical(
            Skia.SkCanvas_drawImage$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));

    private static final MethodHandle MH_CANVAS_DRAW_IMAGE2 = bindCritical(
            Skia.SkCanvas_drawImage_2$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CANVAS_DRAW_IMAGE_RECT = bindCritical(
            Skia.SkCanvas_drawImageRect$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_CANVAS_DRAW_IMAGE_RECT2 = bindCritical(
            Skia.SkCanvas_drawImageRect_2$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CANVAS_SCALE = bindCritical(
            Skia.SkCanvas_scale$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));

    private static final MethodHandle MH_CANVAS_TRANSLATE = bindCritical(
            Skia.SkCanvas_translate$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));

    private static final MethodHandle MH_CANVAS_ROTATE = bindCritical(
            Skia.SkCanvas_rotate$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_FLOAT));

    private static final MethodHandle MH_CANVAS_ROTATE2 = bindCritical(
            Skia.SkCanvas_rotate_2$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));

    private static final MethodHandle MH_CANVAS_CONCAT = bindCritical(
            Skia.SkCanvas_concat$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    // ─── SkPaint ──────────────────────────────────────────────────────────────

    private static final MethodHandle MH_PAINT_RESET = bindCritical(
            Skia.SkPaint_reset$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_PAINT_SET_AA = bindCritical(
            Skia.SkPaint_setAntiAlias$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_BOOLEAN));

    private static final MethodHandle MH_PAINT_SET_STROKE = bindCritical(
            Skia.SkPaint_setStroke$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_BOOLEAN));

    private static final MethodHandle MH_PAINT_SET_COLOR = bindCritical(
            Skia.SkPaint_setColor$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_PAINT_SET_ARGB = bindCritical(
            Skia.SkPaint_setARGB$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_PAINT_SET_STROKE_WIDTH = bindCritical(
            Skia.SkPaint_setStrokeWidth$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_FLOAT));

    private static final MethodHandle MH_PAINT_SET_STROKE_CAP = bindCritical(
            Skia.SkPaint_setStrokeCap$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_PAINT_SET_STROKE_JOIN = bindCritical(
            Skia.SkPaint_setStrokeJoin$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_PAINT_SET_SHADER = bindCritical(
            Skia.SkPaint_setShader$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_PAINT_SET_MASK_FILTER = bindCritical(
            Skia.SkPaint_setMaskFilter$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_PAINT_SET_COLOR_FILTER = bindCritical(
            Skia.SkPaint_setColorFilter$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_PAINT_SET_BLEND_MODE = bindCritical(
            Skia.SkPaint_setBlendMode$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));

    // ─── SkFont / SkTextBlob / SkImage / SkSurface / SkRefCntBase ─────────────

    private static final MethodHandle MH_FONT_SET_SKEW_X = bindCritical(
            Skia.SkFont_setSkewX$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_FLOAT));

    private static final MethodHandle MH_FONT_MEASURE_TEXT = bindCritical(
            Skia.SkFont_measureText$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_FLOAT,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_TEXT_BLOB_MAKE_FROM_TEXT = bindCritical(
            Skia.SkTextBlob_MakeFromText$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_REFCNT_UNREF = bindCritical(
            Skia.SkRefCntBase_unref$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));

    // Non-virtual SkNVRefCnt<T> reference counting (SkData, SkTextBlob) — resolved from updated skia_java_bridge
    private static final MethodHandle MH_SK_DATA_REF = bindOptional(
            "SkData_ref", FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));
    private static final MethodHandle MH_SK_DATA_UNREF = bindOptional(
            "SkData_unref", FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));
    private static final MethodHandle MH_TEXT_BLOB_REF = bindOptional(
            "SkTextBlob_ref", FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));
    private static final MethodHandle MH_TEXT_BLOB_UNREF = bindOptional(
            "SkTextBlob_unref", FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));

    private static MethodHandle bindOptional(String symbolName, FunctionDescriptor desc) {
        try {
            SkiaLoader.ensureLoaded();
            var sym = SkiaLoader.getLookup().find(symbolName);
            if (sym.isPresent()) {
                return LINKER.downcallHandle(sym.get(), desc);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static final MethodHandle MH_SURFACE_MAKE_IMAGE_SNAPSHOT = bindCritical(
            Skia.SkSurface_makeImageSnapshot$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_IMAGE_WIDTH = bindCritical(
            Skia.SkImage_width$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_IMAGE_HEIGHT = bindCritical(
            Skia.SkImage_height$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    public static final int CRITICAL_HANDLE_COUNT = 39;

    private SkiaFastCanvas() {}

    public static int getCriticalHandleCount() {
        return CRITICAL_HANDLE_COUNT;
    }

    public static long makeRectLTRB(float l, float t, float r, float b) {
        try {
            return (long) MH_RECT_MAKE_LTRB.invokeExact(l, t, r, b);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void rectSetLTRB(long rectPtr, float l, float t, float r, float b) {
        try {
            MH_RECT_SET_LTRB.invokeExact(rectPtr, l, t, r, b);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void clear(long canvas, int argb) {
        try {
            MH_CANVAS_CLEAR.invokeExact(canvas, argb);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static int save(long canvas) {
        try {
            return (int) MH_CANVAS_SAVE.invokeExact(canvas);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void restore(long canvas) {
        try {
            MH_CANVAS_RESTORE.invokeExact(canvas);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void clipRect(long canvas, float l, float t, float r, float b, boolean aa) {
        try {
            long rect = TL_RECT_SCRATCH.get().setRect0(l, t, r, b);
            MH_CANVAS_CLIP_RECT3.invokeExact(canvas, rect, aa);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void drawLine(long canvas, float x0, float y0, float x1, float y1, long paint) {
        try {
            MH_CANVAS_DRAW_LINE.invokeExact(canvas, x0, y0, x1, y1, paint);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void drawRect(long canvas, float l, float t, float r, float b, long paint) {
        try {
            long rect = TL_RECT_SCRATCH.get().setRect0(l, t, r, b);
            MH_CANVAS_DRAW_RECT.invokeExact(canvas, rect, paint);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void drawCircle(long canvas, float cx, float cy, float radius, long paint) {
        try {
            MH_CANVAS_DRAW_CIRCLE.invokeExact(canvas, cx, cy, radius, paint);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void drawRoundRect(long canvas, float l, float t, float r, float b, float rx, float ry, long paint) {
        try {
            long rect = TL_RECT_SCRATCH.get().setRect0(l, t, r, b);
            MH_CANVAS_DRAW_ROUND_RECT.invokeExact(canvas, rect, rx, ry, paint);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void drawTextBlob(long canvas, long blob, float x, float y, long paint) {
        try {
            MH_CANVAS_DRAW_TEXT_BLOB.invokeExact(canvas, blob, x, y, paint);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void drawImage(long canvas, long image, float x, float y) {
        try {
            MH_CANVAS_DRAW_IMAGE.invokeExact(canvas, image, x, y);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void drawImage2(long canvas, long image, float x, float y, long sampling, long paint) {
        try {
            MH_CANVAS_DRAW_IMAGE2.invokeExact(canvas, image, x, y, sampling, paint);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void drawImageRect(long canvas, long image,
                                     float srcL, float srcT, float srcR, float srcB,
                                     float dstL, float dstT, float dstR, float dstB,
                                     long sampling, long paint, int srcRectConstraint) {
        try {
            ThreadRectScratch scratch = TL_RECT_SCRATCH.get();
            long srcRect = scratch.setRect0(srcL, srcT, srcR, srcB);
            long dstRect = scratch.setRect1(dstL, dstT, dstR, dstB);
            MH_CANVAS_DRAW_IMAGE_RECT.invokeExact(canvas, image, srcRect, dstRect, sampling, paint, srcRectConstraint);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void drawImageRect2(long canvas, long image,
                                      float dstL, float dstT, float dstR, float dstB,
                                      long sampling, long paint) {
        try {
            long dstRect = TL_RECT_SCRATCH.get().setRect0(dstL, dstT, dstR, dstB);
            MH_CANVAS_DRAW_IMAGE_RECT2.invokeExact(canvas, image, dstRect, sampling, paint);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void scale(long canvas, float sx, float sy) {
        try {
            MH_CANVAS_SCALE.invokeExact(canvas, sx, sy);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void translate(long canvas, float dx, float dy) {
        try {
            MH_CANVAS_TRANSLATE.invokeExact(canvas, dx, dy);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void rotate(long canvas, float degrees) {
        try {
            MH_CANVAS_ROTATE.invokeExact(canvas, degrees);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void rotate2(long canvas, float degrees, float px, float py) {
        try {
            MH_CANVAS_ROTATE2.invokeExact(canvas, degrees, px, py);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void concat(long canvas, long matrix) {
        try {
            MH_CANVAS_CONCAT.invokeExact(canvas, matrix);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void paintReset(long paint) {
        try {
            MH_PAINT_RESET.invokeExact(paint);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void paintSetAntiAlias(long paint, boolean aa) {
        try {
            MH_PAINT_SET_AA.invokeExact(paint, aa);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void paintSetStroke(long paint, boolean stroke) {
        try {
            MH_PAINT_SET_STROKE.invokeExact(paint, stroke);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void paintSetColor(long paint, int argb) {
        try {
            MH_PAINT_SET_COLOR.invokeExact(paint, argb);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void paintSetARGB(long paint, int a, int r, int g, int b) {
        try {
            MH_PAINT_SET_ARGB.invokeExact(paint, a, r, g, b);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void paintSetStrokeWidth(long paint, float width) {
        try {
            MH_PAINT_SET_STROKE_WIDTH.invokeExact(paint, width);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void paintSetStrokeCap(long paint, int cap) {
        try {
            MH_PAINT_SET_STROKE_CAP.invokeExact(paint, cap);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void paintSetStrokeJoin(long paint, int join) {
        try {
            MH_PAINT_SET_STROKE_JOIN.invokeExact(paint, join);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void paintSetShader(long paint, long shader) {
        try {
            MH_PAINT_SET_SHADER.invokeExact(paint, shader);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void paintSetMaskFilter(long paint, long maskFilter) {
        try {
            MH_PAINT_SET_MASK_FILTER.invokeExact(paint, maskFilter);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void paintSetColorFilter(long paint, long colorFilter) {
        try {
            MH_PAINT_SET_COLOR_FILTER.invokeExact(paint, colorFilter);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void paintSetBlendMode(long paint, int mode) {
        try {
            MH_PAINT_SET_BLEND_MODE.invokeExact(paint, mode);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static void fontSetSkewX(long font, float skewX) {
        try {
            MH_FONT_SET_SKEW_X.invokeExact(font, skewX);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static float fontMeasureText(long font, long textPtr, long byteLength, int encoding, long boundsPtr) {
        try {
            return (float) MH_FONT_MEASURE_TEXT.invokeExact(font, textPtr, byteLength, encoding, boundsPtr);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static long textBlobMakeFromText(long textPtr, long byteLength, long font, int encoding) {
        try {
            return (long) MH_TEXT_BLOB_MAKE_FROM_TEXT.invokeExact(textPtr, byteLength, font, encoding);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    private static final java.lang.invoke.VarHandle VH_ATOMIC_INT = ValueLayout.JAVA_INT.varHandle();

    /**
     * Decrements the reference count of a virtual {@code SkRefCntBase} subclass ONLY
     * ({@code SkImage}, {@code SkSurface}, {@code SkMaskFilter}, {@code SkShader}, {@code SkTypeface}).
     * <p>
     * <b>ABI WARNING:</b> NEVER pass non-virtual {@code SkNVRefCnt<T>} objects ({@code SkData}, {@code SkTextBlob})
     * here — they have no vptr, so {@code SkRefCntBase_unref} decrements offset +8 (corrupting
     * {@code SkData::fReleaseProc} or {@code SkTextBlob::fBounds.fTop}!). Use {@link #releaseAdoptedSkDataRef(long)}
     * for adopted {@code SkData} ownership transfer instead.
     */
    public static void refCntUnref(long refCntPtr) {
        if (refCntPtr == 0L) return;
        try {
            MH_REFCNT_UNREF.invokeExact(refCntPtr);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static boolean hasNativeSkDataUnref() {
        return MH_SK_DATA_UNREF != null;
    }

    public static boolean hasNativeTextBlobUnref() {
        return MH_TEXT_BLOB_UNREF != null;
    }

    /**
     * Increments the reference count of a non-virtual {@code SkNVRefCnt<SkData>} via native {@code SkData_ref}.
     */
    public static void skDataRef(long skDataPtr) {
        if (skDataPtr == 0L || MH_SK_DATA_REF == null) return;
        try {
            MH_SK_DATA_REF.invokeExact(skDataPtr);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    /**
     * Decrements the reference count of a non-virtual {@code SkNVRefCnt<SkData>} via native {@code SkData_unref},
     * cleanly freeing the {@code SkData} when {@code fRefCnt} reaches 0 without touching {@code fReleaseProc} (+8).
     * Falls back to {@link #releaseAdoptedSkDataRef(long)} only if an older binary lacks {@code SkData_unref}.
     */
    public static void skDataUnref(long skDataPtr) {
        if (skDataPtr == 0L) return;
        if (MH_SK_DATA_UNREF != null) {
            try {
                MH_SK_DATA_UNREF.invokeExact(skDataPtr);
                return;
            } catch (Throwable th) {
                throw new RuntimeException(th);
            }
        }
        releaseAdoptedSkDataRef(skDataPtr);
    }

    /**
     * Increments the reference count of a non-virtual {@code SkNVRefCnt<SkTextBlob>} via native {@code SkTextBlob_ref}.
     */
    public static void textBlobRef(long blobPtr) {
        if (blobPtr == 0L || MH_TEXT_BLOB_REF == null) return;
        try {
            MH_TEXT_BLOB_REF.invokeExact(blobPtr);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    /**
     * Decrements the reference count of a non-virtual {@code SkNVRefCnt<SkTextBlob>} via native {@code SkTextBlob_unref},
     * freeing the blob safely when {@code fRefCnt} drops to 0 without corrupting {@code fBounds.fTop} (+8).
     *
     * @return {@code true} if native {@code SkTextBlob_unref} was invoked
     */
    public static boolean textBlobUnref(long blobPtr) {
        if (blobPtr == 0L || MH_TEXT_BLOB_UNREF == null) return false;
        try {
            MH_TEXT_BLOB_UNREF.invokeExact(blobPtr);
            return true;
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    /**
     * Safely transfers our initial {@code SkNVRefCnt<SkData>} reference after a Skia C++ factory
     * ({@code SkImages_RasterFromData}, {@code SkFontMgr_makeFromData}) has already called {@code sk_ref_sp}
     * (raising {@code fRefCnt} at offset +0 from 1 to &ge;2).
     * <p>
     * Uses native {@code SkData_unref} whenever exported by {@code skia_java_bridge}; otherwise falls back
     * to an atomic decrement of {@code SkData::fRefCnt} (offset +0) while {@code refCnt > 1}.
     *
     * @return {@code true} if the extra reference was cleanly released
     */
    public static boolean releaseAdoptedSkDataRef(long skDataPtr) {
        if (skDataPtr == 0L) return false;
        if (MH_SK_DATA_UNREF != null) {
            skDataUnref(skDataPtr);
            return true;
        }
        MemorySegment header = MemorySegment.ofAddress(skDataPtr).reinterpret(16L);
        while (true) {
            int cur = (int) VH_ATOMIC_INT.getVolatile(header, 0L);
            if (cur <= 1) {
                return false;
            }
            if (VH_ATOMIC_INT.compareAndSet(header, 0L, cur, cur - 1)) {
                return true;
            }
        }
    }

    public static long surfaceMakeImageSnapshot(long surface) {
        if (surface == 0L) return 0L;
        try {
            return (long) MH_SURFACE_MAKE_IMAGE_SNAPSHOT.invokeExact(surface);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static int imageWidth(long image) {
        if (image == 0L) return 0;
        try {
            return (int) MH_IMAGE_WIDTH.invokeExact(image);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }

    public static int imageHeight(long image) {
        if (image == 0L) return 0;
        try {
            return (int) MH_IMAGE_HEIGHT.invokeExact(image);
        } catch (Throwable th) {
            throw new RuntimeException(th);
        }
    }
}
