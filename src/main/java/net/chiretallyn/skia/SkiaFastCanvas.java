package net.chiretallyn.skia;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * Bare-Metal Panama FFM Critical Fast-Path for leaf {@code SkCanvas}, {@code SkRect},
 * and {@code SkPaint} operations ({@link Linker.Option#critical(false)} + primitive {@code long}).
 * <p>
 * Score 5–7/10 on JingZero FFM Safety Matrix: zero JVM upcalls, zero safepoint polls,
 * zero {@link MemorySegment} box overhead in hot HUD/F3 rendering loops.
 */
public final class SkiaFastCanvas {

    private static final Linker LINKER = Linker.nativeLinker();
    private static final Linker.Option CRITICAL = Linker.Option.critical(false);

    private static MethodHandle bindCritical(MemorySegment addr, FunctionDescriptor desc) {
        if (addr == null || addr.equals(MemorySegment.NULL)) {
            throw new IllegalStateException("Null Skia symbol address for critical fast-path");
        }
        return LINKER.downcallHandle(addr, desc, CRITICAL);
    }

    private static final MethodHandle MH_RECT_MAKE_LTRB = bindCritical(
            Skia.SkRect_MakeLTRB$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));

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

    private static final MethodHandle MH_CANVAS_SCALE = bindCritical(
            Skia.SkCanvas_scale$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));

    private static final MethodHandle MH_CANVAS_TRANSLATE = bindCritical(
            Skia.SkCanvas_translate$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));

    private static final MethodHandle MH_CANVAS_ROTATE = bindCritical(
            Skia.SkCanvas_rotate$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_FLOAT));

    private static final MethodHandle MH_PAINT_RESET = bindCritical(
            Skia.SkPaint_reset$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_PAINT_SET_AA = bindCritical(
            Skia.SkPaint_setAntiAlias$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_BOOLEAN));

    private static final MethodHandle MH_PAINT_SET_STROKE = bindCritical(
            Skia.SkPaint_setStroke$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_BOOLEAN));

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

    private SkiaFastCanvas() {}

    public static long makeRectLTRB(float l, float t, float r, float b) {
        try {
            return (long) MH_RECT_MAKE_LTRB.invokeExact(l, t, r, b);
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
            long rect = (long) MH_RECT_MAKE_LTRB.invokeExact(l, t, r, b);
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
            long rect = (long) MH_RECT_MAKE_LTRB.invokeExact(l, t, r, b);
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
            long rect = (long) MH_RECT_MAKE_LTRB.invokeExact(l, t, r, b);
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
}
