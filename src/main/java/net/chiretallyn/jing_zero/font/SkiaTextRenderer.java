package net.chiretallyn.jing_zero.font;

import net.chiretallyn.jing_zero.ui.upqual2d.SkiaOmniUpqualifier;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

/**
 * <h1>SkiaTextRenderer</h1>
 * High-performance native bridge between Minecraft GUI text calls and
 * JingZero's root Skia Omni Upqualifier typography pipeline.
 * <p>
 * Decoupled from F3 overlay lifecycle; 100% available and active from early init.
 * Pure Project Panama FFM & GPU Skia vector font engine (ZERO LWJGL, ZERO AWT).
 */
public final class SkiaTextRenderer {

    private SkiaTextRenderer() {}

    // ─────────────────────────────────────────────────────────────────────────
    // Guard — Permanently Active & Immutable
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Returns {@code true} indicating the Skia typography engine is permanently active.
     */
    public static boolean isAvailable() {
        return true;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Public Typography API — Called directly by GuiGraphicsMixin
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Draw a plain or §-formatted String at (x, y) in screen coordinates.
     *
     * @param text       Raw text, may contain §-codes.
     * @param x          Screen X (GUI units).
     * @param y          Screen Y (GUI units, top of line).
     * @param color      Default ARGB color.
     * @param dropShadow Whether to draw 360° dark contour outline.
     * @return Pixel width of drawn text.
     */
    public static int drawFormattedString(String text, float x, float y, int color, boolean dropShadow) {
        if (text == null || text.isEmpty()) return 0;
        return SkiaOmniUpqualifier.getInstance().drawFormattedText(text, x, y, color, dropShadow);
    }

    /**
     * Draw a {@link FormattedCharSequence} at (x, y).
     *
     * @param sequence   Minecraft formatted character sequence.
     * @param x          Screen X (GUI units).
     * @param y          Screen Y (GUI units, top of line).
     * @param color      Default ARGB color.
     * @param dropShadow Whether to draw 360° dark contour outline.
     * @return Pixel width of drawn text.
     */
    public static int drawFormattedSequence(FormattedCharSequence sequence, float x, float y, int color, boolean dropShadow) {
        if (sequence == null) return 0;
        return SkiaOmniUpqualifier.getInstance().drawFormattedSequence(sequence, x, y, color, dropShadow);
    }

    /**
     * Draw word-wrapped {@link FormattedText}.
     *
     * @param text       Formatted text to wrap.
     * @param mcFont     Minecraft Font context for line splitting.
     * @param x          Screen X (GUI units).
     * @param y          Screen Y (GUI units, top of line).
     * @param lineWidth  Maximum line width in GUI units.
     * @param color      Default ARGB color.
     */
    public static void drawWordWrap(FormattedText text, Font mcFont, float x, float y, float lineWidth, int color) {
        if (text == null || mcFont == null) return;
        SkiaOmniUpqualifier.getInstance().drawWordWrap(text, mcFont, x, y, lineWidth, color);
    }

    /**
     * Measures width of a string in pixels via Skia.
     */
    public static float measureWidth(String text) {
        return SkiaOmniUpqualifier.getInstance().measureTextWidth(text);
    }
}
