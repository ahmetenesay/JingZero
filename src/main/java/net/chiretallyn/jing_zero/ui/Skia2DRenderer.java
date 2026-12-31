package net.chiretallyn.jing_zero.ui;

import net.chiretallyn.jing_zero.font.AdvancedTextShaper;
import net.chiretallyn.jing_zero.font.SkiaFontSystem;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.skia.SkSamplingOptions;
import net.chiretallyn.skia.Skia;
import net.chiretallyn.skia.SkiaCanvas;
import net.chiretallyn.skia.SkiaFastCanvas;
import net.chiretallyn.skia.SkiaLoader;
import net.chiretallyn.skia.SkiaSurface;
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
 * <h1>Skia2DRenderer</h1>
 * Lightweight 2D GPU rendering and typography wrapper built directly on Skia's native API
 * (Project Panama FFM).
 * <p>
 * Uses Skia's built-in anti-aliasing ({@code SkPaint_setAntiAlias}), subpixel LCD/alpha glyph edging
 * ({@code SkFont_setEdging}, {@code SkFont_setSubpixel}, {@code SkFont_setHinting}), Gaussian blur
 * mask filters ({@code SkMaskFilter_MakeBlur}), and hardware sampling filters
 * ({@link SkSamplingOptions}: 16x/8x Anisotropic, Trilinear, Bicubic Catmull-Rom) with zero custom
 * CPU post-processing or redundant shader passes.
 */
public final class Skia2DRenderer implements AutoCloseable {

    public static final float BASE_REFERENCE_HEIGHT = 1440.0f;
    public static final float REFERENCE_FONT_SIZE = 36.0f;
    public static final float REFERENCE_TITLE_SIZE = 52.0f;
    public static final float BASE_MC_LINE_HEIGHT = 9.0f;
    public static final float FONT_SCALE = BASE_MC_LINE_HEIGHT / REFERENCE_FONT_SIZE;
    public static final ScopedValue<Double> SCOPED_SIGN_DISTANCE = ScopedValue.newInstance();
    private static final Skia2DRenderer INSTANCE = new Skia2DRenderer();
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
    private static final ThreadLocal<Double> CURRENT_SIGN_DISTANCE = ThreadLocal.withInitial(() -> 0.0);
    private final Arena engineArena = TbbArena.ofShared();
    private static final int SURFACE_SLOTS = net.chiretallyn.jing_zero.vulkan.VulkanContext.MAX_FRAMES_IN_FLIGHT;
    private final SkiaSurface[] rootSurfaces = new SkiaSurface[SURFACE_SLOTS];
    private final SkiaCanvas[] rootCanvases = new SkiaCanvas[SURFACE_SLOTS];
    private final boolean[] slotFrameDirty = new boolean[SURFACE_SLOTS];
    private int activeSurfaceSlot = 0;
    private SkiaSurface rootSurface = null;
    private SkiaCanvas rootCanvas = null;
    private int rootWidth = 0;
    private int rootHeight = 0;
    private MemorySegment fontRegular = MemorySegment.NULL;
    private MemorySegment fontBold = MemorySegment.NULL;
    private MemorySegment fontBlack = MemorySegment.NULL;
    private MemorySegment fontMedium = MemorySegment.NULL;
    private MemorySegment fontTitle = MemorySegment.NULL;
    private MemorySegment fontConcert = MemorySegment.NULL;
    private MemorySegment formatPaint = MemorySegment.NULL;
    private MemorySegment shadowPaint = MemorySegment.NULL;
    private MemorySegment vectorFillPaint = MemorySegment.NULL;
    private MemorySegment vectorStrokePaint = MemorySegment.NULL;
    private MemorySegment cachedBlurMaskFilter = MemorySegment.NULL;
    private float cachedBlurSigma = Float.NaN;
    private MemorySegment cachedDropShadowFilter = MemorySegment.NULL;
    private final float cachedDropShadowSigma = Float.NaN;
    private final int cachedDropShadowColor = 0;
    private SkiaSurface cachedChromeSurface = null;
    private MemorySegment cachedChromeSnapshot = MemorySegment.NULL;
    private String cachedChromeKey = "";
    private volatile boolean capturingBackdrop = false;
    private final SkiaTextBlobCache textBlobCache = new SkiaTextBlobCache(1024);
    private volatile boolean frameDirty = false;
    private volatile boolean fontsInitialized = false;
    private Skia2DRenderer() {
        initEngineResources();
    }

    public static Skia2DRenderer getInstance() {
        return INSTANCE;
    }

    public SkiaTextBlobCache getTextBlobCache() {
        return textBlobCache;
    }

    private static void setPaintColor(MemorySegment paint, int argb) {
        SkiaFastCanvas.paintSetARGB(paint.address(), (argb >>> 24) & 0xFF, (argb >>> 16) & 0xFF, (argb >>> 8) & 0xFF, argb & 0xFF);
    }

