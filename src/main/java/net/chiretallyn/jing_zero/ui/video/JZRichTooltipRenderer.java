package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rich 0.3-Second Hover Tooltip Balloon Renderer for JingZero UI Screens.
 * <p>
 * Features:
 * <ul>
 *   <li><b>0.3s Hover Dwell Timer &amp; 0.3s Smooth Fade-In / Fade-Out ({@link HoverTracker}):</b>
 *       Shows automatically after 300 ms of stable hover with silky 300 ms smoothstep entry and exit.</li>
 *   <li><b>Snug Viewport-Aware Free-Side Placement:</b> Positions directly beside the cursor tip (4 px offset)
 *       in the quadrant with free screen space and dynamically sizes width &amp; height.</li>
 *   <li><b>Bullet Lists &amp; Paragraphs:</b> Clean hanging indents and responsive wrapping.</li>
 *   <li><b>ASCII / Box-Drawing / CMD Diagrams:</b> Preserved monospace-style blocks ({@code ├─}, {@code └─}, {@code │}, {@code ┌─┐}, fenced code).</li>
 *   <li><b>Markdown Pipe Tables ({@code | A | B |} + {@code | :--- | :---: | ---: |} / {@code --:--:--}):</b>
 *       Rendered automatically as strict neutral grayscale grids with distinct header/row/column darkness and alignment/width rules.</li>
 * </ul>
 */
public final class JZRichTooltipRenderer {

    public static final long HOVER_DELAY_NANOS = 300_000_000L; // 0.3 seconds dwell before fade-in
    public static final long FADE_DURATION_NANOS = 300_000_000L; // 0.3 seconds smooth fade-in / fade-out
    public static final float CURSOR_OFFSET_PX = 4.0f; // Snug placement directly beside cursor tip

    // Warm Brown Skia Vector Tooltip Palette (100% procedural, zero textures)
    public static final int BROWN_BALLOON_TOP = 0xF52C1C12; // Rich mahogany-espresso top
    public static final int BROWN_BALLOON_BOT = 0xF519100A; // Deep umber bottom
    public static final int BROWN_BALLOON_BORDER = 0xFF6E4A2D; // Warm walnut outer rim
    public static final int BROWN_BALLOON_BEVEL = 0xFF9C7046; // Bronze inner bevel hairline
    public static final int BROWN_ACCENT_RIBBON = 0xFFB08152; // Top highlight ribbon
    public static final int BROWN_RIVET_BRASS = 0xFFC49A6C; // Corner brass rivets
    public static final int BROWN_TEXT_PRIMARY = 0xFFF2E6D6; // Warm parchment cream
    public static final int BROWN_TEXT_DIM = 0xFFD9C3A8; // Warm sand diagram text
    public static final int BROWN_BULLET_DOT = 0xFFCC9C6A; // Bronze-tan bullet marker
    public static final int BROWN_DIAGRAM_BG = 0xFF21150E; // Dark cocoa inset panel
    public static final int BROWN_DIAGRAM_BORDER = 0xFF6B482C; // Walnut diagram frame

    // Strict Standard Grayscale Palette for Markdown Tables (R == G == B)
    public static final int GRAY_BALLOON_BG = 0xF0181818;
    public static final int GRAY_BALLOON_BORDER = 0xFF707070;
    public static final int GRAY_BALLOON_INNER = 0xFF323232;
    public static final int GRAY_TEXT_PRIMARY = 0xFFEAEAEA;
    public static final int GRAY_TEXT_HEADER = 0xFFF5F5F5;
    public static final int GRAY_TEXT_DIM = 0xFFB8B8B8;
    public static final int GRAY_BULLET_DOT = 0xFFD0D0D0;
    public static final int GRAY_DIAGRAM_BG = 0xFF1F1F1F;
    public static final int GRAY_DIAGRAM_BORDER = 0xFF4A4A4A;
    public static final int GRAY_TABLE_OUTER = 0xFF6B6B6B;
    public static final int GRAY_TABLE_GRID = 0xFF474747;
    public static final int GRAY_TABLE_HEADER_DIV = 0xFF888888;
    public static final int GRAY_HEADER_BASE = 0xFF3A3A3A;
    public static final int GRAY_ROW_EVEN = 0xFF222222;
    public static final int GRAY_ROW_ODD = 0xFF2B2B2B;

    private static final float BALLOON_PAD_X = 11.0f;
    private static final float BALLOON_PAD_Y = 9.0f;
    private static final float LINE_H = 10.6f;
    private static final float TABLE_CELL_PAD_X = 6.0f;
    private static final float TABLE_ROW_H = 14.0f;

    private static final Pattern WIDTH_HINT = Pattern.compile("=([0-9]{2,3})");
    private static final Pattern SHADE_HINT = Pattern.compile("#([0-9]{1,3})");

    private JZRichTooltipRenderer() {
    }

    /**
     * Shared hover tracker helper used by Video and Audio settings screens.
     * Delays tooltip display for 500 ms (0.5 s) and suppresses when an open dropdown menu covers the cursor.
     */
    public static void updateHoverFromWidgets(
            HoverTracker tracker,
            List<AbstractWidget> rightWidgets,
            List<CyberDropdownWidget> openDropdowns,
            Function<AbstractWidget, String> descResolver,
            int mouseX,
            int mouseY
    ) {
        if (tracker == null) return;
        for (CyberDropdownWidget drop : openDropdowns) {
            if (drop.isOpen() && drop.isPopupMouseOver(mouseX, mouseY)) {
                tracker.clear();
                return;
            }
        }
        for (AbstractWidget w : rightWidgets) {
            if (w.visible
                    && mouseX >= w.getX() && mouseX < w.getX() + w.getWidth()
                    && mouseY >= w.getY() && mouseY < w.getY() + w.getHeight()) {
                String desc = descResolver.apply(w);
                tracker.update(w, desc, mouseX, mouseY);
                return;
            }
        }
        tracker.clear();
    }

