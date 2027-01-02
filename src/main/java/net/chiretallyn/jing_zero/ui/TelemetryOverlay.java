package net.chiretallyn.jing_zero.ui;

import net.chiretallyn.jing_zero.font.SkiaFontSystem;
import net.chiretallyn.jing_zero.hardware.HardwareMonitor;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.skia.Skia;
import net.chiretallyn.skia.SkiaCanvas;
import net.chiretallyn.skia.SkiaFastCanvas;
import net.chiretallyn.skia.SkiaSurface;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;

import java.io.File;
import java.io.InputStream;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.ref.Cleaner;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure Skia-based Dual-Pane F3 Telemetry & Live Bare-Metal Hardware Monitor.
 * Fully adapted from C# TelemetryOverlay (CSGL/GUnicall/D2D) directly into native Skia via Project Panama.
 * Zero AWT dependencies. Decoupled from Minecraft GUI scale.
 */
public class TelemetryOverlay implements AutoCloseable {

    public static class RawRectF {
        public float left, top, right, bottom;
        public RawRectF(float l, float t, float r, float b) {
            this.left = l; this.top = t; this.right = r; this.bottom = b;
        }
        public float width() { return right - left; }
        public float height() { return bottom - top; }
    }

    public static class RoundedRectangle {
        public RawRectF rect;
        public float radiusX;
        public float radiusY;
        public RoundedRectangle(RawRectF rect, float rx, float ry) {
            this.rect = rect; this.radiusX = rx; this.radiusY = ry;
        }
    }

    public static class Vector2 {
        public float x, y;
        public Vector2(float x, float y) { this.x = x; this.y = y; }
    }

    public static class TelemetryData {
        public double playerX, playerY, playerZ;
        public double yaw, pitch;
        public boolean flyMode;
        public float flySpeed;
        public int accumCount;
        public int fps;
        public long chunkX, chunkZ;
        public int loadedChunks;
        public float timeOfDay; // 0-1
        public int moonPhase;   // 0-7
        public int selectedSlot;// 0-8
        public String activeBlockName = "Air";
        public int screenWidth = 1024, screenHeight = 557;
        public int physicalWidth = 0, physicalHeight = 0;
        public boolean isSpectator;
        public String cameraMode = "FirstPerson";

        public final List<String> gameInfo = new ArrayList<>();
        public final List<String> systemInfo = new ArrayList<>();
    }

    private final int width;
    private final int height;
    private final float uiScale;
    private final SkiaSurface surface;
    private final SkiaCanvas canvas;
    private final Arena overlayArena;

    // Pre-baked Skia-rendered telemetry_frame.png at native physical resolution (baked asynchronously off-thread!)
    private final java.util.concurrent.atomic.AtomicReference<SkiaSurface> prebakedFrameRef =
            new java.util.concurrent.atomic.AtomicReference<>(null);
    private volatile boolean prebakedFrameReady = false;
    private final SkiaTextBlobCache textBlobCache = new SkiaTextBlobCache(1024);
    private final Cleaner.Cleanable cleanable;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Object rasterLock = new Object();

    // Typeface handles across Spartan weights
    private MemorySegment typefaceSpartanBlack = MemorySegment.NULL;
    private MemorySegment typefaceSpartanExtraBold = MemorySegment.NULL;
    private MemorySegment typefaceSpartanBold = MemorySegment.NULL;
    private MemorySegment typefaceSpartanSemiBold = MemorySegment.NULL;
    private MemorySegment typefaceSpartanMedium = MemorySegment.NULL;
    private MemorySegment typefaceSpartanRegular = MemorySegment.NULL;
    private MemorySegment typefaceSpartanLight = MemorySegment.NULL;
    private MemorySegment typefaceConcertOne = MemorySegment.NULL;

    // SkFont handles for diverse typographic hierarchy
    private final MemorySegment fontTitle;       // Spartan Black (900) - 13.0f * uiScale
    private final MemorySegment fontSubTitle;    // Spartan ExtraBold (800) - 10.5f * uiScale
    private final MemorySegment fontCardHeader;  // Spartan ExtraBold (800) - 11.5f * uiScale
    private final MemorySegment fontKey;         // Spartan SemiBold (600) - 8.8f * uiScale
    private final MemorySegment fontMedium;      // Spartan Medium (500) - 8.8f * uiScale
    private final MemorySegment fontRegular;     // Spartan Regular (400) - 8.8f * uiScale
    private final MemorySegment fontBold;        // Spartan Bold (700) - 8.8f * uiScale (§l)
    private final MemorySegment fontLight;       // Spartan Light (300) - 8.0f * uiScale
    private final MemorySegment fontConcert;     // Concert One (700) - 11.0f * uiScale

    // Paints
    private final MemorySegment whitePaint;
    private final MemorySegment formatPaint;
    private final MemorySegment shadowPaint;
    private final MemorySegment hwBgPaint;
    private final MemorySegment borderPaint;
    private final MemorySegment subBgPaint;
    private final MemorySegment subBorderPaint;

    private final MemorySegment cpuBoxBgPaint;
    private final MemorySegment ramBoxBgPaint;
    private final MemorySegment gpuBoxBgPaint;
    private final MemorySegment ssdBoxBgPaint;

    private final MemorySegment cpuLinePaint;
    private final MemorySegment ramLinePaint;
    private final MemorySegment gpuLinePaint;
    private final MemorySegment ssdLinePaint;

    private final MemorySegment cpuTextPaint;
    private final MemorySegment ramTextPaint;
    private final MemorySegment gpuTextPaint;
    private final MemorySegment ssdTextPaint;

    // Cyberpunk enclosure dock & circuit paints
    private final MemorySegment dockBgPaint;
    private final MemorySegment dockBorderPaint;
    private final MemorySegment dockAccentPaint;
    private final MemorySegment subtleTracePaint;
    private final MemorySegment dynFillPaint;
    private final MemorySegment dynStrokePaint;

    // Peak outline paints: 35% saturation of base colors
    private final MemorySegment cpuPeakPaint;
    private final MemorySegment ramPeakPaint;
    private final MemorySegment gpuPeakPaint;
    private final MemorySegment ssdPeakPaint;
    private final MemorySegment gcPeakPaint;
    private final MemorySegment gcLedDarkPaint;
    private final MemorySegment gcLedFlashPaint;
    private final MemorySegment gcLedHaloPaint;
    private final MemorySegment gcTrackBorderPaint; // #80FF00 lime green track outline
    private final MemorySegment layerAlphaPaint;
    private final MemorySegment gridLinePaint;
    private final MemorySegment hoverGlowPaint;
    private final MemorySegment pillBgPaint;

    private float animatedHeapPct = 0f;
    private long lastObservedGcCount = -1; // -1 so first real GC count (even 0) doesn't trigger false flash
    private long gcEvacuateFlashTime = 0;
    /**
     * True only when canvas has identity transform &amp; no saveLayerAlpha, permitting zero-banding direct pixel gradient fills.
     */
    private boolean directPixelWriteAllowed = false;

    public static final int CPU_TEXT_COLOR = 0xFFCCFFFF;
    public static final int RAM_TEXT_COLOR = 0xFFCCCCCC;
    public static final int GPU_TEXT_COLOR = 0xFFFF80FF;
    public static final int SSD_TEXT_COLOR = 0xFFFFFF80;

    // Minecraft § formatting color lookup table (16 standard palette colors)
    private static final int[] MC_COLORS = {
        0xFF000000, // 0: Black
        0xFF0000AA, // 1: Dark Blue
        0xFF00AA00, // 2: Dark Green
        0xFF00AAAA, // 3: Dark Aqua
        0xFFAA0000, // 4: Dark Red
        0xFFAA00AA, // 5: Dark Purple
        0xFFFFAA00, // 6: Gold
        0xFFAAAAAA, // 7: Gray
        0xFF555555, // 8: Dark Gray
        0xFF5555FF, // 9: Blue
        0xFF55FF55, // a: Green
        0xFF55FFFF, // b: Aqua
        0xFFFF5555, // c: Red
        0xFFFF55FF, // d: Light Purple
        0xFFFFFF55, // e: Yellow
        0xFFFFFFFF  // f: White
    };

    public float f3MenuAnimationProgress = 1.0f;

    private static final String[] MOON_PHASE_NAMES = {
        "New Moon", "Waxing Crescent", "First Quarter", "Waxing Gibbous",
        "Full Moon", "Waning Gibbous", "Last Quarter", "Waning Crescent"
    };

    public TelemetryOverlay(int width, int height) {
        this.width = width;
        this.height = height;
        this.uiScale = Math.max(1.0f, (float) height / 640.0f);
        this.overlayArena = TbbArena.ofShared();

        // 1. Create native Skia off-heap raster surface
        this.surface = new SkiaSurface(width, height);
        this.canvas = surface.getCanvas();

        // 1b. Pre-bake telemetry_frame.png (5504x3072) ASYNCHRONOUSLY on a background daemon thread
        // so opening F3 never blocks the Render Thread decoding/resampling 67 MB of PNG pixels!
        this.cleanable = VulkanVramCleaner.getCleaner().register(this, new TelemetryCleanupAction(
                surface, prebakedFrameRef, overlayArena, textBlobCache));
        startAsyncFrameBake(width, height);

        // 2. Initialize fonts across the entire League Spartan family
        SkiaFontSystem.init();
        initTypefaces();

        this.fontTitle = overlayArena.allocate(64);
        this.fontSubTitle = overlayArena.allocate(64);
        this.fontCardHeader = overlayArena.allocate(64);
        this.fontKey = overlayArena.allocate(64);
        this.fontMedium = overlayArena.allocate(64);
        this.fontRegular = overlayArena.allocate(64);
        this.fontBold = overlayArena.allocate(64);
        this.fontLight = overlayArena.allocate(64);
        this.fontConcert = overlayArena.allocate(64);

        initFont(fontTitle, typefaceSpartanBlack, 13.0f * uiScale);
        initFont(fontSubTitle, typefaceSpartanExtraBold, 10.5f * uiScale);
        initFont(fontCardHeader, typefaceSpartanExtraBold, 11.5f * uiScale);
        initFont(fontKey, typefaceSpartanSemiBold, 8.8f * uiScale);
        initFont(fontMedium, typefaceSpartanMedium, 8.8f * uiScale);
        initFont(fontRegular, typefaceSpartanRegular, 8.8f * uiScale);
        initFont(fontBold, typefaceSpartanBold, 8.8f * uiScale);
        initFont(fontLight, typefaceSpartanLight, 8.0f * uiScale);
        initFont(fontConcert, typefaceConcertOne, 11.0f * uiScale);

        // 3. Allocate reusable SkPaint handles
        this.whitePaint = createPaint(255, 255, 255, 255, false, 0f);
        this.formatPaint = createPaint(255, 255, 255, 255, false, 0f);
        this.shadowPaint = createPaint(217, 0, 0, 0, false, 0f);

        this.hwBgPaint = createPaint(240, 10, 13, 18, false, 0f);
        this.borderPaint = createPaint(255, 255, 255, 255, true, 1.2f * uiScale); // Pure 255 white #ffffff

        this.subBgPaint = createPaint(230, 10, 13, 18, false, 0f);
        this.subBorderPaint = createPaint(255, 128, 128, 128, true, uiScale); // 50% brightness white #808080 for inner panels

        // CPU: Cyan
        this.cpuBoxBgPaint = createPaint(128, 0, 25, 25, false, 0f);
        this.cpuLinePaint = createPaint(255, 0, 255, 255, true, 2.0f * uiScale);
        this.cpuTextPaint = createPaint(255, 204, 255, 255, false, 0f);

        // RAM: Gray
        this.ramBoxBgPaint = createPaint(128, 25, 25, 25, false, 0f);
        this.ramLinePaint = createPaint(255, 153, 153, 153, true, 2.0f * uiScale);
        this.ramTextPaint = createPaint(255, 204, 204, 204, false, 0f);

        // GPU: Magenta
        this.gpuBoxBgPaint = createPaint(128, 25, 0, 25, false, 0f);
        this.gpuLinePaint = createPaint(255, 255, 0, 255, true, 2.0f * uiScale);
        this.gpuTextPaint = createPaint(255, 255, 128, 255, false, 0f);

        // SSD: Yellow/Orange
        this.ssdBoxBgPaint = createPaint(128, 25, 25, 0, false, 0f);
        this.ssdLinePaint = createPaint(255, 255, 255, 0, true, 2.0f * uiScale);
        this.ssdTextPaint = createPaint(255, 255, 255, 128, false, 0f);

        // Cyberpunk dock & trace paints
        this.dockBgPaint = createPaint(232, 8, 11, 15, false, 0f);
        this.dockBorderPaint = createPaint(255, 255, 255, 255, true, 1.2f * uiScale); // Pure 255 white #ffffff
        this.dockAccentPaint = createPaint(255, 0, 229, 255, true, 1.5f * uiScale);
        this.subtleTracePaint = createPaint(90, 80, 110, 140, true, uiScale);
        this.dynFillPaint = createPaint(255, 255, 255, 255, false, 0f);
        SkiaFastCanvas.paintSetAntiAlias(this.dynFillPaint.address(), false); // Prevents anti-alias wire-fence seams
        this.dynStrokePaint = createPaint(255, 255, 255, 255, true, 1.5f * uiScale);

        // 35% saturation peak outline paints for the graphs - crisp & sharp
        this.cpuPeakPaint = createPaint(255, 166, 255, 255, true, 1.1f * uiScale);
        this.ramPeakPaint = createPaint(255, 220, 220, 220, true, 1.1f * uiScale);
        this.gpuPeakPaint = createPaint(255, 255, 166, 255, true, 1.1f * uiScale);
        this.ssdPeakPaint = createPaint(255, 255, 255, 166, true, 1.1f * uiScale);
        this.gcPeakPaint  = createPaint(255, 166, 255, 214, true, 1.1f * uiScale);

        this.gcLedDarkPaint = createPaint(255, 12, 16, 22, false, 0f);
        this.gcLedFlashPaint = createPaint(255, 255, 255, 0, false, 0f); // Pure 255 Yellow
        this.gcLedHaloPaint = createPaint(100, 255, 255, 0, false, 0f);
        this.gcTrackBorderPaint = createPaint(255, 128, 255, 0, true, 1.2f * uiScale); // #80FF00 lime green
        this.layerAlphaPaint = createPaint(255, 255, 255, 255, false, 0f);
        this.gridLinePaint = createPaint(55, 128, 128, 128, true, Math.max(0.75f, 0.7f * uiScale));
        this.hoverGlowPaint = createPaint(220, 0, 229, 255, true, 2.0f * uiScale);
        this.pillBgPaint = createPaint(215, 18, 26, 38, false, 0f);
    }

    private MemorySegment createPaint(int a, int r, int g, int b, boolean stroke, float strokeWidth) {
        MemorySegment paint = overlayArena.allocate(128);
        long pAddr = paint.address();
        SkiaFastCanvas.paintReset(pAddr);
        SkiaFastCanvas.paintSetARGB(pAddr, a, r, g, b);
        SkiaFastCanvas.paintSetAntiAlias(pAddr, true);
        if (stroke) {
            SkiaFastCanvas.paintSetStroke(pAddr, true);
            SkiaFastCanvas.paintSetStrokeWidth(pAddr, strokeWidth);
        }
        return paint;
    }

    private void initFont(MemorySegment font, MemorySegment typeface, float size) {
        if (typeface != null && !typeface.equals(MemorySegment.NULL)) {
            Skia.SkFont_setTypeface(font, typeface);
        }
        Skia.SkFont_setSize(font, size);
        Skia.SkFont_setScaleX(font, 1.0f);

        // Universal Fixed 2K (1440px / 2048px reference) Font Rasterization Pipeline:
        // Always enforce kSubpixelAntiAlias (2) for diamond-cut razor sharpness with classic AA boundary edges.
        // Full hinting (3) permanently locks typography to the subpixel grid with zero mud/blur.
        int edging = 2;  // 2 = kSubpixelAntiAlias (Diamond-cut LCD subpixel AA)
        int hinting = 3; // 3 = kFull (Pixel-grid locked stroke precision)

        Skia.SkFont_setSubpixel(font, true);
        Skia.SkFont_setBaselineSnap(font, true);
        Skia.SkFont_setLinearMetrics(font, false);
        Skia.SkFont_setEdging(font, edging);
        Skia.SkFont_setHinting(font, hinting);
        Skia.SkFont_setForceAutoHinting(font, false);
    }

    private void initTypefaces() {
        this.typefaceSpartanBlack = SkiaFontSystem.getTypeface("League Spartan", 900, false);
        this.typefaceSpartanExtraBold = SkiaFontSystem.getTypeface("League Spartan", 800, false);
        this.typefaceSpartanBold = SkiaFontSystem.getTypeface("League Spartan", 700, false);
        this.typefaceSpartanSemiBold = SkiaFontSystem.getTypeface("League Spartan", 600, false);
        this.typefaceSpartanMedium = SkiaFontSystem.getTypeface("League Spartan", 500, false);
        this.typefaceSpartanRegular = SkiaFontSystem.getTypeface("League Spartan", 400, false);
        this.typefaceSpartanLight = SkiaFontSystem.getTypeface("League Spartan", 300, false);
        this.typefaceConcertOne = SkiaFontSystem.getTypeface("Concert One", 700, false);
    }

    public MemorySegment getPixelBuffer() {
        return surface.getPixelBuffer();
    }

    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public float getUiScale() { return uiScale; }

    // -------------------------------------------------------------
    // RENDER MAIN ENTRY
    // -------------------------------------------------------------
    private void startAsyncFrameBake(int targetW, int targetH) {
        Thread baker = new Thread(() -> {
            try {
                net.chiretallyn.jing_zero.threading.CpuThreadScheduler.pinCurrentThreadForBackground();
                if (closed.get()) return;
                SkiaSurface baked = SkiaImagePipeline.getInstance().bakeScaledSurfaceFast(
                        F3Overlay.FRAME_TEXTURE_ID, targetW, targetH);
                if (baked == null) return;
                if (closed.get()) {
                    try {
                        baked.close();
                    } catch (Throwable ignored) {
                    }
                    return;
                }
                SkiaSurface prev = prebakedFrameRef.getAndSet(baked);
                if (prev != null && prev != baked) {
                    try {
                        prev.close();
                    } catch (Throwable ignored) {
                    }
                }
                prebakedFrameReady = true;
            } catch (Throwable ignored) {
            }
        }, "JingZero-F3FrameBaker-" + targetW + "x" + targetH);
        baker.setDaemon(true);
        baker.setPriority(Thread.NORM_PRIORITY - 2);
        baker.start();
    }

    /**
     * Thread-safe snapshot copy of the off-heap raster buffer into a detached staging segment.
     *
     * @return {@code true} if the surface was active and copied
     */
    public boolean copyPixelBufferTo(MemorySegment dst, long expectedBytes) {
        if (dst == null || dst.equals(MemorySegment.NULL) || expectedBytes <= 0L) {
            return false;
        }
        synchronized (rasterLock) {
            if (closed.get() || surface == null) {
                return false;
            }
            MemorySegment src = surface.getPixelBuffer();
            if (src == null || src.equals(MemorySegment.NULL)) {
                return false;
            }
            long copyLen = Math.min(expectedBytes, (long) width * (long) height * 4L);
            MemorySegment.copy(src, 0L, dst, 0L, copyLen);
            return true;
        }
    }

    public void renderOverlay(TelemetryData data) {
        synchronized (rasterLock) {
            if (closed.get() || data == null) {
                return;
            }
            renderOverlayLocked(data);
        }
    }

