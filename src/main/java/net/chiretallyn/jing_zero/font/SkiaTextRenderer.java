package net.chiretallyn.jing_zero.font;

import net.chiretallyn.jing_zero.ui.F3Overlay;
import net.chiretallyn.jing_zero.ui.TelemetryOverlay;

/**
 * SkiaTextRenderer — Static bridge between Minecraft's GUI text calls and
 * JingZero's Skia rendering pipeline.
 *
 * <p>GuiGraphicsMixin intercepts every {@code GuiGraphics.drawString(...)} call
 * and delegates here.  This renderer:
 * <ul>
 *   <li>Resolves the active {@link TelemetryOverlay} instance through {@link F3Overlay}.</li>
 *   <li>Converts Minecraft's {@code FormattedCharSequence} / {@link net.minecraft.network.chat.Style}
 *       segments back to a {@code §}-prefixed String understood by the Skia § parser.</li>
 *   <li>Delegates to {@link TelemetryOverlay#drawFormattedTextExternal} which shares the
 *       exact same § state-machine as the F3 overlay (colors, bold, italic, underline,
 *       strikethrough).</li>
 * </ul>
 *
 * <p><b>Thread safety:</b> Must only be called from the Minecraft render thread.
 */
public final class SkiaTextRenderer {

    private SkiaTextRenderer() {}

    // ─────────────────────────────────────────────────────────────────────────
    // Guard
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Returns {@code true} if the Skia pipeline is ready to draw text.
     * Guards against NPE on early frames (before first F3 render).
     */
    public static boolean isAvailable() {
        return F3Overlay.getTelemetryOverlay() != null;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Public API — called by GuiGraphicsMixin
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Draw a plain or §-formatted String at (x, y) in screen coordinates.
     *
     * @param text       Raw text, may contain §-codes.
     * @param x          Screen X (pixels).
     * @param y          Screen Y (pixels, text baseline).
     * @param color      Default ARGB color (upper 8 bits may be 0 → treated as 0xFF).
     * @param dropShadow Whether to draw 360° contour around glyphs.
     * @return Pixel width of drawn text (approximate).
     */
    public static int drawFormattedString(String text, float x, float y, int color, boolean dropShadow) {
        TelemetryOverlay overlay = F3Overlay.getTelemetryOverlay();
        if (overlay == null || text == null || text.isEmpty()) return 0;

        // Ensure alpha: vanilla often passes 0xRRGGBB with implicit FF alpha.
        int argb = ensureAlpha(color);

        float w = overlay.drawFormattedTextExternal(text, x, y, argb, dropShadow);
        return Math.round(w);
    }

    /**
     * Draw a {@link net.minecraft.util.FormattedCharSequence} at (x, y).
     * The sequence is iterated with {@link net.minecraft.util.StringDecomposer} to
     * reconstruct a §-annotated String, then fed to the Skia § parser.
     */
    public static int drawFormattedSequence(
            net.minecraft.util.FormattedCharSequence sequence,
            float x, float y, int color, boolean dropShadow) {

        TelemetryOverlay overlay = F3Overlay.getTelemetryOverlay();
        if (overlay == null || sequence == null) return 0;

        String rebuilt = sequenceToFormattedString(sequence, color);
        if (rebuilt.isEmpty()) return 0;

        int argb = ensureAlpha(color);
        float w = overlay.drawFormattedTextExternal(rebuilt, x, y, argb, dropShadow);
        return Math.round(w);
    }

    /**
     * Draw word-wrapped {@link net.minecraft.network.chat.FormattedText}.
     * Each line is decomposed and rendered individually.
     */
    public static void drawWordWrap(
            net.minecraft.network.chat.FormattedText text,
            net.minecraft.client.gui.Font mcFont,
            float x, float y, float lineWidth, int color) {

        TelemetryOverlay overlay = F3Overlay.getTelemetryOverlay();
        if (overlay == null || text == null) return;

        // Resolve visual lines using Minecraft's splitter so we respect lineWidth.
        java.util.List<net.minecraft.util.FormattedCharSequence> lines =
                mcFont.split(text, Math.round(lineWidth));

        int argb = ensureAlpha(color);
        float lineHeight = mcFont.lineHeight;
        float curY = y;
        for (net.minecraft.util.FormattedCharSequence line : lines) {
            String rebuilt = sequenceToFormattedString(line, color);
            overlay.drawFormattedTextExternal(rebuilt, x, curY, argb, true);
            curY += lineHeight;
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Internal helpers
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Iterates a {@code FormattedCharSequence} and reconstructs an equivalent
     * §-prefixed string so the existing § state-machine in {@link TelemetryOverlay}
     * can process it without any duplication.
     *
     * <p>Style changes between adjacent characters are emitted as §-codes.
     * If style is null or equal to the previous segment, no code is emitted.
     */
    private static String sequenceToFormattedString(
            net.minecraft.util.FormattedCharSequence sequence, int defaultColor) {

        StringBuilder sb = new StringBuilder();
        // Maintain last emitted style to avoid redundant §-codes.
        net.minecraft.network.chat.Style[] lastStyle = { null };

        sequence.accept((index, style, codePoint) -> {
            if (style != null && !style.equals(lastStyle[0])) {
                // Emit color code if color changed
                Integer textColor = style.getColor() != null ? style.getColor().getValue() : null;
                if (textColor != null) {
                    int colorIdx = nearestMcColorIndex(textColor);
                    if (colorIdx >= 0) {
                        sb.append('\u00A7');
                        sb.append(colorIndexToCode(colorIdx));
                    }
                }
                // Emit formatting modifiers
                if (Boolean.TRUE.equals(style.isBold()))          { sb.append('\u00A7').append('l'); }
                if (Boolean.TRUE.equals(style.isItalic()))        { sb.append('\u00A7').append('o'); }
                if (Boolean.TRUE.equals(style.isUnderlined()))    { sb.append('\u00A7').append('n'); }
                if (Boolean.TRUE.equals(style.isStrikethrough())) { sb.append('\u00A7').append('m'); }
                lastStyle[0] = style;
            }
            // Append the codepoint (handles supplementary characters)
            sb.appendCodePoint(codePoint);
            return true; // continue iteration
        });

        return sb.toString();
    }

    /** Minecraft's 16-color palette (must match TelemetryOverlay.MC_COLORS). */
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

    /**
     * Find the nearest standard MC palette index for an RGB value.
     * Returns -1 if no palette match within tolerance.
     */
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
        // Accept any nearest match (we'll use the real RGB in the overlay when no code matches)
        return bestDist <= 30000 ? best : -1;
    }

    private static char colorIndexToCode(int index) {
        return CODE_CHARS[index];
    }

    /**
     * Vanilla sometimes passes color with alpha=0 meaning "use full alpha".
     */
    private static int ensureAlpha(int color) {
        if ((color >>> 24) == 0 && color != 0) {
            return color | 0xFF000000;
        }
        return color;
    }
}