    public static String defaultWidgetDescription(AbstractWidget widget) {
        if (widget instanceof CyberSliderWidget s) return s.getDescription();
        if (widget instanceof CyberSwitchWidget sw) return sw.getDescription();
        if (widget instanceof CyberDropdownWidget d) return d.getDescription();
        if (widget instanceof CyberHexInputWidget h) return h.getDescription();
        if (widget instanceof CyberCollapsibleGroupWidget g) return g.getDescription();
        return null;
    }

    public static void renderOverlayIfReady(
            Skia2DRenderer skia,
            GuiGraphics guiGraphics,
            Font font,
            HoverTracker tracker,
            int mouseX,
            int mouseY,
            int screenW,
            int screenH
    ) {
        if (tracker == null) return;
        tracker.tickAnimation(System.nanoTime());
        float alpha = tracker.getVisualAlpha();
        String text = tracker.getRenderedContent();
        if (text != null && !text.isEmpty() && alpha > 0.005f) {
            int anchorX = tracker.isReadyToShow() ? mouseX : tracker.getLastAnchorX(mouseX);
            int anchorY = tracker.isReadyToShow() ? mouseY : tracker.getLastAnchorY(mouseY);
            if (skia != null && skia.isVectorUiReady()) {
                renderSkiaTooltip(skia, text, anchorX, anchorY, screenW, screenH, alpha);
            } else {
                renderFallbackTooltip(guiGraphics, font, text, anchorX, anchorY, screenW, screenH, alpha);
            }
        }
    }

