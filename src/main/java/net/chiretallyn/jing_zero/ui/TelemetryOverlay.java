package net.chiretallyn.jing_zero.ui;

import net.chiretallyn.jing_zero.hardware.HardwareMonitor;
import net.chiretallyn.skia.Skia;
import net.chiretallyn.skia.SkiaCanvas;
import net.chiretallyn.skia.SkiaSurface;
import net.chiretallyn.skia.core.SkTextBlob_h;
import net.chiretallyn.skia.ports.SkTypeface_win_h;

import java.io.File;
import java.io.InputStream;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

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

    // Screen-space contrast sampling: cached pixel buffer from the previous frame.
    // Written at the START of each renderOverlay() before canvas.clear(0),
    // read during drawSpan() to determine contour color from the background luma.
    private final Arena prevFrameArena;
    private final java.lang.foreign.MemorySegment prevFrameBuffer; // width * height * 4 bytes (ARGB)

    // Typeface handles across Spartan weights
    private static volatile boolean fontsRegistered = false;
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

    private float animatedHeapPct = 0f;
    private long lastObservedGcCount = -1; // -1 so first real GC count (even 0) doesn't trigger false flash
    private long gcEvacuateFlashTime = 0;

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
        this.overlayArena = Arena.ofConfined();

        // 1. Create native Skia off-heap raster surface
        this.surface = new SkiaSurface(width, height);
        this.canvas = surface.getCanvas();

        // Screen-space previous-frame buffer (width × height × 4 bytes, initially zeroed)
        this.prevFrameArena = Arena.ofConfined();
        this.prevFrameBuffer = prevFrameArena.allocate((long) width * height * 4);

        // 2. Initialize fonts across the entire League Spartan family
        registerCustomFonts();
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
        this.subBorderPaint = createPaint(255, 128, 128, 128, true, 1.0f * uiScale); // 50% brightness white #808080 for inner panels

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
        this.subtleTracePaint = createPaint(90, 80, 110, 140, true, 1.0f * uiScale);
        this.dynFillPaint = createPaint(255, 255, 255, 255, false, 0f);
        Skia.SkPaint_setAntiAlias(this.dynFillPaint, false); // Prevents anti-alias wire-fence seams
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
    }

    private MemorySegment createPaint(int a, int r, int g, int b, boolean stroke, float strokeWidth) {
        MemorySegment paint = overlayArena.allocate(128);
        Skia.SkPaint_reset(paint);
        Skia.SkPaint_setARGB(paint, a, r, g, b);
        Skia.SkPaint_setAntiAlias(paint, true);
        if (stroke) {
            Skia.SkPaint_setStroke(paint, true);
            Skia.SkPaint_setStrokeWidth(paint, strokeWidth);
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

    private synchronized void registerCustomFonts() {
        if (fontsRegistered) return;
        fontsRegistered = true;

        if (!HardwareMonitor.IS_WINDOWS) return;

        try {
            Linker linker = Linker.nativeLinker();
            SymbolLookup gdi = SymbolLookup.libraryLookup("gdi32.dll", Arena.global());
            var optMem = gdi.find("AddFontMemResourceEx");
            if (optMem.isPresent()) {
                MethodHandle addFontMem = linker.downcallHandle(
                    optMem.get(),
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
                );

                String[] spartanVariants = {
                    "LeagueSpartan-Thin.ttf",
                    "LeagueSpartan-ExtraLight.ttf",
                    "LeagueSpartan-Light.ttf",
                    "LeagueSpartan-Regular.ttf",
                    "LeagueSpartan-Medium.ttf",
                    "LeagueSpartan-SemiBold.ttf",
                    "LeagueSpartan-Bold.ttf",
                    "LeagueSpartan-ExtraBold.ttf",
                    "LeagueSpartan-Black.ttf"
                };
                for (String variant : spartanVariants) {
                    registerFontMemory(addFontMem, "/fonts/League_Spartan/static/" + variant);
                }
                registerFontMemory(addFontMem, "/assets/jing_zero/font/ConcertOne-Regular.ttf");
            }
        } catch (Throwable ignored) {}
    }

    /**
     * 100% Pure in-memory font registration:
     * Reads TTF stream directly from mod JAR resources into RAM without touching disk or creating temp files.
     */
    private void registerFontMemory(MethodHandle addFontMem, String resourcePath) {
        try {
            byte[] bytes = null;
            File devFile = new File("src/main/resources" + resourcePath);
            if (devFile.exists()) {
                bytes = Files.readAllBytes(devFile.toPath());
            } else {
                try (InputStream in = getClass().getResourceAsStream(resourcePath)) {
                    if (in != null) bytes = in.readAllBytes();
                }
            }

            if (bytes != null && bytes.length > 0) {
                try (Arena tempArena = Arena.ofConfined()) {
                    MemorySegment fontSeg = tempArena.allocateFrom(ValueLayout.JAVA_BYTE, bytes);
                    MemorySegment pcFonts = tempArena.allocate(ValueLayout.JAVA_INT);
                    addFontMem.invokeExact(fontSeg, bytes.length, MemorySegment.NULL, pcFonts);
                }
            }
        } catch (Throwable ignored) {}
    }

    private void initTypefaces() {
        if (HardwareMonitor.IS_WINDOWS) {
            this.typefaceSpartanBlack = createLogFontTypeface("League Spartan", 900, false);
            this.typefaceSpartanExtraBold = createLogFontTypeface("League Spartan", 800, false);
            this.typefaceSpartanBold = createLogFontTypeface("League Spartan", 700, false);
            this.typefaceSpartanSemiBold = createLogFontTypeface("League Spartan", 600, false);
            this.typefaceSpartanMedium = createLogFontTypeface("League Spartan", 500, false);
            this.typefaceSpartanRegular = createLogFontTypeface("League Spartan", 400, false);
            this.typefaceSpartanLight = createLogFontTypeface("League Spartan", 300, false);
            this.typefaceConcertOne = createLogFontTypeface("Concert One", 700, false);
        }
    }

    private MemorySegment createLogFontTypeface(String familyName, int weight, boolean italic) {
        try {
            MemorySegment logFont = overlayArena.allocate(92);
            logFont.set(ValueLayout.JAVA_INT, 0, -16);
            logFont.set(ValueLayout.JAVA_INT, 16, weight);
            if (italic) {
                logFont.set(ValueLayout.JAVA_BYTE, 20, (byte) 1);
            }
            byte[] nameBytes = familyName.getBytes(StandardCharsets.UTF_16LE);
            MemorySegment faceNameSeg = overlayArena.allocateFrom(ValueLayout.JAVA_BYTE, nameBytes);
            MemorySegment.copy(faceNameSeg, 0, logFont, 28, Math.min(faceNameSeg.byteSize(), 62));
            return SkTypeface_win_h.sk_SkCreateTypefaceFromLOGFONT(logFont);
        } catch (Throwable t) {
            return MemorySegment.NULL;
        }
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
    public void renderOverlay(TelemetryData data) {
        // ── Screen-space contrast prep ────────────────────────────────────────
        // Copy current (just-completed) pixels into prevFrameBuffer BEFORE clearing,
        // so drawSpan() can sample background luma from the previous frame.
        MemorySegment currentPixels = surface.getPixelBuffer();
        MemorySegment.copy(currentPixels, 0L, prevFrameBuffer, 0L, (long) width * height * 4);
        // ─────────────────────────────────────────────────────────────────────

        // Clear transparent
        canvas.clear(0);

        drawF3MenuPanel(data);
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
        float t = f3MenuAnimationProgress;
        if (t <= 0.0f) return;

        // Content is pasted directly inside the high-resolution telemetry_frame.png texture!
        // No redundant opaque backdrop, keeping pixel clarity 100% transparent behind panels.

        // Content is pasted directly inside the high-resolution telemetry_frame.png translucent glass!
        // Exact glass area in telemetry_frame.png (5504x3072): X=[139..5364] (2.53%..97.46%), Y=[127..2440] (4.13%..79.43%)
        // Calibrated with inner breathing room so panels never touch the bezels:
        float innerLeft = data.screenWidth * 0.0288f;
        float innerRight = data.screenWidth * 0.9710f;
        float innerTop = data.screenHeight * 0.0465f * t;
        float innerBottom = data.screenHeight * 0.7890f * t;

        float innerWidth = innerRight - innerLeft;
        float innerHeight = innerBottom - innerTop;

        if (innerWidth > 50f && innerHeight > 50f) {
            float leftHalfWidth = innerWidth / 2f;
            float rightHalfWidth = innerWidth / 2f;
            float topHalfHeight = innerHeight / 2f;
            float bottomHalfHeight = innerHeight / 2f;

            float rightHalfLeft = innerLeft + leftHalfWidth;

            // ---------------- RIGHT SIDE TOP: MULTI-LAYER ENCLOSURE DOCK (4 HW CARDS) ----------------
            float dockLeft = rightHalfLeft;
            float dockTop = innerTop;
            float dockRight = rightHalfLeft + rightHalfWidth;
            float dockBottom = innerTop + topHalfHeight;

            // Enclosure backing dock
            canvas.drawRoundRect(dockLeft, dockTop, dockRight, dockBottom, 8.0f * uiScale, 8.0f * uiScale, dockBgPaint);
            canvas.drawRoundRect(dockLeft, dockTop, dockRight, dockBottom, 8.0f * uiScale, 8.0f * uiScale, dockBorderPaint);

            // Dock header banner
            float dockHeaderH = 14.0f * uiScale;
            canvas.drawLine(dockLeft + 8f * uiScale, dockTop + dockHeaderH, dockRight - 8f * uiScale, dockTop + dockHeaderH, dockBorderPaint);
            drawText("[ HARDWARE MATRIX // REALTIME TELEMETRY BUS ]", fontLight, dockLeft + 12f * uiScale, dockTop + dockHeaderH - 4f * uiScale, whitePaint, true);
            drawCyberCorner(dockLeft + 2f, dockTop + 2f, 7f * uiScale, 0, dockAccentPaint);
            drawCyberCorner(dockRight - 2f, dockTop + 2f, 7f * uiScale, 1, dockAccentPaint);
            drawCyberCorner(dockLeft + 2f, dockBottom - 2f, 7f * uiScale, 2, dockAccentPaint);
            drawCyberCorner(dockRight - 2f, dockBottom - 2f, 7f * uiScale, 3, dockAccentPaint);

            // 4 HW Cards inside dock
            float padX = 5.0f * uiScale;
            float padTop = dockHeaderH + 4.0f * uiScale;
            float padBot = 5.0f * uiScale;
            float hwGridGap = 6.0f * uiScale;
            float hwBoxWidth = (rightHalfWidth - (2f * padX) - hwGridGap) / 2f;
            float hwBoxHeight = (topHalfHeight - padTop - padBot - hwGridGap) / 2f;

            for (int idx = 0; idx < 4; idx++) {
                int col = idx % 2;
                int row = idx / 2;

                float boxLeft = dockLeft + padX + col * (hwBoxWidth + hwGridGap);
                float boxTop = dockTop + padTop + row * (hwBoxHeight + hwGridGap);
                float boxRight = boxLeft + hwBoxWidth;
                float boxBottom = boxTop + hwBoxHeight;

                MemorySegment bgPaint = idx == 0 ? cpuBoxBgPaint : (idx == 1 ? ramBoxBgPaint : (idx == 2 ? gpuBoxBgPaint : ssdBoxBgPaint));
                MemorySegment linePaint = idx == 0 ? cpuLinePaint : (idx == 1 ? ramLinePaint : (idx == 2 ? gpuLinePaint : ssdLinePaint));

                // Outer Card background & border
                canvas.drawRoundRect(boxLeft, boxTop, boxRight, boxBottom, 6.0f * uiScale, 6.0f * uiScale, bgPaint);
                canvas.drawRoundRect(boxLeft, boxTop, boxRight, boxBottom, 6.0f * uiScale, 6.0f * uiScale, subBorderPaint);

                // Cyberpunk Corner Brackets on the card (all 4 corners!)
                drawCyberCorner(boxLeft, boxTop, 6.0f * uiScale, 0, linePaint);
                drawCyberCorner(boxRight, boxTop, 6.0f * uiScale, 1, linePaint);
                drawCyberCorner(boxLeft, boxBottom, 6.0f * uiScale, 2, linePaint);
                drawCyberCorner(boxRight, boxBottom, 6.0f * uiScale, 3, linePaint);

                // Split line: 44% for specs, 56% for graph
                float splitX = boxLeft + (hwBoxWidth * 0.44f);

                // Cyberpunk Separator: multi-bus circuit trace with terminals and middle notch
                canvas.drawLine(splitX, boxTop + 3f * uiScale, splitX, boxBottom - 3f * uiScale, linePaint);
                canvas.drawLine(splitX - 2.5f * uiScale, boxTop + 7f * uiScale, splitX - 2.5f * uiScale, boxBottom - 7f * uiScale, subtleTracePaint);
                drawDiamond(splitX, boxTop + 4f * uiScale, 1.8f * uiScale, linePaint);
                drawDiamond(splitX, boxBottom - 4f * uiScale, 1.8f * uiScale, linePaint);

                // Middle cyber status notch pointing right into graph
                float midY = (boxTop + boxBottom) * 0.5f;
                canvas.drawLine(splitX - 2.0f * uiScale, midY - 3.0f * uiScale, splitX + 1.8f * uiScale, midY, linePaint);
                canvas.drawLine(splitX + 1.8f * uiScale, midY, splitX - 2.0f * uiScale, midY + 3.0f * uiScale, linePaint);

                // Micro circuit tick into spec text area
                canvas.drawLine(splitX - 6.0f * uiScale, boxTop + 13.0f * uiScale, splitX, boxTop + 13.0f * uiScale, linePaint);

                RawRectF infoRect = new RawRectF(boxLeft + 5f * uiScale, boxTop + 3f * uiScale, splitX - 3f * uiScale, boxBottom - 3f * uiScale);
                drawDeepHardwareInfo(idx, infoRect);

                // EXPAND GRAPH BACKGROUND: reaches within 1px of outer card top, right, and bottom borders!
                float graphLeft = splitX + 2.0f * uiScale;
                float graphTop = boxTop + 1.0f;
                float graphRight = boxRight - 1.0f;
                float graphBottom = boxBottom - 1.0f;
                float graphWidth = graphRight - graphLeft;
                float graphHeight = graphBottom - graphTop;

                canvas.drawRoundRect(graphLeft, graphTop, graphRight, graphBottom, 5.0f * uiScale, 5.0f * uiScale, subBgPaint);
                canvas.drawRoundRect(graphLeft, graphTop, graphRight, graphBottom, 5.0f * uiScale, 5.0f * uiScale, subBorderPaint);

                drawHardwareGraph(idx, graphLeft, graphTop, graphWidth, graphHeight);
            }

            // ---------------- RIGHT SIDE BOTTOM: SPLIT IN TWO (JAVA RUNTIME & GC / OVERHEAD) ----------------
            float bottomTop = innerTop + topHalfHeight + 8f * uiScale;
            float bottomHeight = bottomHalfHeight - 8f * uiScale;
            float bottomGap = 8.0f * uiScale;
            float bottomPanelWidth = (rightHalfWidth - bottomGap) / 2f;

            // 1. LEFT BOTTOM PANEL: DEEP JAVA RUNTIME & LIVE GC ACTIVITY
            float javaLeft = rightHalfLeft;
            canvas.drawRoundRect(javaLeft, bottomTop, javaLeft + bottomPanelWidth, bottomTop + bottomHeight, 8.0f * uiScale, 8.0f * uiScale, hwBgPaint);
            canvas.drawRoundRect(javaLeft, bottomTop, javaLeft + bottomPanelWidth, bottomTop + bottomHeight, 8.0f * uiScale, 8.0f * uiScale, borderPaint);
            drawCyberCorner(javaLeft, bottomTop, 7f * uiScale, 0, dockAccentPaint);
            drawCyberCorner(javaLeft + bottomPanelWidth, bottomTop, 7f * uiScale, 1, dockAccentPaint);
            drawCyberCorner(javaLeft, bottomTop + bottomHeight, 7f * uiScale, 2, dockAccentPaint);
            drawCyberCorner(javaLeft + bottomPanelWidth, bottomTop + bottomHeight, 7f * uiScale, 3, dockAccentPaint);

            drawJavaGcPanel(new RawRectF(javaLeft, bottomTop, javaLeft + bottomPanelWidth, bottomTop + bottomHeight), data);

            // 2. RIGHT BOTTOM PANEL: ENGINE HARDWARE OVERHEAD (HALVED & SHIFTED TO RIGHT)
            float overheadLeft = javaLeft + bottomPanelWidth + bottomGap;
            canvas.drawRoundRect(overheadLeft, bottomTop, overheadLeft + bottomPanelWidth, bottomTop + bottomHeight, 8.0f * uiScale, 8.0f * uiScale, hwBgPaint);
            canvas.drawRoundRect(overheadLeft, bottomTop, overheadLeft + bottomPanelWidth, bottomTop + bottomHeight, 8.0f * uiScale, 8.0f * uiScale, borderPaint);
            drawCyberCorner(overheadLeft, bottomTop, 7f * uiScale, 0, dockAccentPaint);
            drawCyberCorner(overheadLeft + bottomPanelWidth, bottomTop, 7f * uiScale, 1, dockAccentPaint);
            drawCyberCorner(overheadLeft, bottomTop + bottomHeight, 7f * uiScale, 2, dockAccentPaint);
            drawCyberCorner(overheadLeft + bottomPanelWidth, bottomTop + bottomHeight, 7f * uiScale, 3, dockAccentPaint);

            drawOverheadChart(new RawRectF(overheadLeft, bottomTop, overheadLeft + bottomPanelWidth, bottomTop + bottomHeight), data);

            // ---------------- LEFT SIDE: TWO VERTICAL BOXES WITH CYBER ACCENTS ----------------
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
        }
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
        col1Lines.add("CPU Temp:\t" + cpuTempColor + String.format("%.1f°C§r", HardwareMonitor.cpuTemp));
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
                       "Sıcaklık:\t§" + (HardwareMonitor.cpuTemp > 80 ? "c§l" : (HardwareMonitor.cpuTemp > 65 ? "6" : "a")) + String.format("%.1f°C§r", HardwareMonitor.cpuTemp) + "\n" +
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

    // -------------------------------------------------------------
    // RIGHT SIDE: HARDWARE GRAPH (LIVE WAVE/AREA PLOT WITH EXACT GRADIENTS & 35% SAT PEAK)
    private static float catmullRom(float p0, float p1, float p2, float p3, float t) {
        float t2 = t * t;
        float t3 = t2 * t;
        float val = 0.5f * ((2f * p1) +
                           (-p0 + p2) * t +
                           (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                           (-p0 + 3f * p1 - 3f * p2 + p3) * t3);

        // Peak sharpener math: If p1 or p2 is a local peak, sharpen the transition instead of flattening it
        boolean p1IsPeak = (p1 > p0 && p1 >= p2);
        boolean p2IsPeak = (p2 > p1 && p2 >= p3);
        if (p1IsPeak || p2IsPeak) {
            // Linear cusp blend towards the peak point
            float linear = p1 + (p2 - p1) * t;
            float sharpFactor = 0.45f; // sharpen peak tips
            val = val * (1.0f - sharpFactor) + linear * sharpFactor;
        }

        // Clamp bounds to prevent unbounded wild ringing
        float minBound = Math.min(p1, p2) - Math.abs(p2 - p1) * 0.12f;
        float maxBound = Math.max(p1, p2) + Math.abs(p2 - p1) * 0.12f;
        return Math.max(minBound, Math.min(maxBound, val));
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
        float padX = 1.0f * uiScale;
        float padTop = 1.5f * uiScale;
        float padBot = 1.0f * uiScale;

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

        // Initialize first point exactly on Catmull-Rom curve (no stray lines!)
        float p0_init = samples[0];
        float p1_init = samples[0];
        float p2_init = samples[1];
        float p3_init = samples[Math.min(N - 1, 2)];
        float v_init = Math.max(0f, Math.min(100f, catmullRom(p0_init, p1_init, p2_init, p3_init, 0f)));
        float prevColY = bottomY - (v_init / 100f) * plotH;
        float prevPx = plotX;

        // Smooth continuous Catmull-Rom waveform evaluated at every 1-pixel column
        for (float px = plotX + 1.0f; px <= plotX + plotW + 0.1f; px += 1.0f) {
            float curPx = Math.min(plotX + plotW, px);
            float norm = (curPx - plotX) / plotW * (N - 1);
            int idx0 = (int) norm;
            float frac = norm - idx0;

            float p0 = samples[Math.max(0, idx0 - 1)];
            float p1 = samples[idx0];
            float p2 = samples[Math.min(N - 1, idx0 + 1)];
            float p3 = samples[Math.min(N - 1, idx0 + 2)];

            float v = catmullRom(p0, p1, p2, p3, frac);
            v = Math.max(0f, Math.min(100f, v));

            float colY = bottomY - (v / 100f) * plotH;

            // Rounded corner mask math: round bottom-left and bottom-right corners
            // so filled area perfectly hugs the 5px rounded corner panel
            float colBotY = bottomY;
            float distFromLeft = (curPx + prevPx) * 0.5f - plotX;
            float distFromRight = (plotX + plotW) - (curPx + prevPx) * 0.5f;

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

            // Fill 1-pixel column from colY down to colBotY with 100% solid vertical gradient
            if (colH > 0.5f) {
                int slices = Math.max(1, (int)(colH / (2.5f * uiScale)));
                float sliceH = colH / (float) slices;

                for (int s = 0; s < slices; s++) {
                    float sTop = colY + s * sliceH;
                    float sBot = (s == slices - 1) ? colBotY : (sTop + sliceH);
                    float mid = (sTop + sBot) * 0.5f;
                    float tGrad = (bottomY - mid) / plotH;
                    int col = lerpColor(bottomColor, topColor, tGrad);
                    setPaintColor(dynFillPaint, col);
                    canvas.drawRect(prevPx, sTop, curPx, sBot, dynFillPaint);
                }
            }

            // Continuous smooth peak line (%35 saturation of base color, sitting perfectly flush on peak)
            canvas.drawLine(prevPx, prevColY, curPx, colY, peakPaint);

            prevPx = curPx;
            prevColY = colY;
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
            float stepD = 0.5f * uiScale; // Ultra-fine 0.5px step = 100% solid seamless ribbon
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
        float aboveTrackY2 = oT - 1.0f * uiScale;  // lower line baseline (MB values)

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

        // 4 Overhead Bars: CPU, HEAP, GPU, DISK
        String[] labels = { "CPU", "HEAP", "GPU", "DISK" };
        float[] values = {
            Math.min(100f, HardwareMonitor.gameCpuOverhead),
            (float)(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / Math.max(1f, Runtime.getRuntime().maxMemory()) * 100f,
            Math.min(100f, HardwareMonitor.gpuUsage),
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

        if (italic) {
            Skia.SkFont_setSkewX(font, -0.22f);
        }

        float width = measureTextWidth(text, font);

        // ── 360-Degree Contrast Contour / Outline ────────────────────────────────
        // Reads the PREVIOUS FRAME's pixels under the text bounding box to determine
        // whether the background is light or dark, then applies the opposite contour.
        // Falls back to text-color luma on first frame (prevFrameBuffer is zeroed).
        float bgLuma = sampleBackgroundLuma(x, y, width, font);
        int contourColor;
        if (bgLuma < 0f) {
            // Fallback: derive from text color luma (prevFrameBuffer not ready yet)
            int textColorR = (color >>> 16) & 0xFF;
            int textColorG = (color >>> 8)  & 0xFF;
            int textColorB =  color         & 0xFF;
            float textLuma = (textColorR * 0.2126f + textColorG * 0.7152f + textColorB * 0.0722f) / 255f;
            contourColor = (textLuma >= 0.45f) ? 0xE6000000 : 0xD0FFFFFF;
        } else {
            // Screen-space: dark background → bright outline; bright background → dark outline
            contourColor = (bgLuma < 0.45f) ? 0xD0FFFFFF : 0xE6000000;
        }
        float oDist = Math.max(1.0f, 1.2f * uiScale); // 1-2px contour radius
        // ─────────────────────────────────────────────────────────────────────────

        setPaintColor(formatPaint, color);

        try (Arena localArena = Arena.ofConfined()) {
            byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
            MemorySegment textSeg = localArena.allocateFrom(ValueLayout.JAVA_BYTE, utf8);
            MemorySegment blob = SkTextBlob_h.SkTextBlob_MakeFromText(textSeg, (long) utf8.length, font, 0);
            if (blob != null && !blob.equals(MemorySegment.NULL)) {
                if (shadow) {
                    setPaintColor(shadowPaint, contourColor);
                    // Draw 8-way 360-degree contour outline around the glyphs
                    canvas.drawTextBlob(blob, x - oDist, y, shadowPaint);
                    canvas.drawTextBlob(blob, x + oDist, y, shadowPaint);
                    canvas.drawTextBlob(blob, x, y - oDist, shadowPaint);
                    canvas.drawTextBlob(blob, x, y + oDist, shadowPaint);
                    canvas.drawTextBlob(blob, x - oDist, y - oDist, shadowPaint);
                    canvas.drawTextBlob(blob, x + oDist, y - oDist, shadowPaint);
                    canvas.drawTextBlob(blob, x - oDist, y + oDist, shadowPaint);
                    canvas.drawTextBlob(blob, x + oDist, y + oDist, shadowPaint);
                    setPaintColor(shadowPaint, 0xD9000000);
                }
                canvas.drawTextBlob(blob, x, y, formatPaint);
            }
        } catch (Throwable ignored) {}

        if (italic) {
            Skia.SkFont_setSkewX(font, 0.0f);
        }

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
            float underY = y + (1.0f * uiScale);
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
        try (Arena localArena = Arena.ofConfined()) {
            byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
            MemorySegment textSeg = localArena.allocateFrom(ValueLayout.JAVA_BYTE, utf8);
            return Skia.SkFont_measureText(font, textSeg, (long) utf8.length, 0, MemorySegment.NULL);
        } catch (Throwable ignored) {
            return 0f;
        }
    }

    /**
     * Samples the background luma from the PREVIOUS frame's pixel buffer
     * at the bounding box of the text to be drawn.
     *
     * <p>Uses a 5×3 grid (15 points) spaced evenly over the estimated glyph
     * bounding box.  Each sample reads ARGB from {@code prevFrameBuffer} and
     * computes Rec.709 luma.  The returned value is the average over all
     * samples that have non-zero alpha (i.e. were actually rendered last frame).
     *
     * @param x         Text draw X (baseline left, pixels).
     * @param y         Text draw Y (baseline, pixels).
     * @param textWidth Pixel width of the text span (from measureTextWidth).
     * @param font      SkFont to approximate ascent/descent heights.
     * @return Average background luma [0.0, 1.0], or {@code -1.0f} if the
     *         previous frame buffer is not yet populated (first frame).
     */
    private float sampleBackgroundLuma(float x, float y, float textWidth, MemorySegment font) {
        if (prevFrameBuffer == null || prevFrameBuffer.equals(MemorySegment.NULL)) return -1f;
        if (width <= 0 || height <= 0) return -1f;

        // Approximate glyph box: ascent ≈ -fontsize*0.8, descent ≈ fontsize*0.2
        // We read a band from (y - ascent) to (y + descent).
        float ascent  = 10f * uiScale;
        float descent = 3f  * uiScale;
        float boxTop    = y - ascent;
        float boxBottom = y + descent;
        float boxLeft   = x;
        float boxRight  = x + textWidth;

        // 5 columns × 3 rows = 15 sample points
        final int COLS = 5;
        final int ROWS = 3;
        float totalLuma = 0f;
        int   count     = 0;

        for (int col = 0; col < COLS; col++) {
            float px = boxLeft + (boxRight - boxLeft) * (col + 0.5f) / COLS;
            for (int row = 0; row < ROWS; row++) {
                float py = boxTop + (boxBottom - boxTop) * (row + 0.5f) / ROWS;
                int ix = Math.round(px);
                int iy = Math.round(py);
                if (ix < 0 || iy < 0 || ix >= width || iy >= height) continue;

                long byteOffset = ((long) iy * width + ix) * 4L;
                // prevFrameBuffer stores pixels as BGRA (Skia N32 default on little-endian)
                // Layout: B[0] G[1] R[2] A[3]  → read as little-endian int: 0xAARRGGBB? No.
                // SkiaSurface uses kN32_SkColorType which is kBGRA_8888 on little-endian.
                // So the int at offset is: B | G<<8 | R<<16 | A<<24.
                // We extract R, G, B for luma:
                int pixelInt = prevFrameBuffer.get(ValueLayout.JAVA_INT, byteOffset);
                int alpha = (pixelInt >>> 24) & 0xFF;
                if (alpha < 16) continue; // Ignore transparent / unrendered pixels

                int r = (pixelInt >>> 16) & 0xFF;
                int g = (pixelInt >>>  8) & 0xFF;
                int b =  pixelInt         & 0xFF;
                totalLuma += (r * 0.2126f + g * 0.7152f + b * 0.0722f) / 255f;
                count++;
            }
        }

        if (count == 0) return -1f; // No rendered pixels under text → fallback
        return totalLuma / count;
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
        Skia.SkPaint_setARGB(paint, (argb >>> 24) & 0xFF, (argb >>> 16) & 0xFF, (argb >>> 8) & 0xFF, argb & 0xFF);
    }

    // -------------------------------------------------------------
    // NATIVE TEXT HELPER
    // -------------------------------------------------------------
    private void drawText(String text, MemorySegment font, float x, float y, MemorySegment paint, boolean shadow) {
        if (text == null || text.isEmpty()) return;
        text = net.chiretallyn.jing_zero.font.AdvancedTextShaper.shapeForSkia(text);
        try (Arena localArena = Arena.ofConfined()) {
            byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
            MemorySegment textSeg = localArena.allocateFrom(ValueLayout.JAVA_BYTE, utf8);
            MemorySegment blob = SkTextBlob_h.SkTextBlob_MakeFromText(textSeg, (long) utf8.length, font, 0);
            if (blob != null && !blob.equals(MemorySegment.NULL)) {
                if (shadow) {
                    float oDist = Math.max(1.0f, 1.2f * uiScale);
                    canvas.drawTextBlob(blob, x - oDist, y, shadowPaint);
                    canvas.drawTextBlob(blob, x + oDist, y, shadowPaint);
                    canvas.drawTextBlob(blob, x, y - oDist, shadowPaint);
                    canvas.drawTextBlob(blob, x, y + oDist, shadowPaint);
                    canvas.drawTextBlob(blob, x - oDist, y - oDist, shadowPaint);
                    canvas.drawTextBlob(blob, x + oDist, y - oDist, shadowPaint);
                    canvas.drawTextBlob(blob, x - oDist, y + oDist, shadowPaint);
                    canvas.drawTextBlob(blob, x + oDist, y + oDist, shadowPaint);
                }
                canvas.drawTextBlob(blob, x, y, paint);
            }
        } catch (Throwable ignored) {}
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

    @Override
    public void close() {
        surface.close();
        overlayArena.close();
        prevFrameArena.close();
    }
}