    private static int ensureAlphaIfOpaqueIntent(int argb) {
        return ((argb & 0xFF000000) == 0) ? (argb | 0xFF000000) : argb;
    }

    private static String sequenceToFormattedString(FormattedCharSequence sequence, int defaultColor) {
        StringBuilder sb = new StringBuilder();
        net.minecraft.network.chat.Style[] lastStyle = {null};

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
                if (style.isBold()) {
                    sb.append('\u00A7').append('l');
                }
                if (style.isItalic()) {
                    sb.append('\u00A7').append('o');
                }
                if (style.isUnderlined()) {
                    sb.append('\u00A7').append('n');
                }
                if (style.isStrikethrough()) {
                    sb.append('\u00A7').append('m');
                }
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
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        int best = -1;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < MC_COLORS.length; i++) {
            int cr = (MC_COLORS[i] >> 16) & 0xFF;
            int cg = (MC_COLORS[i] >> 8) & 0xFF;
            int cb = MC_COLORS[i] & 0xFF;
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

    private synchronized void initEngineResources() {
        if (fontsInitialized || !SkiaLoader.isLoaded()) {
            return;
        }
        try {
            SkiaFontSystem.init();

            if (this.fontRegular.equals(MemorySegment.NULL)) this.fontRegular = engineArena.allocate(64);
            if (this.fontBold.equals(MemorySegment.NULL)) this.fontBold = engineArena.allocate(64);
            if (this.fontBlack.equals(MemorySegment.NULL)) this.fontBlack = engineArena.allocate(64);
            if (this.fontMedium.equals(MemorySegment.NULL)) this.fontMedium = engineArena.allocate(64);
            if (this.fontTitle.equals(MemorySegment.NULL)) this.fontTitle = engineArena.allocate(64);
            if (this.fontConcert.equals(MemorySegment.NULL)) this.fontConcert = engineArena.allocate(64);

            this.formatPaint = createPaint(255, 255, 255, 255, false, 0f);
            this.shadowPaint = createPaint(255, 0, 0, 0, false, 0f);
            this.vectorFillPaint = createPaint(255, 255, 255, 255, false, 0f);
            this.vectorStrokePaint = createPaint(255, 255, 255, 255, true, 1.0f);

            setupReferenceFonts();
            this.fontsInitialized = true;
        } catch (Throwable ignored) {
        }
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
        MemorySegment tfBold = SkiaFontSystem.getTypeface("League Spartan", 700, false);
        MemorySegment tfMedium = SkiaFontSystem.getTypeface("League Spartan", 500, false);
        MemorySegment tfTitle = SkiaFontSystem.getTypeface("League Spartan", 900, false);
        MemorySegment tfConcert = SkiaFontSystem.getTypeface("Concert One", 700, false);

        initFont(fontRegular, tfRegular, REFERENCE_FONT_SIZE);
        initFont(fontBold, tfBold, REFERENCE_FONT_SIZE);
        initFont(fontBlack, tfTitle, REFERENCE_FONT_SIZE);
        initFont(fontMedium, tfMedium, REFERENCE_FONT_SIZE);
        initFont(fontTitle, tfTitle, REFERENCE_TITLE_SIZE);
        initFont(fontConcert, tfConcert, REFERENCE_FONT_SIZE + 4.0f);
    }

    private void initFont(MemorySegment font, MemorySegment typeface, float size) {
        if (typeface != null && !typeface.equals(MemorySegment.NULL)) {
            Skia.SkFont_setTypeface(font, typeface);
        }
        Skia.SkFont_setSize(font, size);
        Skia.SkFont_setScaleX(font, 1.0f);
        Skia.SkFont_setSubpixel(font, true);
        Skia.SkFont_setBaselineSnap(font, true);
        Skia.SkFont_setLinearMetrics(font, true);
        Skia.SkFont_setEdging(font, 1);  // Native Skia kAntiAlias
        Skia.SkFont_setHinting(font, 3); // Native Skia kFull hinting
        Skia.SkFont_setForceAutoHinting(font, false);
    }

    private int resolveCurrentSurfaceSlot() {
        try {
            var ctx = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance();
            if (ctx != null && ctx.isInitialized()) {
                return Math.floorMod(ctx.getCurrentFrame(), SURFACE_SLOTS);
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    public synchronized void ensureRootSurface(int width, int height) {
        int clampedW = Math.max(1, width);
        int clampedH = Math.max(1, height);
        int slot = resolveCurrentSurfaceSlot();
        this.activeSurfaceSlot = slot;
        boolean wantGpu = net.chiretallyn.skia.SkiaVulkanContext.isAvailable()
                && net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance().isInitialized();
        SkiaSurface curSlotSurf = rootSurfaces[slot];
        boolean dimsChanged = (rootWidth != clampedW || rootHeight != clampedH);
        boolean needsUpgrade = (curSlotSurf != null && wantGpu && !curSlotSurf.isGpuBacked());

        if (dimsChanged) {
            for (int i = 0; i < SURFACE_SLOTS; i++) {
                if (rootSurfaces[i] != null) {
                    final SkiaSurface oldSurf = rootSurfaces[i];
                    rootSurfaces[i] = null;
                    rootCanvases[i] = null;
                    slotFrameDirty[i] = false;
                    try {
                        var ctx = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance();
                        if (ctx != null && ctx.isInitialized() && oldSurf.isGpuBacked()) {
                            ctx.deferCleanup(oldSurf::close);
                        } else {
                            oldSurf.close();
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
            this.rootWidth = clampedW;
            this.rootHeight = clampedH;
            curSlotSurf = null;
            this.cachedChromeKey = "";
            if (!cachedChromeSnapshot.equals(MemorySegment.NULL)) {
                SkiaFastCanvas.refCntUnref(cachedChromeSnapshot.address());
                cachedChromeSnapshot = MemorySegment.NULL;
            }
            if (cachedChromeSurface != null) {
                try {
                    cachedChromeSurface.close();
                } catch (Throwable ignored) {
                }
                cachedChromeSurface = null;
            }
        }

        if (curSlotSurf == null || needsUpgrade) {
            if (curSlotSurf != null) {
                try {
                    curSlotSurf.close();
                } catch (Throwable ignored) {
                }
            }
            SkiaSurface created = null;
            if (wantGpu) {
                int vkFormat = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance().getSwapchainFormat();
                created = SkiaSurface.createVulkanRenderTarget(this.rootWidth, this.rootHeight, vkFormat);
            }
            SkiaSurface active = (created != null) ? created : new SkiaSurface(this.rootWidth, this.rootHeight);
            rootSurfaces[slot] = active;
            rootCanvases[slot] = active.getCanvas();
            slotFrameDirty[slot] = false;
            if (rootCanvases[slot] != null) {
                rootCanvases[slot].clear(0x00000000);
            }
        }
        this.rootSurface = rootSurfaces[slot];
        this.rootCanvas = rootCanvases[slot];
        this.frameDirty = slotFrameDirty[slot];
    }

    public SkiaSurface getRootSurface() {
        return rootSurface;
    }

    public boolean prepareOverlayForPresent(int acquiredImage, boolean vkReady) {
        int slot = resolveCurrentSurfaceSlot();
        SkiaSurface root = (rootSurfaces[slot] != null) ? rootSurfaces[slot] : this.rootSurface;
        if (root == null || !consumeDirtyFrame()) {
            return false;
        }
        if (vkReady && root.isGpuBacked() && net.chiretallyn.skia.SkiaVulkanContext.isAvailable()) {
            net.chiretallyn.skia.SkiaVulkanContext.setPendingSwapchainOverlay(root);
            net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge.getInstance().setSkiaOverlayActive(false);
        } else {
            java.lang.foreign.MemorySegment pixels = root.getPixelBuffer();
            var texMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
            if (pixels != null && !pixels.equals(java.lang.foreign.MemorySegment.NULL)
                    && vkReady && texMgr.isInitialized()) {
                texMgr.uploadSubImage(
                        net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.SKIA_2D_OVERLAY_TEX_ID,
                        0, 0, 0, root.getWidth(), root.getHeight(), 6408 /* GL_RGBA */, pixels.address());
                net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge.getInstance().setSkiaOverlayActive(true);
            }
        }
        return true;
    }

    public void clearOverlayAfterPresent() {
        // Double-buffered GPU Ganesh surfaces are cleared lazily at the start of their next frame slot
        // (after beginFrame waits on that slot's fence) so we never clear a surface while GPU reads it!
        int slot = resolveCurrentSurfaceSlot();
        SkiaSurface root = (rootSurfaces[slot] != null) ? rootSurfaces[slot] : this.rootSurface;
        if (root != null && !root.isGpuBacked() && root.getCanvas() != null) {
            if (root.getCanvas().getSaveCount() > 1) {
                root.getCanvas().restoreToCount(1);
            }
            root.getCanvas().resetMatrix();
            root.getCanvas().clear(0x00000000);
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Native Skia Anti-Aliased Vector UI Primitives
    // ─────────────────────────────────────────────────────────────────────────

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
        if (capturingBackdrop && rootCanvas != null) {
            if (rootCanvas.getSaveCount() > 1) {
                rootCanvas.restoreToCount(1);
            }
            return rootCanvas;
        }
        if (!fontsInitialized) {
            initEngineResources();
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getWindow() != null) {
            ensureRootSurface(mc.getWindow().getWidth(), mc.getWindow().getHeight());
        }
        if (rootCanvas == null || !fontsInitialized) return null;
        if (rootCanvas.getSaveCount() > 1) {
            rootCanvas.restoreToCount(1);
        }
        if (!slotFrameDirty[activeSurfaceSlot] && !frameDirty) {
            rootCanvas.resetMatrix();
            rootCanvas.clear(0x00000000);
            slotFrameDirty[activeSurfaceSlot] = true;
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
        int slot = activeSurfaceSlot;
        boolean dirty = slotFrameDirty[slot] || frameDirty;
        if (!dirty) return false;
        slotFrameDirty[slot] = false;
        frameDirty = false;
        return true;
    }

    public synchronized void clearRootCanvasForNextFrame() {
        if (rootCanvas != null) {
            rootCanvas.clear(0x00000000);
        }
        slotFrameDirty[activeSurfaceSlot] = false;
        frameDirty = false;
    }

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
            MemorySegment dropFilter = resolveDropShadowFilter(0f, 1.5f, 3.5f, 0x7800000F);
            if (dropFilter != null && !dropFilter.equals(MemorySegment.NULL)) {
                setPaintColor(vectorFillPaint, (fillArgb >>> 24) > 0 ? fillArgb : 0xFF00082E);
                Skia.SkPaint_setImageFilter(vectorFillPaint, dropFilter);
                if (r <= 0.1f) {
                    canvas.drawRect(x, y, x + w, y + h, vectorFillPaint);
                } else {
                    canvas.drawRoundRect(x, y, x + w, y + h, r, r, vectorFillPaint);
                }
                Skia.SkPaint_setImageFilter(vectorFillPaint, MemorySegment.NULL);
            } else {
                MemorySegment blurFilter = resolveGaussianBlurFilter(3.5f);
                setPaintColor(vectorFillPaint, 0x7000000F);
                boolean hasMask = blurFilter != null && !blurFilter.equals(MemorySegment.NULL);
                if (hasMask) {
                    SkiaFastCanvas.paintSetMaskFilter(vectorFillPaint.address(), blurFilter.address());
                }
                if (r <= 0.1f) {
                    canvas.drawRect(x - 1.5f, y - 0.5f, x + w + 1.5f, y + h + 2.5f, vectorFillPaint);
                } else {
                    canvas.drawRoundRect(x - 1.5f, y - 0.5f, x + w + 1.5f, y + h + 2.5f, r + 1.5f, r + 1.5f, vectorFillPaint);
                }
                if (hasMask) {
                    SkiaFastCanvas.paintSetMaskFilter(vectorFillPaint.address(), 0L);
                }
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
        if (w <= 0f || h <= 0f) return;
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();

        // ABI-SAFE vertical fade: SkVertices inherits non-virtual SkNVRefCnt<SkVertices> (no vptr) and
        // skia_java_bridge.dll does NOT export SkVertices_unref, so calling SkRefCntBase_unref on SkVertices
        // corrupted offset +8 and triggered SK_ABORT (0xc0000409). Use banded smooth SkCanvas drawRect strips
        // (zero native allocations, zero SkNVRefCnt leaks, 100% Ganesh GPU-batched).
        int effectiveSteps = Math.max(Math.max(1, steps), Math.min(24, Math.max(8, Math.round(h * s * 0.5f))));
        float stepH = h / (float) effectiveSteps;
        int a0 = (topArgb >>> 24) & 0xFF, r0 = (topArgb >>> 16) & 0xFF, g0 = (topArgb >>> 8) & 0xFF, b0 = topArgb & 0xFF;
        int a1 = (bottomArgb >>> 24) & 0xFF, r1 = (bottomArgb >>> 16) & 0xFF, g1 = (bottomArgb >>> 8) & 0xFF, b1 = bottomArgb & 0xFF;
        canvas.save();
        canvas.scale(s, s);
        for (int i = 0; i < effectiveSteps; i++) {
            float t = (effectiveSteps == 1) ? 0.5f : (float) i / (float) (effectiveSteps - 1);
            SkiaFastCanvas.paintSetARGB(vectorFillPaint.address(),
                    Math.round(a0 + (a1 - a0) * t),
                    Math.round(r0 + (r1 - r0) * t),
                    Math.round(g0 + (g1 - g0) * t),
                    Math.round(b0 + (b1 - b0) * t));
            canvas.drawRect(x, y + i * stepH, x + w, (i == effectiveSteps - 1) ? (y + h) : (y + (i + 1) * stepH), vectorFillPaint);
        }
        canvas.restore();
    }

    /**
     * Draws a batch of colored 2D quads/triangles safely without calling virtual {@code SkRefCntBase_unref}
     * on non-virtual {@code SkNVRefCnt<SkVertices>}.
     */
    public void drawVectorVerticesBatch(float[] xyPairs, int[] argbColors, int vertexCount, int mode) {
        if (xyPairs == null || argbColors == null || vertexCount < 3
                || xyPairs.length < vertexCount * 2 || argbColors.length < vertexCount) {
            return;
        }
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();
        canvas.save();
        canvas.scale(s, s);
        if (mode == 1 /* kTriangleStrip */ && vertexCount >= 4) {
            for (int i = 0; i + 3 < vertexCount; i += 2) {
                float x0 = Math.min(Math.min(xyPairs[i * 2], xyPairs[(i + 1) * 2]),
                        Math.min(xyPairs[(i + 2) * 2], xyPairs[(i + 3) * 2]));
                float x1 = Math.max(Math.max(xyPairs[i * 2], xyPairs[(i + 1) * 2]),
                        Math.max(xyPairs[(i + 2) * 2], xyPairs[(i + 3) * 2]));
                float y0 = Math.min(Math.min(xyPairs[i * 2 + 1], xyPairs[(i + 1) * 2 + 1]),
                        Math.min(xyPairs[(i + 2) * 2 + 1], xyPairs[(i + 3) * 2 + 1]));
                float y1 = Math.max(Math.max(xyPairs[i * 2 + 1], xyPairs[(i + 1) * 2 + 1]),
                        Math.max(xyPairs[(i + 2) * 2 + 1], xyPairs[(i + 3) * 2 + 1]));
                setPaintColor(vectorFillPaint, argbColors[i]);
                canvas.drawRect(x0, y0, x1, y1, vectorFillPaint);
            }
        } else {
            for (int i = 0; i + 2 < vertexCount; i += 3) {
                float x0 = Math.min(xyPairs[i * 2], Math.min(xyPairs[(i + 1) * 2], xyPairs[(i + 2) * 2]));
                float x1 = Math.max(xyPairs[i * 2], Math.max(xyPairs[(i + 1) * 2], xyPairs[(i + 2) * 2]));
                float y0 = Math.min(xyPairs[i * 2 + 1], Math.min(xyPairs[(i + 1) * 2 + 1], xyPairs[(i + 2) * 2 + 1]));
                float y1 = Math.max(xyPairs[i * 2 + 1], Math.max(xyPairs[(i + 1) * 2 + 1], xyPairs[(i + 2) * 2 + 1]));
                setPaintColor(vectorFillPaint, argbColors[i]);
                canvas.drawRect(x0, y0, x1, y1, vectorFillPaint);
            }
        }
        canvas.restore();
    }

    /**
     * Replays a cached static UI/HUD layer snapshot in one single Skia image blit, re-recording into an
     * offscreen {@link SkiaSurface} only when {@code cacheKey} or root surface dimensions change.
     */
    public boolean renderOrReplayCachedBackdrop(String cacheKey, Runnable staticDrawer) {
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null || cacheKey == null || staticDrawer == null || rootWidth <= 0 || rootHeight <= 0) {
            return false;
        }
        boolean wantGpu = net.chiretallyn.skia.SkiaVulkanContext.isAvailable()
                && net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance().isInitialized();
        String fullKey = cacheKey + ":" + rootWidth + "x" + rootHeight + "@" + getActiveGuiScale() + "|gpu=" + wantGpu;
        if (!fullKey.equals(cachedChromeKey) || cachedChromeSnapshot.equals(MemorySegment.NULL)) {
            if (!cachedChromeSnapshot.equals(MemorySegment.NULL)) {
                SkiaFastCanvas.refCntUnref(cachedChromeSnapshot.address());
                cachedChromeSnapshot = MemorySegment.NULL;
            }
            boolean backendMismatch = cachedChromeSurface != null && (cachedChromeSurface.isGpuBacked() != wantGpu);
            if (cachedChromeSurface == null
                    || backendMismatch
                    || cachedChromeSurface.getWidth() != rootWidth
                    || cachedChromeSurface.getHeight() != rootHeight) {
                if (cachedChromeSurface != null) {
                    try {
                        cachedChromeSurface.close();
                    } catch (Throwable ignored) {
                    }
                    cachedChromeSurface = null;
                }
                SkiaSurface gpuSurf = wantGpu
                        ? SkiaSurface.createVulkanRenderTarget(
                        rootWidth, rootHeight,
                        net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance().getSwapchainFormat())
                        : null;
                cachedChromeSurface = (gpuSurf != null) ? gpuSurf : new SkiaSurface(rootWidth, rootHeight);
            }
            SkiaCanvas prevCanvas = this.rootCanvas;
            boolean prevDirty = this.frameDirty;
            this.capturingBackdrop = true;
            try {
                SkiaCanvas bgCanvas = cachedChromeSurface.getCanvas();
                if (bgCanvas.getSaveCount() > 1) {
                    bgCanvas.restoreToCount(1);
                }
                bgCanvas.resetMatrix();
                bgCanvas.clear(0x00000000);
                this.rootCanvas = bgCanvas;
                this.frameDirty = true;
                staticDrawer.run();
                cachedChromeSnapshot = cachedChromeSurface.makeImageSnapshot();
                cachedChromeKey = (cachedChromeSnapshot != null && !cachedChromeSnapshot.equals(MemorySegment.NULL))
                        ? fullKey
                        : "";
            } finally {
                this.capturingBackdrop = false;
                this.rootCanvas = prevCanvas;
                this.frameDirty = prevDirty;
            }
        }
        if (cachedChromeSnapshot != null && !cachedChromeSnapshot.equals(MemorySegment.NULL)) {
            canvas.save();
            canvas.resetMatrix();
            canvas.drawImage(cachedChromeSnapshot, 0f, 0f, SkSamplingOptions.nearest(), MemorySegment.NULL);
            canvas.restore();
            slotFrameDirty[activeSurfaceSlot] = true;
            this.frameDirty = true;
            return true;
        }
        return false;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Native Skia Typography API
    // ─────────────────────────────────────────────────────────────────────────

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
            SkiaFastCanvas.paintSetMaskFilter(vectorFillPaint.address(), maskFilter.address());
        }
        if (radius > 0f) {
            canvas.drawRoundRect(x, y, x + w, y + h, radius, radius, vectorFillPaint);
        } else {
            canvas.drawRect(x, y, x + w, y + h, vectorFillPaint);
        }
        if (hasMask) {
            SkiaFastCanvas.paintSetMaskFilter(vectorFillPaint.address(), 0L);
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
            SkiaFastCanvas.paintSetMaskFilter(vectorFillPaint.address(), 0L);
            SkiaFastCanvas.refCntUnref(cachedBlurMaskFilter.address());
            cachedBlurMaskFilter = MemorySegment.NULL;
        }
        cachedBlurMaskFilter = Skia.SkMaskFilter_MakeBlur(0, sigma, true);
        cachedBlurSigma = sigma;
        return cachedBlurMaskFilter;
    }

    private MemorySegment resolveDropShadowFilter(float dx, float dy, float sigma, int shadowColor) {
        // SkImageFilters_DropShadow_2 in skia_java_bridge.dll dereferences non-null CropRect/input wrappers;
        // return NULL so drawVectorCard uses native SkMaskFilter_MakeBlur (resolveGaussianBlurFilter) safely.
        return MemorySegment.NULL;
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

    /**
     * Draws a crisp 45-degree rotated square (diamond) using canvas rotation (zero native SkPath/SkVertices alloc).
     */
    public void drawVectorDiamond(float cx, float cy, float halfDiag, int fillArgb, int borderArgb, float borderWidth) {
        if (halfDiag <= 0.25f) return;
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();
        float sideHalf = halfDiag * 0.70710677f;
        canvas.save();
        canvas.scale(s, s);
        canvas.translate(cx, cy);
        canvas.rotate(45.0f);
        if ((fillArgb >>> 24) > 0) {
            setPaintColor(vectorFillPaint, fillArgb);
            canvas.drawRect(-sideHalf, -sideHalf, sideHalf, sideHalf, vectorFillPaint);
        }
        if (borderWidth > 0f && (borderArgb >>> 24) > 0) {
            setPaintColor(vectorStrokePaint, borderArgb);
            SkiaFastCanvas.paintSetStrokeWidth(vectorStrokePaint.address(), borderWidth);
            canvas.drawRect(-sideHalf, -sideHalf, sideHalf, sideHalf, vectorStrokePaint);
        }
        canvas.restore();
    }

    /**
     * Draws a crisp horizontal left- or right-pointing triangular pointer notch merged onto a card edge
     * (zero native SkPath/SkVertices allocations, 100% ABI-safe).
     */
    public void drawVectorPointerArrow(float edgeX, float tipY, float arrowW, float halfH,
                                       boolean pointLeft, int fillArgb, int borderArgb, float borderWidth) {
        if (arrowW <= 0.5f || halfH <= 0.5f) return;
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return;
        float s = getActiveGuiScale();
        float tipX = pointLeft ? (edgeX - arrowW) : (edgeX + arrowW);
        canvas.save();
        canvas.scale(s, s);
        if ((fillArgb >>> 24) > 0) {
            setPaintColor(vectorFillPaint, fillArgb);
            int strips = Math.max(6, Math.round(halfH * 2.0f * s));
            float stepY = (halfH * 2.0f) / (float) strips;
            for (int i = 0; i < strips; i++) {
                float sy = (tipY - halfH) + (i + 0.5f) * stepY;
                float t = 1.0f - Math.min(1.0f, Math.abs(sy - tipY) / halfH);
                float span = arrowW * t;
                float x0 = pointLeft ? (edgeX - span) : edgeX;
                float x1 = pointLeft ? (edgeX + 1.0f) : (edgeX + span);
                float left = Math.min(x0, x1);
                float right = Math.max(x0, x1);
                canvas.drawRect(left, sy - stepY * 0.6f, right, sy + stepY * 0.6f, vectorFillPaint);
            }
        }
        if (borderWidth > 0f && (borderArgb >>> 24) > 0) {
            setPaintColor(vectorStrokePaint, borderArgb);
            SkiaFastCanvas.paintSetStrokeWidth(vectorStrokePaint.address(), borderWidth);
            SkiaFastCanvas.paintSetStrokeCap(vectorStrokePaint.address(), 1 /* kRound_Cap */);
            canvas.drawLine(edgeX, tipY - halfH, tipX, tipY, vectorStrokePaint);
            canvas.drawLine(tipX, tipY, edgeX, tipY + halfH, vectorStrokePaint);
        }
        canvas.restore();
    }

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

    public boolean drawVectorEmbeddedImageRect(String cacheKey, byte[] rawImageBytes, float x, float y, float w, float h, float alpha) {
        if (w <= 0f || h <= 0f || alpha <= 0.005f || rawImageBytes == null) return false;
        SkiaCanvas canvas = prepareScaledCanvas();
        if (canvas == null) return false;
        float s = getActiveGuiScale();
        return SkiaImagePipeline.getInstance().drawEmbeddedImageCover(canvas, cacheKey, rawImageBytes, x * s, y * s, w * s, h * s, alpha);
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
        float baselineY = y + 7.0f;

        canvas.save();
        canvas.scale(guiScale, guiScale);
        float width = renderFormattedInternal(canvas, shaped, x, baselineY, baseFont, argb, dropShadow);
        canvas.restore();
        return Math.round(width);
    }

    public int drawFormattedSequence(FormattedCharSequence sequence, float x, float y, int defaultColor, boolean dropShadow) {
        if (sequence == null) return 0;
        String rebuilt = sequenceToFormattedString(sequence, defaultColor);
        if (rebuilt.isEmpty()) return 0;
        return drawFormattedText(rebuilt, x, y, defaultColor, dropShadow);
    }

    public int measureFormattedSequenceWidth(FormattedCharSequence sequence) {
        if (sequence == null) return 0;
        String rebuilt = sequenceToFormattedString(sequence, 0xFFFFFFFF);
        if (rebuilt.isEmpty()) return 0;
        if (rebuilt.indexOf('\u00A7') < 0 && rebuilt.indexOf('§') < 0) {
            return Math.round(measureTextWidth(rebuilt, false));
        }
        float total = 0.0f;
        boolean bold = false;
        StringBuilder span = new StringBuilder();
        int len = rebuilt.length();
        for (int i = 0; i < len; i++) {
            char c = rebuilt.charAt(i);
            if ((c == '\u00A7' || c == '§') && i + 1 < len) {
                if (!span.isEmpty()) {
                    total += measureTextWidth(span.toString(), bold);
                    span.setLength(0);
                }
                char code = Character.toLowerCase(rebuilt.charAt(i + 1));
                i++;
                if (getColorIndex(code) >= 0 || code == 'r') {
                    bold = false;
                } else if (code == 'l') {
                    bold = true;
                }
            } else {
                span.append(c);
            }
        }
        if (!span.isEmpty()) {
            total += measureTextWidth(span.toString(), bold);
        }
        return Math.round(total);
    }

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
            return text.length() * 6.0f;
        }
        try {
            float refWidth = textBlobCache.measureWidth(font, 0.0f, shaped);
            return refWidth * FONT_SCALE;
        } catch (Throwable ignored) {
            return text.length() * 6.0f;
        }
    }

    public java.util.List<String> wrapLines(String text, float maxWidth) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        if (text == null || text.isEmpty()) return lines;
        float safeMaxW = Math.max(16.0f, maxWidth);
        String[] paragraphs = text.split("\\r?\\n", -1);
        for (String para : paragraphs) {
            String trimmed = para.trim();
            if (trimmed.isEmpty()) {
                lines.add("");
                continue;
            }
            String[] words = trimmed.split("\\s+");
            StringBuilder current = new StringBuilder();
            for (String word : words) {
                if (current.isEmpty()) {
                    appendWordWithFallbackBreak(lines, current, word, safeMaxW);
                } else {
                    String candidate = current + " " + word;
                    if (measureTextWidth(candidate) <= safeMaxW) {
                        current.append(' ').append(word);
                    } else {
                        lines.add(current.toString());
                        current.setLength(0);
                        appendWordWithFallbackBreak(lines, current, word, safeMaxW);
                    }
                }
            }
            if (!current.isEmpty()) {
                lines.add(current.toString());
            }
        }
        return lines;
    }

    private void appendWordWithFallbackBreak(java.util.List<String> outLines, StringBuilder current, String word, float maxWidth) {
        if (measureTextWidth(word) <= maxWidth) {
            current.append(word);
            return;
        }
        StringBuilder piece = new StringBuilder();
        for (int i = 0; i < word.length(); ) {
            int cp = word.codePointAt(i);
            int charCount = Character.charCount(cp);
            String chStr = word.substring(i, i + charCount);
            if (!piece.isEmpty() && measureTextWidth(piece + chStr) > maxWidth) {
                outLines.add(piece.toString());
                piece.setLength(0);
            }
            piece.append(chStr);
            i += charCount;
        }
        if (!piece.isEmpty()) {
            current.append(piece);
        }
    }

    private float renderFormattedInternal(SkiaCanvas canvas, String text, float x, float y,
                                          MemorySegment baseFont, int defaultColor, boolean shadow) {
        if (text.indexOf('\u00A7') < 0 && text.indexOf('§') < 0) {
            return drawSpan(canvas, text, x, y, baseFont, defaultColor, false, false, false, false, shadow);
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
                i++;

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
        float skewX = italic ? -0.22f : 0.0f;
        float spanWidth = 0f;

        int saveCount = canvas.getSaveCount();
        try {
            canvas.save();
            canvas.translate(x, y);
            canvas.scale(FONT_SCALE, FONT_SCALE);

            float shadowOffset = 1.0f / FONT_SCALE;
            MemorySegment activeShadowPaint = null;
            if (shadow) {
                int shadowColor = ((color & 0xFCFCFC) >> 2) | (color & 0xFF000000);
                if ((shadowColor >>> 24) == 0) {
                    shadowColor |= 0xFF000000;
                }
                setPaintColor(shadowPaint, shadowColor);
                activeShadowPaint = shadowPaint;
            }
            setPaintColor(formatPaint, color);

            float refWidth = textBlobCache.drawTextWithShadow(
                    canvas, font, skewX, text, 0f, 0f,
                    shadowOffset, shadowOffset, activeShadowPaint, formatPaint);
            spanWidth = refWidth * FONT_SCALE;

            if (refWidth > 0f) {
                float thickness = 1.0f / FONT_SCALE;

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
            }
        } catch (Throwable ignored) {
        } finally {
            canvas.restoreToCount(saveCount);
        }

        return spanWidth;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // 3D Sign Distance-Adaptive LOD & Native SkSamplingOptions
    // ─────────────────────────────────────────────────────────────────────────

    public double getCurrentSignDistance() {
        return SCOPED_SIGN_DISTANCE.isBound() ? SCOPED_SIGN_DISTANCE.get() : CURRENT_SIGN_DISTANCE.get();
    }

    public void setCurrentSignDistance(double distance) {
        CURRENT_SIGN_DISTANCE.set(distance);
    }

    public SkSamplingOptions getSignSamplingOptions() {
        return SkSamplingOptions.signText(getCurrentSignDistance());
    }

    public SkSamplingOptions getMenuSamplingOptions() {
        return SkSamplingOptions.menuTexture();
    }

    public SkSamplingOptions getFontSamplingOptions() {
        return SkSamplingOptions.fontGlyph();
    }

    @Override
    public void close() {
        textBlobCache.close();
        if (!cachedChromeSnapshot.equals(MemorySegment.NULL)) {
            SkiaFastCanvas.refCntUnref(cachedChromeSnapshot.address());
            cachedChromeSnapshot = MemorySegment.NULL;
        }
        if (cachedChromeSurface != null) {
            cachedChromeSurface.close();
            cachedChromeSurface = null;
        }
        if (cachedDropShadowFilter != null && !cachedDropShadowFilter.equals(MemorySegment.NULL)) {
            Skia.SkPaint_setImageFilter(vectorFillPaint, MemorySegment.NULL);
            SkiaFastCanvas.refCntUnref(cachedDropShadowFilter.address());
            cachedDropShadowFilter = MemorySegment.NULL;
        }
        if (cachedBlurMaskFilter != null && !cachedBlurMaskFilter.equals(MemorySegment.NULL)) {
            SkiaFastCanvas.paintSetMaskFilter(vectorFillPaint.address(), 0L);
            SkiaFastCanvas.refCntUnref(cachedBlurMaskFilter.address());
            cachedBlurMaskFilter = MemorySegment.NULL;
            cachedBlurSigma = Float.NaN;
        }
        for (int i = 0; i < SURFACE_SLOTS; i++) {
            if (rootSurfaces[i] != null) {
                rootSurfaces[i].close();
                rootSurfaces[i] = null;
                rootCanvases[i] = null;
                slotFrameDirty[i] = false;
            }
        }
        rootSurface = null;
        rootCanvas = null;
        engineArena.close();
    }
}
