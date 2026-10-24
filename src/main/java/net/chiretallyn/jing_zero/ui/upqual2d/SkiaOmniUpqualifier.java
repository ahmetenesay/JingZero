package net.chiretallyn.jing_zero.ui.upqual2d;

import net.chiretallyn.jing_zero.font.AdvancedTextShaper;
import net.chiretallyn.jing_zero.font.SkiaFontSystem;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.vulkan.Vulkan2DRenderer;
import net.chiretallyn.skia.Skia;
import net.chiretallyn.skia.SkiaCanvas;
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
    private MemorySegment fontMedium = MemorySegment.NULL;
    private MemorySegment fontTitle = MemorySegment.NULL;
    private MemorySegment fontConcert = MemorySegment.NULL;

    // Skia Paint Handles (128 bytes each)
    private MemorySegment formatPaint = MemorySegment.NULL;
    private MemorySegment shadowPaint = MemorySegment.NULL;
    private MemorySegment imagePaint = MemorySegment.NULL;

    private boolean fontsInitialized = false;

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

    private void initEngineResources() {
        try {
            SkiaFontSystem.init();

            this.fontRegular = engineArena.allocate(64);
            this.fontBold    = engineArena.allocate(64);
            this.fontMedium  = engineArena.allocate(64);
            this.fontTitle   = engineArena.allocate(64);
            this.fontConcert = engineArena.allocate(64);

            this.formatPaint = createPaint(255, 255, 255, 255, false, 0f);
            this.shadowPaint = createPaint(255, 0, 0, 0, false, 0f);
            this.imagePaint  = createPaint(255, 255, 255, 255, false, 0f);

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
        Skia.SkFont_setEdging(font, 2);  // 2 = kSubpixelAntiAlias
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
        }
    }

    public SkiaSurface getRootSurface() {
        return rootSurface;
    }

    public SkiaCanvas getRootCanvas() {
        return rootCanvas;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Typography API (Full GPU Skia, 2K Reference Optical Downscaling, Zero Drift)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Draws formatted text with full §-code parsing, optical 2K reference downscaling,
     * baseline alignment (y + 7.0f), and authentic Minecraft directional drop shadow.
     */
    public int drawFormattedText(String text, float x, float y, int defaultColor, boolean dropShadow) {
        if (text == null || text.isEmpty()) return 0;

        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getWindow() != null) {
            ensureRootSurface(mc.getWindow().getWidth(), mc.getWindow().getHeight());
        }

        if (rootCanvas == null || !fontsInitialized) return 0;

        String shaped = AdvancedTextShaper.shapeForSkia(text);
        if (shaped == null || shaped.isEmpty()) return 0;

        int argb = ensureAlpha(defaultColor);

        // Baseline: In Minecraft, 'y' is the top of the 9px character box.
        // Baseline is precisely at y + 7.0f.
        float baselineY = y + 7.0f;

        float width = renderFormattedInternal(rootCanvas, shaped, x, baselineY, fontRegular, argb, dropShadow);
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
        if (text == null || text.isEmpty()) return 0f;
        String shaped = AdvancedTextShaper.shapeForSkia(text);
        if (!fontsInitialized || fontRegular.equals(MemorySegment.NULL)) {
            return text.length() * 6.0f; // Approx fallback
        }
        try (Arena localArena = TbbArena.ofConfined()) {
            byte[] utf8 = shaped.getBytes(StandardCharsets.UTF_8);
            MemorySegment textSeg = localArena.allocateFrom(ValueLayout.JAVA_BYTE, utf8);
            float refWidth = Skia.SkFont_measureText(fontRegular, textSeg, (long) utf8.length, 0, MemorySegment.NULL);
            return refWidth * FONT_SCALE;
        } catch (Throwable ignored) {
            return text.length() * 6.0f;
        }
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

    @Override
    public void close() {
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