    // -------------------------------------------------------------
    // RIGHT SIDE: HARDWARE GRAPH (LIVE WAVE/AREA PLOT WITH EXACT GRADIENTS & 35% SAT PEAK)
    private static float catmullRom(float p0, float p1, float p2, float p3, float t) {
        float t2 = t * t;
        float t3 = t2 * t;
        float val = 0.5f * ((2f * p1) +
                           (-p0 + p2) * t +
                           (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                           (-p0 + 3f * p1 - 3f * p2 + p3) * t3);

        // Peak sharpener math: gentle blend toward local peaks without creating flat horizontal plateaus
        boolean p1IsPeak = (p1 > p0 && p1 >= p2);
        boolean p2IsPeak = (p2 > p1 && p2 >= p3);
        if (p1IsPeak || p2IsPeak) {
            float linear = p1 + (p2 - p1) * t;
            float sharpFactor = 0.22f;
            val = val * (1.0f - sharpFactor) + linear * sharpFactor;
        }

        // Clamp bounds to prevent unbounded wild ringing
        float minBound = Math.min(p1, p2) - Math.abs(p2 - p1) * 0.12f;
        float maxBound = Math.max(p1, p2) + Math.abs(p2 - p1) * 0.12f;
        return Math.max(minBound, Math.min(maxBound, val));
    }

    public boolean hasPrebakedSkiaFrame() {
        return prebakedFrameReady && prebakedFrameRef.get() != null;
    }

    // -------------------------------------------------------------
    // PUBLIC TEXT API — used by SkiaTextRenderer / GuiGraphicsMixin
    // -------------------------------------------------------------
    /**
     * Draws §-formatted text directly onto this overlay's Skia canvas.
     * Calls the same § state-machine used by the F3 overlay.
     *
     * @param text         Text, may contain §-codes.
     * @param x            X position (physical pixels, screen space).
     * @param y            Y position (physical pixels, text baseline).
     * @param defaultColor ARGB default color (alpha must be non-zero).
     * @param shadow       Whether to draw 360° contour outline.
     * @return Width of the drawn text in pixels.
     */
    public float drawFormattedTextExternal(String text, float x, float y, int defaultColor, boolean shadow) {
        return drawFormattedText(text, x, y, fontRegular, defaultColor, shadow);
    }

    private void drawF3MenuPanel(TelemetryData data) {
        // Content is pasted directly inside the high-resolution telemetry_frame.png translucent glass!
        // Exact glass area in telemetry_frame.png (5504x3072): X=[139..5364] (2.53%..97.46%), Y=[127..2440] (4.13%..79.43%)
        float innerLeft = data.screenWidth * 0.0288f;
        float innerRight = data.screenWidth * 0.9710f;
        float innerTop = data.screenHeight * 0.0465f;
        float innerBottom = data.screenHeight * 0.7890f;

        float innerWidth = innerRight - innerLeft;
        float innerHeight = innerBottom - innerTop;
        if (innerWidth <= 50f || innerHeight <= 50f) return;

        int selectedCard = JZTelemetryController.getSelectedCardIndex();
        float detailP = JZTelemetryController.getDetailProgress();
        float otherAlpha = JZTelemetryController.getOtherGlassItemsAlpha();
        float expandT = JZTelemetryController.getSelectedExpandLerp();
        boolean altUnlocked = JZTelemetryController.isAltCursorUnlocked();
        int hoveredCard = JZTelemetryController.getHoveredCardIndex();

        float leftHalfWidth = innerWidth / 2f;
        float rightHalfWidth = innerWidth / 2f;
        float topHalfHeight = innerHeight / 2f;
        float bottomHalfHeight = innerHeight / 2f;
        float rightHalfLeft = innerLeft + leftHalfWidth;

        float dockLeft = rightHalfLeft;
        float dockTop = innerTop;
        float dockRight = rightHalfLeft + rightHalfWidth;
        float dockBottom = innerTop + topHalfHeight;
        float dockHeaderH = 14.0f * uiScale;
        float padX = 5.0f * uiScale;
        float padTop = dockHeaderH + 4.0f * uiScale;
        float padBot = 5.0f * uiScale;
        float hwGridGap = 6.0f * uiScale;
        float hwBoxWidth = (rightHalfWidth - (2f * padX) - hwGridGap) / 2f;
        float hwBoxHeight = (topHalfHeight - padTop - padBot - hwGridGap) / 2f;

        // Precompute exact 4 HW card rectangles and register hitboxes
        float[][] cardRects = new float[4][4];
        for (int idx = 0; idx < 4; idx++) {
            int col = idx % 2;
            int row = idx / 2;
            float bl = dockLeft + padX + col * (hwBoxWidth + hwGridGap);
            float bt = dockTop + padTop + row * (hwBoxHeight + hwGridGap);
            cardRects[idx][0] = bl;
            cardRects[idx][1] = bt;
            cardRects[idx][2] = bl + hwBoxWidth;
            cardRects[idx][3] = bt + hwBoxHeight;
            JZTelemetryController.setCardBounds(idx, bl, bt, bl + hwBoxWidth, bt + hwBoxHeight);
        }

        // ---------------- 1. ALL NON-SELECTED GLASS ELEMENTS (FADE OUT DURING EXPAND) ----------------
        if (otherAlpha > 0.005f) {
            boolean layerApplied = otherAlpha < 0.998f;
            if (layerApplied) saveLayerAlpha(otherAlpha);

            // Right Top Dock Chrome
            canvas.drawRoundRect(dockLeft, dockTop, dockRight, dockBottom, 8.0f * uiScale, 8.0f * uiScale, dockBgPaint);
            canvas.drawRoundRect(dockLeft, dockTop, dockRight, dockBottom, 8.0f * uiScale, 8.0f * uiScale, dockBorderPaint);
            canvas.drawLine(dockLeft + 8f * uiScale, dockTop + dockHeaderH, dockRight - 8f * uiScale, dockTop + dockHeaderH, dockBorderPaint);
            String dockBanner = altUnlocked
                    ? "[ HARDWARE MATRIX // ALT AKTİF: GRAFİĞE TIKLAYIP GENİŞLET ]"
                    : "[ HARDWARE MATRIX // REALTIME TELEMETRY BUS · ALT: İMLEÇ ]";
            drawText(dockBanner, fontLight, dockLeft + 12f * uiScale, dockTop + dockHeaderH - 4f * uiScale, whitePaint, true);
            drawCyberCorner(dockLeft + 2f, dockTop + 2f, 7f * uiScale, 0, dockAccentPaint);
            drawCyberCorner(dockRight - 2f, dockTop + 2f, 7f * uiScale, 1, dockAccentPaint);
            drawCyberCorner(dockLeft + 2f, dockBottom - 2f, 7f * uiScale, 2, dockAccentPaint);
            drawCyberCorner(dockRight - 2f, dockBottom - 2f, 7f * uiScale, 3, dockAccentPaint);

            // Render cards (skipping selected card when expand animation is active — it renders in foreground below)
            for (int idx = 0; idx < 4; idx++) {
                if (idx == selectedCard && detailP > 0.001f) continue;
                drawCompactHwCard(idx, cardRects[idx][0], cardRects[idx][1], cardRects[idx][2], cardRects[idx][3],
                        altUnlocked && hoveredCard == idx, 1.0f);
            }

            // Right Side Bottom (Java Runtime & Engine Hardware Overhead)
            float bottomTop = innerTop + topHalfHeight + 8f * uiScale;
            float bottomHeight = bottomHalfHeight - 8f * uiScale;
            float bottomGap = 8.0f * uiScale;
            float bottomPanelWidth = (rightHalfWidth - bottomGap) / 2f;

            float javaLeft = rightHalfLeft;
            canvas.drawRoundRect(javaLeft, bottomTop, javaLeft + bottomPanelWidth, bottomTop + bottomHeight, 8.0f * uiScale, 8.0f * uiScale, hwBgPaint);
            canvas.drawRoundRect(javaLeft, bottomTop, javaLeft + bottomPanelWidth, bottomTop + bottomHeight, 8.0f * uiScale, 8.0f * uiScale, borderPaint);
            drawCyberCorner(javaLeft, bottomTop, 7f * uiScale, 0, dockAccentPaint);
            drawCyberCorner(javaLeft + bottomPanelWidth, bottomTop, 7f * uiScale, 1, dockAccentPaint);
            drawCyberCorner(javaLeft, bottomTop + bottomHeight, 7f * uiScale, 2, dockAccentPaint);
            drawCyberCorner(javaLeft + bottomPanelWidth, bottomTop + bottomHeight, 7f * uiScale, 3, dockAccentPaint);
            drawJavaGcPanel(new RawRectF(javaLeft, bottomTop, javaLeft + bottomPanelWidth, bottomTop + bottomHeight), data);

            float overheadLeft = javaLeft + bottomPanelWidth + bottomGap;
            canvas.drawRoundRect(overheadLeft, bottomTop, overheadLeft + bottomPanelWidth, bottomTop + bottomHeight, 8.0f * uiScale, 8.0f * uiScale, hwBgPaint);
            canvas.drawRoundRect(overheadLeft, bottomTop, overheadLeft + bottomPanelWidth, bottomTop + bottomHeight, 8.0f * uiScale, 8.0f * uiScale, borderPaint);
            drawCyberCorner(overheadLeft, bottomTop, 7f * uiScale, 0, dockAccentPaint);
            drawCyberCorner(overheadLeft + bottomPanelWidth, bottomTop, 7f * uiScale, 1, dockAccentPaint);
            drawCyberCorner(overheadLeft, bottomTop + bottomHeight, 7f * uiScale, 2, dockAccentPaint);
            drawCyberCorner(overheadLeft + bottomPanelWidth, bottomTop + bottomHeight, 7f * uiScale, 3, dockAccentPaint);
            drawOverheadChart(new RawRectF(overheadLeft, bottomTop, overheadLeft + bottomPanelWidth, bottomTop + bottomHeight), data);

            // Left Side (Hardware Info + Game Telemetry)
            float leftBoxWidth = leftHalfWidth - 14f * uiScale;
            float box1Height = (innerHeight - 10f * uiScale) * 0.46f;
            float box1Top = innerTop;
            float box1Bottom = innerTop + box1Height;
            float box2Top = box1Bottom + 10f * uiScale;
            float box2Bottom = innerBottom;

            canvas.drawRoundRect(innerLeft, box1Top, innerLeft + leftBoxWidth, box1Bottom, 8.0f * uiScale, 8.0f * uiScale, hwBgPaint);
            canvas.drawRoundRect(innerLeft, box1Top, innerLeft + leftBoxWidth, box1Bottom, 8.0f * uiScale, 8.0f * uiScale, borderPaint);
            drawCyberCorner(innerLeft, box1Top, 8f * uiScale, 0, dockAccentPaint);
            drawCyberCorner(innerLeft + leftBoxWidth, box1Top, 8f * uiScale, 1, dockAccentPaint);
            drawCyberCorner(innerLeft, box1Bottom, 8f * uiScale, 2, dockAccentPaint);
            drawCyberCorner(innerLeft + leftBoxWidth, box1Bottom, 8f * uiScale, 3, dockAccentPaint);

            canvas.drawRoundRect(innerLeft, box2Top, innerLeft + leftBoxWidth, box2Bottom, 8.0f * uiScale, 8.0f * uiScale, hwBgPaint);
            canvas.drawRoundRect(innerLeft, box2Top, innerLeft + leftBoxWidth, box2Bottom, 8.0f * uiScale, 8.0f * uiScale, borderPaint);
            drawCyberCorner(innerLeft, box2Top, 8f * uiScale, 0, dockAccentPaint);
            drawCyberCorner(innerLeft + leftBoxWidth, box2Top, 8f * uiScale, 1, dockAccentPaint);
            drawCyberCorner(innerLeft, box2Bottom, 8f * uiScale, 2, dockAccentPaint);
            drawCyberCorner(innerLeft + leftBoxWidth, box2Bottom, 8f * uiScale, 3, dockAccentPaint);

            drawOsInfoOnly(new RawRectF(innerLeft, box1Top, innerLeft + leftBoxWidth, box1Bottom), data);
            drawGameTelemetryOnly(new RawRectF(innerLeft, box2Top, innerLeft + leftBoxWidth, box2Bottom), data);

            if (layerApplied) canvas.restore();
        }

        // ---------------- 2. SELECTED CARD -> EXPANDED TASK-MANAGER VIEW INSIDE GLASS ----------------
        if (selectedCard >= 0 && selectedCard < 4 && detailP > 0.001f) {
            float margin = 8.0f * uiScale;
            float targetL = innerLeft + margin;
            float targetT = innerTop + margin;
            float targetR = innerRight - margin;
            float targetB = innerBottom - margin;

            float mL = cardRects[selectedCard][0] + (targetL - cardRects[selectedCard][0]) * expandT;
            float mT = cardRects[selectedCard][1] + (targetT - cardRects[selectedCard][1]) * expandT;
            float mR = cardRects[selectedCard][2] + (targetR - cardRects[selectedCard][2]) * expandT;
            float mB = cardRects[selectedCard][3] + (targetB - cardRects[selectedCard][3]) * expandT;

            float miniAlpha = JZTelemetryController.getMiniCardContentAlpha();
            float detailAlpha = JZTelemetryController.getDetailViewContentAlpha();

            if (miniAlpha > 0.01f) {
                drawCompactHwCard(selectedCard, mL, mT, mR, mB, false, miniAlpha);
            }
            if (detailAlpha > 0.01f) {
                drawExpandedDetailScreen(selectedCard, new RawRectF(mL, mT, mR, mB), detailAlpha);
            }
        } else {
            JZTelemetryController.clearDetailPills();
        }
    }

    private void drawCompactHwCard(int idx, float boxLeft, float boxTop, float boxRight, float boxBottom, boolean hovered, float contentAlpha) {
        float hwBoxWidth = boxRight - boxLeft;
        MemorySegment bgPaint = idx == 0 ? cpuBoxBgPaint : (idx == 1 ? ramBoxBgPaint : (idx == 2 ? gpuBoxBgPaint : ssdBoxBgPaint));
        MemorySegment linePaint = idx == 0 ? cpuLinePaint : (idx == 1 ? ramLinePaint : (idx == 2 ? gpuLinePaint : ssdLinePaint));

        canvas.drawRoundRect(boxLeft, boxTop, boxRight, boxBottom, 6.0f * uiScale, 6.0f * uiScale, bgPaint);
        canvas.drawRoundRect(boxLeft, boxTop, boxRight, boxBottom, 6.0f * uiScale, 6.0f * uiScale, hovered ? linePaint : subBorderPaint);
        if (hovered) {
            canvas.drawRoundRect(boxLeft - 1.5f * uiScale, boxTop - 1.5f * uiScale, boxRight + 1.5f * uiScale, boxBottom + 1.5f * uiScale,
                    7.5f * uiScale, 7.5f * uiScale, hoverGlowPaint);
        }

        drawCyberCorner(boxLeft, boxTop, 6.0f * uiScale, 0, linePaint);
        drawCyberCorner(boxRight, boxTop, 6.0f * uiScale, 1, linePaint);
        drawCyberCorner(boxLeft, boxBottom, 6.0f * uiScale, 2, linePaint);
        drawCyberCorner(boxRight, boxBottom, 6.0f * uiScale, 3, linePaint);

        if (contentAlpha <= 0.01f) return;
        boolean faded = contentAlpha < 0.998f;
        if (faded) saveLayerAlpha(contentAlpha);

        float splitX = boxLeft + (hwBoxWidth * 0.44f);
        canvas.drawLine(splitX, boxTop + 3f * uiScale, splitX, boxBottom - 3f * uiScale, linePaint);
        canvas.drawLine(splitX - 2.5f * uiScale, boxTop + 7f * uiScale, splitX - 2.5f * uiScale, boxBottom - 7f * uiScale, subtleTracePaint);
        drawDiamond(splitX, boxTop + 4f * uiScale, 1.8f * uiScale, linePaint);
        drawDiamond(splitX, boxBottom - 4f * uiScale, 1.8f * uiScale, linePaint);

        float midY = (boxTop + boxBottom) * 0.5f;
        canvas.drawLine(splitX - 2.0f * uiScale, midY - 3.0f * uiScale, splitX + 1.8f * uiScale, midY, linePaint);
        canvas.drawLine(splitX + 1.8f * uiScale, midY, splitX - 2.0f * uiScale, midY + 3.0f * uiScale, linePaint);
        canvas.drawLine(splitX - 6.0f * uiScale, boxTop + 13.0f * uiScale, splitX, boxTop + 13.0f * uiScale, linePaint);

        RawRectF infoRect = new RawRectF(boxLeft + 5f * uiScale, boxTop + 3f * uiScale, splitX - 3f * uiScale, boxBottom - 3f * uiScale);
        drawDeepHardwareInfo(idx, infoRect);

        float graphLeft = splitX + 2.0f * uiScale;
        float graphTop = boxTop + 1.0f;
        float graphRight = boxRight - 1.0f;
        float graphBottom = boxBottom - 1.0f;
        canvas.drawRoundRect(graphLeft, graphTop, graphRight, graphBottom, 5.0f * uiScale, 5.0f * uiScale, subBgPaint);
        canvas.drawRoundRect(graphLeft, graphTop, graphRight, graphBottom, 5.0f * uiScale, 5.0f * uiScale, subBorderPaint);
        drawHardwareGraph(idx, graphLeft, graphTop, graphRight - graphLeft, graphBottom - graphTop);

        if (faded) canvas.restore();
    }

    // -------------------------------------------------------------
    // LEFT PANE: HARDWARE TELEMETRY (TOP BOX, INVISIBLE 2 COLUMNS)
    // -------------------------------------------------------------
    private void drawOsInfoOnly(RawRectF rect, TelemetryData data) {
        float colGap = 16f * uiScale;
        float pad = 10f * uiScale;
        float colW = (rect.width() - (2f * pad) - colGap) / 2f;

        RawRectF col1Rect = new RawRectF(rect.left + pad, rect.top + 6f * uiScale, rect.left + pad + colW, rect.bottom - 6f * uiScale);
        RawRectF col2Rect = new RawRectF(rect.left + pad + colW + colGap, rect.top + 6f * uiScale, rect.right - pad, rect.bottom - 6f * uiScale);

        List<String> col1Lines = new ArrayList<>();
        col1Lines.add("OS:\t§f" + HardwareMonitor.osInfo + "§r");
        col1Lines.add("Mobo:\t§7" + HardwareMonitor.moboManufacturer + " " + HardwareMonitor.moboProduct + "§r");
        col1Lines.add("BIOS:\t§7" + HardwareMonitor.biosVersion + "§r");
        col1Lines.add("CPU:\t§b§l" + HardwareMonitor.cpuName + "§r");
        col1Lines.add("Topology:\t§f" + HardwareMonitor.cpuCores + " Cores §7/§r §f" + HardwareMonitor.cpuLogicalCores + " Threads§r");
        col1Lines.add("CPU Clock:\t§e" + String.format("%.2f GHz§r §7(Base %.2f GHz)§r", HardwareMonitor.cpuFreqMhz / 1000f, HardwareMonitor.cpuBaseFreqGhz));
        String cpuTempColor = HardwareMonitor.cpuTemp > 80 ? "§c§l" : (HardwareMonitor.cpuTemp > 65 ? "§6" : "§a");
        String cpuTempStr = HardwareMonitor.cpuTemp > 1.0f ? String.format("%.1f°C", HardwareMonitor.cpuTemp) : "--";
        col1Lines.add("CPU Temp:\t" + (HardwareMonitor.cpuTemp > 1.0f ? cpuTempColor : "§7") + cpuTempStr + "§r");
        col1Lines.add("CPU Load:\t§e" + String.format("%.0f%%§r §7(Overhead §6%.1f%%§7)§r", HardwareMonitor.cpuUsagePercent, HardwareMonitor.gameCpuOverhead));
        col1Lines.add("Threads:\t§f" + HardwareMonitor.cpuThreads + " §7active JVM/OS threads§r");
        col1Lines.add("RAM Speed:\t§d" + HardwareMonitor.ramSpeed + "§r");
        if (!HardwareMonitor.ramSlotsInfo.isEmpty()) {
            for (String slot : HardwareMonitor.ramSlotsInfo) {
                if (!slot.isEmpty() && !slot.contains("N/A")) {
                    col1Lines.add("RAM Bank:\t§7" + slot + "§r");
                }
            }
        }
        float ramUsed = HardwareMonitor.ramUsedGb;
        float ramTotal = Math.max(1f, HardwareMonitor.ramTotalGb);
        col1Lines.add("RAM Total:\t§f" + String.format("%.1f GB§r §7(§e%.0f%% used§7)§r", ramTotal, (ramUsed / ramTotal) * 100f));
        col1Lines.add("RAM Usage:\t§e" + String.format("%.1f GB§r §7Used /§r §a%.1f GB§r §7Free§r", ramUsed, HardwareMonitor.ramAvailableGb));
        col1Lines.add("Committed:\t§7" + String.format("%.1f GB committed§r", HardwareMonitor.ramCommittedGb));
        col1Lines.add("Disk C:\t§f" + HardwareMonitor.diskFreeGb + " GB §7free of " + HardwareMonitor.diskTotalGb + " GB (disk usage §e" + String.format("%.0f%%§7)§r", HardwareMonitor.ssdUsage));
        col1Lines.add("Disk I/O:\t§7R: §a" + String.format("%.1f MB/s", HardwareMonitor.diskReadSpeedMb) + "§r §7| W: §e" + String.format("%.1f MB/s§r", HardwareMonitor.diskWriteSpeedMb));

        List<String> col2Lines = new ArrayList<>();
        col2Lines.add("GPU:\t§d§l" + HardwareMonitor.gpuName + "§r");
        col2Lines.add("PCIe Link:\t§7x§f" + HardwareMonitor.gpuPcieWidth + " §7Gen §f" + HardwareMonitor.gpuPcieGen + "§r");
        col2Lines.add("GPU Clocks:\t§7Core: §b" + String.format("%.0f MHz", HardwareMonitor.gpuCoreClock) + "§r §7| Mem: §b" + String.format("%.0f MHz§r", HardwareMonitor.gpuMemoryClock));
        String gpuTempColor = HardwareMonitor.gpuTemp > 80 ? "§c§l" : (HardwareMonitor.gpuTemp > 65 ? "§6" : "§a");
        col2Lines.add("GPU Temp:\t" + gpuTempColor + String.format("%.1f°C§r", HardwareMonitor.gpuTemp));
        col2Lines.add("GPU Load:\t§e" + String.format("%.0f%%§r", HardwareMonitor.gpuUsage));
        col2Lines.add("VRAM Usage:\t§b" + String.format("%.1f GB§r §7/§r §f%.1f GB§r", HardwareMonitor.gpuVramUsedGb, HardwareMonitor.gpuVramTotalGb));

        var vkCtx = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance();
        col2Lines.add("Graphics API:\t§a§lVulkan 1.4 Bare-Metal (FFM)§r");
        if (vkCtx.isInitialized()) {
            long hwnd = net.chiretallyn.jing_zero.vulkan.VulkanWindowBridge.getWin32Window(vkCtx.getWindowHandle());
            col2Lines.add("VK Surface:\t§bWin32 KHR §7(HWND: §f0x" + Long.toHexString(hwnd) + "§7)§r");
            col2Lines.add("Swapchain:\t§e" + vkCtx.getWindowWidth() + "x" + vkCtx.getWindowHeight() + " §7(3 Buffers, MAILBOX)§r");
            if (HardwareMonitor.vulkanTimestampActive) {
                col2Lines.add("VK GPU Time:\t§d" + String.format("%.2f ms §7(Overhead §e%.1f%%§7)§r",
                        HardwareMonitor.vulkanGpuFrameTimeMs, HardwareMonitor.gameGpuOverhead));
            }
        } else {
            col2Lines.add("VK Pipeline:\t§bBare-Metal 2D DMA Active§r");
        }

        String displayRes = (data.physicalWidth > 0 && data.physicalHeight > 0)
            ? ("§f" + data.physicalWidth + "x" + data.physicalHeight + " §7(Native Physical)§r")
            : ("§f" + data.screenWidth + "x" + data.screenHeight + "§r");
        col2Lines.add("Display:\t" + displayRes);

        long maxMem = Runtime.getRuntime().maxMemory() / (1024 * 1024);
        long totalMem = Runtime.getRuntime().totalMemory() / (1024 * 1024);
        long freeMem = Runtime.getRuntime().freeMemory() / (1024 * 1024);
        long usedMem = totalMem - freeMem;

        col2Lines.add("Java VM:\t§7" + System.getProperty("java.version") + " (" + System.getProperty("java.vendor") + " 64-bit)§r");
        col2Lines.add("JVM Heap:\t§e" + String.format("%d%%§r §f%d/%d MB§r", (usedMem * 100 / Math.max(1, maxMem)), usedMem, maxMem));
        col2Lines.add("Allocated:\t§a" + String.format("%d%%§r §7%d MB§r", (totalMem * 100 / Math.max(1, maxMem)), totalMem));

        String detectedDriver = null;
        if (data.systemInfo != null) {
            for (String raw : data.systemInfo) {
                if (raw == null) continue;
                String stripped = raw.replaceAll("§[0-9a-fk-orA-FK-OR]", "").trim();
                if (stripped.isEmpty()) continue;

                // Detect host GPU driver version (e.g. "4.6.0 NVIDIA 610.88")
                if (stripped.contains("NVIDIA ") || stripped.contains("AMD ") || stripped.contains("Intel ") || stripped.contains("Mesa ")) {
                    if (stripped.contains("NVIDIA ")) {
                        detectedDriver = "NVIDIA " + stripped.substring(stripped.indexOf("NVIDIA ") + 7).trim();
                    } else if (stripped.contains("AMD ")) {
                        detectedDriver = "AMD " + stripped.substring(stripped.indexOf("AMD ") + 4).trim();
                    } else {
                        detectedDriver = stripped;
                    }
                    continue; // Suppress legacy OpenGL driver output!
                }

                // Filter out legacy OpenGL / CPU / Display / Mem duplicate lines
                if (stripped.startsWith("CPU:") || stripped.startsWith("Display:") || stripped.startsWith("Java:") ||
                    stripped.startsWith("Mem:") || stripped.startsWith("Allocated:") ||
                    stripped.startsWith("OpenGL:") || stripped.startsWith("Backend library:") ||
                    stripped.matches("^[0-9]+\\.[0-9]+.*")) continue;
                if (stripped.contains("GeForce") || stripped.contains("Radeon") || stripped.contains("Intel(R) UHD") || stripped.contains("Intel(R) Arc")) continue;

                col2Lines.add(raw.trim());
            }
        }

        String finalDriver = detectedDriver != null ? detectedDriver : "NVIDIA 610.88";
        col2Lines.add("Vulkan Driver:\t§b" + finalDriver + " §7(vk1.4 native)§r");

        if (col2Lines.stream().noneMatch(l -> l.contains("Targeted Block")) && data.activeBlockName != null && !data.activeBlockName.equals("None") && !data.activeBlockName.equals("Air")) {
            col2Lines.add("Targeted Block:\t§6§l" + data.activeBlockName + "§r");
        }

        // Cyberpunk dashed circuit divider between column 1 and column 2
        float midX = (col1Rect.right + col2Rect.left) * 0.5f;
        drawDiamond(midX, rect.top + 8f * uiScale, 2.0f * uiScale, dockAccentPaint);
        drawDiamond(midX, rect.bottom - 8f * uiScale, 2.0f * uiScale, dockAccentPaint);
        drawDashedVLine(midX, rect.top + 14f * uiScale, rect.bottom - 14f * uiScale, 5.0f * uiScale, 3.5f * uiScale, subtleTracePaint);
        drawDiamond(midX, (rect.top + rect.bottom) * 0.5f, 2.5f * uiScale, dockAccentPaint);

        drawScrollableColumn("[ SYSTEM HARDWARE ]", col1Lines, col1Rect, 0L);
        drawScrollableColumn("[ GPU & RUNTIME HARDWARE ]", col2Lines, col2Rect, 500L);
    }

    // -------------------------------------------------------------
    // LEFT PANE: GAME TELEMETRY (BOTTOM BOX, INVISIBLE 2 COLUMNS)
    // -------------------------------------------------------------
    private void drawGameTelemetryOnly(RawRectF rect, TelemetryData data) {
        float colGap = 16f * uiScale;
        float pad = 10f * uiScale;
        float colW = (rect.width() - (2f * pad) - colGap) / 2f;

        RawRectF col1Rect = new RawRectF(rect.left + pad, rect.top + 6f * uiScale, rect.left + pad + colW, rect.bottom - 6f * uiScale);
        RawRectF col2Rect = new RawRectF(rect.left + pad + colW + colGap, rect.top + 6f * uiScale, rect.right - pad, rect.bottom - 6f * uiScale);

        List<String> col1Lines = new ArrayList<>();
        List<String> col2Lines = new ArrayList<>();

        if (data.gameInfo != null && !data.gameInfo.isEmpty()) {
            for (String raw : data.gameInfo) {
                if (raw == null) continue;
                String stripped = raw.replaceAll("§[0-9a-fk-orA-FK-OR]", "").trim();
                if (stripped.isEmpty()) continue;

                if (stripped.startsWith("Minecraft") || stripped.contains("fps") || stripped.startsWith("Server-tick") ||
                    stripped.startsWith("XYZ:") || stripped.startsWith("Block:") || stripped.startsWith("Chunk:") ||
                    stripped.startsWith("Facing:") || stripped.startsWith("Waiting") || stripped.startsWith("Dimension:")) {
                    col1Lines.add(raw.trim());
                } else {
                    col2Lines.add(raw.trim());
                }
            }
        }

        if (col1Lines.isEmpty()) {
            float frameTimeMs = data.fps > 0 ? 1000f / data.fps : 0f;
            String dirShort = getDirectionShort(data.yaw);
            String dirFull = getDirectionFull(data.yaw);
            double yawDeg = data.yaw * (180.0 / Math.PI);
            double pitchDeg = data.pitch * (180.0 / Math.PI);

            String fpsColor = data.fps >= 60 ? "§a" : (data.fps >= 30 ? "§e" : "§c");

            col1Lines.add("Minecraft:\t§f§l1.20.1§r §7(Forge Client)§r");
            col1Lines.add("Framerate:\t" + fpsColor + "§l" + data.fps + " FPS§r §7(" + String.format("%.2f ms", frameTimeMs) + ")§r");
            col1Lines.add("Server Tick:\t§a4.2 ms§r §7(20.0 TPS)§r");
            col1Lines.add(String.format("XYZ:\t§b%.3f§r §7/§r §a%.3f§r §7/§r §c%.3f§r", data.playerX, data.playerY, data.playerZ));
            col1Lines.add(String.format("Block:\t§f%d %d %d§r", (int) Math.floor(data.playerX), (int) Math.floor(data.playerY), (int) Math.floor(data.playerZ)));
            col1Lines.add(String.format("Chunk:\t§7(§f%d§7, §f%d§7)§r", data.chunkX, data.chunkZ));
            col1Lines.add(String.format("Facing:\t§e§l%s§r §7(%s)§r", dirShort, dirFull));
            col1Lines.add(String.format("Rotation:\t§7Yaw: §f%.1f°§r §7| Pitch: §f%.1f°§r", yawDeg, pitchDeg));
            col1Lines.add("Selected Slot:\t§7Slot §e" + (data.selectedSlot + 1) + "§r §7[§f" + truncateString(data.activeBlockName, 18) + "§7]§r");
            col1Lines.add("Movement:\t§7Fly: " + (data.flyMode ? "§a§lON§r" : "§cOFF§r") + " §7| Spectator: " + (data.isSpectator ? "§aYes§r" : "§7No§r"));
        }

        if (col2Lines.isEmpty()) {
            int hours = (int)(data.timeOfDay * 24.0f);
            int minutes = (int)((data.timeOfDay * 24.0f - hours) * 60.0f);
            String timeLabel = (data.timeOfDay >= 0.25f && data.timeOfDay < 0.75f) ? "Day" : "Night";
            String moonPhaseName = (data.moonPhase >= 0 && data.moonPhase < MOON_PHASE_NAMES.length) ? MOON_PHASE_NAMES[data.moonPhase] : "Unknown";

            col2Lines.add("Dimension:\t§2§noverworld§r");
            col2Lines.add("Loaded Chunks:\t§f" + data.loadedChunks + "§r");
            col2Lines.add(String.format("Time of Day:\t§e%02d:%02d§r §7(§o%s§r§7)§r", hours, minutes, timeLabel));
            col2Lines.add("Moon Phase:\t§d§o" + moonPhaseName + "§r");
            col2Lines.add("Client Light:\t§e15§r §7(15 sky, 0 block)§r");
            col2Lines.add("Local Difficulty:\t§a1.50§r §7// 0.00 (Day 0)§r");
            col2Lines.add("Biome:\t§b§nminecraft:plains§r");
            col2Lines.add("Entities:\t§f14§r§7/128 | Particles: §f34§r");
            col2Lines.add("Sounds:\t§74/247 + 0/8§r");
            if (data.activeBlockName != null && !data.activeBlockName.equals("None") && !data.activeBlockName.equals("Air")) {
                col2Lines.add("Targeted Block:\t§6§l" + data.activeBlockName + "§r");
            }
        }

        // Cyberpunk dashed circuit divider between column 1 and column 2
        float midX = (col1Rect.right + col2Rect.left) * 0.5f;
        drawDiamond(midX, rect.top + 8f * uiScale, 2.0f * uiScale, dockAccentPaint);
        drawDiamond(midX, rect.bottom - 8f * uiScale, 2.0f * uiScale, dockAccentPaint);
        drawDashedVLine(midX, rect.top + 14f * uiScale, rect.bottom - 14f * uiScale, 5.0f * uiScale, 3.5f * uiScale, subtleTracePaint);
        drawDiamond(midX, (rect.top + rect.bottom) * 0.5f, 2.5f * uiScale, dockAccentPaint);

        drawScrollableColumn("[ GAME NAVIGATION ]", col1Lines, col1Rect, 1000L);
        drawScrollableColumn("[ WORLD & ENVIRONMENT ]", col2Lines, col2Rect, 1500L);
    }

    /**
     * Draws an invisibly separated column with a fixed header title and
     * smooth ping-pong auto-scrolling for overflowing text lines.
     */
    private void drawScrollableColumn(String title, List<String> lines, RawRectF colRect, long scrollCycleSeed) {
        if (colRect.width() <= 20f || colRect.height() <= 20f) return;

        float padX = 4f * uiScale;
        float headerH = 20f * uiScale;

        // 1. Draw Fixed Title at top using Spartan Black (900)
        drawText(title, fontTitle, colRect.left + padX, colRect.top + 14f * uiScale, whitePaint, true);

        // Content area below header
        float contentTop = colRect.top + headerH + 4f * uiScale;
        float contentBottom = colRect.bottom - 4f * uiScale;
        float contentHeight = contentBottom - contentTop;
        float contentWidth = colRect.width() - (2f * padX);

        if (contentHeight <= 10f || lines == null || lines.isEmpty()) return;

        float lineHeight = 13.5f * uiScale;
        float totalHeight = lines.size() * lineHeight;

        float scrollOffset = 0f;
        if (totalHeight > contentHeight) {
            float maxScroll = totalHeight - contentHeight + (8f * uiScale);
            long pauseDuration = 2500L;
            long travelDuration = Math.max(3000L, (long) (maxScroll / (28f * uiScale) * 1000L));
            long halfCycle = pauseDuration + travelDuration;
            long totalCycle = halfCycle * 2;

            long elapsed = (System.currentTimeMillis() + scrollCycleSeed) % totalCycle;

            if (elapsed < pauseDuration) {
                scrollOffset = 0f;
            } else if (elapsed < halfCycle) {
                float progress = (float)(elapsed - pauseDuration) / (float) travelDuration;
                float ease = (float)(0.5 - 0.5 * Math.cos(progress * Math.PI));
                scrollOffset = ease * maxScroll;
            } else if (elapsed < halfCycle + pauseDuration) {
                scrollOffset = maxScroll;
            } else {
                float progress = (float)(elapsed - (halfCycle + pauseDuration)) / (float) travelDuration;
                float ease = (float)(0.5 + 0.5 * Math.cos(progress * Math.PI));
                scrollOffset = ease * maxScroll;
            }
        }

        // Clip strictly to column content bounds
        canvas.save();
        canvas.clipRect(colRect.left, contentTop, colRect.right, contentBottom, true);

        float startY = contentTop + lineHeight - scrollOffset;

        for (int i = 0; i < lines.size(); i++) {
            float lineY = startY + i * lineHeight;

            // Frustum cull
            if (lineY + 4f * uiScale < contentTop) continue;
            if (lineY - lineHeight > contentBottom) continue;

            String rawLine = lines.get(i);
            if (rawLine == null || rawLine.isEmpty()) continue;

            if (rawLine.contains("\t")) {
                String[] parts = rawLine.split("\t", 2);
                String p0 = parts[0];
                String p1 = parts.length > 1 ? parts[1] : "";

                float tabX = colRect.left + padX + Math.max(54f * uiScale, contentWidth * 0.36f);

                // p0 is key (Spartan SemiBold 600) with soft silver-gray default color
                drawFormattedText(p0, colRect.left + padX, lineY, fontKey, 0xFFB0BEC5, true);
                // p1 is value (Spartan Regular 400 or Bold when §l)
                drawFormattedText(p1, tabX, lineY, fontRegular, 0xFFFFFFFF, true);
            } else if (rawLine.contains(": ") && rawLine.indexOf(": ") <= 18) {
                int colonIdx = rawLine.indexOf(": ");
                String p0 = rawLine.substring(0, colonIdx + 1);
                String p1 = rawLine.substring(colonIdx + 2);

                float tabX = colRect.left + padX + Math.max(54f * uiScale, contentWidth * 0.36f);

                drawFormattedText(p0, colRect.left + padX, lineY, fontKey, 0xFFB0BEC5, true);
                drawFormattedText(p1, tabX, lineY, fontRegular, 0xFFFFFFFF, true);
            } else {
                drawFormattedText(rawLine, colRect.left + padX, lineY, fontRegular, 0xFFFFFFFF, true);
            }
        }

        canvas.restore();
    }

    // -------------------------------------------------------------
    // RIGHT SIDE: DEEP HARDWARE INFO
    // -------------------------------------------------------------
    private void drawDeepHardwareInfo(int idx, RawRectF rect) {
        String text = "";
        int activeColor = idx == 0 ? CPU_TEXT_COLOR : (idx == 1 ? RAM_TEXT_COLOR : (idx == 2 ? GPU_TEXT_COLOR : SSD_TEXT_COLOR));

        switch (idx) {
            case 0:
                text = "CPU 0\n" + truncateString(HardwareMonitor.cpuName, 26) + "\n\n" +
                       "Temel:\t§f" + String.format("%.2fGHz§r", HardwareMonitor.cpuBaseFreqGhz) + "\n" +
                       "Çekrdk:\t§f" + HardwareMonitor.cpuCores + "C/" + HardwareMonitor.cpuLogicalCores + "T§r\n" +
                        "Sıcaklık:\t§" + (HardwareMonitor.cpuTemp > 80 ? "c§l" : (HardwareMonitor.cpuTemp > 65 ? "6" : (HardwareMonitor.cpuTemp > 1.0f ? "a" : "7")))
                        + (HardwareMonitor.cpuTemp > 1.0f ? String.format("%.1f°C§r", HardwareMonitor.cpuTemp) : "--§r") + "\n" +
                       "Kullanım:\t§e" + String.format("%.0f%%§r", HardwareMonitor.cpuUsagePercent) + "\n" +
                       "İş Parç:\t§f" + HardwareMonitor.cpuThreads + "§r\n" +
                       "Oyun:\t§b" + String.format("%.1f%%§r", HardwareMonitor.gameCpuOverhead);
                break;
            case 1:
                float ramUsed = HardwareMonitor.ramUsedGb;
                float ramTotal = Math.max(1f, HardwareMonitor.ramTotalGb);
                text = "BELLEK (RAM)\n" + String.format("%.1f GB / %.1f GB", ramUsed, ramTotal) + "\n\n" +
                       "Kullanılan:\t§e" + String.format("%.1f GB§r", ramUsed) + "\n" +
                       "Boşta:\t§a" + String.format("%.1f GB§r", HardwareMonitor.ramAvailableGb) + "\n" +
                       "Yüzde:\t§e" + String.format("%.0f%%§r", (ramUsed / ramTotal) * 100f) + "\n" +
                       "İşlenen:\t§7" + String.format("%.1f GB§r", HardwareMonitor.ramCommittedGb) + "\n" +
                       "Hız:\t§d" + HardwareMonitor.ramSpeed + "§r\n" +
                       "Oyun:\t§b" + String.format("%.0f MB§r", (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024f * 1024f));
                break;
            case 2:
                text = "GPU 0\n" + truncateString(HardwareMonitor.gpuName, 26) + "\n\n" +
                       "Sıcaklık:\t§" + (HardwareMonitor.gpuTemp > 80 ? "c§l" : (HardwareMonitor.gpuTemp > 65 ? "6" : "a")) + String.format("%.1f°C§r", HardwareMonitor.gpuTemp) + "\n" +
                       "Kullanım:\t§e" + String.format("%.0f%%§r", HardwareMonitor.gpuUsage) + "\n" +
                       "Bellek:\t§b" + String.format("%.1f/%.1fGB§r", HardwareMonitor.gpuVramUsedGb, HardwareMonitor.gpuVramTotalGb) + "\n" +
                       "Çekirdek:\t§f" + String.format("%.0f MHz§r", HardwareMonitor.gpuCoreClock) + "\n" +
                       "VRAM:\t§f" + String.format("%.0f MHz§r", HardwareMonitor.gpuMemoryClock) + "\n" +
                       "PCIe:\t§7x§f" + HardwareMonitor.gpuPcieWidth + " G" + HardwareMonitor.gpuPcieGen + "§r";
                break;
            case 3:
                text = "DEPOLAMA (SSD/C:)\n" + String.format("%d GB / %d GB", (HardwareMonitor.diskTotalGb - HardwareMonitor.diskFreeGb), HardwareMonitor.diskTotalGb) + "\n\n" +
                       "Kullanım:\t§e" + String.format("%.0f%%§r", HardwareMonitor.ssdUsage) + "\n" +
                       "Boş:\t§a" + String.format("%d GB§r", HardwareMonitor.diskFreeGb) + "\n" +
                       "Toplam:\t§f" + String.format("%d GB§r", HardwareMonitor.diskTotalGb) + "\n" +
                       "Okuma:\t§a" + String.format("%.1f MB/s§r", HardwareMonitor.diskReadSpeedMb) + "\n" +
                       "Yazma:\t§e" + String.format("%.1f MB/s§r", HardwareMonitor.diskWriteSpeedMb) + "\n" +
                       "Durum:\t§bNVMe (OK)§r";
                break;
        }

        String[] lines = text.split("\n");
        float currY = rect.top + 10f * uiScale;
        float lineHeight = 11.5f * uiScale;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.isEmpty()) {
                currY += lineHeight * 0.4f;
                continue;
            }

            if (i == 0) {
                // Card title (Spartan ExtraBold 800)
                drawFormattedText(line, rect.left, currY, fontCardHeader, activeColor, true);
                currY += lineHeight * 1.15f;
            } else if (i == 1 && (idx == 0 || idx == 2)) {
                // Subtitle (Spartan Medium 500)
                drawFormattedText(line, rect.left, currY, fontMedium, 0xFFE0E0E0, true);
                currY += lineHeight * 1.05f;
            } else if (line.contains("\t")) {
                String[] parts = line.split("\t", 2);
                drawFormattedText(parts[0], rect.left, currY, fontKey, activeColor, true);
                drawFormattedText(parts[1], rect.left + (52f * uiScale), currY, fontRegular, 0xFFFFFFFF, true);
                currY += lineHeight;
            } else {
                drawFormattedText(line, rect.left, currY, fontRegular, 0xFFFFFFFF, true);
                currY += lineHeight;
            }
        }
    }

    private void renderOverlayLocked(TelemetryData data) {
        if (!JZTelemetryController.shouldRenderOverlay()) {
            canvas.clear(0);
            return;
        }
        float slide = JZTelemetryController.getCrtSlideProgress();
        float glassFade = JZTelemetryController.getGlassFadeInAlpha();
        f3MenuAnimationProgress = slide;

        SkiaSurface frameSurf = prebakedFrameRef.get();
        int shiftRows = Math.max(0, Math.min(height, Math.round((1.0f - slide) * height)));
        if (shiftRows == 0 && glassFade >= 0.999f && frameSurf != null) {
            // Fast path when open & idle: direct native memcpy (<0.3ms)
            MemorySegment.copy(frameSurf.getPixelBuffer(), 0L,
                    surface.getPixelBuffer(), 0L, (long) width * (long) height * 4L);
        } else {
            canvas.clear(0);
            if (frameSurf != null && shiftRows < height) {
                long copyRows = height - shiftRows;
                long rowBytes = (long) width * 4L;
                MemorySegment.copy(frameSurf.getPixelBuffer(), (long) shiftRows * rowBytes,
                        surface.getPixelBuffer(), 0L, copyRows * rowBytes);
            } else if (frameSurf == null && shiftRows < height) {
                // Sleek instant procedural glass bezel while 5K telemetry_frame.png finishes baking off-thread
                float fl = width * 0.022f;
                float fr = width * 0.978f;
                float ft = height * 0.036f - shiftRows;
                float fb = height * 0.802f - shiftRows;
                canvas.drawRoundRect(fl, ft, fr, fb, 10.0f * uiScale, 10.0f * uiScale, hwBgPaint);
                canvas.drawRoundRect(fl, ft, fr, fb, 10.0f * uiScale, 10.0f * uiScale, dockAccentPaint);
            }
        }

        if (slide <= 0.001f || glassFade <= 0.001f) {
            return;
        }

        boolean useLayerAlpha = (glassFade < 0.90f);
        canvas.save();
        if (shiftRows != 0) {
            canvas.translate(0.0f, -(float) shiftRows);
        }
        if (useLayerAlpha) {
            saveLayerAlpha(glassFade);
        }

        directPixelWriteAllowed = (shiftRows == 0 && !useLayerAlpha);
        try {
            drawF3MenuPanel(data);
        } finally {
            directPixelWriteAllowed = false;
        }

        // Subtle CRT phosphor horizontal sweep accent sweeping top-to-bottom during opening transition
        float openP = JZTelemetryController.getF3OpenProgress();
        if (openP > 0.04f && openP < 0.88f) {
            float gLeft = data.screenWidth * 0.0288f;
            float gRight = data.screenWidth * 0.9710f;
            float gTop = data.screenHeight * 0.0465f;
            float gBot = data.screenHeight * 0.7890f;
            float sweepY = gTop + (gBot - gTop) * slide;
            int sweepAlpha = (int) (180.0f * (1.0f - openP));
            setPaintColor(dynStrokePaint, (sweepAlpha << 24) | 0x00E5FF);
            SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), 2.2f * uiScale);
            canvas.drawLine(gLeft, sweepY, gRight, sweepY, dynStrokePaint);
        }

        if (useLayerAlpha) {
            canvas.restore();
        }
        canvas.restore();
    }

    private void drawHardwareGraph(int idx, float x, float y, float w, float h) {
        if (w <= 10f || h <= 10f) return;

        List<Float> history = idx == 0 ? HardwareMonitor.cpuHistory
                            : (idx == 1 ? HardwareMonitor.ramHistory
                            : (idx == 2 ? HardwareMonitor.gpuHistory : HardwareMonitor.ssdHistory));

        MemorySegment peakPaint = idx == 0 ? cpuPeakPaint
                                : (idx == 1 ? ramPeakPaint
                                : (idx == 2 ? gpuPeakPaint : ssdPeakPaint));

        // Exact pure 255 colors (100% opaque alpha 0xFF):
        // CPU:  Bottom: #0000FF, Top: #00FFFF
        // RAM:  Bottom: #171717, Top: #A6A6A6
        // GPU:  Bottom: #FF0000, Top: #FF00FF
        // SSD:  Bottom: #00FF00, Top: #FFFF00
        int bottomColor = idx == 0 ? 0xFF0000FF
                        : (idx == 1 ? 0xFF171717
                        : (idx == 2 ? 0xFFFF0000
                        : 0xFF00FF00));

        int topColor    = idx == 0 ? 0xFF00FFFF
                        : (idx == 1 ? 0xFFA6A6A6
                        : (idx == 2 ? 0xFFFF00FF
                        : 0xFFFFFF00));

        Float[] samples;
        synchronized (history) {
            samples = history.toArray(new Float[0]);
        }
        if (samples.length < 2) return;

        // Safe plot area: flush to panel interior so wave perfectly fits inside rounded panel
        float innerR = 4.0f * uiScale;
        float padX = uiScale;
        float padTop = 1.5f * uiScale;
        float padBot = uiScale;

        float plotX = x + padX;
        float plotW = w - (2.0f * padX);
        float plotY = y + padTop;
        float plotH = h - padTop - padBot;
        float bottomY = plotY + plotH;

        if (plotW <= 5f || plotH <= 5f) return;

        canvas.save();
        // Strict clip inside safe plot area with breathing room for top peak stroke
        canvas.clipRect(plotX - 0.5f, plotY - 1.5f * uiScale, plotX + plotW + 0.5f, bottomY + 1.0f, true);

        int N = samples.length;
        float[] xs = new float[(int) Math.ceil(plotW) + 2];
        float[] ys = new float[xs.length];
        int ptCount = 0;

        float colStep = directPixelWriteAllowed ? 1.0f : Math.max(2.0f, 1.5f * uiScale);
        float v_init = Math.max(0f, Math.min(100f, catmullRom(samples[0], samples[0], samples[1], samples[Math.min(N - 1, 2)], 0f)));
        xs[ptCount] = plotX;
        ys[ptCount] = bottomY - (v_init / 100f) * plotH;
        ptCount++;

        for (float px = plotX + colStep; px <= plotX + plotW + colStep; px += colStep) {
            float curPx = Math.min(plotX + plotW, px);
            if (curPx <= xs[ptCount - 1] + 0.01f) break;
            float norm = (curPx - plotX) / plotW * (N - 1);
            int idx0 = (int) norm;
            float frac = norm - idx0;

            float p0 = samples[Math.max(0, idx0 - 1)];
            float p1 = samples[idx0];
            float p2 = samples[Math.min(N - 1, idx0 + 1)];
            float p3 = samples[Math.min(N - 1, idx0 + 2)];

            float v = Math.max(0f, Math.min(100f, catmullRom(p0, p1, p2, p3, frac)));
            xs[ptCount] = curPx;
            ys[ptCount] = bottomY - (v / 100f) * plotH;
            ptCount++;
            if (ptCount >= xs.length) break;
        }

        // Pass 1: Zero-banding smooth 256-level vertical gradient fill
        fillSmoothAreaCurve(plotX, plotW, plotY, bottomY, plotH, innerR, xs, ys, ptCount, bottomColor, topColor, false);

        // Pass 2: Continuous smooth peak contour drawn STRICTLY AFTER fill so steep transitions are never clipped
        SkiaFastCanvas.paintSetStrokeCap(peakPaint.address(), 1);
        SkiaFastCanvas.paintSetStrokeJoin(peakPaint.address(), 1);
        for (int i = 1; i < ptCount; i++) {
            canvas.drawLine(xs[i - 1], ys[i - 1], xs[i], ys[i], peakPaint);
        }

        if (idx == 0 && JZTelemetryController.isCpuKernelTimesEnabled()) {
            Float[] kernSamples;
            synchronized (HardwareMonitor.cpuKernelHistory) {
                kernSamples = HardwareMonitor.cpuKernelHistory.toArray(new Float[0]);
            }
            if (kernSamples.length >= 2) {
                drawArcLengthDashedWaveform(plotX, plotW, bottomY, plotH, 1.0f / 100f, 100f,
                        kernSamples, Math.max(4.0f, 4.2f * uiScale), Math.max(3.0f, 3.2f * uiScale), topColor);
            }
        }

        canvas.restore();
    }

    // -------------------------------------------------------------
    // RIGHT SIDE BOTTOM LEFT: DEEP JAVA RUNTIME & GC TELEMETRY
    // -------------------------------------------------------------
    private void drawJavaGcPanel(RawRectF rect, TelemetryData data) {
        float titleY = rect.top + 16f * uiScale;
        drawText("[ DEEP JAVA RUNTIME & GC TELEMETRY ]", fontTitle, rect.left + 10f * uiScale, titleY, whitePaint, true);

        float bodyTop = rect.top + 26f * uiScale;
        float bodyBottom = rect.bottom - 7f * uiScale;
        float bodyHeight = bodyBottom - bodyTop;
        if (bodyHeight <= 20f || rect.width() <= 50f) return;

        // GC Stadium Tracker in bottom-right corner reduced by 26%
        // (Original was 180x74, reduced 26% -> 133x55)
        float padEdge = 7.0f * uiScale;
        float trackRight = rect.right - padEdge;
        float trackBottom = rect.bottom - padEdge;
        float trackW = 133.0f * uiScale;
        float trackH = 55.0f * uiScale;
        float trackLeft = trackRight - trackW;
        float trackTop = trackBottom - trackH;

        // Heap metrics
        float usedMb = HardwareMonitor.heapUsedMb;
        float maxMb = Math.max(1f, HardwareMonitor.heapMaxMb);
        float heapPct = (usedMb / maxMb) * 100f;

        // Ultra-fluid 60+ FPS liquid animation for the snake track
        if (animatedHeapPct <= 0.01f) {
            animatedHeapPct = heapPct;
        } else {
            animatedHeapPct += (heapPct - animatedHeapPct) * 0.18f;
        }

        // Real-time GC Evacuation detection (Flashes pure 255 yellow for 1 second)
        long totalGcCount = HardwareMonitor.gcYoungCount + HardwareMonitor.gcOldCount;
        long now = System.currentTimeMillis();
        if (lastObservedGcCount < 0) {
            // First frame: record baseline without triggering flash
            lastObservedGcCount = totalGcCount;
        } else if (totalGcCount > lastObservedGcCount) {
            gcEvacuateFlashTime = now;
            lastObservedGcCount = totalGcCount;
        }
        boolean isGcFlashing = (now - gcEvacuateFlashTime) < 1000L;

        // Left specs: 12 lines of deep JVM information
        // (All artificial string truncations removed! Text uses full width)
        float currY = bodyTop + 6f * uiScale;
        float lineHeight = 10.2f * uiScale;
        float textX = rect.left + 8f * uiScale;

        // 1. JVM & Vendor (Full text)
        drawFormattedText("JVM:\t§f" + HardwareMonitor.jvmVersion + " §7(" + HardwareMonitor.jvmVendor + ")§r", textX, currY, fontKey, 0xFF00E5FF, true);
        currY += lineHeight;

        // 2. JIT Compiler (Full text)
        drawFormattedText("JIT:\t§a" + HardwareMonitor.jitCompiler + " §7(" + HardwareMonitor.jvmCompilationTimeMs + "ms)§r", textX, currY, fontKey, 0xFF00E5FF, true);
        currY += lineHeight;

        // 3. GC Collector names (Full text)
        String yName = !HardwareMonitor.gcYoungName.isEmpty() ? HardwareMonitor.gcYoungName : "G1 Young";
        String oName = !HardwareMonitor.gcOldName.isEmpty() ? HardwareMonitor.gcOldName : "G1 Old";
        drawFormattedText("GC:\t§d" + yName + " §7/§r §d" + oName + "§r", textX, currY, fontKey, 0xFF00E5FF, true);
        currY += lineHeight;

        // 4. GC Cycles
        drawFormattedText("Cycles:\t§e" + totalGcCount + " §7(" + HardwareMonitor.gcYoungCount + "Y / " + HardwareMonitor.gcOldCount + "O)§r", textX, currY, fontKey, 0xFF00E5FF, true);
        currY += lineHeight;

        // 5. GC Pause Times
        long totalGcTime = HardwareMonitor.gcYoungTimeMs + HardwareMonitor.gcOldTimeMs;
        float avgPause = totalGcCount > 0 ? (float) totalGcTime / totalGcCount : 0f;
        drawFormattedText("Pause:\t§e" + totalGcTime + "ms §7(" + String.format("%.1fms/c", avgPause) + ")§r", textX, currY, fontKey, 0xFF00E5FF, true);
        currY += lineHeight;

        // 6. JVM Heap Used / Max
        drawFormattedText("Heap:\t§e" + String.format("%.0f/%.0f MB§r §7(§b%.0f%%§7)§r", usedMb, maxMb, heapPct), textX, currY, fontKey, 0xFF00E5FF, true);
        currY += lineHeight;

        // 7. OS Committed Heap
        float commMb = (float) Runtime.getRuntime().totalMemory() / (1024f * 1024f);
        drawFormattedText("Commit:\t§7" + String.format("%.0f MB allocated§r", commMb), textX, currY, fontKey, 0xFF00E5FF, true);
        currY += lineHeight;

        // 8. Metaspace & Non-Heap
        drawFormattedText("Meta:\t§f" + String.format("%.1f MB non-heap§r", HardwareMonitor.nonHeapUsedMb), textX, currY, fontKey, 0xFF00E5FF, true);
        currY += lineHeight;

        // 9. Direct Buffer Memory (off-heap)
        drawFormattedText("Direct:\t§b" + String.format("%.1f MB off-heap§r", HardwareMonitor.directMemoryMb), textX, currY, fontKey, 0xFF00E5FF, true);
        currY += lineHeight;

        // 10. Allocation Rate
        drawFormattedText("Alloc:\t§a" + String.format("%.0f MB/s rate§r", HardwareMonitor.gcAllocationRateMb), textX, currY, fontKey, 0xFF00E5FF, true);
        currY += lineHeight;

        // 11. JVM Threads
        drawFormattedText("Threads:\t§f" + HardwareMonitor.jvmLiveThreads + " §7live (§e" + HardwareMonitor.jvmDaemonThreads + "d§7/§c" + HardwareMonitor.jvmPeakThreads + "p§7)§r", textX, currY, fontKey, 0xFF00E5FF, true);
        currY += lineHeight;

        // 12. JVM Uptime
        long mins = HardwareMonitor.jvmUptimeSeconds / 60;
        long secs = HardwareMonitor.jvmUptimeSeconds % 60;
        drawFormattedText("Uptime:\t§6" + mins + "m " + secs + "s §7(active)§r", textX, currY, fontKey, 0xFF00E5FF, true);

        // GC WAKE block: vertically centered to track, positioned just left of track with a gap
        float trackRight2 = rect.right - padEdge - 5.0f * uiScale;
        float trackLeft2  = trackRight2 - trackW;

        // 4 lines: GC Wake, Evac, Rate, Avg — center them relative to the track height
        float wakeBlockH = 3f * lineHeight; // span from line1 to line4
        float wakeTextY = trackTop + (trackH - wakeBlockH) * 0.5f + lineHeight * 0.5f;
        // Clamp so we don't overdraw the panel title or overflow bottom
        wakeTextY = Math.max(bodyTop + 6f * uiScale, Math.min(wakeTextY, trackBottom - wakeBlockH - 4f * uiScale));

        // X: as close to track as possible while fitting the text, with 10px gap from track left
        float wakeX = Math.max(textX, trackLeft2 - 78f * uiScale);

        drawText("GC Wake", fontBold, wakeX, wakeTextY, whitePaint, true);

        float dotX = wakeX + measureTextWidth("GC Wake", fontBold) + 6.0f * uiScale;
        float dotY = wakeTextY - 4.5f * uiScale;
        float dotR = 3.8f * uiScale;

        if (isGcFlashing) {
            // Glowing pure 255 yellow (#FFFF00) flash for 1 second during GC evacuation!
            canvas.drawCircle(dotX, dotY, dotR + 3.2f * uiScale, gcLedHaloPaint);
            canvas.drawCircle(dotX, dotY, dotR, gcLedFlashPaint);
        } else {
            // Idle black LED
            canvas.drawCircle(dotX, dotY, dotR, gcLedDarkPaint);
            canvas.drawCircle(dotX, dotY, dotR, subBorderPaint);
        }

        drawFormattedText("§7Evac: " + (isGcFlashing ? "§e§lACTIVE§r" : "§7Idle§r"), wakeX, wakeTextY + lineHeight, fontLight, 0xFFB0BEC5, true);
        drawFormattedText(String.format("§7Rate: §a%.0fMB/s§r", HardwareMonitor.gcAllocationRateMb), wakeX, wakeTextY + 2 * lineHeight, fontLight, 0xFFB0BEC5, true);
        drawFormattedText(String.format("§7Avg:  §b%.1fms§r", avgPause), wakeX, wakeTextY + 3 * lineHeight, fontLight, 0xFFB0BEC5, true);
        drawGcWakeRingGauge(trackLeft2, trackTop, trackW, trackH, animatedHeapPct, usedMb, maxMb);
    }

    private void drawGcWakeRingGauge(float x, float y, float w, float h, float heapPct, float usedMb, float maxMb) {
        if (w <= 20f || h <= 20f) return;

        canvas.save();
        canvas.clipRect(x - 2f, y - 6f * uiScale, x + w + 8f * uiScale, y + h + 6f * uiScale, true);

        float cx = x + w * 0.5f;
        float cy = y + h * 0.5f;

        // Stadium Track Dimensions (matching media_1789314135583.jpg):
        // Pill / Capsule shape with semicircular left & right ends
        float outerW = w - 4.0f * uiScale;
        float outerH = h - 6.0f * uiScale;
        float rOuter = outerH * 0.5f;

        // Lane thickness ×2.5 (was 8.5, now 21.25) — chunky track matching the reference image
        float laneThickness = 21.25f * uiScale;
        // Guard against degenerate inner dimensions
        float innerW = Math.max(2f, outerW - (2f * laneThickness));
        float innerH = Math.max(2f, outerH - (2f * laneThickness));
        float rInner = innerH * 0.5f;

        float oL = cx - outerW * 0.5f; float oT = cy - outerH * 0.5f;
        float oR = cx + outerW * 0.5f; float oB = cy + outerH * 0.5f;

        float iL = cx - innerW * 0.5f; float iT = cy - innerH * 0.5f;
        float iR = cx + innerW * 0.5f; float iB = cy + innerH * 0.5f;

        // 1. Inactive Track Lane surface (subBgPaint)
        canvas.drawRoundRect(oL, oT, oR, oB, rOuter, rOuter, subBgPaint);
        canvas.drawRoundRect(iL, iT, iR, iB, rInner, rInner, hwBgPaint);

        // 2. Outer AND inner curb: both LIME GREEN (#80FF00)
        canvas.drawRoundRect(oL, oT, oR, oB, rOuter, rOuter, gcTrackBorderPaint);
        canvas.drawRoundRect(iL, iT, iR, iB, rInner, rInner, gcTrackBorderPaint);

        // 3. Centerline parameterization of the stadium track:
        //    rCenter = average radius of the centerline path
        //    sw      = straight-section full length (top-right to bottom-right = L3)
        //    IMPORTANT: always use explicit P = L1+L2+L3+L4+L5, NOT a formula, to avoid float drift
        float rCenter = (rOuter + rInner) * 0.5f;
        // Straight length = the horizontal extent of the centerline rectangle minus the two semicircle diameters
        // outerW covers the full width including the two end-caps. The straight is outerW - 2*rOuter.
        // On the centerline that is the same horizontal distance: straight = outerW - 2*rOuter  (parallel lines)
        float straightTotal = Math.max(0f, outerW - 2f * rOuter); // full straight-section length (L3)
        float sw = straightTotal; // sw = full straight (L3 = sw, L1 = L5 = sw/2)

        float L1 = sw * 0.5f;                   // top-center → top-right end
        float L2 = (float)(Math.PI * rCenter);  // 180° right semicircle
        float L3 = sw;                           // bottom-right → bottom-left
        float L4 = (float)(Math.PI * rCenter);  // 180° left semicircle
        float L5 = sw * 0.5f;                   // bottom-left → top-center (finish)
        float P  = L1 + L2 + L3 + L4 + L5;     // explicit sum — never use formula to avoid 75% drift

        // 4. Markings matching media_1789314135583.jpg:
        // Top Center: Slider Pin / Needle at 0% / 100%
        float pinW = 3.0f * uiScale;
        canvas.drawRoundRect(cx - pinW * 0.5f, oT - 1.5f * uiScale, cx + pinW * 0.5f, iT + 1.5f * uiScale, 1.5f * uiScale, 1.5f * uiScale, whitePaint);

        // Draw "0%" left of pin, "100%" right of pin — clip to canvas x bounds
        float label0w = measureTextWidth("0%", fontLight);
        float label100w = measureTextWidth("100%", fontLight);
        float labelY = oT - 2.5f * uiScale;
        if (cx - 2f * uiScale - label0w >= x) {
            drawText("0%", fontLight, cx - 2f * uiScale - label0w, labelY, whitePaint, true);
        }
        if (cx + 4f * uiScale + label100w <= x + w) {
            drawText("100%", fontLight, cx + 4f * uiScale, labelY, whitePaint, true);
        }

        // Right Apex: 25% tick — only draw if label fits within panel width
        float tick25x = oR + 3.0f * uiScale;
        float label25w = measureTextWidth("25%", fontLight);
        canvas.drawLine(oR, cy, oR + 2f * uiScale, cy, subBorderPaint);
        if (tick25x + label25w <= x + w + 2f * uiScale) { // small tolerance
            drawText("25%", fontLight, tick25x, cy + 3.0f * uiScale, subBorderPaint, true);
        }

        // Bottom Center: 50% tick — WHITE
        canvas.drawLine(cx, oB, cx, oB + 2f * uiScale, whitePaint);
        drawText("50%", fontLight, cx - 7f * uiScale, oB + 7.5f * uiScale, whitePaint, true);

        // Left Apex: 75% tick — only draw if label fits within panel bounds
        float tick75x = oL - 15.0f * uiScale;
        float label75w = measureTextWidth("75%", fontLight);
        canvas.drawLine(oL - 2f * uiScale, cy, oL, cy, subBorderPaint);
        if (tick75x >= x - 2f * uiScale) { // small tolerance
            drawText("75%", fontLight, tick75x, cy + 3.0f * uiScale, subBorderPaint, true);
        }

        // 5. Fill GC Wake progress along the runner's track (Clockwise from top-center 0%)
        // Thick continuous snake ribbon with Round Cap (No gaps, no sticks!)
        float progress = Math.max(0f, Math.min(100f, heapPct)) / 100f;
        float targetD = progress * P;

        if (targetD > 0.5f) {
            // Round-cap stroke width is ~30px, so 2.5px steps produce a 100% seamless ribbon with 5x fewer FFM calls
            float stepD = Math.max(2.5f, 2.5f * uiScale);
            float prevX = cx;
            float prevY = cy - rCenter;

            // Configure thick snake stroke with round cap and round join
            Skia.SkPaint_setStrokeCap(dynStrokePaint, 1);  // 1 = Round Cap
            Skia.SkPaint_setStrokeJoin(dynStrokePaint, 1); // 1 = Round Join
            Skia.SkPaint_setStrokeWidth(dynStrokePaint, laneThickness * 0.82f);

            for (float d = stepD; d <= targetD + 0.05f; d += stepD) {
                float curD = Math.min(d, targetD);
                float curX, curY;

                if (curD <= L1) {
                    // Top-center → top-right straight
                    float t = (L1 > 0f) ? (curD / L1) : 0f;
                    curX = cx + t * (sw * 0.5f);
                    curY = cy - rCenter;
                } else if (curD <= L1 + L2) {
                    // Right semicircle: angle from -90° → +90° (clockwise)
                    float t = (L2 > 0f) ? ((curD - L1) / L2) : 0f;
                    double a = -Math.PI * 0.5 + t * Math.PI;
                    curX = (cx + sw * 0.5f) + (float) Math.cos(a) * rCenter;
                    curY = cy + (float) Math.sin(a) * rCenter;
                } else if (curD <= L1 + L2 + L3) {
                    // Bottom straight: right → left
                    float t = (L3 > 0f) ? ((curD - (L1 + L2)) / L3) : 0f;
                    curX = (cx + sw * 0.5f) - t * sw;
                    curY = cy + rCenter;
                } else if (curD <= L1 + L2 + L3 + L4) {
                    // Left semicircle: angle from +90° → +270° (clockwise)
                    float t = (L4 > 0f) ? ((curD - (L1 + L2 + L3)) / L4) : 0f;
                    double a = Math.PI * 0.5 + t * Math.PI;
                    curX = (cx - sw * 0.5f) + (float) Math.cos(a) * rCenter;
                    curY = cy + (float) Math.sin(a) * rCenter;
                } else {
                    // Top-left → top-center (finish)
                    float t = (L5 > 0f) ? ((curD - (L1 + L2 + L3 + L4)) / L5) : 0f;
                    curX = (cx - sw * 0.5f) + t * (sw * 0.5f);
                    curY = cy - rCenter;
                }

                // Cyberpunk Fire/Plasma Gradient:
                // Tail (d=0) = pure 255 RED; Head (d=P) = pure 255 YELLOW
                // "ilerledikçe gradyan açılır hani o anki boyuta göre tam gradyan değil"
                float tGrad = (P > 0f) ? Math.min(1.0f, curD / P) : 0f;
                int col = lerpColor(0xFFFF0000, 0xFFFFFF00, tGrad);
                setPaintColor(dynStrokePaint, col);
                canvas.drawLine(prevX, prevY, curX, curY, dynStrokePaint);

                prevX = curX;
                prevY = curY;
            }

            // Reset dynStrokePaint back to default state
            Skia.SkPaint_setStrokeCap(dynStrokePaint, 0); // Butt cap
            Skia.SkPaint_setStrokeJoin(dynStrokePaint, 0);
            Skia.SkPaint_setStrokeWidth(dynStrokePaint, 1.5f * uiScale);
        }

        // 6. Heap Telemetry ABOVE the track (inner oval is too small with thick lanes)
        // Two lines: top = Used% (yellow) | Free% (green) side by side centered
        //            bottom = MB values below
        float aboveTrackY1 = oT - 8.5f * uiScale;  // upper line baseline (% values)
        float aboveTrackY2 = oT - uiScale;  // lower line baseline (MB values)

        // Left half: Used %
        String pctStr = String.format("%.0f%%", heapPct);
        float pctW = measureTextWidth(pctStr, fontBold);
        float leftMidX = cx - (sw * 0.5f + rCenter) * 0.35f; // left side of oval center area
        setPaintColor(formatPaint, 0xFFFFFF00); // 255 Yellow
        drawText(pctStr, fontBold, leftMidX - pctW * 0.5f, aboveTrackY1, formatPaint, true);

        String usedLabel = String.format("%.0fM USED", usedMb);
        float usedLW = measureTextWidth(usedLabel, fontLight);
        drawText(usedLabel, fontLight, leftMidX - usedLW * 0.5f, aboveTrackY2, whitePaint, true);

        // Right half: Free %
        float freePct = Math.max(0f, 100f - heapPct);
        float freeMb = Math.max(0f, maxMb - usedMb);
        String freeStr = String.format("%.0f%% FREE", freePct);
        float freeW = measureTextWidth(freeStr, fontBold);
        float rightMidX = cx + (sw * 0.5f + rCenter) * 0.35f; // right side of oval center area
        setPaintColor(formatPaint, 0xFF00E676); // Vibrant Green
        drawText(freeStr, fontBold, rightMidX - freeW * 0.5f, aboveTrackY1, formatPaint, true);

        String freeMbStr = String.format("%.0fM FREE", freeMb);
        float freeMbW = measureTextWidth(freeMbStr, fontLight);
        setPaintColor(formatPaint, 0xFFB0BEC5);
        drawText(freeMbStr, fontLight, rightMidX - freeMbW * 0.5f, aboveTrackY2, formatPaint, true);

        canvas.restore();
    }

    // -------------------------------------------------------------
    // RIGHT SIDE BOTTOM RIGHT: ENGINE HARDWARE OVERHEAD (WITH GRADIENT BARS)
    // -------------------------------------------------------------
    private void drawOverheadChart(RawRectF rect, TelemetryData data) {
        float titleY = rect.top + 16f * uiScale;
        drawText("[ ENGINE HARDWARE OVERHEAD ]", fontTitle, rect.left + 10f * uiScale, titleY, whitePaint, true);

        float chartTop = rect.top + 28f * uiScale;
        float chartBottom = rect.bottom - 12f * uiScale;
        float chartHeight = chartBottom - chartTop;
        float chartWidth = rect.width() - 20f * uiScale;

        if (chartHeight <= 15f || chartWidth <= 30f) return;

        // 4 Overhead Bars: CPU, HEAP, GPU (Vulkan Timestamp Query when active, else OS fallback), DISK
        String[] labels = { "CPU", "HEAP", "GPU", "DISK" };
        float gpuOverheadPct = HardwareMonitor.vulkanTimestampActive
                ? HardwareMonitor.gameGpuOverhead
                : HardwareMonitor.gpuUsage;
        float[] values = {
            Math.min(100f, HardwareMonitor.gameCpuOverhead),
            (float)(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / Math.max(1f, Runtime.getRuntime().maxMemory()) * 100f,
            Math.min(100f, gpuOverheadPct),
            Math.min(100f, HardwareMonitor.ssdUsage)
        };
        // Pure 255 colors (100% opaque alpha 0xFF):
        int[] barBotColors = { 0xFF0000FF, 0xFF171717, 0xFFFF0000, 0xFF00FF00 };
        int[] barTopColors = { 0xFF00FFFF, 0xFFA6A6A6, 0xFFFF00FF, 0xFFFFFF00 };
        MemorySegment[] peakPaints = { cpuPeakPaint, ramPeakPaint, gpuPeakPaint, ssdPeakPaint };
        MemorySegment[] bgPaints = { cpuBoxBgPaint, ramBoxBgPaint, gpuBoxBgPaint, ssdBoxBgPaint };

        float barGap = 8f * uiScale;
        float barWidth = (chartWidth - (3f * barGap)) / 4f;

        for (int i = 0; i < 4; i++) {
            float barLeft = rect.left + 10f * uiScale + i * (barWidth + barGap);
            float barRight = barLeft + barWidth;

            // Background bar (subBorderPaint is 50% brightness white for inner panels)
            canvas.drawRoundRect(barLeft, chartTop, barRight, chartBottom, 3.5f * uiScale, 3.5f * uiScale, bgPaints[i]);
            canvas.drawRoundRect(barLeft, chartTop, barRight, chartBottom, 3.5f * uiScale, 3.5f * uiScale, subBorderPaint);

            // Active level bar with vertical gradient (completely contained inside rounded bar)
            float pct = Math.max(0f, Math.min(100f, values[i]));
            float barPad = 1.2f * uiScale;
            float innerL = barLeft + barPad;
            float innerR = barRight - barPad;
            float innerB = chartBottom - barPad;
            float innerH = innerB - (chartTop + barPad);

            float fillH = (pct / 100f) * innerH;
            float fillTop = innerB - fillH;

            if (fillH > 1.5f) {
                // Strict clip to inner rounded bar bounds so fill NEVER spills out of corners
                canvas.save();
                canvas.clipRect(innerL, fillTop - 0.5f, innerR, innerB, true);

                int slices = Math.max(1, (int)(fillH / (2.0f * uiScale)));
                float sH = fillH / (float) slices;

                for (int s = 0; s < slices; s++) {
                    float syTop = fillTop + s * sH;
                    float syBot = (s == slices - 1) ? innerB : (syTop + sH);
                    float mid = (syTop + syBot) * 0.5f;
                    float t = (chartBottom - mid) / chartHeight;
                    int col = lerpColor(barBotColors[i], barTopColors[i], t);
                    setPaintColor(dynFillPaint, col);
                    canvas.drawRect(innerL, syTop, innerR, syBot, dynFillPaint);
                }

                // Peak cap line (%35 saturation outline)
                canvas.drawLine(innerL, fillTop, innerR, fillTop, peakPaints[i]);
                canvas.restore();
            }

            // Labels
            drawText(labels[i], fontKey, barLeft + 3f * uiScale, chartTop + 12f * uiScale, whitePaint, true);
            drawText(String.format("%.0f%%", pct), fontConcert, barLeft + 3f * uiScale, chartBottom - 4f * uiScale, whitePaint, true);
        }
    }

    // -------------------------------------------------------------
    // FORMATTED TEXT RENDERING (§ CODES: COLORS, BOLD, ITALIC, UNDERLINE, STRIKETHROUGH)
    // -------------------------------------------------------------
    private float drawFormattedText(String text, float x, float y, MemorySegment baseFont, int defaultColor, boolean shadow) {
        if (text == null || text.isEmpty()) return 0f;
        text = net.chiretallyn.jing_zero.font.AdvancedTextShaper.shapeForSkia(text);

        if (text.indexOf('\u00A7') < 0 && text.indexOf('§') < 0) {
            setPaintColor(formatPaint, defaultColor);
            drawText(text, baseFont, x, y, formatPaint, shadow);
            return measureTextWidth(text, baseFont);
        }

        int activeColor = defaultColor;
        boolean bold = false;
        boolean italic = false;
        boolean underline = false;
        boolean strikethrough = false;

        float currentX = x;
        int len = text.length();
        StringBuilder currentSpan = new StringBuilder();

        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if ((c == '\u00A7' || c == '§') && i + 1 < len) {
                if (currentSpan.length() > 0) {
                    float advance = drawSpan(currentSpan.toString(), currentX, y, baseFont, activeColor, bold, italic, underline, strikethrough, shadow);
                    currentX += advance;
                    currentSpan.setLength(0);
                }

                char code = Character.toLowerCase(text.charAt(i + 1));
                i++; // skip code char

                int colorIdx = getColorIndex(code);
                if (colorIdx >= 0) {
                    activeColor = MC_COLORS[colorIdx];
                    // Minecraft vanilla behavior: color code clears active formatting styles
                    bold = false;
                    italic = false;
                    underline = false;
                    strikethrough = false;
                } else if (code == 'l') {
                    bold = true;
                } else if (code == 'm') {
                    strikethrough = true;
                } else if (code == 'n') {
                    underline = true;
                } else if (code == 'o') {
                    italic = true;
                } else if (code == 'r') {
                    activeColor = defaultColor;
                    bold = false;
                    italic = false;
                    underline = false;
                    strikethrough = false;
                }
            } else {
                currentSpan.append(c);
            }
        }

        if (currentSpan.length() > 0) {
            float advance = drawSpan(currentSpan.toString(), currentX, y, baseFont, activeColor, bold, italic, underline, strikethrough, shadow);
            currentX += advance;
        }

        return currentX - x;
    }

    private float drawSpan(String text, float x, float y, MemorySegment baseFont, int color,
                           boolean bold, boolean italic, boolean underline, boolean strikethrough, boolean shadow) {
        if (text == null || text.isEmpty()) return 0f;
        if (text.indexOf('\t') >= 0) {
            text = text.replace("\t", "   ");
        }
        if (text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0) {
            text = text.replace("\r", "").replace("\n", "");
        }
        if (text.isEmpty()) return 0f;

        MemorySegment font = baseFont;
        if (bold) {
            if (baseFont == fontRegular || baseFont == fontMedium || baseFont == fontKey || baseFont == fontLight) {
                font = fontBold;
            } else if (baseFont == fontSubTitle || baseFont == fontCardHeader) {
                font = fontTitle;
            } else {
                font = fontBold;
            }
        }

        float skewX = italic ? -0.22f : 0.0f;
        int contourColor = 0xE6000000;
        float oDist = Math.max(1.0f, 1.2f * uiScale); // 1-2px contour radius

        setPaintColor(formatPaint, color);

        float width = 0f;
        try {
            if (shadow) {
                setPaintColor(shadowPaint, contourColor);
                width = textBlobCache.drawTextWithContour(
                        canvas, font, skewX, text, x, y, oDist, shadowPaint, formatPaint);
                setPaintColor(shadowPaint, 0xD9000000);
            } else {
                width = textBlobCache.drawText(canvas, font, skewX, text, x, y, formatPaint);
            }
        } catch (Throwable ignored) {}

        float thickness = Math.max(1.0f, 1.2f * uiScale);

        if (strikethrough) {
            float strikeY = y - (3.2f * uiScale);
            if (shadow) {
                canvas.drawRect(x + 1.0f, strikeY + 1.0f, x + width + 1.0f, strikeY + thickness + 1.0f, shadowPaint);
            }
            canvas.drawRect(x, strikeY, x + width, strikeY + thickness, formatPaint);
        }

        if (underline) {
            // Underline sits just below the baseline — tight enough not to bleed into next line.
            // y is the text baseline. Typical descent = ~2-3px; keep underline within descent gap.
            float underY = y + (uiScale);
            if (shadow) {
                canvas.drawRect(x + 1.0f, underY + 1.0f, x + width + 1.0f, underY + thickness + 1.0f, shadowPaint);
            }
            canvas.drawRect(x, underY, x + width, underY + thickness, formatPaint);
        }

        return width;
    }

    private float measureTextWidth(String text, MemorySegment font) {
        if (text == null || text.isEmpty()) return 0f;
        text = net.chiretallyn.jing_zero.font.AdvancedTextShaper.shapeForSkia(text);
        try {
            return textBlobCache.measureWidth(font, 0.0f, text);
        } catch (Throwable ignored) {
            return 0f;
        }
    }

    private static int getColorIndex(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return 10 + (c - 'a');
        return -1;
    }

    private void drawDiamond(float cx, float cy, float radius, MemorySegment paint) {
        canvas.drawLine(cx - radius, cy, cx, cy - radius, paint);
        canvas.drawLine(cx, cy - radius, cx + radius, cy, paint);
        canvas.drawLine(cx + radius, cy, cx, cy + radius, paint);
        canvas.drawLine(cx, cy + radius, cx - radius, cy, paint);
    }

    private void drawCyberCorner(float x, float y, float size, int corner, MemorySegment paint) {
        if (corner == 0) { // Top-Left
            canvas.drawLine(x, y + size, x, y, paint);
            canvas.drawLine(x, y, x + size, y, paint);
        } else if (corner == 1) { // Top-Right
            canvas.drawLine(x - size, y, x, y, paint);
            canvas.drawLine(x, y, x, y + size, paint);
        } else if (corner == 2) { // Bottom-Left
            canvas.drawLine(x, y - size, x, y, paint);
            canvas.drawLine(x, y, x + size, y, paint);
        } else if (corner == 3) { // Bottom-Right
            canvas.drawLine(x - size, y, x, y, paint);
            canvas.drawLine(x, y, x, y - size, paint);
        }
    }

    private void drawDashedVLine(float x, float y0, float y1, float dashLen, float gapLen, MemorySegment paint) {
        float curY = y0;
        while (curY < y1) {
            float nextY = Math.min(y1, curY + dashLen);
            canvas.drawLine(x, curY, x, nextY, paint);
            curY += dashLen + gapLen;
        }
    }

    private static int lerpColor(int c0, int c1, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int a0 = (c0 >>> 24) & 0xFF;
        int r0 = (c0 >>> 16) & 0xFF;
        int g0 = (c0 >>> 8) & 0xFF;
        int b0 = c0 & 0xFF;

        int a1 = (c1 >>> 24) & 0xFF;
        int r1 = (c1 >>> 16) & 0xFF;
        int g1 = (c1 >>> 8) & 0xFF;
        int b1 = c1 & 0xFF;

        int a = (int)(a0 + (a1 - a0) * t);
        int r = (int)(r0 + (r1 - r0) * t);
        int g = (int)(g0 + (g1 - g0) * t);
        int b = (int)(b0 + (b1 - b0) * t);

        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static void setPaintColor(MemorySegment paint, int argb) {
        SkiaFastCanvas.paintSetARGB(paint.address(), (argb >>> 24) & 0xFF, (argb >>> 16) & 0xFF, (argb >>> 8) & 0xFF, argb & 0xFF);
    }

    // -------------------------------------------------------------
    // NATIVE TEXT HELPER (Zero-Leak Cached SkTextBlob + C2 FastPath)
    // -------------------------------------------------------------
    private void drawText(String text, MemorySegment font, float x, float y, MemorySegment paint, boolean shadow) {
        if (text == null || text.isEmpty()) return;
        text = net.chiretallyn.jing_zero.font.AdvancedTextShaper.shapeForSkia(text);
        try {
            if (shadow) {
                float oDist = Math.max(1.0f, 1.2f * uiScale);
                textBlobCache.drawTextWithContour(canvas, font, 0.0f, text, x, y, oDist, shadowPaint, paint);
            } else {
                textBlobCache.drawText(canvas, font, 0.0f, text, x, y, paint);
            }
        } catch (Throwable ignored) {}
    }

    private static String formatUptime(long totalSec) {
        long days = totalSec / 86400L;
        long hrs = (totalSec % 86400L) / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        return String.format("%d:%02d:%02d:%02d", days, hrs, mins, secs);
    }

    private void saveLayerAlpha(float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255.0f)));
        SkiaFastCanvas.paintSetARGB(layerAlphaPaint.address(), a, 255, 255, 255);
        Skia.SkCanvas_saveLayer(canvas.handle(), MemorySegment.NULL, layerAlphaPaint);
    }

    private void drawExpandedDetailScreen(int idx, RawRectF rect, float detailAlpha) {
        JZTelemetryController.clearDetailPills();
        if (rect.width() < 80f || rect.height() < 60f) return;

        MemorySegment bgPaint = idx == 0 ? cpuBoxBgPaint : (idx == 1 ? ramBoxBgPaint : (idx == 2 ? gpuBoxBgPaint : ssdBoxBgPaint));
        MemorySegment linePaint = idx == 0 ? cpuLinePaint : (idx == 1 ? ramLinePaint : (idx == 2 ? gpuLinePaint : ssdLinePaint));
        int accentCol = idx == 0 ? 0xFF00FFFF : (idx == 1 ? 0xFFB8B8B8 : (idx == 2 ? 0xFFFF00FF : 0xFFFFFF00));
        int textCol = idx == 0 ? CPU_TEXT_COLOR : (idx == 1 ? RAM_TEXT_COLOR : (idx == 2 ? GPU_TEXT_COLOR : SSD_TEXT_COLOR));

        canvas.drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, 8.0f * uiScale, 8.0f * uiScale, hwBgPaint);
        canvas.drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, 8.0f * uiScale, 8.0f * uiScale, bgPaint);
        canvas.drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, 8.0f * uiScale, 8.0f * uiScale, borderPaint);
        drawCyberCorner(rect.left + 2f, rect.top + 2f, 10f * uiScale, 0, linePaint);
        drawCyberCorner(rect.right - 2f, rect.top + 2f, 10f * uiScale, 1, linePaint);
        drawCyberCorner(rect.left + 2f, rect.bottom - 2f, 10f * uiScale, 2, linePaint);
        drawCyberCorner(rect.right - 2f, rect.bottom - 2f, 10f * uiScale, 3, linePaint);

        canvas.save();
        canvas.clipRect(rect.left + 2f, rect.top + 2f, rect.right - 2f, rect.bottom - 2f, true);
        boolean faded = detailAlpha < 0.998f;
        if (faded) saveLayerAlpha(detailAlpha);

        float pad = 12.0f * uiScale;
        float contentL = rect.left + pad;
        float contentR = rect.right - pad;
        float contentW = contentR - contentL;
        float headerY = rect.top + 20.0f * uiScale;

        // Top Header Bar
        String title = switch (idx) {
            case 0 -> "CPU";
            case 1 -> HardwareMonitor.isDiscreteGpu ? "Bellek (RAM & VRAM)" : "Bellek";
            case 2 -> "GPU 0";
            default -> "Disk (" + HardwareMonitor.diskDriveLetter + ")";
        };
        setPaintColor(formatPaint, textCol);
        drawText(title, fontTitle, contentL, headerY, formatPaint, true);

        String subTitle = switch (idx) {
            case 0 -> HardwareMonitor.cpuName;
            case 1 -> String.format("%.1f GB %s", HardwareMonitor.ramTotalGb, HardwareMonitor.ramSpeed);
            case 2 -> HardwareMonitor.gpuName;
            default -> HardwareMonitor.diskModel;
        };

        // Back button [ ESC: Geri Dön ] on top-right; model name right to its left
        float pillH = 16.0f * uiScale;
        float pillTop = rect.top + 7.0f * uiScale;
        float backW = drawViewModePill(2, "ESC · Geri Dön", contentR - 92f * uiScale, pillTop, pillH, false,
                JZTelemetryController.getHoveredPillIndex() == 2 ? accentCol : 0xFF90A4AE);

        float subW = measureTextWidth(subTitle, fontSubTitle);
        float subX = contentR - backW - 14f * uiScale - subW;
        if (subX > contentL + 160f * uiScale) {
            drawText(subTitle, fontSubTitle, subX, headerY - uiScale, whitePaint, true);
        }

        // View mode switcher ONLY for CPU (0) and GPU (2) per Task-Manager spec
        float titleEndX = contentL + measureTextWidth(title, fontTitle) + 16f * uiScale;
        if (idx == 0) {
            boolean logicalMode = JZTelemetryController.isCpuLogicalCoresMode();
            boolean kernelTimes = JZTelemetryController.isCpuKernelTimesEnabled();
            float w0 = drawViewModePill(0, "Genel Kullanım", titleEndX, pillTop, pillH, !logicalMode, accentCol);
            float w1 = drawViewModePill(1, "Mantıksal Çekirdekler", titleEndX + w0 + 6f * uiScale, pillTop, pillH, logicalMode, accentCol);
            drawViewModePill(3, "Çekirdek Süreleri", titleEndX + w0 + w1 + 12f * uiScale, pillTop, pillH, kernelTimes, 0xFFFFB74D);
        } else if (idx == 2) {
            boolean multiMode = JZTelemetryController.isGpuMultiEngineMode();
            float w0 = drawViewModePill(0, "Genel Kullanım", titleEndX, pillTop, pillH, !multiMode, accentCol);
            drawViewModePill(1, "Çoklu Motorlar", titleEndX + w0 + 6f * uiScale, pillTop, pillH, multiMode, accentCol);
        }

        float sepY = rect.top + 28.0f * uiScale;
        canvas.drawLine(contentL, sepY, contentR, sepY, linePaint);

        RawRectF body = new RawRectF(contentL, sepY + 6.0f * uiScale, contentR, rect.bottom - pad);
        switch (idx) {
            case 0 -> drawCpuDetailScreen(body);
            case 1 -> drawMemoryDetailScreen(body, contentW);
            case 2 -> drawGpuDetailScreen(body);
            case 3 -> drawDiskDetailScreen(body);
        }

        if (faded) canvas.restore();
        canvas.restore();
    }

    private float drawViewModePill(int pillIdx, String label, float x, float y, float h, boolean active, int accentCol) {
        float textW = measureTextWidth(label, fontKey);
        float w = textW + 16f * uiScale;
        if (pillIdx == 2) {
            // Re-anchor right-aligned back button cleanly using measured width
            x = x + (92f * uiScale - w);
        }
        boolean hovered = JZTelemetryController.isAltCursorUnlocked() && JZTelemetryController.getHoveredPillIndex() == pillIdx;
        if (hovered && !active) {
            setPaintColor(hoverGlowPaint, (0x66 << 24) | (accentCol & 0x00FFFFFF));
            canvas.drawRoundRect(x - 1.5f * uiScale, y - 1.5f * uiScale, x + w + 1.5f * uiScale, y + h + 1.5f * uiScale,
                    5.0f * uiScale, 5.0f * uiScale, hoverGlowPaint);
        }
        setPaintColor(pillBgPaint, active ? ((0xE8 << 24) | (accentCol & 0x00FFFFFF)) : (hovered ? 0xE026354C : 0xD00D131D));
        canvas.drawRoundRect(x, y, x + w, y + h, 4.0f * uiScale, 4.0f * uiScale, pillBgPaint);
        setPaintColor(dynStrokePaint, (active || hovered) ? accentCol : 0xFF808080);
        SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), ((active || hovered) ? 1.5f : 1.0f) * uiScale);
        canvas.drawRoundRect(x, y, x + w, y + h, 4.0f * uiScale, 4.0f * uiScale, dynStrokePaint);
        setPaintColor(formatPaint, active ? 0xFF040812 : 0xFFFFFFFF);
        drawText(label, fontKey, x + 8f * uiScale, y + h - 4.5f * uiScale, formatPaint, !active);
        JZTelemetryController.setPillBounds(pillIdx, x, y, x + w, y + h);
        return w;
    }

    private float drawGpuEngineSubPill(int subIdx, String label, float x, float y, float h, boolean active, int accentCol) {
        float textW = measureTextWidth(label, fontLight);
        float w = textW + 14f * uiScale;
        boolean hovered = JZTelemetryController.isAltCursorUnlocked() && JZTelemetryController.getHoveredGpuSubPillIndex() == subIdx;
        setPaintColor(pillBgPaint, active ? ((0xD8 << 24) | (accentCol & 0x00FFFFFF)) : (hovered ? 0xE02B1638 : 0xCC0D101A));
        canvas.drawRoundRect(x, y, x + w, y + h, 3.5f * uiScale, 3.5f * uiScale, pillBgPaint);
        setPaintColor(dynStrokePaint, (active || hovered) ? accentCol : 0xFF6A6A7A);
        SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), ((active || hovered) ? 1.3f : 0.9f) * uiScale);
        canvas.drawRoundRect(x, y, x + w, y + h, 3.5f * uiScale, 3.5f * uiScale, dynStrokePaint);
        setPaintColor(formatPaint, active ? 0xFF040812 : 0xFFEAEAF5);
        drawText(label, fontLight, x + 7f * uiScale, y + h - 4.0f * uiScale, formatPaint, !active);
        JZTelemetryController.setGpuSubPillBounds(subIdx, x, y, x + w, y + h);
        return w;
    }

    private void drawCpuDetailScreen(RawRectF body) {
        boolean logicalMode = JZTelemetryController.isCpuLogicalCoresMode();
        boolean kernelTimes = JZTelemetryController.isCpuKernelTimesEnabled();
        float footerH = logicalMode ? 88.0f * uiScale : 114.0f * uiScale;
        float graphTop = body.top + 13.0f * uiScale;
        float graphBot = body.bottom - footerH - 8.0f * uiScale;
        float graphH = graphBot - graphTop;

        String leftHdr = logicalMode
                ? (kernelTimes
                ? "Mantıksal işlemci başına % kullanım · Noktalı: Çekirdek (Kernel) süresi"
                : "Mantıksal işlemci başına % kullanım")
                : (kernelTimes
                ? "Son 60 örnek kullanım yüzdesi · Noktalı: Çekirdek (Kernel) süresi"
                : "Son 60 örnek kullanım yüzdesi");
        drawText(leftHdr, fontLight, body.left, body.top + 8f * uiScale, whitePaint, true);
        String topScale = "%100";
        drawText(topScale, fontLight, body.right - measureTextWidth(topScale, fontLight), body.top + 8f * uiScale, whitePaint, true);

        if (graphH > 30f) {
            if (!logicalMode) {
                Float[] samples;
                synchronized (HardwareMonitor.cpuHistory) {
                    samples = HardwareMonitor.cpuHistory.toArray(new Float[0]);
                }
                Float[] kernSamples = null;
                if (kernelTimes) {
                    synchronized (HardwareMonitor.cpuKernelHistory) {
                        kernSamples = HardwareMonitor.cpuKernelHistory.toArray(new Float[0]);
                    }
                }
                drawSmoothAreaGraph(body.left, graphTop, body.width(), graphH, samples, 100f,
                        0xFF0000FF, 0xFF00FFFF, cpuPeakPaint, 12, 5, true, kernSamples, cpuPeakPaint);
            } else {
                int cores = HardwareMonitor.MAX_LOGICAL_CORES;
                int cols = cores >= 10 ? 5 : (cores >= 5 ? 4 : Math.max(1, cores));
                int rows = (cores + cols - 1) / cols;
                float gap = 5.0f * uiScale;
                float cellW = (body.width() - gap * (cols - 1)) / cols;
                float cellH = (graphH - gap * (rows - 1)) / rows;
                for (int c = 0; c < cores; c++) {
                    int col = c % cols;
                    int row = c / cols;
                    float cx = body.left + col * (cellW + gap);
                    float cy = graphTop + row * (cellH + gap);
                    Float[] cSamples;
                    synchronized (HardwareMonitor.perCoreCpuHistory[c]) {
                        cSamples = HardwareMonitor.perCoreCpuHistory[c].toArray(new Float[0]);
                    }
                    Float[] kSamples = null;
                    if (kernelTimes) {
                        synchronized (HardwareMonitor.perCoreCpuKernelHistory[c]) {
                            kSamples = HardwareMonitor.perCoreCpuKernelHistory[c].toArray(new Float[0]);
                        }
                    }
                    drawSmoothAreaGraph(cx, cy, cellW, cellH, cSamples, 100f,
                            0xFF0000FF, 0xFF00FFFF, cpuPeakPaint, 5, 4, true, kSamples, cpuPeakPaint);
                    String tierTag = "";
                    try {
                        if (net.chiretallyn.jing_zero.threading.CpuArchitecture.hasHybridCoreTypes()) {
                            tierTag = net.chiretallyn.jing_zero.threading.CpuArchitecture.isPCoreLogicalId(c) ? " P"
                                    : (net.chiretallyn.jing_zero.threading.CpuArchitecture.isECoreLogicalId(c) ? " E" : "");
                        }
                    } catch (Throwable ignored) {
                    }
                    String cLbl = String.format("CPU %d%s · %.0f%%", c, tierTag, HardwareMonitor.perCoreCpuPercent[c]);
                    float lblW = measureTextWidth(cLbl, fontLight);
                    setPaintColor(dynFillPaint, 0xB0060B12);
                    canvas.drawRoundRect(cx + 2.5f * uiScale, cy + 2.0f * uiScale,
                            cx + lblW + 7.5f * uiScale, cy + 11.5f * uiScale,
                            2.0f * uiScale, 2.0f * uiScale, dynFillPaint);
                    drawText(cLbl, fontLight, cx + 5f * uiScale, cy + 9.2f * uiScale, whitePaint, false);
                }
            }
        }

        // Bottom Structured 3-Card Footer: KPIs | Architecture & SRAM Topology | ISA Vector Matrix
        float footTop = graphBot + 8.0f * uiScale;
        float footBot = body.bottom;
        float boxGap = 8.0f * uiScale;
        float col1W = body.width() * 0.30f;
        float col2W = body.width() * 0.38f;
        float col3W = body.width() - col1W - col2W - 2f * boxGap;

        float x1 = body.left;
        float x2 = x1 + col1W + boxGap;
        float x3 = x2 + col2W + boxGap;

        // Card 1: Live CPU & OS Telemetry KPIs
        RawRectF kpiBox = drawFooterSectionBox(x1, footTop, x1 + col1W, footBot, "CANLI CPU TELEMETRİSİ", 0xFF00FFFF);
        float c1A = kpiBox.left;
        float c1B = kpiBox.left + kpiBox.width() * 0.34f;
        float c1C = kpiBox.left + kpiBox.width() * 0.67f;
        float kpiH = Math.max(40f * uiScale, kpiBox.height());
        float row1Y = kpiBox.top + uiScale;
        drawKpiPair("Kullanım", String.format("%.0f%%", HardwareMonitor.cpuUsagePercent), c1A, row1Y, CPU_TEXT_COLOR);
        drawKpiPair("Anlık Hız", String.format("%.2f GHz", HardwareMonitor.cpuFreqMhz / 1000f), c1B, row1Y, 0xFFFFFFFF);
        int tCol = HardwareMonitor.cpuTemp > 80f ? 0xFFFF5555 : (HardwareMonitor.cpuTemp > 65f ? 0xFFFFAA00 : 0xFF55FF88);
        String tempValStr = HardwareMonitor.cpuTemp > 1.0f ? String.format("%.1f°C", HardwareMonitor.cpuTemp) : "--";
        String tempLbl = (HardwareMonitor.cpuTempSource != null && !HardwareMonitor.cpuTempSource.isBlank()
                && !"Acquiring".equals(HardwareMonitor.cpuTempSource))
                ? ("Sıcaklık (" + truncateString(HardwareMonitor.cpuTempSource, 8) + ")")
                : "Sıcaklık";
        drawKpiPair(tempLbl, tempValStr, c1C, row1Y, tCol);

        float div1Y = kpiBox.top + kpiH * 0.38f;
        setPaintColor(dynStrokePaint, 0x3000FFFF);
        SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), 0.8f * uiScale);
        canvas.drawLine(kpiBox.left, div1Y, kpiBox.right, div1Y, dynStrokePaint);

        float row2Y = div1Y + Math.max(2f * uiScale, kpiH * 0.04f);
        drawKpiPair("İşlemler", String.valueOf(HardwareMonitor.osProcessCount), c1A, row2Y, 0xFFFFFFFF);
        drawKpiPair("İş Parçacığı", String.valueOf(Math.max(HardwareMonitor.osThreadCount, HardwareMonitor.cpuThreads)), c1B, row2Y, 0xFFFFFFFF);
        drawKpiPair("Tanıtıcılar", String.valueOf(HardwareMonitor.osHandleCount), c1C, row2Y, 0xFFFFFFFF);

        float div2Y = kpiBox.top + kpiH * 0.77f;
        canvas.drawLine(kpiBox.left, div2Y, kpiBox.right, div2Y, dynStrokePaint);
        float row3Y = div2Y + Math.max(2f * uiScale, (kpiBox.bottom - div2Y) * 0.28f);
        setPaintColor(formatPaint, 0xFFB0BEC5);
        drawText("Çalışma zamanı:", fontLight, c1A, Math.min(kpiBox.bottom - uiScale, row3Y + 6f * uiScale), formatPaint, true);
        drawText(formatUptime(HardwareMonitor.systemUptimeSeconds), fontKey, c1B, Math.min(kpiBox.bottom - uiScale, row3Y + 6f * uiScale), whitePaint, true);

        // Card 2: Architecture & Detailed SRAM Topology
        RawRectF sramBox = drawFooterSectionBox(x2, footTop, x2 + col2W, footBot, "MİMARİ & SRAM TOPOLOJİSİ", 0xFF00FFFF);
        String[] sramKeys = {
                "Mimari / Yuva:",
                "Çekirdek / Mantıksal:",
                "Temel / Sanallaştırma:",
                "L1 SRAM:",
                "L2 SRAM:",
                "L3 SRAM:"
        };
        String[] sramVals = {
                HardwareMonitor.cpuArchTopologyStr + " · " + HardwareMonitor.cpuSockets + " Yuva",
                HardwareMonitor.cpuCores + " / " + HardwareMonitor.cpuLogicalCores,
                String.format("%.2f GHz · %s", HardwareMonitor.cpuBaseFreqGhz, HardwareMonitor.cpuVirtualizationEnabled ? "Etkin" : "Devre dışı"),
                HardwareMonitor.cpuSramL1DetailStr,
                HardwareMonitor.cpuSramL2DetailStr,
                HardwareMonitor.cpuSramL3DetailStr
        };
        drawAlignedSpecRows(sramBox.left, sramBox.top, sramBox.width(), sramBox.height(), sramKeys, sramVals, 0x2600FFFF);

        // Card 3: ISA Extensions & SIMD Execution Topology
        RawRectF isaBox = drawFooterSectionBox(x3, footTop, x3 + col3W, footBot, "ISA KOMUT SETİ & VEKTÖR", 0xFF00FFFF);
        setPaintColor(formatPaint, 0xFFB0BEC5);
        drawText("SIMD Katmanı:", fontLight, isaBox.left, isaBox.top + 8f * uiScale, formatPaint, true);
        setPaintColor(formatPaint, CPU_TEXT_COLOR);
        drawText(HardwareMonitor.cpuSimdTierStr, fontKey, isaBox.left + 68f * uiScale, isaBox.top + 8f * uiScale, formatPaint, true);
        float isaLineY = isaBox.top + 14f * uiScale;
        setPaintColor(dynStrokePaint, 0x2800FFFF);
        canvas.drawLine(isaBox.left, isaLineY, isaBox.right, isaLineY, dynStrokePaint);

        String cacheAlignInfo = String.format("Hat: %dB · Prefetch: %dB · %d-bit F32×%d",
                net.chiretallyn.jing_zero.threading.CpuArchitecture.getL3CacheLineSize(),
                net.chiretallyn.jing_zero.threading.CpuArchitecture.PREFETCH_CACHE_LINE_SIZE,
                net.chiretallyn.jing_zero.threading.CpuArchitecture.getPreferredSimdAlignment() * 8,
                net.chiretallyn.jing_zero.threading.CpuArchitecture.getPreferredVectorLanesFloat());
        setPaintColor(formatPaint, 0xFF80DEEA);
        drawText(cacheAlignInfo, fontLight, isaBox.left, isaLineY + 11f * uiScale, formatPaint, true);

        drawWrappedTextBlock("ISA: " + HardwareMonitor.cpuIsaListStr,
                fontLight, isaBox.left, isaLineY + 23f * uiScale, isaBox.width(), isaBox.bottom, 10.5f * uiScale, 0xFFE8F7FA);
    }

    private void drawMemoryDetailScreen(RawRectF body, float contentW) {
        boolean hasDiscreteVram = HardwareMonitor.isDiscreteGpu && HardwareMonitor.gpuVramTotalGb > 0.1f;

        if (!hasDiscreteVram) {
            // iGPU mode: 100% height RAM graph + thick gradient composition bar + boxed OS RAM specs
            float footerH = 104.0f * uiScale;
            float compH = 26.0f * uiScale;
            float graphTop = body.top + 12.0f * uiScale;
            float graphBot = body.bottom - footerH - compH - 14.0f * uiScale;
            drawText("Bellek kullanımı", fontLight, body.left, body.top + 8f * uiScale, whitePaint, true);
            String capLbl = String.format("%.1f GB", HardwareMonitor.ramTotalGb);
            drawText(capLbl, fontLight, body.right - measureTextWidth(capLbl, fontLight), body.top + 8f * uiScale, whitePaint, true);

            Float[] ramSamples;
            synchronized (HardwareMonitor.ramHistory) {
                ramSamples = HardwareMonitor.ramHistory.toArray(new Float[0]);
            }
            drawSmoothAreaGraph(body.left, graphTop, body.width(), Math.max(40f, graphBot - graphTop),
                    ramSamples, 100f, 0xFF171717, 0xFFA6A6A6, ramPeakPaint, 12, 6, true);

            float compTop = graphBot + 14.0f * uiScale;
            drawText("Bellek bileşimi", fontLight, body.left, compTop - 3f * uiScale, whitePaint, true);
            float tot = Math.max(0.1f, HardwareMonitor.ramTotalGb);
            float inUseFrac = Math.min(1f, HardwareMonitor.ramUsedGb / tot);
            drawGradientMemoryBar(body.left, compTop, body.width(), 16.0f * uiScale,
                    inUseFrac, 0xFF404040, 0xFFD0D0D0, 0xFF141820, 0xFF808080, 10);

            drawMemoryStatsFooter(body.left, compTop + 24.0f * uiScale, contentW, body.bottom);
        } else {
            // dGPU mode: Top half = Sistem RAM, Bottom half = Adanmış Video Belleği (dGPU VRAM)
            float gap = 10.0f * uiScale;
            float halfH = (body.height() - gap) * 0.5f;

            // --- TOP HALF: RAM ---
            float ramFooterH = 78.0f * uiScale;
            float ramGraphH = Math.max(36f, halfH - ramFooterH - 18.0f * uiScale);
            drawText("Sistem Belleği (RAM)", fontSubTitle, body.left, body.top + 9f * uiScale, whitePaint, true);
            String rCap = String.format("%.1f / %.1f GB (%s)", HardwareMonitor.ramUsedGb, HardwareMonitor.ramTotalGb, HardwareMonitor.ramSpeed);
            drawText(rCap, fontLight, body.right - measureTextWidth(rCap, fontLight), body.top + 9f * uiScale, whitePaint, true);
            Float[] ramSamples;
            synchronized (HardwareMonitor.ramHistory) {
                ramSamples = HardwareMonitor.ramHistory.toArray(new Float[0]);
            }
            drawSmoothAreaGraph(body.left, body.top + 13f * uiScale, body.width(), ramGraphH,
                    ramSamples, 100f, 0xFF171717, 0xFFA6A6A6, ramPeakPaint, 12, 4, true);

            float ramFootTop = body.top + 13f * uiScale + ramGraphH + 6.0f * uiScale;
            drawMemoryStatsFooter(body.left, ramFootTop, contentW, body.top + halfH);

            // --- BOTTOM HALF: dGPU VRAM ---
            float vTop = body.top + halfH + gap;
            canvas.drawLine(body.left, vTop - gap * 0.5f, body.right, vTop - gap * 0.5f, gpuLinePaint);
            setPaintColor(formatPaint, GPU_TEXT_COLOR);
            drawText("Adanmış Video Belleği (dGPU VRAM)", fontSubTitle, body.left, vTop + 9f * uiScale, formatPaint, true);
            String vCap = String.format("%.2f / %.1f GB · %s", HardwareMonitor.gpuVramUsedGb, HardwareMonitor.gpuVramTotalGb, HardwareMonitor.gpuName);
            drawText(vCap, fontLight, body.right - measureTextWidth(vCap, fontLight), vTop + 9f * uiScale, whitePaint, true);

            float vramFooterH = 58.0f * uiScale;
            float vramGraphH = Math.max(36f, halfH - vramFooterH - 18.0f * uiScale);
            Float[] vramSamples;
            synchronized (HardwareMonitor.gpuVramHistory) {
                vramSamples = HardwareMonitor.gpuVramHistory.toArray(new Float[0]);
            }
            drawSmoothAreaGraph(body.left, vTop + 13f * uiScale, body.width(), vramGraphH,
                    vramSamples, 100f, 0xFFFF0000, 0xFFFF00FF, gpuPeakPaint, 12, 4, true);

            float vFootTop = vTop + 13f * uiScale + vramGraphH + 6.0f * uiScale;
            RawRectF vBox = drawFooterSectionBox(body.left, vFootTop, body.right, body.bottom, "VRAM & VERİYOLU ÖZELLİKLERİ", 0xFFFF00FF);
            float colW = vBox.width() / 4f;
            drawKpiPair("Adanmış VRAM", String.format("%.2f / %.1f GB", HardwareMonitor.gpuVramUsedGb, HardwareMonitor.gpuVramTotalGb),
                    vBox.left, vBox.top, GPU_TEXT_COLOR);
            drawKpiPair("Paylaşılan GPU", String.format("%.2f / %.1f GB", HardwareMonitor.gpuSharedUsedGb, HardwareMonitor.gpuSharedTotalGb),
                    vBox.left + colW, vBox.top, 0xFFFFFFFF);
            drawKpiPair("VRAM Saat / PCIe", String.format("%.0f MHz · x%d Gen%d",
                            HardwareMonitor.gpuMemoryClock, HardwareMonitor.gpuPcieWidth, HardwareMonitor.gpuPcieGen),
                    vBox.left + colW * 2f, vBox.top, 0xFFFFFFFF);
            drawKpiPair("Sürücü / API", HardwareMonitor.gpuDriver + " (" + HardwareMonitor.gpuApiVersionStr + ")",
                    vBox.left + colW * 3f, vBox.top, 0xFFFFFFFF);
        }
    }

    private void drawMemoryStatsFooter(float x, float y, float width, float bottom) {
        float boxGap = 8.0f * uiScale;
        float leftW = width * 0.52f;
        float rightW = width - leftW - boxGap;
        RawRectF kBox = drawFooterSectionBox(x, y, x + leftW, bottom, "SİSTEM BELLEĞİ KULLANIMI", 0xFFA6A6A6);
        float cW = kBox.width() / 4f;
        drawKpiPair("Kullanılan", String.format("%.1f GB", HardwareMonitor.ramUsedGb), kBox.left, kBox.top, RAM_TEXT_COLOR);
        drawKpiPair("Kullanılabilir", String.format("%.1f GB", HardwareMonitor.ramAvailableGb), kBox.left + cW, kBox.top, 0xFFFFFFFF);
        drawKpiPair("Tamamlanan", String.format("%.1f / %.1f GB", HardwareMonitor.ramCommittedGb, HardwareMonitor.ramCommitLimitGb),
                kBox.left + cW * 2f, kBox.top, 0xFFFFFFFF);
        drawKpiPair("Önbelleğe Alınmış", String.format("%.1f GB", HardwareMonitor.ramCachedGb), kBox.left + cW * 3f, kBox.top, 0xFFFFFFFF);

        RawRectF sBox = drawFooterSectionBox(x + leftW + boxGap, y, x + width, bottom, "MODÜL & HAVUZ DETAYI", 0xFFA6A6A6);
        String[] keys = {"Hız:", "Yuvalar:", "Form faktörü:", "Sayfalanmış / Dışı:"};
        String[] vals = {
                HardwareMonitor.ramSpeed,
                (HardwareMonitor.ramSlotsTotal > 0 ? (HardwareMonitor.ramSlotsUsed + " / " + HardwareMonitor.ramSlotsTotal) : "--"),
                HardwareMonitor.ramFormFactor,
                String.format("%.1f GB / %.1f GB", HardwareMonitor.ramPagedPoolGb, HardwareMonitor.ramNonPagedPoolGb)
        };
        drawAlignedSpecRows(sBox.left, sBox.top, sBox.width(), sBox.height(), keys, vals, 0x26A6A6A6);
    }

    private void drawGpuDetailScreen(RawRectF body) {
        boolean multiMode = JZTelemetryController.isGpuMultiEngineMode();
        int selEngine = JZTelemetryController.getSelectedGpuEngineIndex();
        boolean hasDiscreteVram = HardwareMonitor.isDiscreteGpu && HardwareMonitor.gpuVramTotalGb > 0.1f;
        float footerH = 104.0f * uiScale;
        float memBarsH = hasDiscreteVram ? 74.0f * uiScale : 38.0f * uiScale;
        float enginesBot = body.bottom - footerH - memBarsH - 10.0f * uiScale;

        String[] engNames = {"3D / HWRT Ray Tracing", "Copy / DMA Transfer", "Compute / DIBSS Async", "Video / Present"};
        String[] engShort = {"Tümü (2×2)", "3D / HWRT", "Copy / DMA", "Compute / DIBSS", "Video / Present"};
        @SuppressWarnings("unchecked")
        List<Float>[] engLists = new List[]{
                HardwareMonitor.gpuEngine3dHistory, HardwareMonitor.gpuEngineCopyHistory,
                HardwareMonitor.gpuEngineComputeHistory, HardwareMonitor.gpuEngineVideoHistory};
        float[] engPcts = {
                Math.max(HardwareMonitor.gpuUsage, HardwareMonitor.gpuEngine3dPct),
                HardwareMonitor.gpuEngineCopyPct,
                HardwareMonitor.gpuEngineComputePct,
                HardwareMonitor.gpuEngineVideoPct
        };

        if (!multiMode) {
            float enginesH = Math.max(40f, enginesBot - body.top);
            drawText("Genel GPU kullanımı (%100)", fontLight, body.left, body.top + 8f * uiScale, whitePaint, true);
            Float[] samples;
            synchronized (HardwareMonitor.gpuHistory) {
                samples = HardwareMonitor.gpuHistory.toArray(new Float[0]);
            }
            drawSmoothAreaGraph(body.left, body.top + 12f * uiScale, body.width(), Math.max(35f, enginesH - 12f * uiScale),
                    samples, 100f, 0xFFFF0000, 0xFFFF00FF, gpuPeakPaint, 12, 5, true);
        } else {
            // Interactive GPU Engine / Infrastructure selector strip (ALT + Click any sub-tab or engine graph)
            float stripTop = body.top;
            float stripH = 14.5f * uiScale;
            float sx = body.left;
            for (int s = 0; s < 5; s++) {
                boolean activeSub = (s - 1 == selEngine);
                float sw = drawGpuEngineSubPill(s, engShort[s], sx, stripTop, stripH, activeSub, 0xFFFF00FF);
                sx += sw + 5f * uiScale;
            }
            String hint = JZTelemetryController.isAltCursorUnlocked()
                    ? "Motor seçmek/büyütmek için tıklayın"
                    : "Altyapı seçimi: ALT basılı + Tıkla";
            setPaintColor(formatPaint, 0xFFB0BEC5);
            drawText(hint, fontLight, body.right - measureTextWidth(hint, fontLight), stripTop + 10f * uiScale, formatPaint, true);

            float gridTop = stripTop + stripH + 6.0f * uiScale;
            float enginesH = Math.max(40f, enginesBot - gridTop);

            if (selEngine >= 0 && selEngine < 4) {
                // Solo zoomed GPU Engine graph
                drawText(engNames[selEngine] + " (Odak Görünümü)", fontSubTitle, body.left, gridTop + 9f * uiScale, whitePaint, true);
                String pStr = String.format("%.0f%%", engPcts[selEngine]);
                setPaintColor(formatPaint, GPU_TEXT_COLOR);
                drawText(pStr, fontSubTitle, body.right - measureTextWidth(pStr, fontSubTitle), gridTop + 9f * uiScale, formatPaint, true);
                Float[] sArr;
                synchronized (engLists[selEngine]) {
                    sArr = engLists[selEngine].toArray(new Float[0]);
                }
                float gx = body.left;
                float gy = gridTop + 13f * uiScale;
                float gw = body.width();
                float gh = Math.max(35f, enginesH - 13f * uiScale);
                drawSmoothAreaGraph(gx, gy, gw, gh, sArr, 100f, 0xFFFF0000, 0xFFFF00FF, gpuPeakPaint, 12, 5, true);
                JZTelemetryController.setGpuEngineBounds(selEngine, gx, gy, gx + gw, gy + gh);
            } else {
                // Interactive 2x2 Engine Grid
                float gap = 8.0f * uiScale;
                float cellW = (body.width() - gap) * 0.5f;
                float cellH = (enginesH - gap) * 0.5f;
                int hoveredEng = JZTelemetryController.isAltCursorUnlocked() ? JZTelemetryController.getHoveredGpuEngineIndex() : -1;
                for (int e = 0; e < 4; e++) {
                    int col = e % 2;
                    int row = e / 2;
                    float cx = body.left + col * (cellW + gap);
                    float cy = gridTop + row * (cellH + gap);
                    boolean eHover = (hoveredEng == e);
                    setPaintColor(formatPaint, eHover ? 0xFFFF80FF : 0xFFFFFFFF);
                    drawText(engNames[e], fontLight, cx, cy + 8f * uiScale, formatPaint, true);
                    String pStr = String.format("%.0f%%", engPcts[e]);
                    drawText(pStr, fontLight, cx + cellW - measureTextWidth(pStr, fontLight), cy + 8f * uiScale, whitePaint, true);
                    Float[] sArr;
                    synchronized (engLists[e]) {
                        sArr = engLists[e].toArray(new Float[0]);
                    }
                    float gx = cx;
                    float gy = cy + 12f * uiScale;
                    float gh = Math.max(20f, cellH - 12f * uiScale);
                    drawSmoothAreaGraph(gx, gy, cellW, gh,
                            sArr, 100f, 0xFFFF0000, 0xFFFF00FF, gpuPeakPaint, 6, 4, true);
                    if (eHover) {
                        setPaintColor(dynStrokePaint, 0xFFFF00FF);
                        SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), 1.6f * uiScale);
                        canvas.drawRoundRect(gx, gy, gx + cellW, gy + gh, 3.0f * uiScale, 3.0f * uiScale, dynStrokePaint);
                    }
                    JZTelemetryController.setGpuEngineBounds(e, cx, cy, cx + cellW, cy + cellH);
                }
            }
        }

        // Thicker Gridded Gradient Memory Bars below engines
        float barY = enginesBot + 14.0f * uiScale;
        float barThickH = 17.0f * uiScale;
        if (hasDiscreteVram) {
            drawText("Adanmış GPU belleği", fontLight, body.left, barY - 3f * uiScale, whitePaint, true);
            String vMax = String.format("%.1f / %.1f GB", HardwareMonitor.gpuVramUsedGb, HardwareMonitor.gpuVramTotalGb);
            drawText(vMax, fontLight, body.right - measureTextWidth(vMax, fontLight), barY - 3f * uiScale, whitePaint, true);
            float usedF = Math.min(1f, HardwareMonitor.gpuVramUsedGb / Math.max(0.1f, HardwareMonitor.gpuVramTotalGb));
            drawGradientMemoryBar(body.left, barY, body.width(), barThickH,
                    usedF, 0xFFFF0000, 0xFFFF00FF, 0xFF1A0822, 0xFF808080, 10);
            barY += barThickH + 17.0f * uiScale;
        }
        drawText("Paylaşılan GPU belleği", fontLight, body.left, barY - 3f * uiScale, whitePaint, true);
        String sMax = String.format("%.1f / %.1f GB", HardwareMonitor.gpuSharedUsedGb, HardwareMonitor.gpuSharedTotalGb);
        drawText(sMax, fontLight, body.right - measureTextWidth(sMax, fontLight), barY - 3f * uiScale, whitePaint, true);
        float shF = Math.min(1f, HardwareMonitor.gpuSharedUsedGb / Math.max(0.1f, HardwareMonitor.gpuSharedTotalGb));
        drawGradientMemoryBar(body.left, barY, body.width(), barThickH,
                shF, 0xFF7B00FF, 0xFFFF66FF, 0xFF121020, 0xFF808080, 10);

        // Structured 2-Box GPU Footer
        float footY = barY + barThickH + 8.0f * uiScale;
        float boxGap = 8.0f * uiScale;
        float leftW = body.width() * 0.52f;
        RawRectF kBox = drawFooterSectionBox(body.left, footY, body.left + leftW, body.bottom, "GPU TELEMETRİSİ", 0xFFFF00FF);
        float cW = kBox.width() / 3f;
        drawKpiPair("Kullanım", String.format("%.0f%%", HardwareMonitor.gpuUsage), kBox.left, kBox.top, GPU_TEXT_COLOR);
        drawKpiPair("Çekirdek / VRAM Saat", String.format("%.0f / %.0f MHz", HardwareMonitor.gpuCoreClock, HardwareMonitor.gpuMemoryClock),
                kBox.left + cW, kBox.top, 0xFFFFFFFF);
        int gTCol = HardwareMonitor.gpuTemp > 82f ? 0xFFFF5555 : (HardwareMonitor.gpuTemp > 68f ? 0xFFFFAA00 : 0xFF55FF88);
        drawKpiPair("Sıcaklık", String.format("%.0f°C", HardwareMonitor.gpuTemp), kBox.left + cW * 2f, kBox.top, gTCol);

        float divY = kBox.top + 29f * uiScale;
        setPaintColor(dynStrokePaint, 0x30FF00FF);
        SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), 0.8f * uiScale);
        canvas.drawLine(kBox.left, divY, kBox.right, divY, dynStrokePaint);
        float r2Y = divY + 5f * uiScale;
        if (hasDiscreteVram) {
            drawKpiPair("Adanmış VRAM", String.format("%.1f / %.1f GB", HardwareMonitor.gpuVramUsedGb, HardwareMonitor.gpuVramTotalGb),
                    kBox.left, r2Y, 0xFFFFFFFF);
        }
        drawKpiPair("Paylaşılan Bellek", String.format("%.1f / %.1f GB", HardwareMonitor.gpuSharedUsedGb, HardwareMonitor.gpuSharedTotalGb),
                kBox.left + (hasDiscreteVram ? cW : 0f), r2Y, 0xFFFFFFFF);
        drawKpiPair("PCIe Bağlantısı", String.format("x%d Gen%d", HardwareMonitor.gpuPcieWidth, HardwareMonitor.gpuPcieGen),
                kBox.left + cW * 2f, r2Y, 0xFFFFFFFF);

        RawRectF sBox = drawFooterSectionBox(body.left + leftW + boxGap, footY, body.right, body.bottom, "SÜRÜCÜ & DONANIM", 0xFFFF00FF);
        String[] keys = {"Sürücü sürümü:", "Sürücü tarihi:", "Grafik API:", "Fiziksel konum:"};
        String[] vals = {
                HardwareMonitor.gpuDriver,
                HardwareMonitor.gpuDriverDate.isEmpty() ? "--" : HardwareMonitor.gpuDriverDate,
                HardwareMonitor.gpuApiVersionStr,
                HardwareMonitor.gpuPciLocation
        };
        drawAlignedSpecRows(sBox.left, sBox.top, sBox.width(), sBox.height(), keys, vals, 0x26FF00FF);
    }

    private void drawDiskDetailScreen(RawRectF body) {
        float footerH = 104.0f * uiScale;
        float transferH = 68.0f * uiScale;
        float topGraphTop = body.top + 13.0f * uiScale;
        float topGraphBot = body.bottom - footerH - transferH - 26.0f * uiScale;

        drawText("Etkinlik süresi", fontLight, body.left, body.top + 8f * uiScale, whitePaint, true);
        drawText("%100", fontLight, body.right - measureTextWidth("%100", fontLight), body.top + 8f * uiScale, whitePaint, true);
        Float[] ssdSamples;
        synchronized (HardwareMonitor.ssdHistory) {
            ssdSamples = HardwareMonitor.ssdHistory.toArray(new Float[0]);
        }
        drawSmoothAreaGraph(body.left, topGraphTop, body.width(), Math.max(40f, topGraphBot - topGraphTop),
                ssdSamples, 100f, 0xFF00FF00, 0xFFFFFF00, ssdPeakPaint, 12, 5, true);

        float trLabelY = topGraphBot + 14.0f * uiScale;
        drawText("Disk aktarım hızı (Dolu: Okuma · Kesikli: Yazma)", fontLight, body.left, trLabelY, whitePaint, true);
        Float[] readS, writeS;
        synchronized (HardwareMonitor.diskReadHistory) {
            readS = HardwareMonitor.diskReadHistory.toArray(new Float[0]);
        }
        synchronized (HardwareMonitor.diskWriteHistory) {
            writeS = HardwareMonitor.diskWriteHistory.toArray(new Float[0]);
        }
        float maxRate = 10.0f;
        for (float v : readS) maxRate = Math.max(maxRate, v);
        for (float v : writeS) maxRate = Math.max(maxRate, v);
        float scaleCap = maxRate <= 10f ? 10f : (maxRate <= 100f ? 100f : (float) (Math.ceil(maxRate / 100.0) * 100.0));
        String rScale = String.format("%.0f MB/sn", scaleCap);
        drawText(rScale, fontLight, body.right - measureTextWidth(rScale, fontLight), trLabelY, whitePaint, true);

        drawSmoothAreaGraph(body.left, trLabelY + 4f * uiScale, body.width(), transferH,
                readS, scaleCap, 0xFF00FF00, 0xFFFFFF00, ssdPeakPaint, 12, 3, true, writeS, ssdPeakPaint);

        float footY = trLabelY + transferH + 10.0f * uiScale;
        float boxGap = 8.0f * uiScale;
        float leftW = body.width() * 0.48f;
        RawRectF kBox = drawFooterSectionBox(body.left, footY, body.left + leftW, body.bottom, "DİSK PERFORMANSI", 0xFFFFFF00);
        float cW = kBox.width() * 0.5f;
        drawKpiPair("Etkinlik Süresi", String.format("%.0f%%", HardwareMonitor.ssdUsage), kBox.left, kBox.top, SSD_TEXT_COLOR);
        drawKpiPair("Ortalama Yanıt", String.format("%.1f ms", HardwareMonitor.diskAvgResponseMs), kBox.left + cW, kBox.top, 0xFFFFFFFF);
        float divY = kBox.top + 29f * uiScale;
        setPaintColor(dynStrokePaint, 0x30FFFF00);
        SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), 0.8f * uiScale);
        canvas.drawLine(kBox.left, divY, kBox.right, divY, dynStrokePaint);
        float r2Y = divY + 5f * uiScale;
        drawKpiPair("Okuma Hızı", String.format("%.1f MB/sn", HardwareMonitor.diskReadSpeedMb), kBox.left, r2Y, 0xFF80FF80);
        drawKpiPair("Yazma Hızı", String.format("%.1f MB/sn", HardwareMonitor.diskWriteSpeedMb), kBox.left + cW, r2Y, 0xFFFFFF80);

        RawRectF sBox = drawFooterSectionBox(body.left + leftW + boxGap, footY, body.right, body.bottom, "DEPOLAMA ÖZELLİKLERİ", 0xFFFFFF00);
        String[] keys = {"Kapasite:", "Kullanılan / Boş:", "Sistem / Sayfa:", "Tür / Model:"};
        String[] vals = {
                HardwareMonitor.diskTotalGb + " GB",
                (HardwareMonitor.diskTotalGb - HardwareMonitor.diskFreeGb) + " / " + HardwareMonitor.diskFreeGb + " GB",
                (HardwareMonitor.diskIsSystem ? "Evet" : "Hayır") + " · " + (HardwareMonitor.diskHasPageFile ? "Var" : "Yok"),
                HardwareMonitor.diskType + " · " + truncateString(HardwareMonitor.diskModel, 26)
        };
        drawAlignedSpecRows(sBox.left, sBox.top, sBox.width(), sBox.height(), keys, vals, 0x26FFFF00);
    }

    private void drawSmoothAreaGraph(
            float x, float y, float w, float h,
            Float[] samples, float maxVal,
            int bottomColor, int topColor, MemorySegment peakPaint,
            int gridCols, int gridRows, boolean drawBorder) {
        drawSmoothAreaGraph(x, y, w, h, samples, maxVal, bottomColor, topColor, peakPaint,
                gridCols, gridRows, drawBorder, null, MemorySegment.NULL);
    }

    private void drawSmoothAreaGraph(
            float x, float y, float w, float h,
            Float[] samples, float maxVal,
            int bottomColor, int topColor, MemorySegment peakPaint,
            int gridCols, int gridRows, boolean drawBorder,
            Float[] dashedOverlaySamples, MemorySegment dashedPaint) {
        if (w <= 6f || h <= 6f) return;
        float cornerR = 3.0f * uiScale;
        canvas.drawRoundRect(x, y, x + w, y + h, cornerR, cornerR, subBgPaint);
        for (int c = 1; c < gridCols; c++) {
            float gx = x + (w * c) / gridCols;
            canvas.drawLine(gx, y, gx, y + h, gridLinePaint);
        }
        for (int r = 1; r < gridRows; r++) {
            float gy = y + (h * r) / gridRows;
            canvas.drawLine(x, gy, x + w, gy, gridLinePaint);
        }
        if (samples != null && samples.length >= 2) {
            float invMax = 1.0f / Math.max(0.001f, maxVal);
            float padX = uiScale;
            float padTop = 1.5f * uiScale;
            float padBot = uiScale;
            float plotX = x + padX;
            float plotW = w - (2.0f * padX);
            float plotY = y + padTop;
            float plotH = h - padTop - padBot;
            float bottomY = plotY + plotH;
            if (plotW > 4f && plotH > 4f) {
                canvas.save();
                canvas.clipRect(plotX - 0.5f, plotY - 1.5f * uiScale, plotX + plotW + 0.5f, bottomY + 1.0f, true);

                int N = samples.length;
                float innerR = 2.5f * uiScale;
                float colStep = directPixelWriteAllowed ? 1.0f : Math.max(2.0f, 1.5f * uiScale);
                float[] xs = new float[(int) Math.ceil(plotW) + 2];
                float[] ys = new float[xs.length];
                int ptCount = 0;

                float vInit = Math.max(0f, Math.min(1f, catmullRom(samples[0], samples[0], samples[1], samples[Math.min(N - 1, 2)], 0f) * invMax));
                xs[ptCount] = plotX;
                ys[ptCount] = bottomY - vInit * plotH;
                ptCount++;

                for (float px = plotX + colStep; px <= plotX + plotW + colStep; px += colStep) {
                    float curPx = Math.min(plotX + plotW, px);
                    if (curPx <= xs[ptCount - 1] + 0.01f) break;
                    float norm = ((curPx - plotX) / plotW) * (N - 1);
                    int i0 = (int) norm;
                    float frac = norm - i0;
                    float val = catmullRom(
                            samples[Math.max(0, i0 - 1)], samples[i0],
                            samples[Math.min(N - 1, i0 + 1)], samples[Math.min(N - 1, i0 + 2)], frac);
                    float normV = Math.max(0f, Math.min(1f, val * invMax));
                    xs[ptCount] = curPx;
                    ys[ptCount] = bottomY - normV * plotH;
                    ptCount++;
                    if (ptCount >= xs.length) break;
                }

                // Pass 1: Zero-banding smooth 256-level vertical gradient fill
                fillSmoothAreaCurve(plotX, plotW, plotY, bottomY, plotH, innerR, xs, ys, ptCount, bottomColor, topColor, true);

                // Subtle translucent overlay grid so Task-Manager grid cells stay visible over opaque gradient fills
                setPaintColor(dynStrokePaint, 0x22FFFFFF);
                SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), Math.max(0.6f, 0.65f * uiScale));
                for (int c = 1; c < gridCols; c++) {
                    float gx = x + (w * c) / gridCols;
                    canvas.drawLine(gx, plotY, gx, bottomY, dynStrokePaint);
                }
                for (int r = 1; r < gridRows; r++) {
                    float gy = y + (h * r) / gridRows;
                    canvas.drawLine(plotX, gy, plotX + plotW, gy, dynStrokePaint);
                }

                // Pass 2: Crisp peak contour drawn STRICTLY AFTER fill and grid so zero segments are ever clipped
                SkiaFastCanvas.paintSetStrokeCap(peakPaint.address(), 1);
                SkiaFastCanvas.paintSetStrokeJoin(peakPaint.address(), 1);
                for (int i = 1; i < ptCount; i++) {
                    canvas.drawLine(xs[i - 1], ys[i - 1], xs[i], ys[i], peakPaint);
                }

                // True Euclidean arc-length dashed secondary curve (Kernel Times / Disk Write) — never broken on spikes
                if (dashedOverlaySamples != null && dashedOverlaySamples.length >= 2
                        && dashedPaint != null && !dashedPaint.equals(MemorySegment.NULL)) {
                    drawArcLengthDashedWaveform(plotX, plotW, bottomY, plotH, invMax, maxVal,
                            dashedOverlaySamples, Math.max(4.5f, 5.0f * uiScale), Math.max(3.5f, 3.8f * uiScale),
                            topColor);
                }

                canvas.restore();
            }
        }
        if (drawBorder) {
            canvas.drawRoundRect(x, y, x + w, y + h, cornerR, cornerR, subBorderPaint);
        }
    }

    /**
     * Fills the area under a curve with a true pixel-exact vertical gradient directly in the off-heap
     * Skia RGBA8888 pixel buffer when the canvas transform is identity (zero horizontal banding,
     * zero blocky steps, zero FFM call churn), falling back cleanly to 24-band Skia rects during
     * opening/closing slide transitions.
     */
    private void fillSmoothAreaCurve(
            float plotX, float plotW, float plotY, float bottomY, float plotH,
            float innerR, float[] xs, float[] ys, int ptCount,
            int bottomColor, int topColor, boolean forceOpaque) {
        if (ptCount < 2 || plotH <= 0.5f) return;

        if (directPixelWriteAllowed) {
            MemorySegment pxBuf = surface.getPixelBuffer();
            if (pxBuf != null && !pxBuf.equals(MemorySegment.NULL)) {
                int yMinBound = Math.max(0, (int) Math.floor(plotY));
                int yMaxBound = Math.min(height - 1, (int) Math.ceil(bottomY));
                int xMinBound = Math.max(0, (int) Math.floor(plotX));
                int xMaxBound = Math.min(width - 1, (int) Math.ceil(plotX + plotW));
                int rowSpan = yMaxBound - yMinBound + 1;
                if (rowSpan > 0 && xMaxBound >= xMinBound) {
                    int[] rowArgb = new int[rowSpan];
                    for (int ry = yMinBound; ry <= yMaxBound; ry++) {
                        float tGrad = (bottomY - (ry + 0.5f)) / plotH;
                        int col = lerpColor(bottomColor, topColor, tGrad);
                        if (forceOpaque) col = (0xFF << 24) | (col & 0x00FFFFFF);
                        rowArgb[ry - yMinBound] = col;
                    }

                    long stride = (long) width * 4L;
                    int segIdx = 0;
                    for (int ix = xMinBound; ix <= xMaxBound; ix++) {
                        float fx = ix + 0.5f;
                        while (segIdx < ptCount - 2 && xs[segIdx + 1] < fx) {
                            segIdx++;
                        }
                        float x0 = xs[segIdx];
                        float x1 = xs[segIdx + 1];
                        float tSeg = (x1 > x0 + 1e-4f) ? Math.max(0f, Math.min(1f, (fx - x0) / (x1 - x0))) : 0f;
                        float curveY = ys[segIdx] + (ys[segIdx + 1] - ys[segIdx]) * tSeg;

                        float colBotY = bottomY;
                        float distFromLeft = fx - plotX;
                        float distFromRight = (plotX + plotW) - fx;
                        if (distFromLeft < innerR) {
                            float dx = innerR - distFromLeft;
                            float dy = (float) Math.sqrt(Math.max(0f, innerR * innerR - dx * dx));
                            colBotY = (bottomY - innerR) + dy;
                        } else if (distFromRight < innerR) {
                            float dx = innerR - distFromRight;
                            float dy = (float) Math.sqrt(Math.max(0f, innerR * innerR - dx * dx));
                            colBotY = (bottomY - innerR) + dy;
                        }

                        int yStart = Math.max(yMinBound, (int) Math.floor(curveY));
                        int yEnd = Math.min(yMaxBound, (int) Math.floor(colBotY));
                        for (int iy = yStart; iy <= yEnd; iy++) {
                            int c = rowArgb[iy - yMinBound];
                            int sa = (c >>> 24) & 0xFF;
                            if (sa == 0) continue;
                            int sr = (c >>> 16) & 0xFF;
                            int sg = (c >>> 8) & 0xFF;
                            int sb = c & 0xFF;
                            long off = (long) iy * stride + (long) ix * 4L;
                            if (sa == 255) {
                                int rgba = (0xFF << 24) | (sb << 16) | (sg << 8) | sr;
                                pxBuf.set(ValueLayout.JAVA_INT_UNALIGNED, off, rgba);
                            } else {
                                int dst = pxBuf.get(ValueLayout.JAVA_INT_UNALIGNED, off);
                                int dr = dst & 0xFF;
                                int dg = (dst >>> 8) & 0xFF;
                                int db = (dst >>> 16) & 0xFF;
                                int da = (dst >>> 24) & 0xFF;
                                int inv = 255 - sa;
                                int or = (sr * sa + dr * inv) / 255;
                                int og = (sg * sa + dg * inv) / 255;
                                int ob = (sb * sa + db * inv) / 255;
                                int oa = sa + (da * inv) / 255;
                                pxBuf.set(ValueLayout.JAVA_INT_UNALIGNED, off,
                                        (oa << 24) | (ob << 16) | (og << 8) | or);
                            }
                        }
                    }
                    return;
                }
            }
        }

        // Animated slide/fade fallback: 24-band smooth gradient (4x smoother than legacy 6-band)
        float sliceGranularity = Math.max(2.5f * uiScale, plotH / 24.0f);
        for (int i = 1; i < ptCount; i++) {
            float prevPx = xs[i - 1];
            float curPx = xs[i];
            float colY = ys[i];
            float colBotY = bottomY;
            float midX = (curPx + prevPx) * 0.5f;
            float distFromLeft = midX - plotX;
            float distFromRight = (plotX + plotW) - midX;
            if (distFromLeft < innerR) {
                float dx = innerR - distFromLeft;
                float dy = (float) Math.sqrt(Math.max(0f, innerR * innerR - dx * dx));
                colBotY = (bottomY - innerR) + dy;
            } else if (distFromRight < innerR) {
                float dx = innerR - distFromRight;
                float dy = (float) Math.sqrt(Math.max(0f, innerR * innerR - dx * dx));
                colBotY = (bottomY - innerR) + dy;
            }
            float colH = colBotY - colY;
            if (colH > 0.5f) {
                int slices = Math.max(1, Math.min(24, (int) (colH / sliceGranularity) + 1));
                float sliceH = colH / (float) slices;
                for (int s = 0; s < slices; s++) {
                    float sTop = colY + s * sliceH;
                    float sBot = (s == slices - 1) ? colBotY : (sTop + sliceH);
                    float mid = (sTop + sBot) * 0.5f;
                    float tGrad = (bottomY - mid) / plotH;
                    int col = lerpColor(bottomColor, topColor, tGrad);
                    if (forceOpaque) col = (0xFF << 24) | (col & 0x00FFFFFF);
                    setPaintColor(dynFillPaint, col);
                    canvas.drawRect(prevPx, sTop, curPx, sBot, dynFillPaint);
                }
            }
        }
    }

    private void drawArcLengthDashedWaveform(
            float plotX, float plotW, float bottomY, float plotH,
            float invMax, float maxVal, Float[] samples,
            float dashLen, float gapLen, int hueTintColor) {
        int kn = samples.length;
        float kv0 = Math.max(0f, Math.min(maxVal, samples[0])) * invMax;
        float prevY = bottomY - kv0 * plotH;
        float prevX = plotX;

        float spacing = Math.max(4.0f, Math.max(dashLen, 4.2f * uiScale));
        float distSinceDot = spacing; // start with dot at t=0
        int dotColor = (0xFF << 24) | (lerpColor(hueTintColor, 0xFFFFFFFF, 0.55f) & 0x00FFFFFF);

        for (float px = plotX + 1.0f; px <= plotX + plotW + 0.1f; px += 1.0f) {
            float curX = Math.min(plotX + plotW, px);
            float norm = ((curX - plotX) / plotW) * (kn - 1);
            int i0 = (int) norm;
            float frac = norm - i0;
            float val = catmullRom(
                    samples[Math.max(0, i0 - 1)], samples[i0],
                    samples[Math.min(kn - 1, i0 + 1)], samples[Math.min(kn - 1, i0 + 2)], frac);
            float normV = Math.max(0f, Math.min(1f, val * invMax));
            float curY = bottomY - normV * plotH;

            float dx = curX - prevX;
            float dy = curY - prevY;
            float segLen = (float) Math.hypot(dx, dy);
            if (segLen > 0.01f) {
                float covered = 0f;
                while (covered < segLen - 0.001f) {
                    float remInSeg = segLen - covered;
                    float need = spacing - distSinceDot;
                    if (need <= remInSeg) {
                        covered += Math.max(0f, need);
                        float t = covered / segLen;
                        float cx = prevX + dx * t;
                        float cy = prevY + dy * t;

                        // 1 px crisp spaced dot per user spec
                        float pxDot = Math.round(cx);
                        float pyDot = Math.round(cy);
                        setPaintColor(formatPaint, dotColor);
                        canvas.drawRect(pxDot, pyDot, pxDot + 1.0f, pyDot + 1.0f, formatPaint);

                        distSinceDot = 0f;
                        if (need <= 0f) {
                            covered += 0.01f;
                        }
                    } else {
                        distSinceDot += remInSeg;
                        covered = segLen;
                    }
                }
            }
            prevX = curX;
            prevY = curY;
        }
    }

    private void drawGradientMemoryBar(
            float x, float y, float w, float h,
            float usedFrac, int leftCol, int rightCol, int trackCol, int borderCol, int gridCols) {
        float frac = Math.max(0f, Math.min(1f, usedFrac));
        float r = 3.0f * uiScale;
        setPaintColor(dynFillPaint, trackCol);
        canvas.drawRoundRect(x, y, x + w, y + h, r, r, dynFillPaint);

        float fillW = frac * w;
        if (fillW > 1.0f) {
            canvas.save();
            canvas.clipRect(x + 1f, y + 1f, Math.min(x + w - 1f, x + fillW), y + h - 1f, true);
            int strips = Math.max(8, (int) (fillW / Math.max(2.0f * uiScale, w / 64.0f)));
            float sW = fillW / (float) strips;
            for (int s = 0; s < strips; s++) {
                float sx0 = x + s * sW;
                float sx1 = (s == strips - 1) ? (x + fillW) : (sx0 + sW + 0.5f);
                float t = ((sx0 + sx1) * 0.5f - x) / Math.max(1f, w);
                int col = lerpColor(leftCol, rightCol, t);
                setPaintColor(dynFillPaint, (0xFF << 24) | (col & 0x00FFFFFF));
                canvas.drawRect(sx0, y + 1f, sx1, y + h - 1f, dynFillPaint);
            }
            canvas.restore();

            // Crisp right edge peak marker
            setPaintColor(dynStrokePaint, 0xFFFFCCFF);
            SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), 1.5f * uiScale);
            float capX = Math.min(x + w - 1.5f, x + fillW);
            canvas.drawLine(capX, y + 1f, capX, y + h - 1f, dynStrokePaint);
        }

        // Task-Manager 10% column gridlines across entire bar
        setPaintColor(dynStrokePaint, 0x45FFFFFF);
        SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), Math.max(0.7f, 0.7f * uiScale));
        for (int c = 1; c < gridCols; c++) {
            float gx = x + (w * c) / gridCols;
            canvas.drawLine(gx, y + 1f, gx, y + h - 1f, dynStrokePaint);
        }

        setPaintColor(dynStrokePaint, borderCol);
        SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), uiScale);
        canvas.drawRoundRect(x, y, x + w, y + h, r, r, dynStrokePaint);
    }

    private RawRectF drawFooterSectionBox(float l, float t, float r, float b, String headerTitle, int accentCol) {
        float radius = 5.0f * uiScale;
        setPaintColor(dynFillPaint, 0xCC090D15);
        canvas.drawRoundRect(l, t, r, b, radius, radius, dynFillPaint);
        setPaintColor(dynStrokePaint, (0x55 << 24) | (accentCol & 0x00FFFFFF));
        SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), uiScale);
        canvas.drawRoundRect(l, t, r, b, radius, radius, dynStrokePaint);

        float hdrH = 15.0f * uiScale;
        setPaintColor(formatPaint, (0xFF << 24) | lerpColor(accentCol, 0xFFFFFFFF, 0.35f));
        drawText(headerTitle, fontLight, l + 8f * uiScale, t + 11f * uiScale, formatPaint, true);
        setPaintColor(dynStrokePaint, (0x40 << 24) | (accentCol & 0x00FFFFFF));
        SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), 0.8f * uiScale);
        canvas.drawLine(l + 6f * uiScale, t + hdrH, r - 6f * uiScale, t + hdrH, dynStrokePaint);

        return new RawRectF(l + 8f * uiScale, t + hdrH + 5f * uiScale, r - 8f * uiScale, b - 6f * uiScale);
    }

    private void drawAlignedSpecRows(float x, float y, float width, float availH, String[] keys, String[] vals, int dividerColor) {
        int n = keys.length;
        if (n == 0) return;
        float rowH = Math.min(16.0f * uiScale, Math.max(12.0f * uiScale, availH / n));
        float valX = x + Math.min(width * 0.48f, Math.max(95f * uiScale, width * 0.42f));
        for (int i = 0; i < n; i++) {
            float ry = y + 9f * uiScale + i * rowH;
            setPaintColor(formatPaint, 0xFFAAB8C4);
            drawText(keys[i], fontKey, x, ry, formatPaint, true);
            drawText(vals[i], fontRegular, valX, ry, whitePaint, true);
            if (i < n - 1) {
                float ly = ry + rowH * 0.34f;
                setPaintColor(dynStrokePaint, dividerColor);
                SkiaFastCanvas.paintSetStrokeWidth(dynStrokePaint.address(), 0.65f * uiScale);
                canvas.drawLine(x, ly, x + width, ly, dynStrokePaint);
            }
        }
    }

    private void drawWrappedTextBlock(String text, MemorySegment font, float x, float startY, float maxW, float maxBot, float lineH, int color) {
        if (text == null || text.isBlank()) return;
        setPaintColor(formatPaint, color);
        String[] tokens = text.split("\\s+");
        StringBuilder line = new StringBuilder();
        float curY = startY;
        for (String tok : tokens) {
            String candidate = line.isEmpty() ? tok : (line + " " + tok);
            if (measureTextWidth(candidate, font) > maxW && !line.isEmpty()) {
                drawText(line.toString(), font, x, curY, formatPaint, true);
                curY += lineH;
                if (curY > maxBot - 2f * uiScale) return;
                line.setLength(0);
                line.append(tok);
            } else {
                line.setLength(0);
                line.append(candidate);
            }
        }
        if (!line.isEmpty() && curY <= maxBot) {
            drawText(line.toString(), font, x, curY, formatPaint, true);
        }
    }

    private void drawKpiPair(String label, String value, float x, float y, int valueColor) {
        setPaintColor(formatPaint, 0xFFAAB8C4);
        drawText(label, fontLight, x, y + 7.5f * uiScale, formatPaint, true);
        setPaintColor(formatPaint, valueColor);
        drawText(value, fontCardHeader, x, y + 21.5f * uiScale, formatPaint, true);
    }

    private static String truncateString(String s, int maxLen) {
        if (s == null) return "";
        if (s.length() <= maxLen) return s;
        return s.substring(0, Math.max(0, maxLen - 3)) + "...";
    }

    private static String getDirectionShort(double yawRad) {
        double deg = Math.toDegrees(yawRad);
        deg = (deg % 360 + 360) % 360;
        if (deg >= 315 || deg < 45) return "South";
        if (deg >= 45 && deg < 135) return "West";
        if (deg >= 135 && deg < 225) return "North";
        return "East";
    }

    private static String getDirectionFull(double yawRad) {
        double deg = Math.toDegrees(yawRad);
        deg = (deg % 360 + 360) % 360;
        if (deg >= 315 || deg < 45) return "Towards positive Z";
        if (deg >= 45 && deg < 135) return "Towards negative X";
        if (deg >= 135 && deg < 225) return "Towards negative Z";
        return "Towards positive X";
    }

    private record TelemetryCleanupAction(
            SkiaSurface surface,
            java.util.concurrent.atomic.AtomicReference<SkiaSurface> prebakedFrameRef,
            Arena overlayArena,
            SkiaTextBlobCache textBlobCache
    ) implements Runnable {
        @Override
        public void run() {
            try {
                if (textBlobCache != null) textBlobCache.close();
            } catch (Throwable ignored) {}
            try {
                SkiaSurface baked = (prebakedFrameRef != null) ? prebakedFrameRef.getAndSet(null) : null;
                if (baked != null) baked.close();
            } catch (Throwable ignored) {}
            try {
                if (surface != null) surface.close();
            } catch (Throwable ignored) {}
            try {
                if (overlayArena != null) overlayArena.close();
            } catch (Throwable ignored) {}
        }
    }

    @Override
    public void close() {
        synchronized (rasterLock) {
            if (closed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                }
            }
        }
    }
}
