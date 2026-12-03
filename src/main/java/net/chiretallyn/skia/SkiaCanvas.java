package net.chiretallyn.skia;

import java.lang.foreign.MemorySegment;

/**
 * Lightweight Panama FFM wrapper around native SkCanvas.
 * 100% routed through {@link SkiaFastCanvas} C2-critical downcalls with zero per-call
 * {@code SkRect_MakeLTRB} native heap allocations, supporting 16x Anisotropic filtering,
 * Trilinear/Bicubic resampling, cached text blobs, and geometric transforms.
 */
public class SkiaCanvas {

    private final MemorySegment handle;
    private final long handleAddr;

    public SkiaCanvas(MemorySegment handle) {
        this.handle = handle;
        this.handleAddr = (handle != null) ? handle.address() : 0L;
    }

    public MemorySegment handle() {
        return handle;
    }

    public MemorySegment getHandle() {
        return handle;
    }

    public long handleAddr() {
        return handleAddr;
    }

    public void clear(int argb) {
        SkiaFastCanvas.clear(handleAddr, argb);
    }

    public void drawRect(float l, float t, float r, float b, MemorySegment paint) {
        SkiaFastCanvas.drawRect(handleAddr, l, t, r, b, paint.address());
    }

    public void drawRoundRect(float l, float t, float r, float b, float rx, float ry, MemorySegment paint) {
        SkiaFastCanvas.drawRoundRect(handleAddr, l, t, r, b, rx, ry, paint.address());
    }

    public void drawLine(float x0, float y0, float x1, float y1, MemorySegment paint) {
        SkiaFastCanvas.drawLine(handleAddr, x0, y0, x1, y1, paint.address());
    }

    public void drawCircle(float cx, float cy, float radius, MemorySegment paint) {
        SkiaFastCanvas.drawCircle(handleAddr, cx, cy, radius, paint.address());
    }

    public void save() {
        SkiaFastCanvas.save(handleAddr);
    }

    public void restore() {
        SkiaFastCanvas.restore(handleAddr);
    }

    public int getSaveCount() {
        return handle != null ? Skia.SkCanvas_getSaveCount(handle) : 1;
    }

    public void restoreToCount(int saveCount) {
        if (handle != null) {
            Skia.SkCanvas_restoreToCount(handle, saveCount);
        }
    }

    public void resetMatrix() {
        if (handle != null) {
            Skia.SkCanvas_resetMatrix(handle);
        }
    }

    public void clipRect(float l, float t, float r, float b, boolean aa) {
        SkiaFastCanvas.clipRect(handleAddr, l, t, r, b, aa);
    }

    public void drawTextBlob(MemorySegment blob, float x, float y, MemorySegment paint) {
        if (blob != null && !blob.equals(MemorySegment.NULL)) {
            SkiaFastCanvas.drawTextBlob(handleAddr, blob.address(), x, y, paint.address());
        }
    }

    public void drawTextBlobRaw(long blobAddr, float x, float y, MemorySegment paint) {
        if (blobAddr != 0L && paint != null && !paint.equals(MemorySegment.NULL)) {
            SkiaFastCanvas.drawTextBlob(handleAddr, blobAddr, x, y, paint.address());
        }
    }

    /**
     * Draws an SkImage with hardware sampling options (16x AF / Trilinear / Bicubic).
     */
    public void drawImage(MemorySegment image, float x, float y, SkSamplingOptions sampling, MemorySegment paint) {
        if (image == null || image.equals(MemorySegment.NULL)) return;
        drawImageRaw(image.address(), x, y, sampling, paint);
    }

    public void drawImageRaw(long imageAddr, float x, float y, SkSamplingOptions sampling, MemorySegment paint) {
        if (imageAddr == 0L) return;
        long samplingAddr = (sampling != null) ? sampling.handle().address() : SkSamplingOptions.upqualDefault().handle().address();
        long paintAddr = (paint != null && !paint.equals(MemorySegment.NULL)) ? paint.address() : 0L;
        SkiaFastCanvas.drawImage2(handleAddr, imageAddr, x, y, samplingAddr, paintAddr);
    }

    /**
     * Draws a source rectangle of an SkImage into a destination rectangle with hardware sampling options.
     */
    public void drawImageRect(MemorySegment image, float srcL, float srcT, float srcR, float srcB,
                              float dstL, float dstT, float dstR, float dstB,
                              SkSamplingOptions sampling, MemorySegment paint) {
        if (image == null || image.equals(MemorySegment.NULL)) return;
        drawImageRectRaw(image.address(), srcL, srcT, srcR, srcB, dstL, dstT, dstR, dstB, sampling, paint);
    }

