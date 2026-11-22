package net.chiretallyn.jing_zero.ui.upqual2d;

import net.chiretallyn.jing_zero.font.AdvancedTextShaper;
import net.chiretallyn.jing_zero.font.SkiaFontSystem;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.vulkan.Vulkan2DRenderer;
import net.chiretallyn.skia.Skia;
import net.chiretallyn.skia.SkiaCanvas;
import net.chiretallyn.skia.SkiaFastCanvas;
import net.chiretallyn.skia.SkiaSurface;
import net.chiretallyn.skia.SkSamplingOptions;
import net.chiretallyn.skia.core.SkTextBlob_h;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;

/**
 * <h1>JingZero Skia Omni Uber Upqualifier</h1>
 * Root 2D GPU rendering, typography, and optical image upqualification engine.
 * Pure Project Panama FFM & Vulkan / Skia architecture (ZERO LWJGL, ZERO OpenGL).
 * <p>
 * Key features:
 * <ul>
 *   <li><b>Fixed 2K Reference Typography:</b> 2560x1440 reference baseline (36px reference glyphs),
 *       optically downscaled with subpixel LCD anti-aliasing (kSubpixelAntiAlias = 2) and full hinting.</li>
 *   <li><b>Subpixel Positioning & Alignment:</b> Exact baseline alignment (y + 7.0f) and text measurement
 *       matching Minecraft GUI layout with zero drift.</li>
 *   <li><b>Authentic Drop Shadow:</b> Directional offset (+1.0px) with 25% brightness color darkening (no bloated outline).</li>
 *   <li><b>3D Sign Distance-Adaptive LOD:</b> 16x Anisotropic (<4m), 8x Anisotropic (4-12m), Trilinear (>12m)
 *       via thread-local distance tracking.</li>
 *   <li><b>2D 4K Texture Upqualification:</b> Native Skia 16x Anisotropic filtering preventing menu aliasing/shimmering
 *       without inline GLSL shaders.</li>
 * </ul>
 * Immutable and permanently active.
 */
public final class SkiaOmniUpqualifier implements AutoCloseable {

    private static final SkiaOmniUpqualifier INSTANCE = new SkiaOmniUpqualifier();

