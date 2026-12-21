package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Shared chrome renderer guaranteeing 1:1 visual parity across Video and Audio settings screens.
 * Uses strictly colors defined in {@link JZVideoPalette}:
 * - Left sidebar: Pure Acacia Wood Bark (#484336 / #504B40) + Diamond Blue trim
 * - Right workspace: Deep Dark Diamond Blue layers (#000020 / #000722 / #000E3C / #001352)
 * - Controls & contrast: High-contrast #8D8477 cream text over deep #00082E..#00285F cards.
 */
public final class JZMenuChrome {
    private static final java.util.concurrent.ConcurrentHashMap<String, ChromeAnimState> CHROME_ANIMS =
            new java.util.concurrent.ConcurrentHashMap<>();

    private JZMenuChrome() {
    }

    public static void renderSkiaChrome(
            Skia2DRenderer skia,
            int screenW,
            int screenH,
            int leftWidth,
            String leftTitle,
            String rightHeaderTitle,
            String rightHeaderDetail,
            String[] categories,
            int activeCategory,
            String categoryOverview,
            String[] actionLabels,
            int mouseX,
            int mouseY
    ) {
        int rightLeft = leftWidth;
        int rightWidth = screenW - leftWidth;

        // 1 & 2. Replay static panel chrome (Right Dark Diamond Blue + Left Acacia Bark + Borders + Separators + Title Pill)
        // in ONE native Skia image snapshot blit instead of re-issuing 14 vector draws every frame!
        String chromeKey = leftTitle + "|" + screenW + "|" + screenH + "|" + leftWidth;
        Runnable staticDrawer = () -> {
            skia.drawVectorRect(rightLeft, 0, rightWidth, screenH, JZVideoPalette.PALETTE_000E3C);
            skia.drawVectorRect(rightLeft, 0, rightWidth, 38, JZVideoPalette.PALETTE_001D45);
            skia.drawVectorCard(rightLeft + 11.0f, 40.0f, rightWidth - 22.0f, screenH - 46.0f, 7.0f,
                    JZVideoPalette.PALETTE_000722, JZVideoPalette.PALETTE_00002A, 1.0f, false);
            skia.drawVectorCard(rightLeft + 14.0f, 42.0f, rightWidth - 28.0f, screenH - 50.0f, 6.0f,
                    JZVideoPalette.PALETTE_001352, JZVideoPalette.PALETTE_655D53, 1.25f, false);
            skia.drawVectorRoundRectOutline(rightLeft + 15.25f, 43.25f, rightWidth - 30.5f, screenH - 52.5f, 5.0f,
                    JZVideoPalette.PALETTE_003464, 0.90f);

            skia.drawVectorLine(rightLeft + 24.0f, 34.0f, screenW - 24.0f, 34.0f, JZVideoPalette.PALETTE_8D8477, 1.0f);
            skia.drawVectorLine(rightLeft + 24.0f, 35.5f, screenW - 24.0f, 35.5f, JZVideoPalette.PALETTE_00337C, 1.0f);
            skia.drawVectorLine(rightLeft + 24.0f, 37.0f, screenW - 24.0f, 37.0f, JZVideoPalette.PALETTE_000B45, 1.0f);

            skia.drawVectorRect(0, 0, leftWidth, screenH, JZVideoPalette.PALETTE_484336);
            skia.drawVectorRect(0, 0, leftWidth, 38, JZVideoPalette.PALETTE_504B40);
            skia.drawVectorLine(leftWidth - 2.0f, 0, leftWidth - 2.0f, screenH, JZVideoPalette.PALETTE_524C40, 1.0f);
            skia.drawVectorLine(leftWidth - 1.0f, 0, leftWidth - 1.0f, screenH, JZVideoPalette.PALETTE_696259, 1.25f);
            skia.drawVectorLine(leftWidth - 0.25f, 0, leftWidth - 0.25f, screenH, JZVideoPalette.PALETTE_7A7164, 0.75f);

            float sepPadStatic = leftWidth * 0.08f;
            skia.drawVectorCard(sepPadStatic, 9.0f, leftWidth - sepPadStatic * 2.0f, 21.0f, 4.0f,
                    JZVideoPalette.PALETTE_524C40, JZVideoPalette.PALETTE_7A7164, 1.0f, false);
            skia.drawCenteredBlackText(leftTitle, leftWidth * 0.5f, 15.0f, JZVideoPalette.PALETTE_8D8477, true);
            skia.drawVectorLine(sepPadStatic, 34.5f, leftWidth - sepPadStatic, 34.5f, JZVideoPalette.PALETTE_655D53, 1.0f);
        };
        if (!skia.renderOrReplayCachedBackdrop(chromeKey, staticDrawer)) {
            staticDrawer.run();
        }

        // Right Header Text
        float cfgCatX = rightLeft + 24.0f + skia.measureTextWidth(rightHeaderTitle) + 8.0f;
        skia.drawText(rightHeaderTitle, rightLeft + 24.0f, 15.0f, JZVideoPalette.PALETTE_8D8477, true, true);
        float availHeaderW = Math.max(40.0f, (screenW - 24.0f) - cfgCatX);
        String detailText = skia.truncateToWidth("•  " + rightHeaderDetail, availHeaderW);
        skia.drawText(detailText, cfgCatX, 15.0f, JZVideoPalette.PALETTE_8D8477, false, true);

        float sepPad = leftWidth * 0.08f;

        float catBottom = getCategorySectionBottom(categories.length);
        float midSepY = catBottom + 8.0f;
        float botSepY = (screenH - 50.0f) - 8.0f;
        skia.drawVectorLine(sepPad, midSepY, leftWidth - sepPad, midSepY, JZVideoPalette.PALETTE_655D53, 1.0f);

        // 3. LEFT-ALIGNED CATEGORY OVERVIEW CARD WITH SKIA GAUSSIAN BLUR BACKDROP
        float zoneTop = midSepY + 6.0f;
        float zoneBot = botSepY - 6.0f;
        float zoneH = zoneBot - zoneTop;
        if (zoneH > 36.0f && categoryOverview != null) {
            float boxW = leftWidth - sepPad * 2.0f;
            float wrapW = Math.max(40.0f, boxW - 18.0f);
            List<String> wrapped = skia.wrapLines(categoryOverview, wrapW);
            float lineH = 10.6f;
            int maxLines = Math.max(1, (int) ((zoneH - 28.0f) / lineH));
            int lineCount = Math.min(wrapped.size(), maxLines);
            float contentH = 19.0f + lineCount * lineH;

            float cardH = Math.min(zoneH, Math.max(contentH + 14.0f, zoneH * 0.94f));
            float cardTop = zoneTop + (zoneH - cardH) * 0.5f;

            float blurInsetX = Math.min(4.0f, boxW * 0.06f);
            float blurInsetY = 2.0f;
            float boxX = sepPad + blurInsetX;
            float boxY = cardTop + blurInsetY;
            float boxInnerW = Math.max(12.0f, boxW - blurInsetX * 2.0f);
            float boxInnerH = Math.max(12.0f, cardH - blurInsetY * 2.0f);

            skia.drawVectorGaussianBlurBox(boxX, boxY, boxInnerW, boxInnerH, 6.0f,
                    JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_655D53, 220), 8.0f);
            skia.drawVectorCard(boxX, boxY, boxInnerW, boxInnerH, 6.0f,
                    JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_524C40, 236),
                    JZVideoPalette.PALETTE_7A7164, 1.0f, false);

            float contentTop = boxY + 6.0f;
            String overviewBadge = JZLocale.tr("jz.menu.category_overview");
            float badgeW = Math.min(boxInnerW - 12.0f, Math.max(66.0f, skia.measureTextWidth(overviewBadge, true) + 12.0f));
            skia.drawVectorCard(boxX + 6.0f, contentTop, badgeW, 13.5f, 3.0f,
                    JZVideoPalette.PALETTE_585349, JZVideoPalette.PALETTE_8D8477, 0.8f, false);
            skia.drawText(skia.truncateToWidth(overviewBadge, badgeW - 8.0f, true),
                    boxX + 11.0f, contentTop + 2.5f, JZVideoPalette.PALETTE_8D8477, true, true);

            float textY = contentTop + 18.0f;
            float leftTextX = boxX + 7.0f;
            for (int l = 0; l < lineCount; l++) {
                String lineStr = wrapped.get(l);
                if (!lineStr.isEmpty()) {
                    skia.drawText(lineStr, leftTextX, textY + l * lineH,
                            JZVideoPalette.PALETTE_8D8477, false, true);
                }
            }
        }

        skia.drawVectorLine(sepPad, botSepY, leftWidth - sepPad, botSepY, JZVideoPalette.PALETTE_655D53, 1.0f);

        // 4. CATEGORY TABS + 4 ACTION BUTTONS (Uniform High-Contrast Style with Smooth Highlight Transitions)
        renderLeftPanelButtonsSkia(skia, leftTitle, screenH, leftWidth, categories, activeCategory, actionLabels, mouseX, mouseY);
    }

    public static boolean useTwoColumnCategories(int totalCount) {
        return totalCount >= 6;
    }

    public static int[] computeCategoryBounds(int index, int totalCount, int leftWidth) {
        int btnPad = 8;
        int catStartY = 44;
        if (useTwoColumnCategories(totalCount)) {
            int colGap = 4;
            int rowGap = 4;
            int catH = 21;
            int bw = Math.max(44, (leftWidth - (btnPad * 2) - colGap) / 2);
            int col = index % 2;
            int row = index / 2;
            int bx = btnPad + col * (bw + colGap);
            int by = catStartY + row * (catH + rowGap);
            return new int[]{bx, by, bw, catH};
        } else {
            int catH = 20;
            int catGap = 3;
            int bw = leftWidth - (btnPad * 2);
            int by = catStartY + index * (catH + catGap);
            return new int[]{btnPad, by, bw, catH};
        }
    }

    public static float getCategorySectionBottom(int totalCount) {
        if (totalCount <= 0) return 44.0f;
        if (useTwoColumnCategories(totalCount)) {
            int rows = (totalCount + 1) / 2;
            return 44.0f + (rows - 1) * 25.0f + 21.0f;
        }
        return 44.0f + (totalCount - 1) * 23.0f + 20.0f;
    }

    private static void renderLeftPanelButtonsSkia(
            Skia2DRenderer skia,
            String screenKey,
            int screenH,
            int leftWidth,
            String[] categories,
            int activeCategory,
            String[] actionLabels,
            int mouseX,
            int mouseY
    ) {
        ChromeAnimState anim = CHROME_ANIMS.computeIfAbsent(screenKey != null ? screenKey : "menu", k -> new ChromeAnimState());
        long now = System.nanoTime();
        float dtSec = JZUiAnimator.computeDtSec(anim.lastNanos, now);
        anim.lastNanos = now;
        if (anim.tabHover.length < categories.length) {
            anim.tabHover = new float[categories.length];
            anim.tabActive = new float[categories.length];
        }
        if (anim.actionHover.length < actionLabels.length) {
            anim.actionHover = new float[actionLabels.length];
        }

        net.minecraft.client.Minecraft mcFocus = net.minecraft.client.Minecraft.getInstance();
        net.minecraft.client.gui.components.AbstractWidget focusedWidget =
                (mcFocus != null && mcFocus.screen != null
                        && mcFocus.screen.getFocused() instanceof net.minecraft.client.gui.components.AbstractWidget aw)
                        ? aw : null;

        int btnPad = 8;
        int[] activeRect = null;
        for (int i = 0; i < categories.length; i++) {
            int[] rect = computeCategoryBounds(i, categories.length, leftWidth);
            int bx = rect[0];
            int by = rect[1];
            int bw = rect[2];
            int catH = rect[3];
            boolean active = (i == activeCategory);
            if (active) activeRect = rect;
            boolean focusedHere = focusedWidget != null
                    && Math.abs(focusedWidget.getX() - bx) <= 2
                    && Math.abs(focusedWidget.getY() - by) <= 2;
            boolean hovered = focusedHere
                    || (mouseX >= bx && mouseX <= bx + bw && mouseY >= by && mouseY <= by + catH);

            anim.tabHover[i] = JZUiAnimator.approach(anim.tabHover[i], hovered ? 1.0f : 0.0f, dtSec, 15.0f);
            anim.tabActive[i] = JZUiAnimator.approach(anim.tabActive[i], active ? 1.0f : 0.0f, dtSec, 14.0f);
            float hT = JZUiAnimator.smoothstep(anim.tabHover[i]);
            float aT = JZUiAnimator.smoothstep(anim.tabActive[i]);

            int baseFill = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_00082E, JZVideoPalette.PALETTE_001352, hT);
            int fillCol = JZUiAnimator.lerpArgb(baseFill, JZVideoPalette.PALETTE_001D45, aT);
            int baseBorder = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_696259, 0xFF4FD1FF, hT);
            int borderCol = JZUiAnimator.lerpArgb(baseBorder, JZVideoPalette.PALETTE_8D8477, aT * (1.0f - hT));
            int textCol = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_7B7368, JZVideoPalette.PALETTE_8D8477, Math.max(hT, aT));

            skia.drawVectorCard(bx, by, bw, catH, 4.0f, fillCol, borderCol, 1.0f + 0.35f * aT + 0.45f * hT, false);
            if (!active && hT > 0.02f) {
                skia.drawVectorRoundRect(bx + 2.5f, by + 5.0f, 2.0f, catH - 10.0f, 1.0f,
                        JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_003D7C, hT));
            }
            String catLabel = skia.truncateToWidth(categories[i], bw - 12.0f, active);
            skia.drawCenteredText(catLabel, bx + bw * 0.5f, by + (catH - 8.0f) * 0.5f, textCol, active, true);
        }

        // Smooth gliding active tab indicator pill
        if (activeRect != null) {
            float targetIndX = activeRect[0] + 2.5f;
            float targetIndY = activeRect[1] + 3.5f;
            float targetIndH = activeRect[3] - 7.0f;
            if (anim.indicatorX < 0.0f) {
                anim.indicatorX = targetIndX;
                anim.indicatorY = targetIndY;
                anim.indicatorH = targetIndH;
            } else {
                anim.indicatorX = JZUiAnimator.approach(anim.indicatorX, targetIndX, dtSec, 18.0f);
                anim.indicatorY = JZUiAnimator.approach(anim.indicatorY, targetIndY, dtSec, 18.0f);
                anim.indicatorH = JZUiAnimator.approach(anim.indicatorH, targetIndH, dtSec, 18.0f);
            }
            skia.drawVectorRoundRect(anim.indicatorX, anim.indicatorY, 3.0f, anim.indicatorH, 1.5f,
                    JZVideoPalette.PALETTE_17458F);
        }

        int btnH = 18;
        int btnW = (leftWidth - (btnPad * 3)) / 2;
        int btnY1 = screenH - (btnH * 2) - 14;
        int btnY2 = screenH - btnH - 8;
        int[][] bounds = {
                {btnPad, btnY1},
                {btnPad * 2 + btnW, btnY1},
                {btnPad, btnY2},
                {btnPad * 2 + btnW, btnY2}
        };

        // High-contrast Dark Diamond Blue buttons against Acacia Bark panel
        int[] baseFills = {
                JZVideoPalette.PALETTE_001352,
                JZVideoPalette.PALETTE_00285F,
                JZVideoPalette.PALETTE_000B45,
                JZVideoPalette.PALETTE_00082E
        };
        int[] hoverFills = {
                JZVideoPalette.PALETTE_071953,
                JZVideoPalette.PALETTE_00337C,
                JZVideoPalette.PALETTE_001D45,
                JZVideoPalette.PALETTE_000E3C
        };
        int[] baseBorders = {
                JZVideoPalette.PALETTE_133A72,
                JZVideoPalette.PALETTE_003D7D,
                JZVideoPalette.PALETTE_003464,
                JZVideoPalette.PALETTE_696259
        };

        for (int b = 0; b < actionLabels.length; b++) {
            int bx = bounds[b][0];
            int by = bounds[b][1];
            boolean focusedHere = focusedWidget != null
                    && Math.abs(focusedWidget.getX() - bx) <= 2
                    && Math.abs(focusedWidget.getY() - by) <= 2;
            boolean hovered = focusedHere
                    || (mouseX >= bx && mouseX <= bx + btnW && mouseY >= by && mouseY <= by + btnH);
            anim.actionHover[b] = JZUiAnimator.approach(anim.actionHover[b], hovered ? 1.0f : 0.0f, dtSec, 15.0f);
            float ah = JZUiAnimator.smoothstep(anim.actionHover[b]);

            int fillCol = JZUiAnimator.lerpArgb(baseFills[b], hoverFills[b], ah);
            int borderCol = JZUiAnimator.lerpArgb(baseBorders[b], 0xFF4FD1FF, ah);
            int textCol = JZVideoPalette.PALETTE_8D8477;

            skia.drawVectorCard(bx, by, btnW, btnH, 4.0f, fillCol, borderCol, 1.0f + 0.75f * ah, false);
            String label = skia.truncateToWidth(actionLabels[b], btnW - 8.0f, true);
            skia.drawCenteredText(label, bx + btnW * 0.5f, by + (btnH - 8.0f) * 0.5f, textCol, true, true);
        }
    }

    private static final class ChromeAnimState {
        float[] tabHover = new float[16];
        float[] tabActive = new float[16];
        float[] actionHover = new float[8];
        float indicatorX = -1.0f;
        float indicatorY = -1.0f;
        float indicatorH = 14.0f;
        long lastNanos = 0L;
    }

    public static void renderScrollbarSkia(Skia2DRenderer skia, int screenW, int screenH, int scrollOffset, int maxScroll) {
        if (maxScroll <= 0) {
            return;
        }
        float trackX = screenW - 12.0f;
        float trackTop = 48.0f;
        float trackH = Math.max(24.0f, screenH - 62.0f);
        skia.drawVectorCard(trackX, trackTop, 5.0f, trackH, 2.5f,
                JZVideoPalette.PALETTE_000936, JZVideoPalette.PALETTE_585349, 0.8f, false);

        float ratio = trackH / (trackH + maxScroll);
        float thumbH = Math.max(18.0f, trackH * ratio);
        float progress = (float) scrollOffset / (float) maxScroll;
        float thumbY = trackTop + (trackH - thumbH) * progress;
        skia.drawVectorCard(trackX + 0.5f, thumbY, 4.0f, thumbH, 2.0f,
                JZVideoPalette.PALETTE_003D7C, JZVideoPalette.PALETTE_8D8477, 0.8f, false);
    }

    public static void renderFallbackChrome(
            GuiGraphics guiGraphics,
            Font font,
            int screenW,
            int screenH,
            int leftWidth,
            String leftTitle,
            String rightHeaderTitle,
            String rightHeaderDetail,
            String[] categories,
            int activeCategory,
            String description,
            String[] actionLabels
    ) {
        int rightLeft = leftWidth;
        int rightWidth = screenW - leftWidth;
        guiGraphics.fill(rightLeft, 0, screenW, screenH, JZVideoPalette.PALETTE_000E3C);
        guiGraphics.fill(rightLeft, 0, screenW, 38, JZVideoPalette.PALETTE_001D45);
        guiGraphics.fill(0, 0, leftWidth, screenH, JZVideoPalette.PALETTE_484336);
        guiGraphics.fill(0, 0, leftWidth, 38, JZVideoPalette.PALETTE_504B40);
        guiGraphics.fill(leftWidth - 1, 0, leftWidth, screenH, JZVideoPalette.PALETTE_696259);

        if (font != null) {
            guiGraphics.drawCenteredString(font, leftTitle, leftWidth / 2, 15, JZVideoPalette.PALETTE_8D8477);
            String fbHeader = rightHeaderTitle + " • " + rightHeaderDetail;
            int maxHeaderW = Math.max(40, rightWidth - 36);
            if (font.width(fbHeader) > maxHeaderW) {
                fbHeader = font.plainSubstrByWidth(fbHeader, Math.max(12, maxHeaderW - 8)) + "...";
            }
            guiGraphics.drawString(font, fbHeader, rightLeft + 24, 15, JZVideoPalette.PALETTE_8D8477, true);

            int btnPad = 8;
            for (int i = 0; i < categories.length; i++) {
                int[] rect = computeCategoryBounds(i, categories.length, leftWidth);
                int bx = rect[0];
                int by = rect[1];
                int bw = rect[2];
                int catH = rect[3];
                boolean active = (i == activeCategory);
                guiGraphics.fill(bx, by, bx + bw, by + catH,
                        active ? JZVideoPalette.PALETTE_001D45 : JZVideoPalette.PALETTE_00082E);
                guiGraphics.renderOutline(bx, by, bw, catH,
                        active ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_696259);
                String catText = categories[i];
                if (font.width(catText) > bw - 8) {
                    catText = font.plainSubstrByWidth(catText, Math.max(8, bw - 14)) + "...";
                }
                guiGraphics.drawCenteredString(font, catText, bx + bw / 2, by + (catH - 8) / 2,
                        active ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7B7368);
            }

            int catBotY = Math.round(getCategorySectionBottom(categories.length)) + 8;
            int botSepY = (screenH - 50) - 8;
            if (botSepY - catBotY > 28 && description != null) {
                guiGraphics.fill(btnPad, catBotY + 2, leftWidth - btnPad, botSepY - 2, JZVideoPalette.PALETTE_524C40);
                guiGraphics.renderOutline(btnPad, catBotY + 2, leftWidth - btnPad * 2, (botSepY - 2) - (catBotY + 2), JZVideoPalette.PALETTE_7A7164);
                var descLines = font.split(Component.literal(description), Math.max(40, leftWidth - 24));
                int maxL = Math.max(1, (botSepY - catBotY - 12) / 10);
                for (int l = 0; l < Math.min(descLines.size(), maxL); l++) {
                    guiGraphics.drawString(font, descLines.get(l), btnPad + 5, catBotY + 7 + l * 10, JZVideoPalette.PALETTE_8D8477, false);
                }
            }

            int btnH = 18;
            int btnW = (leftWidth - (btnPad * 3)) / 2;
            int btnY1 = screenH - (btnH * 2) - 14;
            int btnY2 = screenH - btnH - 8;
            int[][] bounds = {{btnPad, btnY1}, {btnPad * 2 + btnW, btnY1}, {btnPad, btnY2}, {btnPad * 2 + btnW, btnY2}};
            int[] baseFills = {
                    JZVideoPalette.PALETTE_001352,
                    JZVideoPalette.PALETTE_00285F,
                    JZVideoPalette.PALETTE_000B45,
                    JZVideoPalette.PALETTE_00082E
            };
            for (int b = 0; b < actionLabels.length; b++) {
                int bx = bounds[b][0];
                int by = bounds[b][1];
                guiGraphics.fill(bx, by, bx + btnW, by + btnH, baseFills[b]);
                guiGraphics.renderOutline(bx, by, btnW, btnH, JZVideoPalette.PALETTE_696259);
                guiGraphics.drawCenteredString(font, actionLabels[b], bx + btnW / 2, by + 5, JZVideoPalette.PALETTE_8D8477);
            }
        }
    }
}