    /**
     * Parses Markdown-style rich tooltip markup into paragraphs, bullets, ASCII diagrams, and grayscale tables.
     */
    public static List<Block> parseBlocks(String rawText) {
        List<Block> blocks = new ArrayList<>();
        if (rawText == null || rawText.isBlank()) {
            return blocks;
        }
        String[] rawLines = rawText.replace("\r\n", "\n").split("\n", -1);
        int i = 0;
        while (i < rawLines.length) {
            String line = rawLines[i];
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                i++;
                continue;
            }

            // 1. Fenced diagram / code block ```
            if (trimmed.startsWith("```")) {
                List<String> diagLines = new ArrayList<>();
                i++;
                while (i < rawLines.length && !rawLines[i].trim().startsWith("```")) {
                    diagLines.add(rawLines[i]);
                    i++;
                }
                if (i < rawLines.length) i++;
                if (!diagLines.isEmpty()) {
                    blocks.add(new DiagramBlock(diagLines));
                }
                continue;
            }

            // 2. Markdown Pipe / Separator Table (e.g. | Col1 | Col2 | + | :--- | :---: | or --:--:--)
            if (isTableHeaderCandidate(trimmed, (i + 1 < rawLines.length) ? rawLines[i + 1].trim() : null)) {
                List<String> headers = splitTableRow(trimmed);
                String sepLine = rawLines[i + 1].trim();
                List<ColumnSpec> specs = parseSeparatorSpecs(sepLine, headers.size());
                List<List<String>> rows = new ArrayList<>();
                i += 2;
                while (i < rawLines.length) {
                    String rowTrim = rawLines[i].trim();
                    if (rowTrim.isEmpty() || !looksLikeTableRow(rowTrim)) {
                        break;
                    }
                    rows.add(normalizeRowCells(splitTableRow(rowTrim), headers.size()));
                    i++;
                }
                blocks.add(new TableBlock(headers, rows, specs));
                continue;
            }

            // 3. Unfenced ASCII / CMD / Box-Drawing Diagram block
            if (isDiagramLine(line)) {
                List<String> diagLines = new ArrayList<>();
                while (i < rawLines.length && (isDiagramLine(rawLines[i]) || isContinuationPipeDiagram(rawLines[i], diagLines))) {
                    diagLines.add(rawLines[i]);
                    i++;
                }
                blocks.add(new DiagramBlock(diagLines));
                continue;
            }

            // 4. Bullet list item (•, -, *)
            if (isBulletLine(trimmed)) {
                String bulletText = trimmed.substring(1).trim();
                blocks.add(new BulletBlock(bulletText));
                i++;
                continue;
            }

            // 5. Regular prose paragraph (coalesce consecutive plain lines separated by single \n? keep explicit line breaks clean)
            StringBuilder para = new StringBuilder(trimmed);
            i++;
            while (i < rawLines.length) {
                String nxt = rawLines[i];
                String nxtTrim = nxt.trim();
                if (nxtTrim.isEmpty()
                        || nxtTrim.startsWith("```")
                        || isBulletLine(nxtTrim)
                        || isDiagramLine(nxt)
                        || isTableHeaderCandidate(nxtTrim, (i + 1 < rawLines.length) ? rawLines[i + 1].trim() : null)) {
                    break;
                }
                para.append(' ').append(nxtTrim);
                i++;
            }
            blocks.add(new ParagraphBlock(para.toString()));
        }
        return blocks;
    }

    private static boolean isBulletLine(String trimmed) {
        return (trimmed.startsWith("• ") || trimmed.startsWith("- ") || trimmed.startsWith("* "))
                && !trimmed.startsWith("--");
    }

    private static boolean isDiagramLine(String line) {
        if (line == null) return false;
        String t = line.trim();
        if (t.isEmpty()) return false;
        if (t.startsWith("├─") || t.startsWith("└─") || t.startsWith("│")
                || t.startsWith("┌") || t.startsWith("╔") || t.startsWith("└") || t.startsWith("╚")
                || t.startsWith("+--") || t.startsWith("|--")) {
            return true;
        }
        return t.contains("──>") || t.contains("-->") || t.contains("==>")
                || (t.contains("[") && t.contains("]") && (t.contains("->") || t.contains("│") || t.contains("─")));
    }

    private static boolean isContinuationPipeDiagram(String line, List<String> diagLines) {
        if (line == null || diagLines.isEmpty()) return false;
        String t = line.trim();
        return t.startsWith("│") || t.startsWith("|   ") || t.startsWith("└") || t.startsWith("├");
    }

    private static boolean looksLikeTableRow(String trimmed) {
        return trimmed.contains("|") && !isSeparatorLine(trimmed);
    }

    private static boolean isTableHeaderCandidate(String headerTrim, String nextTrim) {
        if (headerTrim == null || nextTrim == null) return false;
        if (!headerTrim.contains("|")) return false;
        return isSeparatorLine(nextTrim);
    }

    public static boolean isSeparatorLine(String trimmed) {
        if (trimmed == null || trimmed.isEmpty()) return false;
        if (!trimmed.contains("-")) return false;
        // Supports standard "| :--- | :---: | ---: |", "---|---|---", "--:--:--", "|:---=90#15|:---:|"
        String check = trimmed.replace('|', ' ').replace(':', ' ').replace('-', ' ').trim();
        if (check.isEmpty()) {
            return trimmed.contains("|") || trimmed.contains("--:--") || trimmed.matches(".*-{2,}.*");
        }
        // Also allow optional width/shade markers (=digits, #digits) inside separator cells
        String strippedHints = trimmed.replaceAll("=[0-9]{2,3}", "").replaceAll("#[0-9]{1,3}", "");
        String checkHints = strippedHints.replace('|', ' ').replace(':', ' ').replace('-', ' ').trim();
        return checkHints.isEmpty() && strippedHints.contains("-");
    }

    private static List<String> splitTableRow(String line) {
        String s = line.trim();
        if (s.startsWith("|")) s = s.substring(1);
        if (s.endsWith("|")) s = s.substring(0, s.length() - 1);
        String[] parts = s.split("\\|", -1);
        List<String> out = new ArrayList<>(parts.length);
        for (String p : parts) {
            out.add(p.trim());
        }
        return out;
    }

    private static List<ColumnSpec> parseSeparatorSpecs(String sepLine, int colCount) {
        List<String> tokens;
        if (sepLine.contains("|")) {
            tokens = splitTableRow(sepLine);
        } else {
            // Handle "--:--:--" compact style separated by ":" when no pipes are present
            tokens = Arrays.asList(sepLine.trim().split(":", -1));
        }
        List<ColumnSpec> specs = new ArrayList<>(colCount);
        for (int c = 0; c < colCount; c++) {
            String tok = (c < tokens.size()) ? tokens.get(c).trim() : "---";
            String alignTok = tok.replaceAll("=[0-9]{2,3}", "").replaceAll("#[0-9]{1,3}", "").trim();
            boolean leftColon = alignTok.startsWith(":");
            boolean rightColon = alignTok.endsWith(":");
            ColAlign align = (leftColon && rightColon) ? ColAlign.CENTER
                    : (rightColon ? ColAlign.RIGHT : ColAlign.LEFT);

            int minW = 0;
            Matcher wm = WIDTH_HINT.matcher(tok);
            if (wm.find()) {
                minW = Math.max(24, Math.min(240, Integer.parseInt(wm.group(1))));
            }
            int shadeOffset = (c % 2 == 1) ? -6 : 0; // Subtle neutral column darkness alternation by default
            Matcher sm = SHADE_HINT.matcher(tok);
            if (sm.find()) {
                int pct = Math.max(0, Math.min(40, Integer.parseInt(sm.group(1))));
                shadeOffset = -pct;
            }
            specs.add(new ColumnSpec(align, minW, shadeOffset));
        }
        return specs;
    }

    private static List<String> normalizeRowCells(List<String> cells, int colCount) {
        List<String> norm = new ArrayList<>(colCount);
        for (int c = 0; c < colCount; c++) {
            norm.add(c < cells.size() ? cells.get(c) : "");
        }
        return norm;
    }

    /**
     * Computes dynamic balloon size &amp; free-side viewport placement beside the mouse cursor.
     */
    public static TooltipLayout computeLayout(
            String rawText,
            int mouseX,
            int mouseY,
            int screenW,
            int screenH,
            TextMeasurer measurer
    ) {
        List<Block> blocks = parseBlocks(rawText);
        if (blocks.isEmpty()) {
            return new TooltipLayout(0, 0, 0, 0, 0, List.of());
        }

        float maxScreenAllowedW = Math.max(180.0f, screenW - 20.0f);
        float baseProseW = Math.min(420.0f, Math.max(230.0f, screenW * 0.44f));
        float requiredMinContentW = 190.0f;

        // Pass 1: find intrinsic table / diagram widths to allow dynamic balloon expansion
        for (Block b : blocks) {
            if (b instanceof DiagramBlock(List<String> lines)) {
                for (String dl : lines) {
                    requiredMinContentW = Math.max(requiredMinContentW, measurer.measure(dl, false) + 14.0f);
                }
            } else if (b instanceof TableBlock tb) {
                float sumCols = computeNaturalTableWidth(tb, measurer, maxScreenAllowedW - BALLOON_PAD_X * 2.0f);
                requiredMinContentW = Math.max(requiredMinContentW, sumCols);
            }
        }

        float targetContentW = Math.min(maxScreenAllowedW - BALLOON_PAD_X * 2.0f,
                Math.max(baseProseW - BALLOON_PAD_X * 2.0f, requiredMinContentW));
        targetContentW = Math.max(150.0f, targetContentW);

        // Pass 2: measure every block cleanly
        List<MeasuredBlock> measured = new ArrayList<>(blocks.size());
        float totalContentH = 0.0f;
        for (int idx = 0; idx < blocks.size(); idx++) {
            Block b = blocks.get(idx);
            if (idx > 0) {
                totalContentH += 5.0f;
            }
            if (b instanceof ParagraphBlock(String text1)) {
                List<String> lines = measurer.wrap(text1, targetContentW);
                float h = Math.max(LINE_H, lines.size() * LINE_H);
                measured.add(new MeasuredText(lines, h));
                totalContentH += h;
            } else if (b instanceof BulletBlock(String text)) {
                List<String> lines = measurer.wrap(text, Math.max(80.0f, targetContentW - 11.0f));
                float h = Math.max(LINE_H, lines.size() * LINE_H);
                measured.add(new MeasuredBullet(lines, h));
                totalContentH += h;
            } else if (b instanceof DiagramBlock(List<String> lines)) {
                float boxW = targetContentW;
                float h = Math.max(14.0f, lines.size() * 10.2f + 8.0f);
                measured.add(new MeasuredDiagram(lines, boxW, h));
                totalContentH += h;
            } else if (b instanceof TableBlock tb) {
                MeasuredTable mt = layoutTable(tb, measurer, targetContentW);
                measured.add(mt);
                totalContentH += mt.height();
            }
        }

        float balloonW = Math.min(maxScreenAllowedW, targetContentW + BALLOON_PAD_X * 2.0f);
        float balloonH = Math.min(screenH - 12.0f, totalContentH + BALLOON_PAD_Y * 2.0f);

        // Free-side quadrant selection around mouse cursor
        float[] pos = chooseFreeSidePosition(mouseX, mouseY, balloonW, balloonH, screenW, screenH);
        return new TooltipLayout(pos[0], pos[1], balloonW, balloonH, targetContentW, measured);
    }

    private static float computeNaturalTableWidth(TableBlock tb, TextMeasurer measurer, float maxAllowed) {
        int cols = tb.headers().size();
        float sum = 0.0f;
        for (int c = 0; c < cols; c++) {
            float w = measurer.measure(tb.headers().get(c), true) + TABLE_CELL_PAD_X * 2.0f;
            if (c < tb.specs().size() && tb.specs().get(c).minWidthPx() > 0) {
                w = Math.max(w, tb.specs().get(c).minWidthPx());
            }
            for (List<String> row : tb.rows()) {
                w = Math.max(w, measurer.measure(row.get(c), false) + TABLE_CELL_PAD_X * 2.0f);
            }
            sum += w;
        }
        return Math.min(maxAllowed, sum);
    }

    private static MeasuredTable layoutTable(TableBlock tb, TextMeasurer measurer, float maxW) {
        int cols = tb.headers().size();
        float[] colWidths = new float[cols];
        float naturalSum = 0.0f;
        for (int c = 0; c < cols; c++) {
            float w = measurer.measure(tb.headers().get(c), true) + TABLE_CELL_PAD_X * 2.0f;
            if (c < tb.specs().size() && tb.specs().get(c).minWidthPx() > 0) {
                w = Math.max(w, tb.specs().get(c).minWidthPx());
            }
            for (List<String> row : tb.rows()) {
                w = Math.max(w, measurer.measure(row.get(c), false) + TABLE_CELL_PAD_X * 2.0f);
            }
            colWidths[c] = Math.max(30.0f, w);
            naturalSum += colWidths[c];
        }
        float finalW;
        if (naturalSum > maxW && naturalSum > 0f) {
            float scale = maxW / naturalSum;
            finalW = 0f;
            for (int c = 0; c < cols; c++) {
                colWidths[c] = Math.max(24.0f, colWidths[c] * scale);
                finalW += colWidths[c];
            }
        } else {
            finalW = naturalSum;
        }
        float totalH = (1 + tb.rows().size()) * TABLE_ROW_H;
        return new MeasuredTable(tb.headers(), tb.rows(), tb.specs(), colWidths, finalW, totalH);
    }

    public static float[] chooseFreeSidePosition(
            int mouseX,
            int mouseY,
            float boxW,
            float boxH,
            int screenW,
            int screenH
    ) {
        float margin = 8.0f;
        float offset = CURSOR_OFFSET_PX;
        float[][] candidates = {
                {mouseX + offset, mouseY + offset},                // Bottom-Right (snug to cursor)
                {mouseX - boxW - offset, mouseY + offset},         // Bottom-Left
                {mouseX + offset, mouseY - boxH - offset},         // Top-Right
                {mouseX - boxW - offset, mouseY - boxH - offset}   // Top-Left
        };
        for (float[] cand : candidates) {
            if (cand[0] >= margin
                    && cand[1] >= margin
                    && cand[0] + boxW <= screenW - margin
                    && cand[1] + boxH <= screenH - margin) {
                return cand;
            }
        }
        // Pick horizontally clear side of cursor if height is tight, then clamp vertically
        float rx = (mouseX + offset + boxW <= screenW - margin)
                ? (mouseX + offset)
                : Math.max(margin, mouseX - boxW - offset);
        rx = Math.max(margin, Math.min(rx, Math.max(margin, screenW - boxW - margin)));
        float ry = Math.max(margin, Math.min(mouseY + offset, Math.max(margin, screenH - boxH - margin)));
        return new float[]{rx, ry};
    }

    public static int shiftGrayscale(int argb, int delta) {
        int a = (argb >>> 24) & 0xFF;
        int g = (argb >>> 16) & 0xFF;
        int shifted = Math.max(12, Math.min(245, g + delta));
        return (a << 24) | (shifted << 16) | (shifted << 8) | shifted;
    }

    public static void renderSkiaTooltip(
            Skia2DRenderer skia,
            String rawText,
            int mouseX,
            int mouseY,
            int screenW,
            int screenH
    ) {
        renderSkiaTooltip(skia, rawText, mouseX, mouseY, screenW, screenH, 1.0f);
    }

    public static void renderSkiaTooltip(
            Skia2DRenderer skia,
            String rawText,
            int mouseX,
            int mouseY,
            int screenW,
            int screenH,
            float alpha
    ) {
        float a = JZUiAnimator.clamp01(alpha);
        if (skia == null || rawText == null || rawText.isBlank() || a <= 0.005f) {
            return;
        }
        TooltipLayout layout = computeLayout(rawText, mouseX, mouseY, screenW, screenH, new TextMeasurer() {
            @Override
            public float measure(String text, boolean bold) {
                return skia.measureTextWidth(text, bold);
            }

            @Override
            public List<String> wrap(String text, float maxWidth) {
                return skia.wrapLines(text, maxWidth);
            }
        });
        if (layout.blocks().isEmpty() || layout.width() <= 0f) {
            return;
        }

        // Subtle 2.5px vertical glide-in coupled with smoothstep alpha
        float bx = layout.x();
        float by = layout.y() + (1.0f - a) * 2.5f;
        float bw = layout.width();
        float bh = layout.height();

        int bgBot = JZUiAnimator.scaleAlpha(BROWN_BALLOON_BOT, a);
        int bgTop = JZUiAnimator.scaleAlpha(BROWN_BALLOON_TOP, a);
        int borderCol = JZUiAnimator.scaleAlpha(BROWN_BALLOON_BORDER, a);
        int bevelCol = JZUiAnimator.scaleAlpha(BROWN_BALLOON_BEVEL, a);
        int ribbonCol = JZUiAnimator.scaleAlpha(BROWN_ACCENT_RIBBON, a);
        int rivetCol = JZUiAnimator.scaleAlpha(BROWN_RIVET_BRASS, a);
        int textPrimary = JZUiAnimator.scaleAlpha(BROWN_TEXT_PRIMARY, a);
        int textDim = JZUiAnimator.scaleAlpha(BROWN_TEXT_DIM, a);
        int bulletDot = JZUiAnimator.scaleAlpha(BROWN_BULLET_DOT, a);
        int diagBg = JZUiAnimator.scaleAlpha(BROWN_DIAGRAM_BG, a);
        int diagBorder = JZUiAnimator.scaleAlpha(BROWN_DIAGRAM_BORDER, a);
        boolean drawShadow = a >= 0.35f;

        // 100% Procedural Brown Skia Vector Tooltip Frame (zero textures)
        skia.drawVectorCard(bx, by, bw, bh, 6.0f, bgBot, borderCol, 1.35f, drawShadow);
        skia.drawVectorVerticalFade(bx + 2.0f, by + 2.0f, Math.max(0f, bw - 4.0f), Math.max(0f, bh - 4.0f),
                bgTop, bgBot, 12);
        skia.drawVectorRoundRectOutline(bx + 2.0f, by + 2.0f, Math.max(0f, bw - 4.0f), Math.max(0f, bh - 4.0f),
                4.5f, bevelCol, 0.85f);
        // Subtle warm bronze top accent bar + corner rivets
        skia.drawVectorLine(bx + 8.0f, by + 2.2f, bx + bw - 8.0f, by + 2.2f, ribbonCol, 1.15f);
        skia.drawVectorCircle(bx + 5.0f, by + 5.0f, 1.15f, rivetCol, 0, 0f);
        skia.drawVectorCircle(bx + bw - 5.0f, by + 5.0f, 1.15f, rivetCol, 0, 0f);
        skia.drawVectorCircle(bx + 5.0f, by + bh - 5.0f, 1.15f, rivetCol, 0, 0f);
        skia.drawVectorCircle(bx + bw - 5.0f, by + bh - 5.0f, 1.15f, rivetCol, 0, 0f);

        float curX = bx + BALLOON_PAD_X;
        float curY = by + BALLOON_PAD_Y;
        float maxClipBot = by + bh - BALLOON_PAD_Y + 2.0f;

        for (int bIdx = 0; bIdx < layout.blocks().size(); bIdx++) {
            if (bIdx > 0) curY += 5.0f;
            if (curY >= maxClipBot) break;
            MeasuredBlock mb = layout.blocks().get(bIdx);

            if (mb instanceof MeasuredText mt) {
                for (String line : mt.lines()) {
                    if (curY + LINE_H > maxClipBot) break;
                    skia.drawText(line, curX, curY, textPrimary, false, drawShadow);
                    curY += LINE_H;
                }
            } else if (mb instanceof MeasuredBullet mbul) {
                skia.drawVectorRoundRect(curX + 1.5f, curY + 3.0f, 3.5f, 3.5f, 1.0f, bulletDot);
                for (String line : mbul.lines()) {
                    if (curY + LINE_H > maxClipBot) break;
                    skia.drawText(line, curX + 10.5f, curY, textPrimary, false, drawShadow);
                    curY += LINE_H;
                }
            } else if (mb instanceof MeasuredDiagram(List<String> lines, float boxWidth, float height)) {
                float boxH = Math.min(height, Math.max(12.0f, maxClipBot - curY));
                skia.drawVectorCard(curX, curY, boxWidth, boxH, 4.0f,
                        diagBg, diagBorder, 0.9f, false);
                float dy = curY + 4.0f;
                for (String dl : lines) {
                    if (dy + 9.5f > curY + boxH - 2.0f) break;
                    String fit = skia.truncateToWidth(dl, boxWidth - 10.0f, false);
                    skia.drawText(fit, curX + 5.0f, dy, textDim, false, false);
                    dy += 10.2f;
                }
                curY += boxH;
            } else if (mb instanceof MeasuredTable mtbl) {
                renderSkiaTable(skia, mtbl, curX, curY, maxClipBot, a);
                curY += mtbl.height();
            }
        }
    }

    private static void renderSkiaTable(Skia2DRenderer skia, MeasuredTable tbl, float x, float y, float maxClipBot, float alpha) {
        int cols = tbl.headers().size();
        float w = tbl.totalWidth();
        float h = Math.min(tbl.height(), Math.max(TABLE_ROW_H, maxClipBot - y));
        int visibleTotalRows = Math.max(1, (int) Math.floor(h / TABLE_ROW_H));
        boolean drawShadow = alpha >= 0.35f;

        // 1. Draw cell backgrounds per column & row (pure grayscale contrast)
        for (int r = 0; r < visibleTotalRows; r++) {
            boolean isHeader = (r == 0);
            int baseRowGray = isHeader ? GRAY_HEADER_BASE : ((r % 2 == 1) ? GRAY_ROW_EVEN : GRAY_ROW_ODD);
            float ry = y + r * TABLE_ROW_H;
            float cx = x;
            for (int c = 0; c < cols; c++) {
                float cw = tbl.colWidths()[c];
                int colOffset = (c < tbl.specs().size()) ? tbl.specs().get(c).colDarknessOffset() : 0;
                int cellBg = JZUiAnimator.scaleAlpha(shiftGrayscale(baseRowGray, colOffset), alpha);
                skia.drawVectorRect(cx, ry, cw, TABLE_ROW_H, cellBg);
                cx += cw;
            }
        }

        // 2. Vertical column separators + Horizontal row lines (rect-drawn to avoid round stroke cap protrusion)
        int gridCol = JZUiAnimator.scaleAlpha(GRAY_TABLE_GRID, alpha);
        int hdrDivCol = JZUiAnimator.scaleAlpha(GRAY_TABLE_HEADER_DIV, alpha);
        float totalH = visibleTotalRows * TABLE_ROW_H;
        float cxLine = x;
        for (int c = 1; c < cols; c++) {
            cxLine += tbl.colWidths()[c - 1];
            skia.drawVectorRect(cxLine - 0.425f, y + 0.5f, 0.85f, Math.max(1.0f, totalH - 1.0f), gridCol);
        }
        for (int r = 1; r < visibleTotalRows; r++) {
            float ry = y + r * TABLE_ROW_H;
            int lineCol = (r == 1) ? hdrDivCol : gridCol;
            float stroke = (r == 1) ? 1.25f : 0.80f;
            skia.drawVectorRect(x + 0.75f, ry - stroke * 0.5f, Math.max(1.0f, w - 1.5f), stroke, lineCol);
        }

        // 3. Outer grayscale frame
        skia.drawVectorRoundRectOutline(x, y, w, totalH, 2.0f,
                JZUiAnimator.scaleAlpha(GRAY_TABLE_OUTER, alpha), 1.0f);

        // 4. Aligned text cells
        for (int r = 0; r < visibleTotalRows; r++) {
            boolean isHeader = (r == 0);
            List<String> rowCells = isHeader ? tbl.headers() : tbl.rows().get(r - 1);
            float textY = y + r * TABLE_ROW_H + 3.0f;
            int textColor = JZUiAnimator.scaleAlpha(isHeader ? GRAY_TEXT_HEADER : GRAY_TEXT_PRIMARY, alpha);
            float cx = x;
            for (int c = 0; c < cols; c++) {
                float cw = tbl.colWidths()[c];
                String rawCell = (c < rowCells.size()) ? rowCells.get(c) : "";
                String fit = skia.truncateToWidth(rawCell, cw - TABLE_CELL_PAD_X * 2.0f, isHeader);
                ColAlign align = (c < tbl.specs().size()) ? tbl.specs().get(c).align() : ColAlign.LEFT;
                float textW = skia.measureTextWidth(fit, isHeader);
                float tx = switch (align) {
                    case CENTER -> cx + (cw - textW) * 0.5f;
                    case RIGHT -> cx + cw - TABLE_CELL_PAD_X - textW;
                    case LEFT -> cx + TABLE_CELL_PAD_X;
                };
                skia.drawText(fit, tx, textY, textColor, isHeader, drawShadow);
                cx += cw;
            }
        }
    }

    public static void renderFallbackTooltip(
            GuiGraphics guiGraphics,
            Font font,
            String rawText,
            int mouseX,
            int mouseY,
            int screenW,
            int screenH
    ) {
        renderFallbackTooltip(guiGraphics, font, rawText, mouseX, mouseY, screenW, screenH, 1.0f);
    }

    public static void renderFallbackTooltip(
            GuiGraphics guiGraphics,
            Font font,
            String rawText,
            int mouseX,
            int mouseY,
            int screenW,
            int screenH,
            float alpha
    ) {
        float a = JZUiAnimator.clamp01(alpha);
        if (guiGraphics == null || font == null || rawText == null || rawText.isBlank() || a <= 0.005f) {
            return;
        }
        TooltipLayout layout = computeLayout(rawText, mouseX, mouseY, screenW, screenH, new TextMeasurer() {
            @Override
            public float measure(String text, boolean bold) {
                return font.width(text);
            }

            @Override
            public List<String> wrap(String text, float maxWidth) {
                var split = font.split(Component.literal(text), Math.max(20, Math.round(maxWidth)));
                List<String> out = new ArrayList<>(split.size());
                String[] words = text.split("\\s+");
                StringBuilder cur = new StringBuilder();
                for (String w : words) {
                    if (cur.isEmpty()) {
                        cur.append(w);
                    } else if (font.width(cur + " " + w) <= maxWidth) {
                        cur.append(' ').append(w);
                    } else {
                        out.add(cur.toString());
                        cur.setLength(0);
                        cur.append(w);
                    }
                }
                if (!cur.isEmpty()) out.add(cur.toString());
                return out;
            }
        });
        if (layout.blocks().isEmpty()) return;

        int bx = Math.round(layout.x());
        int by = Math.round(layout.y() + (1.0f - a) * 2.5f);
        int bw = Math.round(layout.width());
        int bh = Math.round(layout.height());
        int textPrim = JZUiAnimator.scaleAlpha(BROWN_TEXT_PRIMARY, a);
        int textDim = JZUiAnimator.scaleAlpha(BROWN_TEXT_DIM, a);
        boolean drawText = ((textPrim >>> 24) & 0xFF) >= 8;

        guiGraphics.pose().pushPose();
        guiGraphics.pose().translate(0.0f, 0.0f, 350.0f);
        guiGraphics.fill(bx, by, bx + bw, by + bh, JZUiAnimator.scaleAlpha(BROWN_BALLOON_BOT, a));
        guiGraphics.renderOutline(bx, by, bw, bh, JZUiAnimator.scaleAlpha(BROWN_BALLOON_BORDER, a));
        guiGraphics.renderOutline(bx + 1, by + 1, Math.max(0, bw - 2), Math.max(0, bh - 2), JZUiAnimator.scaleAlpha(BROWN_BALLOON_BEVEL, a));

        int curX = Math.round(layout.x() + BALLOON_PAD_X);
        int curY = by + Math.round(BALLOON_PAD_Y);
        int maxBot = by + bh - Math.round(BALLOON_PAD_Y);
        for (int bIdx = 0; bIdx < layout.blocks().size(); bIdx++) {
            if (bIdx > 0) curY += 5;
            if (curY >= maxBot) break;
            MeasuredBlock mb = layout.blocks().get(bIdx);
            if (mb instanceof MeasuredText mt) {
                for (String l : mt.lines()) {
                    if (curY + 10 > maxBot) break;
                    if (drawText) guiGraphics.drawString(font, l, curX, curY, textPrim, true);
                    curY += 10;
                }
            } else if (mb instanceof MeasuredBullet mbul) {
                guiGraphics.fill(curX + 1, curY + 3, curX + 4, curY + 6, JZUiAnimator.scaleAlpha(BROWN_BULLET_DOT, a));
                for (String l : mbul.lines()) {
                    if (curY + 10 > maxBot) break;
                    if (drawText) guiGraphics.drawString(font, l, curX + 10, curY, textPrim, true);
                    curY += 10;
                }
            } else if (mb instanceof MeasuredDiagram(List<String> lines, float boxWidth, float height)) {
                int dh = Math.min(Math.round(height), Math.max(12, maxBot - curY));
                int dw = Math.round(boxWidth);
                guiGraphics.fill(curX, curY, curX + dw, curY + dh, JZUiAnimator.scaleAlpha(BROWN_DIAGRAM_BG, a));
                guiGraphics.renderOutline(curX, curY, dw, dh, JZUiAnimator.scaleAlpha(BROWN_DIAGRAM_BORDER, a));
                int dy = curY + 4;
                for (String dl : lines) {
                    if (dy + 10 > curY + dh) break;
                    if (drawText)
                        guiGraphics.drawString(font, font.plainSubstrByWidth(dl, Math.max(16, dw - 8)), curX + 4, dy, textDim, false);
                    dy += 10;
                }
                curY += dh;
            } else if (mb instanceof MeasuredTable mtbl) {
                int tw = Math.round(mtbl.totalWidth());
                int rows = 1 + mtbl.rows().size();
                for (int r = 0; r < rows && curY + 14 <= maxBot; r++) {
                    boolean isHdr = (r == 0);
                    int rowBg = isHdr ? GRAY_HEADER_BASE : ((r % 2 == 1) ? GRAY_ROW_EVEN : GRAY_ROW_ODD);
                    List<String> cells = isHdr ? mtbl.headers() : mtbl.rows().get(r - 1);
                    int cx = curX;
                    for (int c = 0; c < mtbl.headers().size(); c++) {
                        int cw = Math.round(mtbl.colWidths()[c]);
                        int colOff = (c < mtbl.specs().size()) ? mtbl.specs().get(c).colDarknessOffset() : 0;
                        guiGraphics.fill(cx, curY, cx + cw, curY + 14, JZUiAnimator.scaleAlpha(shiftGrayscale(rowBg, colOff), a));
                        guiGraphics.renderOutline(cx, curY, cw, 14, JZUiAnimator.scaleAlpha(GRAY_TABLE_GRID, a));
                        String txt = font.plainSubstrByWidth(c < cells.size() ? cells.get(c) : "", Math.max(8, cw - 8));
                        if (drawText) {
                            guiGraphics.drawString(font, txt, cx + 4, curY + 3,
                                    JZUiAnimator.scaleAlpha(isHdr ? GRAY_TEXT_HEADER : GRAY_TEXT_PRIMARY, a), true);
                        }
                        cx += cw;
                    }
                    curY += 14;
                }
                guiGraphics.renderOutline(curX, curY - (rows * 14), tw, rows * 14, JZUiAnimator.scaleAlpha(GRAY_TABLE_OUTER, a));
            }
        }
        guiGraphics.pose().popPose();
    }

    public enum ColAlign {
        LEFT, CENTER, RIGHT
    }

    public sealed interface Block permits ParagraphBlock, BulletBlock, DiagramBlock, TableBlock {
    }

    public sealed interface MeasuredBlock permits MeasuredText, MeasuredBullet, MeasuredDiagram, MeasuredTable {
        float height();
    }

    public interface TextMeasurer {
        float measure(String text, boolean bold);

        List<String> wrap(String text, float maxWidth);
    }

    /**
     * Tracks hovered option identity cleanly: triggers after 300 ms (0.3 s) dwell and
     * drives a silky 300 ms (0.3 s) smoothstep fade-in and fade-out while preserving the
     * last visible balloon anchor during fade-out.
     */
    public static final class HoverTracker {
        private static final float FADE_SEC = FADE_DURATION_NANOS * 1.0e-9f;
        private Object activeKey = null;
        private String activeContent = null;
        private String renderedContent = null;
        private long hoverStartNanos = 0L;
        private long lastTickNanos = 0L;
        private float linearFade = 0.0f;
        private int lastAnchorX = -1;
        private int lastAnchorY = -1;

        public void update(Object key, String content) {
            update(key, content, lastAnchorX, lastAnchorY);
        }

        public void update(Object key, String content, int mouseX, int mouseY) {
            if (key == null || content == null || content.isBlank()) {
                clear();
                return;
            }
            long now = System.nanoTime();
            if (!key.equals(this.activeKey)) {
                this.activeKey = key;
                this.activeContent = content;
                this.hoverStartNanos = now;
            } else {
                this.activeContent = content;
            }
            if (mouseX >= 0 && mouseY >= 0) {
                this.lastAnchorX = mouseX;
                this.lastAnchorY = mouseY;
            }
        }

        public void clear() {
            this.activeKey = null;
            this.activeContent = null;
            this.hoverStartNanos = 0L;
            // Preserve renderedContent & anchor while linearFade smoothly eases back to 0 over 0.3s
        }

        public void tickAnimation(long nowNanos) {
            float dtSec = JZUiAnimator.computeDtSec(lastTickNanos, nowNanos);
            lastTickNanos = nowNanos;
            boolean wantVisible = isReadyToShowAt(nowNanos);
            if (wantVisible) {
                renderedContent = activeContent;
                linearFade = JZUiAnimator.stepTowards(linearFade, 1.0f, dtSec, FADE_SEC);
            } else {
                linearFade = JZUiAnimator.stepTowards(linearFade, 0.0f, dtSec, FADE_SEC);
                if (linearFade <= 0.001f) {
                    linearFade = 0.0f;
                    renderedContent = null;
                }
            }
        }

        public boolean isReadyToShow() {
            return isReadyToShowAt(System.nanoTime());
        }

        public boolean isReadyToShowAt(long nowNanos) {
            return activeContent != null
                    && !activeContent.isEmpty()
                    && hoverStartNanos > 0L
                    && (nowNanos - hoverStartNanos) >= HOVER_DELAY_NANOS;
        }

        public float getVisualAlpha() {
            return JZUiAnimator.smoothstep(linearFade);
        }

        public float getLinearFade() {
            return linearFade;
        }

        public String getActiveContent() {
            return activeContent;
        }

        public String getRenderedContent() {
            return renderedContent;
        }

        public int getLastAnchorX(int fallbackX) {
            return lastAnchorX >= 0 ? lastAnchorX : fallbackX;
        }

        public int getLastAnchorY(int fallbackY) {
            return lastAnchorY >= 0 ? lastAnchorY : fallbackY;
        }
    }

    public record ColumnSpec(ColAlign align, int minWidthPx, int colDarknessOffset) {
    }

    public record ParagraphBlock(String text) implements Block {
    }

    public record BulletBlock(String text) implements Block {
    }

    public record DiagramBlock(List<String> lines) implements Block {
    }

    public record TableBlock(List<String> headers, List<List<String>> rows, List<ColumnSpec> specs) implements Block {
    }

    public record TooltipLayout(
            float x,
            float y,
            float width,
            float height,
            float contentWidth,
            List<MeasuredBlock> blocks
    ) {
    }

    public record MeasuredText(List<String> lines, float height) implements MeasuredBlock {
    }

    public record MeasuredBullet(List<String> lines, float height) implements MeasuredBlock {
    }

    public record MeasuredDiagram(List<String> lines, float boxWidth, float height) implements MeasuredBlock {
    }

    public record MeasuredTable(
            List<String> headers,
            List<List<String>> rows,
            List<ColumnSpec> specs,
            float[] colWidths,
            float totalWidth,
            float height
    ) implements MeasuredBlock {
    }
}
