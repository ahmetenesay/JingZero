package net.chiretallyn.skia;

import net.chiretallyn.skia.core.SkImageInfo_h;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * Off-heap raster surface powered by native Skia via Project Panama FFM.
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
    private final boolean gpuBacked;
    private final java.lang.ref.Cleaner.Cleanable cleanable;
    private final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean(false);

    public SkiaSurface(int width, int height) {
        this(width, height, null);
    }

    public SkiaSurface(int width, int height, MemorySegment sharedBuffer) {
        SkiaLoader.load();
        this.width = width;
        this.height = height;
        this.rowBytes = (long) width * 4L;
        this.gpuBacked = false;

        if (sharedBuffer != null && !sharedBuffer.equals(MemorySegment.NULL)) {
            this.arena = null;
            this.pixelBuffer = sharedBuffer;
        } else {
            this.arena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
            this.pixelBuffer = arena.allocate((long) width * height * 4L, 64L);
        }

        // Create N32 Premul ImageInfo (colorType=4/N32, alphaType=3/Premul)
        this.imageInfo = SkImageInfo_Make_local(width, height, 4, 3);

        // Create WrapPixels surface over off-heap pixelBuffer
        this.surfaceHandle = Skia.SkSurfaces_WrapPixels(imageInfo, pixelBuffer, rowBytes, MemorySegment.NULL);

        // Acquire canvas
        MemorySegment canvasHandle = Skia.SkSurface_getCanvas(surfaceHandle);
        this.canvas = new SkiaCanvas(canvasHandle);

        // Bind surface C++ handle and backing memory to Shenandoah GC Cleaner
        this.cleanable = net.chiretallyn.jing_zero.memory.VulkanVramCleaner.registerSurface(
                this, this.surfaceHandle, this.arena, (long) width * height * 4L);
    }

    private SkiaSurface(int width, int height, MemorySegment imageInfo, MemorySegment surfaceHandle, boolean gpuBacked) {
        this.width = width;
        this.height = height;
        this.arena = null;
        this.imageInfo = imageInfo;
        this.surfaceHandle = surfaceHandle;
        this.pixelBuffer = MemorySegment.NULL;
        this.rowBytes = (long) width * 4L;
        this.gpuBacked = gpuBacked;
        MemorySegment canvasHandle = Skia.SkSurface_getCanvas(surfaceHandle);
        this.canvas = new SkiaCanvas(canvasHandle);
        this.cleanable = net.chiretallyn.jing_zero.memory.VulkanVramCleaner.registerSurface(
                this, this.surfaceHandle, null, (long) width * height * 4L);
    }

    /**
     * Creates a Ganesh Vulkan GPU-backed Skia render target surface directly in VRAM.
     * Returns null if Ganesh is unavailable or allocation fails so callers can fall back cleanly.
     */
    public static SkiaSurface createVulkanRenderTarget(int width, int height, int vkColorFormat) {
        if (!SkiaVulkanContext.isAvailable() || width <= 0 || height <= 0) {
            return null;
        }
        try {
            SkiaLoader.load();
            MemorySegment info = SkImageInfo_h.SkImageInfo_MakeN32Premul(width, height);
            MemorySegment surf = net.chiretallyn.skia.gpu.ganesh.SkSurfaceGanesh_h.SkSurfaces_RenderTarget_2(
                    SkiaVulkanContext.getGrDirectContext(),
                    1 /* skgpu::Budgeted::kYes */,
                    info,
                    1 /* sampleCount */,
                    MemorySegment.NULL
            );
            if (surf == null || surf.equals(MemorySegment.NULL)) {
                surf = net.chiretallyn.skia.gpu.ganesh.SkSurfaceGanesh_h.SkSurfaces_RenderTarget_3(
                        SkiaVulkanContext.getGrDirectContext(),
                        1 /* skgpu::Budgeted::kYes */,
                        info
                );
            }
            if (surf == null || surf.equals(MemorySegment.NULL)) {
                return null;
            }
            return new SkiaSurface(width, height, info, surf, true);
        } catch (Throwable t) {
            return null;
        }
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

    public MemorySegment getCanvasHandle() {
        return canvas != null ? canvas.handle() : MemorySegment.NULL;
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

    public boolean isGpuBacked() {
        return gpuBacked;
    }

    public MemorySegment makeImageSnapshot() {
        return Skia.SkSurface_makeImageSnapshot(surfaceHandle);
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (cleanable != null) {
                cleanable.clean();
            } else {
                if (surfaceHandle != null && !surfaceHandle.equals(MemorySegment.NULL)) {
                    Skia.SkRefCntBase_unref(surfaceHandle);
                }
                if (arena != null) {
                    arena.close();
                }
            }
        }
    }
}
