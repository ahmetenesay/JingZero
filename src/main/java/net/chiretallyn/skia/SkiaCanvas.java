package net.chiretallyn.skia;

import java.lang.foreign.MemorySegment;

/**
 * Lightweight Panama FFM wrapper around native SkCanvas.
 * Fully GPU-accelerated with support for 16x Anisotropic filtering,
 * Trilinear/Bicubic resampling, text blobs, and geometric transforms.
 */
public class SkiaCanvas {

    private final MemorySegment handle;

    public SkiaCanvas(MemorySegment handle) {
        this.handle = handle;
    }

    public MemorySegment handle() {
        return handle;
    }

    public MemorySegment getHandle() {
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

    /**
     * Draws an SkImage with hardware sampling options (16x AF / Trilinear / Bicubic).
     */
    public void drawImage(MemorySegment image, float x, float y, SkSamplingOptions sampling, MemorySegment paint) {
        if (image == null || image.equals(MemorySegment.NULL)) return;
        MemorySegment samplingHandle = (sampling != null) ? sampling.handle() : SkSamplingOptions.upqualDefault().handle();
        MemorySegment paintHandle = (paint != null) ? paint : MemorySegment.NULL;
        Skia.SkCanvas_drawImage_2(handle, image, x, y, samplingHandle, paintHandle);
    }

    /**
     * Draws a source rectangle of an SkImage into a destination rectangle with hardware sampling options.
     */
    public void drawImageRect(MemorySegment image, float srcL, float srcT, float srcR, float srcB,
                              float dstL, float dstT, float dstR, float dstB,
                              SkSamplingOptions sampling, MemorySegment paint) {
        if (image == null || image.equals(MemorySegment.NULL)) return;
        MemorySegment srcRect = Skia.SkRect_MakeLTRB(srcL, srcT, srcR, srcB);
        MemorySegment dstRect = Skia.SkRect_MakeLTRB(dstL, dstT, dstR, dstB);
        MemorySegment samplingHandle = (sampling != null) ? sampling.handle() : SkSamplingOptions.upqualDefault().handle();
        MemorySegment paintHandle = (paint != null) ? paint : MemorySegment.NULL;
        Skia.SkCanvas_drawImageRect(handle, image, srcRect, dstRect, samplingHandle, paintHandle, 0 /* kStrict */);
    }

    /**
     * Draws the entire SkImage scaled to a destination rectangle with hardware sampling options.
     */
    public void drawImageRect(MemorySegment image, float dstL, float dstT, float dstR, float dstB,
                              SkSamplingOptions sampling, MemorySegment paint) {
        if (image == null || image.equals(MemorySegment.NULL)) return;
        MemorySegment dstRect = Skia.SkRect_MakeLTRB(dstL, dstT, dstR, dstB);
        MemorySegment samplingHandle = (sampling != null) ? sampling.handle() : SkSamplingOptions.upqualDefault().handle();
        MemorySegment paintHandle = (paint != null) ? paint : MemorySegment.NULL;
        Skia.SkCanvas_drawImageRect_2(handle, image, dstRect, samplingHandle, paintHandle);
    }

    /**
     * Draws the entire SkiaSurface into this canvas with hardware sampling options (e.g. 16x Anisotropic).
     */
    public void drawSurface(SkiaSurface srcSurface, float x, float y, SkSamplingOptions sampling, MemorySegment paint) {
        if (srcSurface == null) return;
        MemorySegment img = Skia.SkSurface_makeImageSnapshot(srcSurface.getSurfaceHandle());
        if (img == null || img.equals(MemorySegment.NULL)) return;
        try {
            drawImage(img, x, y, sampling, paint);
        } finally {
            Skia.SkRefCntBase_unref(img);
        }
    }

    /**
     * Draws a source region of SkiaSurface into a destination region with hardware sampling options.
     */
    public void drawSurfaceRect(SkiaSurface srcSurface, float srcL, float srcT, float srcR, float srcB,
                                float dstL, float dstT, float dstR, float dstB,
                                SkSamplingOptions sampling, MemorySegment paint) {
        if (srcSurface == null) return;
        MemorySegment img = Skia.SkSurface_makeImageSnapshot(srcSurface.getSurfaceHandle());
        if (img == null || img.equals(MemorySegment.NULL)) return;
        try {
            drawImageRect(img, srcL, srcT, srcR, srcB, dstL, dstT, dstR, dstB, sampling, paint);
        } finally {
            Skia.SkRefCntBase_unref(img);
        }
    }

    public void scale(float sx, float sy) {
        Skia.SkCanvas_scale(handle, sx, sy);
    }

    public void translate(float dx, float dy) {
        Skia.SkCanvas_translate(handle, dx, dy);
    }

    public void rotate(float degrees) {
        Skia.SkCanvas_rotate(handle, degrees);
    }

    public void rotate(float degrees, float px, float py) {
        Skia.SkCanvas_rotate_2(handle, degrees, px, py);
    }

    public void concat(MemorySegment matrix) {
        if (matrix != null && !matrix.equals(MemorySegment.NULL)) {
            Skia.SkCanvas_concat(handle, matrix);
        }
    }
}
