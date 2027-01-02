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

    // Menu Rich Tooltip Palette — ALL frames, borders & header band in ACACIA BARK tones (JZVideoPalette.BARK_*),
    // while main interior background is filled with embedded Base64 JPEG bytes from JZTooltipBgData!
    public static final String TOOLTIP_BG_CACHE_KEY = "jz_embedded_tooltip_bg_base64";
    public static final int CARD_BODY_TOP = JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_00002A, 0xF5);
    public static final int CARD_BODY_BOT = JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_00000F, 0xF8);
    public static final int CARD_HEADER_TOP = JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_696259, 0xFA); // Acacia bark highlight
    public static final int CARD_HEADER_BOT = JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_484336, 0xFA); // Acacia dark bark
    public static final int CARD_BORDER_OUTER = JZVideoPalette.PALETTE_8D8477; // Bright Acacia outer trim
    public static final int CARD_BORDER_INNER = JZVideoPalette.PALETTE_585349; // Mid Acacia inner bevel
    public static final int CARD_DIVIDER_SOLID = JZVideoPalette.PALETTE_7A7164; // Acacia separator
    public static final int CARD_DIVIDER_DASH = JZVideoPalette.PALETTE_655D53; // Acacia dashed line
    public static final int CARD_ACCENT_BAR = JZVideoPalette.PALETTE_8D8477; // Acacia accent strip & ticks
    public static final int CARD_BADGE_BG = JZVideoPalette.PALETTE_484336; // Deep Acacia pill fill
    public static final int CARD_BADGE_BORDER = JZVideoPalette.PALETTE_7B7368; // Acacia pill border
    public static final int CARD_FOOTER_BG = JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_484336, 0xE8); // Acacia footer bar
    public static final int CARD_FOOTER_BORDER = JZVideoPalette.PALETTE_7A7164; // Acacia footer border
    public static final int CARD_DIAGRAM_BG = JZVideoPalette.PALETTE_000020;
    public static final int CARD_DIAGRAM_BORDER = JZVideoPalette.PALETTE_655D53; // Acacia diagram rim
    public static final int CARD_TEXT_TITLE = JZVideoPalette.PALETTE_8D8477;
    public static final int CARD_TEXT_PRIMARY = JZVideoPalette.PALETTE_8D8477;
    public static final int CARD_TEXT_DIM = JZVideoPalette.PALETTE_7B7368;
    public static final int CARD_TEXT_MUTED = JZVideoPalette.PALETTE_7A7164;

    // Performance Impact Diamond Colors (strictly pure 255 Red / Yellow / Green)
    public static final int PERF_COLOR_HEAVY = 0xFFFF0000;
    public static final int PERF_COLOR_MEDIUM = 0xFFFFFF00;
    public static final int PERF_COLOR_LIGHT = 0xFF00FF00;

    // Legacy constants retained for binary/fallback compatibility
    public static final int BROWN_BALLOON_TOP = CARD_HEADER_TOP;
    public static final int BROWN_BALLOON_BOT = CARD_BODY_BOT;
    public static final int BROWN_BALLOON_BORDER = CARD_BORDER_OUTER;
    public static final int BROWN_BALLOON_BEVEL = CARD_BORDER_INNER;
    public static final int BROWN_ACCENT_RIBBON = CARD_ACCENT_BAR;
    public static final int BROWN_RIVET_BRASS = CARD_TEXT_MUTED;
    public static final int BROWN_TEXT_PRIMARY = CARD_TEXT_PRIMARY;
    public static final int BROWN_TEXT_DIM = CARD_TEXT_DIM;
    public static final int BROWN_BULLET_DOT = CARD_ACCENT_BAR;
    public static final int BROWN_DIAGRAM_BG = CARD_DIAGRAM_BG;
    public static final int BROWN_DIAGRAM_BORDER = CARD_DIAGRAM_BORDER;

    public static PerfTier classifyPerfTier(String title, String rawText) {
        String s = ((title == null ? "" : title) + " " + (rawText == null ? "" : rawText)).toLowerCase(Locale.ROOT);
        if (s.contains("rt") || s.contains("ışın izleme") || s.contains("ray") || s.contains("bounce")
                || s.contains("spp") || s.contains("dlaa") || s.contains("10048") || s.contains("65535") || s.contains("zstd")
                || s.contains("embree") || s.contains("path tracing") || s.contains("çözünürlük ölçeği")
                || s.contains("8x") || s.contains("ultra") || s.contains("kırılma") || s.contains("fracture")
                || s.contains("oidn") || s.contains("deepdvc") || s.contains("culling")) {
            return PerfTier.HEAVY;
        }
        if (s.contains("dlss") || s.contains("xess") || s.contains("denois") || s.contains("gürültü")
                || s.contains("gölge") || s.contains("shadow") || s.contains("bulut") || s.contains("cloud")
                || s.contains("dh") || s.contains("lod") || s.contains("bepu") || s.contains("fizik")
                || s.contains("sis") || s.contains("fog") || s.contains("yansıma") || s.contains("pom")
                || s.contains("igpu") || s.contains("dgpu") || s.contains("thread") || s.contains("iş parçacığı")
                || s.contains("ses") || s.contains("audio") || s.contains("akustik") || s.contains("ao")) {
            return PerfTier.MEDIUM;
        }
        return PerfTier.LIGHT;
    }

    private static String extractCleanWidgetTitle(AbstractWidget widget) {
        if (widget == null || widget.getMessage() == null) return "";
        String msg = widget.getMessage().getString();
        if (msg == null || msg.isBlank()) return "";
        String cleaned = msg.replaceAll("§[0-9a-fk-or]", "").trim();
        int colon = cleaned.indexOf(':');
        if (colon > 2 && colon < 48) {
            cleaned = cleaned.substring(0, colon).trim();
        }
        return cleaned;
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
                String title = extractCleanWidgetTitle(w);
                tracker.updateWithWidget(w, title, desc, mouseX, mouseY,
                        w.getX(), w.getY(), w.getWidth(), w.getHeight());
                return;
            }
        }
        tracker.clear();
    }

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
                renderSkiaTooltip(skia, tracker.getRenderedTitle(), text,
                        anchorX, anchorY,
                        tracker.getWidgetX(), tracker.getWidgetY(),
                        tracker.getWidgetW(), tracker.getWidgetH(),
                        screenW, screenH, alpha);
            } else {
                renderFallbackTooltip(guiGraphics, font, text, anchorX, anchorY, screenW, screenH, alpha);
            }
        }
    }

    public static String defaultWidgetDescription(AbstractWidget widget) {
        if (widget instanceof CyberSliderWidget s) return s.getDescription();
        if (widget instanceof CyberSwitchWidget sw) return sw.getDescription();
        if (widget instanceof CyberDropdownWidget d) return d.getDescription();
        if (widget instanceof CyberHexInputWidget h) return h.getDescription();
        if (widget instanceof CyberCollapsibleGroupWidget g) return g.getDescription();
        return null;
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
        renderSkiaTooltip(skia, "", rawText, mouseX, mouseY, -1, -1, 0, 0, screenW, screenH, alpha);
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
            String title,
            String rawText,
            int mouseX,
            int mouseY,
            int widgetX,
            int widgetY,
            int widgetW,
            int widgetH,
            int screenW,
            int screenH,
            float alpha
    ) {
        float a = JZUiAnimator.clamp01(alpha);
        if (skia == null || rawText == null || rawText.isBlank() || a <= 0.005f) {
            return;
        }

        // Separate optional explicit usage line ("Kullanım:" / "Usage:") so body mirrors Screenshot 2
        String displayTitle = (title != null && !title.isBlank()) ? title.trim() : deriveShortTitle(rawText);
        PerfTier tier = classifyPerfTier(displayTitle, rawText);
        String bodyRaw = rawText;
        String usageText = null;
        String[] rawSplit = rawText.replace("\r\n", "\n").split("\n");
        StringBuilder bodyBuilder = new StringBuilder();
        for (String ln : rawSplit) {
            String tr = ln.trim();
            if (usageText == null && (tr.startsWith("Kullanım:") || tr.startsWith("Kullanim:")
                    || tr.startsWith("Usage:") || tr.startsWith("› Kullanım:"))) {
                usageText = tr.replaceFirst("^(›\\s*)?(Kullanım|Kullanim|Usage):\\s*", "").trim();
            } else {
                if (!bodyBuilder.isEmpty()) bodyBuilder.append('\n');
                bodyBuilder.append(ln);
            }
        }
        if (!bodyBuilder.isEmpty()) {
            bodyRaw = bodyBuilder.toString();
        }
        if (usageText == null || usageText.isBlank()) {
            usageText = switch (tier) {
                case HEAVY ->
                        "Yüksek görsel kalite sağlar; düşük VRAM/GPU sistemlerde kare hızını belirgin etkileyebilir.";
                case MEDIUM ->
                        "Görsel doğruluk ve performans arasında dengeli ayar; RTX 3060 sınıfında önerilen aralık.";
                case LIGHT -> "Kare süresine ihmal edilebilir etki; anında devreye alınabilir hafif sistem ayarı.";
            };
        }

        float maxScreenAllowedW = Math.max(200.0f, screenW - 28.0f);
        float targetCardW = Math.min(maxScreenAllowedW, Math.max(265.0f, Math.min(390.0f, screenW * 0.42f)));
        float innerW = targetCardW - BALLOON_PAD_X * 2.0f - 6.0f;

        TooltipLayout layout = computeLayout(bodyRaw, mouseX, mouseY, screenW, screenH, new TextMeasurer() {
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

        // Allow card to widen dynamically for wide Markdown tables / ASCII diagrams
        float bw = Math.min(maxScreenAllowedW, Math.max(targetCardW, layout.width() + 8.0f));
        float contentW = bw - BALLOON_PAD_X * 2.0f - 6.0f;

        // Measure Header (diamond + title + hatch + pill badge)
        String badgeText = tier.badge;
        float badgeW = Math.max(46.0f, skia.measureTextWidth(badgeText, true) + 14.0f);
        float badgeH = 14.5f;
        float hatchW = 24.0f;
        float titleMaxW = Math.max(80.0f, bw - 30.0f - badgeW - hatchW - 14.0f);
        List<String> titleLines = skia.wrapLines(displayTitle, titleMaxW);
        if (titleLines.size() > 2) {
            titleLines = List.of(titleLines.get(0), skia.truncateToWidth(titleLines.get(1), titleMaxW, true));
        }
        float headerH = Math.max(26.0f, 11.0f + titleLines.size() * 11.2f);

        // Measure Body blocks
        float bodyH = 0.0f;
        for (int i = 0; i < layout.blocks().size(); i++) {
            if (i > 0) bodyH += 4.5f;
            bodyH += layout.blocks().get(i).height();
        }

        // Measure Usage ("› Kullanım:") section
        float usageLabelW = skia.measureTextWidth("Kullanım:", true) + 13.0f;
        List<String> usageLines = skia.wrapLines(usageText, Math.max(90.0f, contentW - usageLabelW));
        float usageH = Math.max(LINE_H, usageLines.size() * LINE_H);

        // Footer callout bar
        String footerText = switch (tier) {
            case HEAVY -> "Yüksek Maliyetli Özellik • GPU/CPU Yükünü Artırır";
            case MEDIUM -> "Dengeli Özellik • Orta Düzey Donanım Kullanımı";
            case LIGHT -> "Sıfır/Düşük Yük • Anında Etkinleşen Hafif Ayar";
        };
        float footerH = 22.0f;

        float totalH = headerH + 8.0f + bodyH + 11.0f + usageH + 9.0f + footerH + 8.0f;
        float bh = Math.min(screenH - 16.0f, totalH);

        // Anchor beside the hovered option row (NOT fixed to cursor tip!) so pointer arrow aims at widget center
        boolean hasWidget = (widgetW > 0 && widgetH > 0 && widgetX >= 0 && widgetY >= 0);
        float targetRowCenterY = hasWidget ? (widgetY + widgetH * 0.5f) : (float) mouseY;
        float gap = 10.0f;
        float bx;
        boolean pointLeft;
        if (hasWidget) {
            if (widgetX + widgetW + gap + bw <= screenW - 8.0f) {
                bx = widgetX + widgetW + gap;
                pointLeft = true;
            } else if (widgetX - gap - bw >= 8.0f) {
                bx = widgetX - gap - bw;
                pointLeft = false;
            } else {
                bx = Math.max(8.0f, Math.min(screenW - bw - 8.0f, mouseX + 8.0f));
                pointLeft = (bx >= mouseX);
            }
        } else {
            bx = layout.x();
            pointLeft = (bx >= mouseX);
        }
        // Vertically center around the hovered option row, clamped cleanly inside viewport
        float by = Math.max(8.0f, Math.min(screenH - bh - 8.0f, targetRowCenterY - bh * 0.42f));
        by += (1.0f - a) * 2.5f;

        // Variable triangular pointer arrow Y tracks the exact hovered option row center inside body bounds
        float bodyTop = by + headerH + 1.0f;
        float bodyBot = by + bh - 6.0f;
        float arrowY = Math.max(bodyTop + 10.0f, Math.min(bodyBot - 10.0f, targetRowCenterY));

        int bodyTopCol = JZUiAnimator.scaleAlpha(CARD_BODY_TOP, a);
        int bodyBotCol = JZUiAnimator.scaleAlpha(CARD_BODY_BOT, a);
        int hdrTopCol = JZUiAnimator.scaleAlpha(CARD_HEADER_TOP, a);
        int hdrBotCol = JZUiAnimator.scaleAlpha(CARD_HEADER_BOT, a);
        int outerRim = JZUiAnimator.scaleAlpha(CARD_BORDER_OUTER, a);
        int innerBevel = JZUiAnimator.scaleAlpha(CARD_BORDER_INNER, a);
        int solidDiv = JZUiAnimator.scaleAlpha(CARD_DIVIDER_SOLID, a);
        int dashDiv = JZUiAnimator.scaleAlpha(CARD_DIVIDER_DASH, a);
        int accentCol = JZUiAnimator.scaleAlpha(CARD_ACCENT_BAR, a);
        int badgeBg = JZUiAnimator.scaleAlpha(CARD_BADGE_BG, a);
        int badgeBorder = JZUiAnimator.scaleAlpha(CARD_BADGE_BORDER, a);
        int footerBg = JZUiAnimator.scaleAlpha(CARD_FOOTER_BG, a);
        int footerBorder = JZUiAnimator.scaleAlpha(CARD_FOOTER_BORDER, a);
        int diagBg = JZUiAnimator.scaleAlpha(CARD_DIAGRAM_BG, a);
        int diagBorder = JZUiAnimator.scaleAlpha(CARD_DIAGRAM_BORDER, a);
        int textTitle = JZUiAnimator.scaleAlpha(CARD_TEXT_TITLE, a);
        int textPrimary = JZUiAnimator.scaleAlpha(CARD_TEXT_PRIMARY, a);
        int textDim = JZUiAnimator.scaleAlpha(CARD_TEXT_DIM, a);
        int textMuted = JZUiAnimator.scaleAlpha(CARD_TEXT_MUTED, a);
        int perfDiamondCol = JZUiAnimator.scaleAlpha(tier.rgb, a);
        boolean drawShadow = a >= 0.35f;

        // 1. Outer Acacia frame & embedded Base64 mesh-gradient image body background (JZTooltipBgData)
        skia.drawVectorCard(bx, by, bw, bh, 5.0f, bodyBotCol, outerRim, 1.55f, drawShadow);
        boolean drewCustomBg = skia.drawVectorEmbeddedImageRect(
                TOOLTIP_BG_CACHE_KEY, JZTooltipBgData.getImageBytes(),
                bx + 1.5f, by + headerH,
                Math.max(0f, bw - 3.0f), Math.max(0f, bh - headerH - 1.5f), a * 0.96f);
        if (!drewCustomBg) {
            skia.drawVectorVerticalFade(bx + 1.5f, by + headerH, Math.max(0f, bw - 3.0f), Math.max(0f, bh - headerH - 1.5f),
                    bodyTopCol, bodyBotCol, 14);
        }
        // Header strip strictly ACACIA bark gradient!
        skia.drawVectorVerticalFade(bx + 1.5f, by + 1.5f, Math.max(0f, bw - 3.0f), Math.max(0f, headerH - 1.5f),
                hdrTopCol, hdrBotCol, 8);
        // Inner Acacia bevel hairline + re-crisp outer Acacia border stroke over image edges
        skia.drawVectorRoundRectOutline(bx + 2.5f, by + 2.5f, Math.max(0f, bw - 5.0f), Math.max(0f, bh - 5.0f),
                3.5f, innerBevel, 0.9f);
        skia.drawVectorRoundRectOutline(bx, by, bw, bh, 5.0f, outerRim, 1.5f);

        // 2. Header separator + short bright left accent highlight strip
        skia.drawVectorRect(bx + 2.0f, by + headerH, bw - 4.0f, 1.0f, solidDiv);
        skia.drawVectorRect(bx + 4.0f, by + headerH - 0.5f, Math.min(54.0f, bw * 0.20f), 1.8f, accentCol);

        // 3. Header top-left 45-degree rotated performance diamond (pure 255 R / Y / G)
        float dCx = bx + 12.0f;
        float dCy = by + 11.5f;
        skia.drawVectorDiamond(dCx, dCy, 4.4f, perfDiamondCol, JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_00000F, a), 0.7f);

        // 4. Header bold title
        float tX = bx + 22.0f;
        float tY = by + 7.5f;
        for (String tl : titleLines) {
            skia.drawText(tl, tX, tY, textTitle, true, drawShadow);
            tY += 11.2f;
        }

        // 5. Header top-right chamfered pill badge + diagonal "////" hatch marks
        float badgeX = bx + bw - badgeW - 8.0f;
        float badgeY = by + 6.5f;
        skia.drawVectorCard(badgeX, badgeY, badgeW, badgeH, 3.0f, badgeBg, badgeBorder, 1.0f, false);
        float badgeTxtW = skia.measureTextWidth(badgeText, true);
        skia.drawText(badgeText, badgeX + (badgeW - badgeTxtW) * 0.5f, badgeY + 3.2f, textTitle, true, false);

        float hatchStartX = badgeX - 24.0f;
        float hatchBaseY = badgeY + badgeH - 2.0f;
        for (int hIdx = 0; hIdx < 4; hIdx++) {
            float hx = hatchStartX + hIdx * 4.8f;
            skia.drawVectorLine(hx, hatchBaseY, hx + 4.0f, badgeY + 2.0f, accentCol, 1.35f);
        }

        // 6. Side vertical accent bar (with small square caps) + VARIABLE triangular pointer arrow!
        float barX = pointLeft ? (bx + 2.0f) : (bx + bw - 3.6f);
        float barTop = by + headerH + 6.0f;
        float barBot = by + bh - 8.0f;
        if (barBot > barTop + 6.0f) {
            skia.drawVectorRect(barX, barTop, 1.8f, barBot - barTop, accentCol);
            skia.drawVectorRect(barX - 0.9f, barTop - 1.5f, 3.6f, 3.2f, accentCol);
            skia.drawVectorRect(barX - 0.9f, barBot - 1.5f, 3.6f, 3.2f, accentCol);
        }
        float arrowEdgeX = pointLeft ? (bx + 0.8f) : (bx + bw - 0.8f);
        skia.drawVectorPointerArrow(arrowEdgeX, arrowY, 6.5f, 5.5f, pointLeft, bodyTopCol, outerRim, 1.25f);

        // 7. Body content (paragraphs, diamond bullets, diagrams, grayscale tables)
        float curX = bx + BALLOON_PAD_X + (pointLeft ? 3.5f : 0.0f);
        float curY = by + headerH + 8.0f;
        float footerTop = by + bh - footerH - 6.0f;
        float maxBodyBot = footerTop - usageH - 14.0f;

        for (int bIdx = 0; bIdx < layout.blocks().size(); bIdx++) {
            if (bIdx > 0) curY += 4.5f;
            if (curY >= maxBodyBot) break;
            MeasuredBlock mb = layout.blocks().get(bIdx);

            if (mb instanceof MeasuredText mt) {
                for (String line : mt.lines()) {
                    if (curY + LINE_H > maxBodyBot + 2.0f) break;
                    skia.drawText(line, curX, curY, textPrimary, false, drawShadow);
                    curY += LINE_H;
                }
            } else if (mb instanceof MeasuredBullet mbul) {
                skia.drawVectorDiamond(curX + 3.0f, curY + 4.8f, 2.5f, accentCol, 0, 0f);
                for (String line : mbul.lines()) {
                    if (curY + LINE_H > maxBodyBot + 2.0f) break;
                    skia.drawText(line, curX + 10.5f, curY, textPrimary, false, drawShadow);
                    curY += LINE_H;
                }
            } else if (mb instanceof MeasuredDiagram(List<String> lines, float boxWidth, float height)) {
                float boxW = Math.min(contentW, boxWidth);
                float boxH = Math.min(height, Math.max(12.0f, maxBodyBot - curY));
                skia.drawVectorCard(curX, curY, boxW, boxH, 3.0f, diagBg, diagBorder, 0.9f, false);
                float dy = curY + 4.0f;
                for (String dl : lines) {
                    if (dy + 9.5f > curY + boxH - 2.0f) break;
                    String fit = skia.truncateToWidth(dl, boxW - 10.0f, false);
                    skia.drawText(fit, curX + 5.0f, dy, textDim, false, false);
                    dy += 10.2f;
                }
                curY += boxH;
            } else if (mb instanceof MeasuredTable mtbl) {
                renderSkiaTable(skia, mtbl, curX, curY, maxBodyBot, a);
                curY += mtbl.height();
            }
        }

        // 8. Dashed horizontal separator line (Acacia bark PALETTE_504B40)
        float dashY = Math.min(footerTop - usageH - 9.0f, curY + 4.0f);
        float dashEnd = bx + bw - 10.0f;
        for (float dx = curX; dx < dashEnd; dx += 11.0f) {
            float dw = Math.min(6.0f, dashEnd - dx);
            if (dw > 0.5f) {
                skia.drawVectorRect(dx, dashY, dw, 1.0f, dashDiv);
            }
        }

        // 9. "› Kullanım:" row
        float usageY = dashY + 5.5f;
        skia.drawVectorLine(curX + 1.0f, usageY + 2.0f, curX + 4.5f, usageY + 5.0f, accentCol, 1.5f);
        skia.drawVectorLine(curX + 4.5f, usageY + 5.0f, curX + 1.0f, usageY + 8.0f, accentCol, 1.5f);
        skia.drawText("Kullanım:", curX + 8.5f, usageY, accentCol, true, false);
        float uy = usageY;
        for (String ul : usageLines) {
            if (uy + LINE_H > footerTop - 2.0f) break;
            skia.drawText(ul, curX + usageLabelW, uy, textDim, false, false);
            uy += LINE_H;
        }

        // 10. Bottom chamfered callout bar with left vertical accent strip & "+" corner glyph
        float fX = curX - 1.0f;
        float fW = Math.max(40.0f, bw - (BALLOON_PAD_X * 2.0f) + 2.0f);
        skia.drawVectorCard(fX, footerTop, fW, footerH, 3.0f, footerBg, footerBorder, 0.95f, false);
        skia.drawVectorRect(fX + 2.0f, footerTop + 2.0f, 2.2f, footerH - 4.0f, accentCol);
        // Tiny lightning diamond marker + impact text
        skia.drawVectorDiamond(fX + 11.0f, footerTop + footerH * 0.5f, 3.2f, perfDiamondCol, 0, 0f);
        String fitFooter = skia.truncateToWidth(footerText, fW - 36.0f, false);
        skia.drawText(fitFooter, fX + 19.0f, footerTop + 6.8f, textPrimary, false, false);
        // Subtle "+" glyph in bottom-right corner
        float px = fX + fW - 9.0f;
        float py = footerTop + footerH * 0.5f;
        skia.drawVectorLine(px - 2.8f, py, px + 2.8f, py, textMuted, 0.9f);
        skia.drawVectorLine(px, py - 2.8f, px, py + 2.8f, textMuted, 0.9f);
    }

    private static String deriveShortTitle(String rawText) {
        if (rawText == null || rawText.isBlank()) return "Ayar Bilgisi";
        String first = rawText.replace("\r\n", "\n").split("\n", 2)[0].trim();
        if (first.startsWith("• ") || first.startsWith("- ")) first = first.substring(2).trim();
        int dot = first.indexOf('.');
        if (dot > 3 && dot < 42) first = first.substring(0, dot).trim();
        return first.length() > 42 ? first.substring(0, 39) + "..." : first;
    }

    public enum PerfTier {
        LIGHT(PERF_COLOR_LIGHT, "HAFİF"),
        MEDIUM(PERF_COLOR_MEDIUM, "DENGELİ"),
        HEAVY(PERF_COLOR_HEAVY, "AĞIR");

        public final int rgb;
        public final String badge;

        PerfTier(int rgb, String badge) {
            this.rgb = rgb;
            this.badge = badge;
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
        private String activeTitle = "";
        private String renderedTitle = "";
        private long hoverStartNanos = 0L;
        private long lastTickNanos = 0L;
        private float linearFade = 0.0f;
        private int lastAnchorX = -1;
        private int lastAnchorY = -1;
        private int widgetX = -1;
        private int widgetY = -1;
        private int widgetW = 0;
        private int widgetH = 0;

        public void update(Object key, String content) {
            update(key, content, lastAnchorX, lastAnchorY);
        }

        public void update(Object key, String content, int mouseX, int mouseY) {
            updateWithWidget(key, "", content, mouseX, mouseY, -1, -1, 0, 0);
        }

        public void updateWithWidget(Object key, String title, String content,
                                     int mouseX, int mouseY,
                                     int wx, int wy, int ww, int wh) {
            if (key == null || content == null || content.isBlank()) {
                clear();
                return;
            }
            long now = System.nanoTime();
            if (!key.equals(this.activeKey)) {
                this.activeKey = key;
                this.activeContent = content;
                this.activeTitle = (title == null) ? "" : title;
                this.hoverStartNanos = now;
            } else {
                this.activeContent = content;
                if (title != null && !title.isEmpty()) {
                    this.activeTitle = title;
                }
            }
            if (mouseX >= 0 && mouseY >= 0) {
                this.lastAnchorX = mouseX;
                this.lastAnchorY = mouseY;
            }
            if (ww > 0 && wh > 0) {
                this.widgetX = wx;
                this.widgetY = wy;
                this.widgetW = ww;
                this.widgetH = wh;
            }
        }

        public void clear() {
            this.activeKey = null;
            this.activeContent = null;
            this.activeTitle = "";
            this.hoverStartNanos = 0L;
            // Preserve renderedContent, renderedTitle & widget anchor while linearFade eases back to 0 over 0.3s
        }

        public void tickAnimation(long nowNanos) {
            float dtSec = JZUiAnimator.computeDtSec(lastTickNanos, nowNanos);
            lastTickNanos = nowNanos;
            boolean wantVisible = isReadyToShowAt(nowNanos);
            if (wantVisible) {
                renderedContent = activeContent;
                renderedTitle = activeTitle;
                linearFade = JZUiAnimator.stepTowards(linearFade, 1.0f, dtSec, FADE_SEC);
            } else {
                linearFade = JZUiAnimator.stepTowards(linearFade, 0.0f, dtSec, FADE_SEC);
                if (linearFade <= 0.001f) {
                    linearFade = 0.0f;
                    renderedContent = null;
                    renderedTitle = "";
                }
            }
        }

        public String getRenderedTitle() {
            return renderedTitle;
        }

        public int getWidgetX() {
            return widgetX;
        }

        public int getWidgetY() {
            return widgetY;
        }

        public int getWidgetW() {
            return widgetW;
        }

        public int getWidgetH() {
            return widgetH;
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