    public static SkiaOmniUpqualifier getInstance() {
        return INSTANCE;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Constants & References
    // ─────────────────────────────────────────────────────────────────────────
    public static final float BASE_REFERENCE_HEIGHT = 1440.0f; // 2K reference height (2560x1440)
    public static final float REFERENCE_FONT_SIZE = 36.0f;     // 2K reference font rasterization size
    public static final float REFERENCE_TITLE_SIZE = 52.0f;    // 2K reference title font size
    public static final float BASE_MC_LINE_HEIGHT = 9.0f;      // Standard Minecraft font cell height
    public static final float FONT_SCALE = BASE_MC_LINE_HEIGHT / REFERENCE_FONT_SIZE; // 0.25f optical downscale

    // Minecraft standard format colors (§0 - §f)
    private static final int[] MC_COLORS = {
        0xFF000000, // §0: Black
        0xFF0000AA, // §1: Dark Blue
        0xFF00AA00, // §2: Dark Green
        0xFF00AAAA, // §3: Dark Aqua
        0xFFAA0000, // §4: Dark Red
        0xFFAA00AA, // §5: Dark Purple
        0xFFFFAA00, // §6: Gold
        0xFFAAAAAA, // §7: Gray
        0xFF555555, // §8: Dark Gray
        0xFF5555FF, // §9: Blue
        0xFF55FF55, // §a: Green
        0xFF55FFFF, // §b: Aqua
        0xFFFF5555, // §c: Red
        0xFFFF55FF, // §d: Light Purple
        0xFFFFFF55, // §e: Yellow
        0xFFFFFFFF  // §f: White
    };

    private static final char[] CODE_CHARS = "0123456789abcdef".toCharArray();

    // ─────────────────────────────────────────────────────────────────────────
    // Engine State & Resources
    // ─────────────────────────────────────────────────────────────────────────
    private final OmniConfig config = new OmniConfig();

    // Memory arena for font, paint, and surface allocations
    private final Arena engineArena = TbbArena.ofShared();

    // Off-heap TAA history buffer (Panama FFM)
    private Arena historyArena = null;
    private MemorySegment historyBuffer = MemorySegment.NULL;
    private int historyWidth = 0;
    private int historyHeight = 0;

    // Temporal jitter & motion state
    private int jitterIndex = 0;
    private float prevMouseX = 0;
    private float prevMouseY = 0;
    private float velocityX = 0;
    private float velocityY = 0;

    // Thread-safe 3D in-world sign distance tracking
    public static final ScopedValue<Double> SCOPED_SIGN_DISTANCE = ScopedValue.newInstance();
    private static final ThreadLocal<Double> CURRENT_SIGN_DISTANCE = ThreadLocal.withInitial(() -> 0.0);

    // Root off-heap Skia surface & canvas for 2D UI composition
    private SkiaSurface rootSurface = null;
    private SkiaCanvas rootCanvas = null;
    private int rootWidth = 0;
    private int rootHeight = 0;

    // Skia Font Handles (64 bytes each)
    private MemorySegment fontRegular = MemorySegment.NULL;
    private MemorySegment fontBold = MemorySegment.NULL;
    private MemorySegment fontBlack = MemorySegment.NULL;
    private MemorySegment fontMedium = MemorySegment.NULL;
    private MemorySegment fontTitle = MemorySegment.NULL;
    private MemorySegment fontConcert = MemorySegment.NULL;

    // Skia Paint Handles (128 bytes each)
    private MemorySegment formatPaint = MemorySegment.NULL;
    private MemorySegment shadowPaint = MemorySegment.NULL;
    private MemorySegment imagePaint = MemorySegment.NULL;
    private MemorySegment vectorFillPaint = MemorySegment.NULL;
    private MemorySegment vectorStrokePaint = MemorySegment.NULL;

    private volatile boolean frameDirty = false;
    private volatile boolean fontsInitialized = false;

    // 8-phase Halton(2,3) subpixel jitter sequence for 2D TAA
    private static final float[][] HALTON_SEQUENCE = {
        { 0.500000f, 0.333333f },
        { 0.250000f, 0.666667f },
        { 0.750000f, 0.111111f },
        { 0.125000f, 0.444444f },
        { 0.625000f, 0.777778f },
        { 0.375000f, 0.222222f },
        { 0.875000f, 0.555556f },
        { 0.312500f, 0.888889f }
    };

    private SkiaOmniUpqualifier() {
        initEngineResources();
    }

    private synchronized void initEngineResources() {
        if (fontsInitialized || !net.chiretallyn.skia.SkiaLoader.isLoaded()) {
            return;
        }
        try {
            SkiaFontSystem.init();

            if (this.fontRegular.equals(MemorySegment.NULL)) this.fontRegular = engineArena.allocate(64);
            if (this.fontBold.equals(MemorySegment.NULL))    this.fontBold    = engineArena.allocate(64);
            if (this.fontBlack.equals(MemorySegment.NULL))   this.fontBlack   = engineArena.allocate(64);
            if (this.fontMedium.equals(MemorySegment.NULL))  this.fontMedium  = engineArena.allocate(64);
            if (this.fontTitle.equals(MemorySegment.NULL))   this.fontTitle   = engineArena.allocate(64);
            if (this.fontConcert.equals(MemorySegment.NULL)) this.fontConcert = engineArena.allocate(64);

            this.formatPaint       = createPaint(255, 255, 255, 255, false, 0f);
            this.shadowPaint       = createPaint(255, 0, 0, 0, false, 0f);
            this.imagePaint        = createPaint(255, 255, 255, 255, false, 0f);
            this.vectorFillPaint   = createPaint(255, 255, 255, 255, false, 0f);
            this.vectorStrokePaint = createPaint(255, 255, 255, 255, true, 1.0f);

            setupReferenceFonts();
            this.fontsInitialized = true;
        } catch (Throwable ignored) {}
    }

    private MemorySegment createPaint(int a, int r, int g, int b, boolean stroke, float strokeWidth) {
        MemorySegment paint = engineArena.allocate(128);
        Skia.SkPaint_reset(paint);
        Skia.SkPaint_setARGB(paint, a, r, g, b);
        Skia.SkPaint_setAntiAlias(paint, true);
        if (stroke) {
            Skia.SkPaint_setStroke(paint, true);
            Skia.SkPaint_setStrokeWidth(paint, strokeWidth);
        }
        return paint;
    }

    private void setupReferenceFonts() {
        MemorySegment tfRegular = SkiaFontSystem.getTypeface("League Spartan", 400, false);
        MemorySegment tfBold    = SkiaFontSystem.getTypeface("League Spartan", 700, false);
        MemorySegment tfMedium  = SkiaFontSystem.getTypeface("League Spartan", 500, false);
        MemorySegment tfTitle   = SkiaFontSystem.getTypeface("League Spartan", 900, false);
        MemorySegment tfConcert = SkiaFontSystem.getTypeface("Concert One", 700, false);

        initFont(fontRegular, tfRegular, REFERENCE_FONT_SIZE);
        initFont(fontBold,    tfBold,    REFERENCE_FONT_SIZE);
        initFont(fontBlack,   tfTitle,   REFERENCE_FONT_SIZE);
        initFont(fontMedium,  tfMedium,  REFERENCE_FONT_SIZE);
        initFont(fontTitle,   tfTitle,   REFERENCE_TITLE_SIZE);
        initFont(fontConcert, tfConcert, REFERENCE_FONT_SIZE + 4.0f);
    }

    private void initFont(MemorySegment font, MemorySegment typeface, float size) {
        if (typeface != null && !typeface.equals(MemorySegment.NULL)) {
            Skia.SkFont_setTypeface(font, typeface);
        }
        Skia.SkFont_setSize(font, size);
        Skia.SkFont_setScaleX(font, 1.0f);

        // Universal Fixed 2K Reference Typography Settings:
        // kSubpixelAntiAlias (2) for LCD diamond subpixel smoothing
        // Full hinting (3 = kFull) locks glyphs cleanly to the grid without blur or mud
        Skia.SkFont_setSubpixel(font, true);
        Skia.SkFont_setBaselineSnap(font, true);
        Skia.SkFont_setLinearMetrics(font, true);
        Skia.SkFont_setEdging(font, 1);  // 1 = kAntiAlias (crisp transparent compositing without RGB fringe)
        Skia.SkFont_setHinting(font, 3); // 3 = kFull
        Skia.SkFont_setForceAutoHinting(font, false);
    }

    private static void setPaintColor(MemorySegment paint, int argb) {
        Skia.SkPaint_setARGB(paint, (argb >>> 24) & 0xFF, (argb >>> 16) & 0xFF, (argb >>> 8) & 0xFF, argb & 0xFF);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Surface & Canvas Management
    // ─────────────────────────────────────────────────────────────────────────

    public synchronized void ensureRootSurface(int width, int height) {
        if (rootSurface == null || rootWidth != width || rootHeight != height) {
            if (rootSurface != null) {
                try { rootSurface.close(); } catch (Throwable ignored) {}
            }
            this.rootWidth = Math.max(1, width);
            this.rootHeight = Math.max(1, height);
            this.rootSurface = new SkiaSurface(this.rootWidth, this.rootHeight);
            this.rootCanvas = this.rootSurface.getCanvas();
            if (this.rootCanvas != null) {
                this.rootCanvas.clear(0x00000000);
            }
            this.frameDirty = false;
        }
    }

    public SkiaSurface getRootSurface() {
        return rootSurface;
    }

    public SkiaCanvas getRootCanvas() {
        return rootCanvas;
    }

    public float getActiveGuiScale() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getWindow() != null) {
            return Math.max(1.0f, (float) mc.getWindow().getGuiScale());
        }
        return 1.0f;
    }

