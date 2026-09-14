package net.chiretallyn.skia;

import net.chiretallyn.skia.core.SkImageInfo_h;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Off-heap raster surface powered by native Skia via Project Panama.
 */
public class SkiaSurface implements AutoCloseable {

    private final int width;
    private final int height;
    private final Arena arena;
    private final MemorySegment imageInfo;
    private final MemorySegment surfaceHandle;
    private final MemorySegment pixelBuffer;
    private final long rowBytes;
    private final SkiaCanvas canvas;

    public SkiaSurface(int width, int height) {
        SkiaLoader.load();
        this.width = width;
        this.height = height;
        this.arena = Arena.ofConfined();
        this.rowBytes = (long) width * 4;

        // Allocate off-heap pixel buffer
        this.pixelBuffer = arena.allocate((long) width * height * 4);

        // Create N32 Premul ImageInfo (colorType=4/N32, alphaType=3/Premul)
        this.imageInfo = SkImageInfo_Make_local(width, height, 4, 3);

        // Create WrapPixels surface over off-heap pixelBuffer
        this.surfaceHandle = Skia.SkSurfaces_WrapPixels(imageInfo, pixelBuffer, rowBytes, MemorySegment.NULL);

        // Acquire canvas
        MemorySegment canvasHandle = Skia.SkSurface_getCanvas(surfaceHandle);
        this.canvas = new SkiaCanvas(canvasHandle);
    }

    private static MemorySegment SkImageInfo_Make_local(int width, int height, int colorType, int alphaType) {
        return SkImageInfo_h.SkImageInfo_Make(width, height, colorType, alphaType);
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public SkiaCanvas getCanvas() {
        return canvas;
    }

    public MemorySegment getPixelBuffer() {
        return pixelBuffer;
    }

    public MemorySegment getSurfaceHandle() {
        return surfaceHandle;
    }

    public long getRowBytes() {
        return rowBytes;
    }

    @Override
    public void close() {
        arena.close();
    }
}
