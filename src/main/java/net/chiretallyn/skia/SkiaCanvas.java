package net.chiretallyn.skia;

import java.lang.foreign.MemorySegment;

/**
 * Lightweight Panama FFM wrapper around native SkCanvas.
 */
public class SkiaCanvas {

    private final MemorySegment handle;

    public SkiaCanvas(MemorySegment handle) {
        this.handle = handle;
    }

    public MemorySegment handle() {
        return handle;
    }

    public void clear(int argb) {
        Skia.SkCanvas_clear(handle, argb);
    }

    public void drawRect(float l, float t, float r, float b, MemorySegment paint) {
        MemorySegment rect = Skia.SkRect_MakeLTRB(l, t, r, b);
        Skia.SkCanvas_drawRect(handle, rect, paint);
    }

    public void drawRoundRect(float l, float t, float r, float b, float rx, float ry, MemorySegment paint) {
        MemorySegment rect = Skia.SkRect_MakeLTRB(l, t, r, b);
        Skia.SkCanvas_drawRoundRect(handle, rect, rx, ry, paint);
    }

    public void drawLine(float x0, float y0, float x1, float y1, MemorySegment paint) {
        Skia.SkCanvas_drawLine(handle, x0, y0, x1, y1, paint);
    }

    public void drawCircle(float cx, float cy, float radius, MemorySegment paint) {
        Skia.SkCanvas_drawCircle(handle, cx, cy, radius, paint);
    }

    public void save() {
        Skia.SkCanvas_save(handle);
    }

    public void restore() {
        Skia.SkCanvas_restore(handle);
    }

    public void clipRect(float l, float t, float r, float b, boolean aa) {
        MemorySegment rect = Skia.SkRect_MakeLTRB(l, t, r, b);
        Skia.SkCanvas_clipRect_3(handle, rect, aa);
    }

    public void drawTextBlob(MemorySegment blob, float x, float y, MemorySegment paint) {
        if (blob != null && !blob.equals(MemorySegment.NULL)) {
            Skia.SkCanvas_drawTextBlob(handle, blob, x, y, paint);
        }
    }
}