    public synchronized SkiaCanvas prepareScaledCanvas() {
        if (!fontsInitialized) {
            initEngineResources();
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getWindow() != null) {
            ensureRootSurface(mc.getWindow().getWidth(), mc.getWindow().getHeight());
        }
        if (rootCanvas == null || !fontsInitialized) return null;
        if (!frameDirty) {
            rootCanvas.clear(0x00000000);
            frameDirty = true;
        }
        return rootCanvas;
    }

    public boolean isVectorUiReady() {
        if (!fontsInitialized) {
            initEngineResources();
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getWindow() != null) {
            ensureRootSurface(mc.getWindow().getWidth(), mc.getWindow().getHeight());
        }
        return rootCanvas != null && fontsInitialized
                && !vectorFillPaint.equals(MemorySegment.NULL)
                && !vectorStrokePaint.equals(MemorySegment.NULL);
    }

    public synchronized boolean consumeDirtyFrame() {
        if (!frameDirty) return false;
        frameDirty = false;
        return true;
    }

    public synchronized void clearRootCanvasForNextFrame() {
        if (rootCanvas != null) {
            rootCanvas.clear(0x00000000);
        }
        frameDirty = false;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Pure GPU Skia Vector UI Primitives (GUI-Space -> Native Framebuffer)
    // ─────────────────────────────────────────────────────────────────────────

    public void drawVectorRect(float x, float y, float w, float h, int argb) {
        if (w <= 0f || h <= 0f) return;
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();
        setPaintColor(vectorFillPaint, ensureAlphaIfOpaqueIntent(argb));
        canvas.save();
        canvas.scale(s, s);
        canvas.drawRect(x, y, x + w, y + h, vectorFillPaint);
        canvas.restore();
    }

    public void drawVectorRoundRect(float x, float y, float w, float h, float radius, int fillArgb) {
        if (w <= 0f || h <= 0f) return;
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();
        setPaintColor(vectorFillPaint, fillArgb);
        canvas.save();
        canvas.scale(s, s);
        if (radius <= 0.1f) {
            canvas.drawRect(x, y, x + w, y + h, vectorFillPaint);
        } else {
            float r = Math.min(radius, Math.min(w, h) * 0.5f);
            canvas.drawRoundRect(x, y, x + w, y + h, r, r, vectorFillPaint);
        }
        canvas.restore();
    }

    public void drawVectorRoundRectOutline(float x, float y, float w, float h, float radius, int strokeArgb, float strokeWidth) {
        if (w <= 0f || h <= 0f || strokeWidth <= 0f) return;
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();
        float inset = strokeWidth * 0.5f;
        setPaintColor(vectorStrokePaint, strokeArgb);
        SkiaFastCanvas.paintSetStrokeWidth(vectorStrokePaint.address(), strokeWidth);
        canvas.save();
        canvas.scale(s, s);
        if (radius <= 0.1f) {
            canvas.drawRect(x + inset, y + inset, x + w - inset, y + h - inset, vectorStrokePaint);
        } else {
            float r = Math.max(0f, Math.min(radius, Math.min(w, h) * 0.5f) - inset);
            canvas.drawRoundRect(x + inset, y + inset, x + w - inset, y + h - inset, r, r, vectorStrokePaint);
        }
        canvas.restore();
    }

    public void drawVectorCard(float x, float y, float w, float h, float radius,
                               int fillArgb, int borderArgb, float borderWidth, boolean softShadow) {
        if (w <= 0f || h <= 0f) return;
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();
        float r = Math.min(radius, Math.min(w, h) * 0.5f);

        canvas.save();
        canvas.scale(s, s);
        if (softShadow) {
            for (int layer = 3; layer >= 1; layer--) {
                float pad = layer * 1.5f;
                int a = (4 - layer) * 18;
                setPaintColor(vectorFillPaint, (a << 24));
                canvas.drawRoundRect(x - pad, y - pad + 1.0f, x + w + pad, y + h + pad + 1.5f, r + pad * 0.5f, r + pad * 0.5f, vectorFillPaint);
            }
        }
        if ((fillArgb >>> 24) > 0) {
            setPaintColor(vectorFillPaint, fillArgb);
            if (r <= 0.1f) {
                canvas.drawRect(x, y, x + w, y + h, vectorFillPaint);
            } else {
                canvas.drawRoundRect(x, y, x + w, y + h, r, r, vectorFillPaint);
            }
        }
        if (borderWidth > 0f && (borderArgb >>> 24) > 0) {
            float inset = borderWidth * 0.5f;
            setPaintColor(vectorStrokePaint, borderArgb);
            SkiaFastCanvas.paintSetStrokeWidth(vectorStrokePaint.address(), borderWidth);
            if (r <= 0.1f) {
                canvas.drawRect(x + inset, y + inset, x + w - inset, y + h - inset, vectorStrokePaint);
            } else {
                float br = Math.max(0f, r - inset);
                canvas.drawRoundRect(x + inset, y + inset, x + w - inset, y + h - inset, br, br, vectorStrokePaint);
            }
        }
        canvas.restore();
    }

    public void drawVectorVerticalFade(float x, float y, float w, float h, int topArgb, int bottomArgb, int steps) {
        if (w <= 0f || h <= 0f || steps <= 0) return;
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();
        int effectiveSteps = Math.max(steps, Math.min(96, Math.max(24, Math.round(h * s * 1.5f))));
        float stepH = h / (float) effectiveSteps;
        int a0 = (topArgb >>> 24) & 0xFF, r0 = (topArgb >>> 16) & 0xFF, g0 = (topArgb >>> 8) & 0xFF, b0 = topArgb & 0xFF;
        int a1 = (bottomArgb >>> 24) & 0xFF, r1 = (bottomArgb >>> 16) & 0xFF, g1 = (bottomArgb >>> 8) & 0xFF, b1 = bottomArgb & 0xFF;

        canvas.save();
        canvas.scale(s, s);
        Skia.SkPaint_setAntiAlias(vectorFillPaint, false);
        for (int i = 0; i < effectiveSteps; i++) {
            float t = (effectiveSteps == 1) ? 0.5f : (float) i / (float) (effectiveSteps - 1);
            int a = Math.round(a0 + (a1 - a0) * t);
            int r = Math.round(r0 + (r1 - r0) * t);
            int g = Math.round(g0 + (g1 - g0) * t);
            int b = Math.round(b0 + (b1 - b0) * t);
            SkiaFastCanvas.paintSetARGB(vectorFillPaint.address(), a, r, g, b);
            float y0 = y + i * stepH;
            float y1 = (i == effectiveSteps - 1) ? (y + h) : (y + (i + 1) * stepH);
            canvas.drawRect(x, y0, x + w, y1, vectorFillPaint);
        }
        Skia.SkPaint_setAntiAlias(vectorFillPaint, true);
        canvas.restore();
    }

    /**
     * Draws a translucent rounded box with a true Skia Gaussian blur mask filter
     * ({@code SkBlurStyle.kNormal}), eliminating stepped transparency strips.
     */
    public void drawVectorGaussianBlurBox(float x, float y, float w, float h, float radius, int fillArgb, float blurSigma) {
        if (w <= 0f || h <= 0f) return;
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();

        MemorySegment maskFilter = resolveGaussianBlurFilter(blurSigma);
        int a = (fillArgb >>> 24) & 0xFF;
        int r = (fillArgb >>> 16) & 0xFF;
        int g = (fillArgb >>> 8) & 0xFF;
        int b = fillArgb & 0xFF;

        canvas.save();
        canvas.scale(s, s);
        SkiaFastCanvas.paintSetARGB(vectorFillPaint.address(), a, r, g, b);
        boolean hasMask = maskFilter != null && !maskFilter.equals(MemorySegment.NULL);
        if (hasMask) {
            Skia.SkPaint_setMaskFilter(vectorFillPaint, maskFilter);
        }
        if (radius > 0f) {
            canvas.drawRoundRect(x, y, x + w, y + h, radius, radius, vectorFillPaint);
        } else {
            canvas.drawRect(x, y, x + w, y + h, vectorFillPaint);
        }
        if (hasMask) {
            Skia.SkPaint_setMaskFilter(vectorFillPaint, MemorySegment.NULL);
        }
        canvas.restore();
    }

    private MemorySegment resolveGaussianBlurFilter(float sigma) {
        if (sigma <= 0.05f) return MemorySegment.NULL;
        if (cachedBlurMaskFilter != null && !cachedBlurMaskFilter.equals(MemorySegment.NULL)
                && Math.abs(cachedBlurSigma - sigma) < 0.01f) {
            return cachedBlurMaskFilter;
        }
        if (cachedBlurMaskFilter != null && !cachedBlurMaskFilter.equals(MemorySegment.NULL)) {
            Skia.SkPaint_setMaskFilter(vectorFillPaint, MemorySegment.NULL);
            Skia.SkRefCntBase_unref(cachedBlurMaskFilter);
            cachedBlurMaskFilter = MemorySegment.NULL;
        }
        cachedBlurMaskFilter = Skia.SkMaskFilter_MakeBlur(0, sigma, true);
        cachedBlurSigma = sigma;
        return cachedBlurMaskFilter;
    }

    public void drawVectorLine(float x0, float y0, float x1, float y1, int argb, float strokeWidth) {
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();
        setPaintColor(vectorStrokePaint, argb);
        SkiaFastCanvas.paintSetStrokeWidth(vectorStrokePaint.address(), strokeWidth);
        canvas.save();
        canvas.scale(s, s);
        canvas.drawLine(x0, y0, x1, y1, vectorStrokePaint);
        canvas.restore();
    }

    public void drawVectorCircle(float cx, float cy, float radius, int fillArgb, int borderArgb, float borderWidth) {
        if (radius <= 0f) return;
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();
        canvas.save();
        canvas.scale(s, s);
        if ((fillArgb >>> 24) > 0) {
            setPaintColor(vectorFillPaint, fillArgb);
            canvas.drawCircle(cx, cy, radius, vectorFillPaint);
        }
        if (borderWidth > 0f && (borderArgb >>> 24) > 0) {
            setPaintColor(vectorStrokePaint, borderArgb);
            SkiaFastCanvas.paintSetStrokeWidth(vectorStrokePaint.address(), borderWidth);
            canvas.drawCircle(cx, cy, Math.max(0.5f, radius - borderWidth * 0.5f), vectorStrokePaint);
        }
        canvas.restore();
    }

    public void drawVectorChevron(float cx, float cy, float halfSize, boolean up, int argb, float strokeWidth) {
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();
        setPaintColor(vectorStrokePaint, argb);
        SkiaFastCanvas.paintSetStrokeWidth(vectorStrokePaint.address(), strokeWidth);
        SkiaFastCanvas.paintSetStrokeCap(vectorStrokePaint.address(), 1 /* kRound_Cap */);
        canvas.save();
        canvas.scale(s, s);
        float dy = up ? -halfSize * 0.55f : halfSize * 0.55f;
        canvas.drawLine(cx - halfSize, cy - dy, cx, cy + dy, vectorStrokePaint);
        canvas.drawLine(cx, cy + dy, cx + halfSize, cy - dy, vectorStrokePaint);
        canvas.restore();
    }

    private static int ensureAlphaIfOpaqueIntent(int argb) {
        return ((argb & 0xFF000000) == 0) ? (argb | 0xFF000000) : argb;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Typography API (Full GPU Skia, 2K Reference Optical Downscaling, Zero Drift)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Draws formatted text with full §-code parsing, optical 2K reference downscaling,
     * baseline alignment (y + 7.0f), and authentic Minecraft directional drop shadow.
     */
    public int drawFormattedText(String text, float x, float y, int defaultColor, boolean dropShadow) {
        return drawFormattedTextInternal(text, x, y, defaultColor, dropShadow, fontRegular);
    }

    public int drawText(String text, float x, float y, int color, boolean bold, boolean dropShadow) {
        return drawFormattedTextInternal(text, x, y, color, dropShadow, bold ? fontBold : fontRegular);
    }

    public int drawCenteredText(String text, float centerX, float y, int color, boolean bold, boolean dropShadow) {
        if (text == null || text.isEmpty()) return 0;
        float w = measureTextWidth(text, bold);
        return drawFormattedTextInternal(text, centerX - w * 0.5f, y, color, dropShadow, bold ? fontBold : fontRegular);
    }

    public int drawCenteredBlackText(String text, float centerX, float y, int color, boolean dropShadow) {
        if (text == null || text.isEmpty()) return 0;
        MemorySegment font = !fontBlack.equals(MemorySegment.NULL) ? fontBlack : fontBold;
        float w = measureTextWidthWithFont(text, font);
        return drawFormattedTextInternal(text, centerX - w * 0.5f, y, color, dropShadow, font);
    }

    public String truncateToWidth(String text, float maxWidth) {
        return truncateToWidth(text, maxWidth, false);
    }

    public String truncateToWidth(String text, float maxWidth, boolean bold) {
        if (text == null || text.isEmpty()) return "";
        if (measureTextWidth(text, bold) <= maxWidth) return text;
        String ellipsis = "...";
        int end = text.length();
        while (end > 1 && measureTextWidth(text.substring(0, end) + ellipsis, bold) > maxWidth) {
            end--;
        }
        return text.substring(0, Math.max(0, end)) + ellipsis;
    }

    private int drawFormattedTextInternal(String text, float x, float y, int defaultColor, boolean dropShadow, MemorySegment baseFont) {
        if (text == null || text.isEmpty()) return 0;
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return 0;

        String shaped = AdvancedTextShaper.shapeForSkia(text);
        if (shaped == null || shaped.isEmpty()) return 0;

        int argb = ensureAlpha(defaultColor);
        float guiScale = getActiveGuiScale();

        // Baseline: In Minecraft, 'y' is the top of the 9px character box.
        // Baseline is precisely at y + 7.0f in GUI units.
        float baselineY = y + 7.0f;

        canvas.save();
        canvas.scale(guiScale, guiScale);
        float width = renderFormattedInternal(canvas, shaped, x, baselineY, baseFont, argb, dropShadow);
        canvas.restore();
        return Math.round(width);
    }

    /**
     * Draws a FormattedCharSequence decomposed into § format codes.
     */
    public int drawFormattedSequence(FormattedCharSequence sequence, float x, float y, int defaultColor, boolean dropShadow) {
        if (sequence == null) return 0;
        String rebuilt = sequenceToFormattedString(sequence, defaultColor);
        if (rebuilt.isEmpty()) return 0;
        return drawFormattedText(rebuilt, x, y, defaultColor, dropShadow);
    }

    /**
     * Draws word-wrapped FormattedText line by line.
     */
    public void drawWordWrap(FormattedText text, Font mcFont, float x, float y, float lineWidth, int color) {
        if (text == null || mcFont == null) return;
        java.util.List<FormattedCharSequence> lines = mcFont.split(text, Math.max(1, Math.round(lineWidth)));
        float lineHeight = mcFont.lineHeight;
        float curY = y;
        for (FormattedCharSequence line : lines) {
            drawFormattedSequence(line, x, curY, color, true);
            curY += lineHeight;
        }
    }

    /**
     * Measures exact width of text in logical GUI units.
     * Evaluates 2K reference typography and downscales by FONT_SCALE to guarantee
     * subpixel alignment with zero drift or layout displacement.
     */
    public float measureTextWidth(String text) {
        return measureTextWidth(text, false);
    }

    public float measureTextWidth(String text, boolean bold) {
        MemorySegment font = (bold && !fontBold.equals(MemorySegment.NULL)) ? fontBold : fontRegular;
        return measureTextWidthWithFont(text, font);
    }

    private float measureTextWidthWithFont(String text, MemorySegment font) {
        if (text == null || text.isEmpty()) return 0f;
        String shaped = AdvancedTextShaper.shapeForSkia(text);
        if (!fontsInitialized || font.equals(MemorySegment.NULL)) {
            return text.length() * 6.0f; // Approx fallback
        }
        try (Arena localArena = TbbArena.ofConfined()) {
            byte[] utf8 = shaped.getBytes(StandardCharsets.UTF_8);
            MemorySegment textSeg = localArena.allocateFrom(ValueLayout.JAVA_BYTE, utf8);
            float refWidth = Skia.SkFont_measureText(font, textSeg, (long) utf8.length, 0, MemorySegment.NULL);
            return refWidth * FONT_SCALE;
        } catch (Throwable ignored) {
            return text.length() * 6.0f;
        }
    }

    public java.util.List<String> wrapLines(String text, float maxWidth) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        if (text == null || text.isEmpty()) return lines;
        String[] words = text.split("\\s+");
        StringBuilder current = new StringBuilder();
        for (String word : words) {
            if (current.isEmpty()) {
                current.append(word);
            } else {
                String candidate = current + " " + word;
                if (measureTextWidth(candidate) <= maxWidth) {
                    current.append(' ').append(word);
                } else {
                    lines.add(current.toString());
                    current.setLength(0);
                    current.append(word);
                }
            }
        }
        if (!current.isEmpty()) {
            lines.add(current.toString());
        }
        return lines;
    }

    private float renderFormattedInternal(SkiaCanvas canvas, String text, float x, float y,
                                          MemorySegment baseFont, int defaultColor, boolean shadow) {
        if (text.indexOf('\u00A7') < 0 && text.indexOf('§') < 0) {
            drawSpan(canvas, text, x, y, baseFont, defaultColor, false, false, false, false, shadow);
            return measureTextWidth(text);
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
                    float advance = drawSpan(canvas, currentSpan.toString(), currentX, y, baseFont,
                            activeColor, bold, italic, underline, strikethrough, shadow);
                    currentX += advance;
                    currentSpan.setLength(0);
                }

                char code = Character.toLowerCase(text.charAt(i + 1));
                i++; // Skip code character

                int colorIdx = getColorIndex(code);
                if (colorIdx >= 0) {
                    activeColor = MC_COLORS[colorIdx];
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
            float advance = drawSpan(canvas, currentSpan.toString(), currentX, y, baseFont,
                    activeColor, bold, italic, underline, strikethrough, shadow);
            currentX += advance;
        }

        return currentX - x;
    }

    private float drawSpan(SkiaCanvas canvas, String text, float x, float y, MemorySegment baseFont,
                           int color, boolean bold, boolean italic, boolean underline,
                           boolean strikethrough, boolean shadow) {
        if (text == null || text.isEmpty()) return 0f;
        if (text.indexOf('\t') >= 0) {
            text = text.replace("\t", "   ");
        }
        if (text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0) {
            text = text.replace("\r", "").replace("\n", "");
        }
        if (text.isEmpty()) return 0f;

        MemorySegment font = bold ? fontBold : baseFont;

        if (italic) {
            Skia.SkFont_setSkewX(font, -0.22f);
        }

        float spanWidth = measureTextWidth(text);

        try (Arena localArena = TbbArena.ofConfined()) {
            byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
            MemorySegment textSeg = localArena.allocateFrom(ValueLayout.JAVA_BYTE, utf8);
            MemorySegment blob = SkTextBlob_h.SkTextBlob_MakeFromText(textSeg, (long) utf8.length, font, 0);

            if (blob != null && !blob.equals(MemorySegment.NULL)) {
                canvas.save();
                canvas.translate(x, y);
                canvas.scale(FONT_SCALE, FONT_SCALE);

                float shadowOffset = 1.0f / FONT_SCALE; // Exactly 1.0px in GUI coordinate space

                if (shadow) {
                    // Authentic Minecraft drop shadow: 25% brightness color darkening
                    int shadowColor = ((color & 0xFCFCFC) >> 2) | (color & 0xFF000000);
                    if ((shadowColor >>> 24) == 0) {
                        shadowColor |= 0xFF000000;
                    }
                    setPaintColor(shadowPaint, shadowColor);
                    canvas.drawTextBlob(blob, shadowOffset, shadowOffset, shadowPaint);
                }

                setPaintColor(formatPaint, color);
                canvas.drawTextBlob(blob, 0, 0, formatPaint);

                // Geometric decorations in 2K reference space
                float thickness = 1.0f / FONT_SCALE;
                float refWidth = spanWidth / FONT_SCALE;

                if (strikethrough) {
                    float strikeY = -3.0f / FONT_SCALE;
                    if (shadow) {
                        canvas.drawRect(shadowOffset, strikeY + shadowOffset,
                                refWidth + shadowOffset, strikeY + thickness + shadowOffset, shadowPaint);
                    }
                    canvas.drawRect(0, strikeY, refWidth, strikeY + thickness, formatPaint);
                }

                if (underline) {
                    float underY = 1.5f / FONT_SCALE;
                    if (shadow) {
                        canvas.drawRect(shadowOffset, underY + shadowOffset,
                                refWidth + shadowOffset, underY + thickness + shadowOffset, shadowPaint);
                    }
                    canvas.drawRect(0, underY, refWidth, underY + thickness, formatPaint);
                }

                canvas.restore();
            }
        } catch (Throwable ignored) {}

        if (italic) {
            Skia.SkFont_setSkewX(font, 0.0f);
        }

        return spanWidth;
    }

    private static String sequenceToFormattedString(FormattedCharSequence sequence, int defaultColor) {
        StringBuilder sb = new StringBuilder();
        net.minecraft.network.chat.Style[] lastStyle = { null };

        sequence.accept((index, style, codePoint) -> {
            if (style != null && !style.equals(lastStyle[0])) {
                Integer textColor = style.getColor() != null ? style.getColor().getValue() : null;
                if (textColor != null) {
                    int colorIdx = nearestMcColorIndex(textColor);
                    if (colorIdx >= 0) {
                        sb.append('\u00A7');
                        sb.append(colorIndexToCode(colorIdx));
                    }
                }
                if (Boolean.TRUE.equals(style.isBold()))          { sb.append('\u00A7').append('l'); }
                if (Boolean.TRUE.equals(style.isItalic()))        { sb.append('\u00A7').append('o'); }
                if (Boolean.TRUE.equals(style.isUnderlined()))    { sb.append('\u00A7').append('n'); }
                if (Boolean.TRUE.equals(style.isStrikethrough())) { sb.append('\u00A7').append('m'); }
                lastStyle[0] = style;
            }
            sb.appendCodePoint(codePoint);
            return true;
        });

        return sb.toString();
    }

    private static int getColorIndex(char code) {
        if (code >= '0' && code <= '9') return code - '0';
        if (code >= 'a' && code <= 'f') return 10 + (code - 'a');
        return -1;
    }

    private static char colorIndexToCode(int index) {
        return CODE_CHARS[index];
    }

    private static int nearestMcColorIndex(int rgb) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8)  & 0xFF;
        int b =  rgb        & 0xFF;
        int best = -1;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < MC_COLORS.length; i++) {
            int cr = (MC_COLORS[i] >> 16) & 0xFF;
            int cg = (MC_COLORS[i] >> 8)  & 0xFF;
            int cb =  MC_COLORS[i]         & 0xFF;
            int dist = (r - cr) * (r - cr) + (g - cg) * (g - cg) + (b - cb) * (b - cb);
            if (dist < bestDist) {
                bestDist = dist;
                best = i;
            }
        }
        return bestDist <= 30000 ? best : -1;
    }

    private static int ensureAlpha(int color) {
        if ((color >>> 24) == 0 && color != 0) {
            return color | 0xFF000000;
        }
        return color;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 3D Sign Distance-Adaptive LOD Tracking (Thread-Safe)
    // ─────────────────────────────────────────────────────────────────────────

    public void setCurrentSignDistance(double distance) {
        CURRENT_SIGN_DISTANCE.set(distance);
    }

    public double getCurrentSignDistance() {
        return SCOPED_SIGN_DISTANCE.isBound() ? SCOPED_SIGN_DISTANCE.get() : CURRENT_SIGN_DISTANCE.get();
    }

    /**
     * Resolves distance-adaptive sampling options for 3D in-world signs:
     * - Close (< 4 blocks): 16x Anisotropic Filtering (razor-sharp edge preservation)
     * - Mid (4 - 12 blocks): 8x Anisotropic Filtering (high-fidelity perspective downsampling)
     * - Far (> 12 blocks): Trilinear Filtering (zero shimmer or moiré aliasing)
     */
    public SkSamplingOptions getSignSamplingOptions() {
        return SkSamplingOptions.signText(getCurrentSignDistance());
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 2D 4K Texture Upqualification & Sampling API
    // ─────────────────────────────────────────────────────────────────────────

    public SkSamplingOptions getMenuSamplingOptions() {
        return SkSamplingOptions.menuTexture();
    }

    public SkSamplingOptions getFontSamplingOptions() {
        return SkSamplingOptions.fontGlyph();
    }

    /**
     * Draws an SkImage with hardware anisotropic filtering and bilinear/cubic sampling.
     */
    public void drawUpqualifiedImage(SkiaCanvas canvas, MemorySegment image,
                                     float dstL, float dstT, float dstR, float dstB,
                                     SkSamplingOptions sampling, MemorySegment paint) {
        if (canvas == null || image == null || image.equals(MemorySegment.NULL)) return;
        SkSamplingOptions opt = (sampling != null) ? sampling : SkSamplingOptions.upqualDefault();
        canvas.drawImageRect(image, dstL, dstT, dstR, dstB, opt, paint != null ? paint : imagePaint);
    }

    /**
     * Draws a SkiaSurface into destination canvas with 16x Anisotropic filtering.
     */
    public void drawUpqualifiedSurface(SkiaCanvas dstCanvas, SkiaSurface srcSurface,
                                       float dstL, float dstT, float dstR, float dstB,
                                       SkSamplingOptions sampling, MemorySegment paint) {
        if (dstCanvas == null || srcSurface == null) return;
        SkSamplingOptions opt = (sampling != null) ? sampling : SkSamplingOptions.upqualDefault();
        dstCanvas.drawSurfaceRect(srcSurface, 0, 0, srcSurface.getWidth(), srcSurface.getHeight(),
                dstL, dstT, dstR, dstB, opt, paint != null ? paint : imagePaint);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Post-Processing Pipeline & Temporal Frame Presenter
    // ─────────────────────────────────────────────────────────────────────────

    public OmniConfig getConfig() {
        return config;
    }

    public float[] getSubpixelJitter(int screenWidth, int screenHeight) {
        if (!config.isFeatureEnabled(OmniFeature.TAA) || screenWidth <= 0 || screenHeight <= 0) {
            return new float[] { 0.0f, 0.0f };
        }
        float[] sample = HALTON_SEQUENCE[jitterIndex % 8];
        jitterIndex++;
        float jx = (sample[0] - 0.5f) / (float) screenWidth;
        float jy = (sample[1] - 0.5f) / (float) screenHeight;
        return new float[] { jx, jy };
    }

    public void updateMotion(float currentX, float currentY) {
        this.velocityX = (currentX - prevMouseX) * config.getMotionBlurShutter();
        this.velocityY = (currentY - prevMouseY) * config.getMotionBlurShutter();
        this.prevMouseX = currentX;
        this.prevMouseY = currentY;
    }

    public float getVelocityX() {
        return velocityX;
    }

    public float getVelocityY() {
        return velocityY;
    }

    public void processRasterBuffer(MemorySegment pixelBuffer, int width, int height) {
        if (config.isFeatureEnabled(OmniFeature.TAA)) {
            updateHistoryBuffer(pixelBuffer, width, height);
        }
    }

    private synchronized void updateHistoryBuffer(MemorySegment sourceBuffer, int width, int height) {
        if (sourceBuffer == null || sourceBuffer.equals(MemorySegment.NULL) || width <= 0 || height <= 0) return;

        long byteSize = (long) width * height * 4L;
        if (historyBuffer.equals(MemorySegment.NULL) || historyWidth != width || historyHeight != height) {
            if (historyArena != null) {
                historyArena.close();
                VulkanVramCleaner.onOffHeapFreed((long) historyWidth * historyHeight * 4L);
            }
            historyArena = TbbArena.ofShared();
            historyBuffer = historyArena.allocate(byteSize, 64L);
            VulkanVramCleaner.onOffHeapAllocated(byteSize);
            historyWidth = width;
            historyHeight = height;
        }

        MemorySegment.copy(sourceBuffer, 0L, historyBuffer, 0L, byteSize);
    }

    public MemorySegment getHistoryBuffer() {
        return historyBuffer;
    }

    public void presentUpqualifiedFrame(MemorySegment pixelBuffer, int displayWidth, int displayHeight) {
        processRasterBuffer(pixelBuffer, displayWidth, displayHeight);
        Vulkan2DRenderer.getInstance().uploadPixels(pixelBuffer, displayWidth, displayHeight);
    }

    public SkiaSurface createSuperSampledSurface(int targetWidth, int targetHeight) {
        int scale = config.isFeatureEnabled(OmniFeature.RGSS_SSAA) ? 2 : 1;
        return new SkiaSurface(targetWidth * scale, targetHeight * scale);
    }

    private MemorySegment cachedBlurMaskFilter = MemorySegment.NULL;
    private float cachedBlurSigma = Float.NaN;

    @Override
    public void close() {
        if (cachedBlurMaskFilter != null && !cachedBlurMaskFilter.equals(MemorySegment.NULL)) {
            Skia.SkPaint_setMaskFilter(vectorFillPaint, MemorySegment.NULL);
            Skia.SkRefCntBase_unref(cachedBlurMaskFilter);
            cachedBlurMaskFilter = MemorySegment.NULL;
            cachedBlurSigma = Float.NaN;
        }
        if (rootSurface != null) {
            rootSurface.close();
        }
        if (historyArena != null) {
            historyArena.close();
            VulkanVramCleaner.onOffHeapFreed((long) historyWidth * historyHeight * 4L);
            historyArena = null;
        }
        engineArena.close();
    }
}