    public void drawImageRectRaw(long imageAddr, float srcL, float srcT, float srcR, float srcB,
                                 float dstL, float dstT, float dstR, float dstB,
                                 SkSamplingOptions sampling, MemorySegment paint) {
        if (imageAddr == 0L) return;
        long samplingAddr = (sampling != null) ? sampling.handle().address() : SkSamplingOptions.upqualDefault().handle().address();
        long paintAddr = (paint != null && !paint.equals(MemorySegment.NULL)) ? paint.address() : 0L;
        SkiaFastCanvas.drawImageRect(handleAddr, imageAddr,
                srcL, srcT, srcR, srcB, dstL, dstT, dstR, dstB,
                samplingAddr, paintAddr, 0 /* kStrict */);
    }

    /**
     * Draws the entire SkImage scaled to a destination rectangle with hardware sampling options.
     */
    public void drawImageRect(MemorySegment image, float dstL, float dstT, float dstR, float dstB,
                              SkSamplingOptions sampling, MemorySegment paint) {
        if (image == null || image.equals(MemorySegment.NULL)) return;
        drawImageRectRaw(image.address(), dstL, dstT, dstR, dstB, sampling, paint);
    }

    public void drawImageRectRaw(long imageAddr, float dstL, float dstT, float dstR, float dstB,
                                 SkSamplingOptions sampling, MemorySegment paint) {
        if (imageAddr == 0L) return;
        long samplingAddr = (sampling != null) ? sampling.handle().address() : SkSamplingOptions.upqualDefault().handle().address();
        long paintAddr = (paint != null && !paint.equals(MemorySegment.NULL)) ? paint.address() : 0L;
        SkiaFastCanvas.drawImageRect2(handleAddr, imageAddr, dstL, dstT, dstR, dstB, samplingAddr, paintAddr);
    }

    /**
     * Draws the entire SkiaSurface into this canvas with hardware sampling options (e.g. 16x Anisotropic).
     */
    public void drawSurface(SkiaSurface srcSurface, float x, float y, SkSamplingOptions sampling, MemorySegment paint) {
        if (srcSurface == null) return;
        long imgAddr = SkiaFastCanvas.surfaceMakeImageSnapshot(srcSurface.getSurfaceHandle().address());
        if (imgAddr == 0L) return;
        try {
            drawImageRaw(imgAddr, x, y, sampling, paint);
        } finally {
            SkiaFastCanvas.refCntUnref(imgAddr);
        }
    }

    /**
     * Draws a source region of SkiaSurface into a destination region with hardware sampling options.
     */
    public void drawSurfaceRect(SkiaSurface srcSurface, float srcL, float srcT, float srcR, float srcB,
                                float dstL, float dstT, float dstR, float dstB,
                                SkSamplingOptions sampling, MemorySegment paint) {
        if (srcSurface == null) return;
        long imgAddr = SkiaFastCanvas.surfaceMakeImageSnapshot(srcSurface.getSurfaceHandle().address());
        if (imgAddr == 0L) return;
        try {
            drawImageRectRaw(imgAddr, srcL, srcT, srcR, srcB, dstL, dstT, dstR, dstB, sampling, paint);
        } finally {
            SkiaFastCanvas.refCntUnref(imgAddr);
        }
    }

    public void scale(float sx, float sy) {
        SkiaFastCanvas.scale(handleAddr, sx, sy);
    }

    public void translate(float dx, float dy) {
        SkiaFastCanvas.translate(handleAddr, dx, dy);
    }

    public void rotate(float degrees) {
        SkiaFastCanvas.rotate(handleAddr, degrees);
    }

    public void rotate(float degrees, float px, float py) {
        SkiaFastCanvas.rotate2(handleAddr, degrees, px, py);
    }

    public void concat(MemorySegment matrix) {
        if (matrix != null && !matrix.equals(MemorySegment.NULL)) {
            SkiaFastCanvas.concat(handleAddr, matrix.address());
        }
    }

    public void drawPicture(MemorySegment picture) {
        if (picture != null && !picture.equals(MemorySegment.NULL)) {
            Skia.SkCanvas_drawPicture(handle, picture);
        }
    }

    public void drawVertices(MemorySegment vertices, int blendMode, MemorySegment paint) {
        if (vertices != null && !vertices.equals(MemorySegment.NULL)
                && paint != null && !paint.equals(MemorySegment.NULL)) {
            Skia.SkCanvas_drawVertices(handle, vertices, blendMode, paint);
        }
    }
}
