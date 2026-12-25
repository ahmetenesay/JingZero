package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;

/**
 * Pure GPU Skia Vector Dropdown Widget using strictly the 31-color Acacia Bark & Dark Diamond Blue palette.
 */
public class CyberDropdownWidget extends AbstractWidget {

    private static final int ITEM_HEIGHT = 18;

    private final String title;
    private final List<String> options;
    private int selectedIndex;
    private boolean open = false;
    private int popupScrollOffset = 0;
    private float openAnim = 0.0f;
    private float hoverAnim = 0.0f;
    private float[] rowHoverAnims;
    private long lastAnimNanos = 0L;
    private final Consumer<Integer> onSelect;
    private final String description;
    private String disabledReason = null;
    private final Consumer<String> onHover;

    public CyberDropdownWidget(
            int x, int y, int width, int height,
            String title, List<String> options, int initialIndex,
            Consumer<Integer> onSelect, String description, Consumer<String> onHover
    ) {
        super(x, y, width, height, Component.literal(title));
        this.title = title;
        this.options = options;
        this.rowHoverAnims = new float[Math.max(1, options.size())];
        this.selectedIndex = Math.max(0, Math.min(initialIndex, options.size() - 1));
        this.onSelect = onSelect;
        this.description = description;
        this.onHover = onHover;
    }

    public CyberDropdownWidget(
            int x, int y, int width, int height,
            String title, List<String> options, int initialIndex,
            Consumer<Integer> onSelect
    ) {
        this(x, y, width, height, title, options, initialIndex, onSelect, null, null);
    }

    public int getSelectedIndex() {
        return selectedIndex;
    }

    public void setSelectedIndex(int index) {
        this.selectedIndex = Math.max(0, Math.min(index, options.size() - 1));
    }

    public void cycleOption(int delta) {
        if (options.isEmpty()) return;
        int next = (selectedIndex + delta) % options.size();
        if (next < 0) next += options.size();
        if (next != selectedIndex) {
            selectedIndex = next;
            if (onSelect != null) {
                onSelect.accept(selectedIndex);
            }
        }
    }

    public String getSelectedValue() {
        return (selectedIndex >= 0 && selectedIndex < options.size()) ? options.get(selectedIndex) : "";
    }

    public boolean isOpen() {
        return open;
    }

    public boolean isAnimatingPopup() {
        return open || openAnim > 0.005f;
    }

    public float getOpenAnimationProgress() {
        return JZUiAnimator.easeOutCubic(openAnim);
    }

    /**
     * Advances smooth open/close &amp; hover animations (exposed for deterministic verification).
     */
    public void advanceAnimation(float dtSec, boolean hovered) {
        openAnim = JZUiAnimator.stepTowards(openAnim, open ? 1.0f : 0.0f, dtSec, 0.22f);
        hoverAnim = JZUiAnimator.approach(hoverAnim, (hovered || open) ? 1.0f : 0.0f, dtSec, 14.0f);
    }

    public String getDescription() {
        if (!this.active && disabledReason != null && !disabledReason.isEmpty()) {
            if (description == null || description.isEmpty()) {
                return disabledReason;
            }
            return description + "\n\n" + disabledReason;
        }
        return description;
    }

    public String getDisabledReason() {
        return disabledReason;
    }

    public void setDisabledReason(String reason) {
        this.disabledReason = reason;
    }

    public void setOpen(boolean open) {
        this.open = open;
        if (open) {
            clampScrollAndCenterSelected(true, getScreenHeight());
        }
    }

    private int computeBoxWidth() {
        int w = getWidth();
        return Math.min(188, Math.max(120, (int) (w * 0.50f)));
    }

    private int getScreenHeight() {
        Minecraft mc = Minecraft.getInstance();
        Screen cur = (mc != null) ? mc.screen : null;
        return (cur != null) ? cur.height : 360;
    }

    private int computeVisibleCount() {
        return computeVisibleCount(getScreenHeight());
    }

    int computeVisibleCount(int screenH) {
        if (options.isEmpty()) {
            return 0;
        }
        int y = getY();
        int h = getHeight();
        int availBelow = Math.max(0, (screenH - 6) - (y + h + 2));
        int availAbove = Math.max(0, y - 8);
        int maxAvailH = Math.max(availBelow, availAbove);
        int maxItems = Math.max(1, maxAvailH / ITEM_HEIGHT);
        return Math.min(options.size(), Math.min(10, maxItems));
    }

    private void clampScrollAndCenterSelected(boolean centerSelected, int screenH) {
        int visible = computeVisibleCount(screenH);
        int maxOffset = Math.max(0, options.size() - visible);
        if (centerSelected && visible > 0 && selectedIndex >= 0 && selectedIndex < options.size()) {
            if (selectedIndex < popupScrollOffset || selectedIndex >= popupScrollOffset + visible) {
                popupScrollOffset = selectedIndex - Math.max(0, visible / 2);
            }
        }
        if (popupScrollOffset < 0) popupScrollOffset = 0;
        if (popupScrollOffset > maxOffset) popupScrollOffset = maxOffset;
    }

    private int computePopupTop(int popupH) {
        return computePopupTop(popupH, getScreenHeight());
    }

    int computePopupTop(int popupH, int screenH) {
        int y = getY();
        int h = getHeight();
        int below = y + h + 2;
        if (below + popupH > screenH - 6) {
            int above = y - popupH - 2;
            if (above >= 6) {
                return above;
            }
            return Math.max(6, screenH - 6 - popupH);
        }
        return below;
    }

    public boolean isPopupMouseOver(double mouseX, double mouseY) {
        if (!open || !visible || options.isEmpty()) {
            return false;
        }
        int screenH = getScreenHeight();
        int visibleCount = computeVisibleCount(screenH);
        int popupH = visibleCount * ITEM_HEIGHT;
        int popupTop = computePopupTop(popupH, screenH);
        int boxW = computeBoxWidth();
        int boxX = getX() + getWidth() - boxW;
        return mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= popupTop && mouseY <= popupTop + popupH;
    }

    public int getPopupScrollOffset() {
        return popupScrollOffset;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!this.open || !this.active || !this.visible || options.isEmpty()) {
            return false;
        }
        int screenH = getScreenHeight();
        int visibleCount = computeVisibleCount(screenH);
        int maxOffset = Math.max(0, options.size() - visibleCount);
        if (maxOffset <= 0) {
            return isPopupMouseOver(mouseX, mouseY);
        }
        if (isPopupMouseOver(mouseX, mouseY) || isMouseOver(mouseX, mouseY)) {
            int step = delta > 0 ? -1 : (delta < 0 ? 1 : 0);
            if (step != 0) {
                popupScrollOffset = Math.max(0, Math.min(maxOffset, popupScrollOffset + step));
            }
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!this.active || !this.visible) return false;

        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        int boxW = computeBoxWidth();
        int boxX = x + w - boxW;
        Minecraft mc = Minecraft.getInstance();

        if (this.open) {
            int screenH = getScreenHeight();
            int visibleCount = computeVisibleCount(screenH);
            clampScrollAndCenterSelected(false, screenH);
            int popupH = visibleCount * ITEM_HEIGHT;
            int popupTop = computePopupTop(popupH, screenH);

            if (popupH > 0 && mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= popupTop && mouseY <= popupTop + popupH) {
                int clickedRow = (int) ((mouseY - popupTop) / ITEM_HEIGHT);
                int clickedIndex = popupScrollOffset + clickedRow;
                if (clickedRow >= 0 && clickedRow < visibleCount && clickedIndex >= 0 && clickedIndex < options.size()) {
                    this.selectedIndex = clickedIndex;
                    if (onSelect != null) {
                        onSelect.accept(clickedIndex);
                    }
                }
                this.open = false;
                if (mc != null && mc.getSoundManager() != null) {
                    playDownSound(mc.getSoundManager());
                }
                return true;
            }

            if (mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= y && mouseY <= y + h) {
                this.open = false;
                if (mc != null && mc.getSoundManager() != null) {
                    playDownSound(mc.getSoundManager());
                }
                return true;
            }

            this.open = false;
            return true;
        } else {
            if (!options.isEmpty() && mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= y && mouseY <= y + h) {
                this.open = true;
                clampScrollAndCenterSelected(true, getScreenHeight());
                if (mc != null && mc.getSoundManager() != null) {
                    playDownSound(mc.getSoundManager());
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        // Handled in mouseClicked for popup hit-testing
    }

    @Override
    protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (isHoveredOrFocused() && onHover != null && description != null) {
            onHover.accept(description);
        }

        long now = System.nanoTime();
        float dtSec = JZUiAnimator.computeDtSec(lastAnimNanos, now);
        lastAnimNanos = now;
        if (!this.active && this.open) {
            this.open = false;
        }
        boolean hover = this.active && isHoveredOrFocused();
        advanceAnimation(dtSec, hover);

        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        float hT = JZUiAnimator.smoothstep(hoverAnim);
        float oT = JZUiAnimator.easeOutCubic(openAnim);
        boolean disabled = !this.active;

        int labelColor = disabled
                ? JZVideoPalette.PALETTE_585349
                : JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_7B7368, JZVideoPalette.PALETTE_8D8477, hT);
        int boxW = computeBoxWidth();
        int boxX = x + w - boxW;
        int baseFill = disabled
                ? JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_000B2D, 210)
                : JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_000B45, JZVideoPalette.PALETTE_001D45, hT);
        int boxFill = disabled ? baseFill : JZUiAnimator.lerpArgb(baseFill, JZVideoPalette.PALETTE_00214A, oT);
        int outlineColor = disabled
                ? JZVideoPalette.PALETTE_524C40
                : JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_696259, JZVideoPalette.PALETTE_8D8477, Math.max(hT, oT));
        int valueColor = disabled ? JZVideoPalette.PALETTE_585349 : JZVideoPalette.PALETTE_8D8477;
        int arrowColor = disabled
                ? JZVideoPalette.PALETTE_524C40
                : JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_7B7368, JZVideoPalette.PALETTE_8D8477, Math.max(hT, oT));

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            int rowBg = disabled
                    ? JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_000936, 95)
                    : JZUiAnimator.lerpArgb(
                    JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_000936, 130),
                    JZVideoPalette.PALETTE_000E3C, hT);
            int rowBorder = disabled
                    ? JZVideoPalette.PALETTE_000B2D
                    : JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_000B2D, JZVideoPalette.PALETTE_003D7C, hT);
            skia.drawVectorCard(x, y, w, h, 4.0f, rowBg, rowBorder, 0.9f + 0.25f * hT, false);

            String labelText = skia.truncateToWidth(title, Math.max(40.0f, (boxX - x) - 12.0f));
            skia.drawText(labelText, x + 8.0f, y + (h - 8.0f) * 0.5f, labelColor, !disabled && (hover || oT > 0.4f), true);

            // Dropdown rounded box (deep sapphire fill + distinct Acacia contour + arrow/lock divider)
            skia.drawVectorCard(boxX, y + 1, boxW, h - 2, 4.0f, boxFill, outlineColor, 1.1f, false);
            skia.drawVectorLine(boxX + boxW - 18.0f, y + 4.0f, boxX + boxW - 18.0f, y + h - 4.0f,
                    JZVideoPalette.PALETTE_524C40, 1.0f);

            String selText = skia.truncateToWidth(getSelectedValue(), boxW - 26.0f);
            skia.drawText(selText, boxX + 7.0f, y + (h - 8.0f) * 0.5f, valueColor, false, true);

            if (disabled) {
                // Crisp Skia vector padlock glyph so locked state (e.g. DLSS/XeSS active) is unmistakable
                float lx = boxX + boxW - 9.5f;
                float ly = y + h * 0.5f;
                skia.drawVectorRoundRectOutline(lx - 2.6f, ly - 5.0f, 5.2f, 5.0f, 2.4f, JZVideoPalette.PALETTE_696259, 1.15f);
                skia.drawVectorRoundRect(lx - 3.6f, ly - 1.2f, 7.2f, 5.4f, 1.2f, JZVideoPalette.PALETTE_696259);
                skia.drawVectorCircle(lx, ly + 1.5f, 1.0f, JZVideoPalette.PALETTE_000B2D, 0, 0.0f);
            } else {
                // Crisp Skia Vector Chevron
                skia.drawVectorChevron(boxX + boxW - 9.5f, y + h * 0.5f, 3.5f, oT >= 0.5f, arrowColor, 1.5f);
            }
            return;
        }

        guiGraphics.drawString(Minecraft.getInstance().font, title, x + 8, y + (h - 8) / 2, labelColor, true);
        guiGraphics.fill(boxX, y, boxX + boxW, y + h, boxFill);
        guiGraphics.renderOutline(boxX, y, boxW, h, outlineColor);
        String selText = getSelectedValue();
        if (Minecraft.getInstance().font.width(selText) > boxW - 20) {
            selText = Minecraft.getInstance().font.plainSubstrByWidth(selText, boxW - 24) + "...";
        }
        guiGraphics.drawString(Minecraft.getInstance().font, selText, boxX + 6, y + (h - 8) / 2, valueColor, true);
        guiGraphics.drawString(Minecraft.getInstance().font, disabled ? "x" : (oT >= 0.5f ? "▲" : "▼"), boxX + boxW - 14, y + (h - 8) / 2, arrowColor, false);
    }

    /**
     * Renders the open (or smoothly closing) dropdown menu on top of all other widgets with Skia drop shadow.
     */
    public void renderDropdownOverlay(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        if ((!open && openAnim <= 0.005f) || options.isEmpty()) return;

        float ease = JZUiAnimator.easeOutCubic(openAnim);
        float alpha = JZUiAnimator.smoothstep(openAnim);
        if (ease <= 0.005f) return;

        int x = getX();
        int y = getY();
        int h = getHeight();
        int w = getWidth();
        int boxW = computeBoxWidth();
        int boxX = x + w - boxW;
        int screenH = getScreenHeight();
        int visibleCount = computeVisibleCount(screenH);
        clampScrollAndCenterSelected(false, screenH);
        int fullPopupH = visibleCount * ITEM_HEIGHT;
        int fullPopupTop = computePopupTop(fullPopupH, screenH);
        boolean opensUpward = fullPopupTop < y;
        float animPopupH = Math.max(4.0f, fullPopupH * ease);
        float animPopupTop = opensUpward ? (fullPopupTop + (fullPopupH - animPopupH)) : fullPopupTop;
        float animPopupBot = animPopupTop + animPopupH;

        boolean scrollable = options.size() > visibleCount;
        float contentRightPad = scrollable ? 6.0f : 0.0f;

        if (rowHoverAnims.length < options.size()) {
            rowHoverAnims = new float[options.size()];
        }
        float rowDt = 1.0f / 60.0f;

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            int cardBg = JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_00082E, alpha);
            int cardBorder = JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_7B7368, alpha);
            skia.drawVectorCard(boxX, animPopupTop, boxW, animPopupH, 4.0f, cardBg, cardBorder, 1.15f, alpha >= 0.35f);

            float rowHighlightW = Math.max(8.0f, boxW - 4.0f - contentRightPad);
            for (int row = 0; row < visibleCount; row++) {
                int i = popupScrollOffset + row;
                float itemY = animPopupTop + (row * ITEM_HEIGHT);
                if (itemY + ITEM_HEIGHT * 0.55f > animPopupBot) break;
                boolean hovered = open && mouseX >= boxX && mouseX <= boxX + boxW - contentRightPad
                        && mouseY >= itemY && mouseY < itemY + ITEM_HEIGHT;
                boolean selected = (i == selectedIndex);
                rowHoverAnims[i] = JZUiAnimator.approach(rowHoverAnims[i], hovered ? 1.0f : 0.0f, rowDt, 16.0f);
                float rh = JZUiAnimator.smoothstep(rowHoverAnims[i]);
                float itemH = Math.min(ITEM_HEIGHT, animPopupBot - itemY);

                if (rh > 0.01f || selected) {
                    int baseRowCol = selected ? JZVideoPalette.PALETTE_002258
                            : JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_00337C, 0);
                    int blended = JZUiAnimator.lerpArgb(baseRowCol, JZVideoPalette.PALETTE_00337C, rh);
                    skia.drawVectorRoundRect(boxX + 2.0f, itemY + 1.5f, rowHighlightW, Math.max(2.0f, itemH - 3.0f),
                            3.0f, JZUiAnimator.scaleAlpha(blended, alpha));
                }
                if (selected && itemH > 8.0f) {
                    skia.drawVectorRoundRect(boxX + 3.0f, itemY + 4.0f, 2.0f, itemH - 8.0f, 1.0f,
                            JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_8D8477, alpha));
                }

                if (row > 0) {
                    skia.drawVectorLine(boxX + 4.0f, itemY, boxX + boxW - 4.0f - contentRightPad, itemY,
                            JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_585349, alpha), 0.75f);
                }

                if (itemH >= ITEM_HEIGHT * 0.72f) {
                    int textColor = JZUiAnimator.lerpArgb(
                            selected ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7B7368,
                            JZVideoPalette.PALETTE_8D8477, rh);
                    String itemText = skia.truncateToWidth(options.get(i), Math.max(16.0f, boxW - 16.0f - contentRightPad));
                    skia.drawText(itemText, boxX + 8.0f, itemY + (ITEM_HEIGHT - 8.0f) * 0.5f,
                            JZUiAnimator.scaleAlpha(textColor, alpha), selected || hovered, alpha >= 0.4f);
                }
            }

            if (scrollable && animPopupH >= 16.0f) {
                float trackX = boxX + boxW - 5.0f;
                float trackY = animPopupTop + 3.0f;
                float trackH = Math.max(8.0f, animPopupH - 6.0f);
                skia.drawVectorRoundRect(trackX, trackY, 2.5f, trackH, 1.25f,
                        JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_002258, alpha));
                int maxOff = Math.max(1, options.size() - visibleCount);
                float thumbH = Math.max(8.0f, trackH * ((float) visibleCount / (float) options.size()));
                float thumbY = trackY + (trackH - thumbH) * ((float) popupScrollOffset / (float) maxOff);
                skia.drawVectorRoundRect(trackX, thumbY, 2.5f, thumbH, 1.25f,
                        JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_7A7164, alpha));
            }
            return;
        }

        int fbTop = Math.round(animPopupTop);
        int fbH = Math.round(animPopupH);
        guiGraphics.fill(boxX, fbTop, boxX + boxW, fbTop + fbH, JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_00082E, alpha));
        guiGraphics.renderOutline(boxX, fbTop, boxW, fbH, JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_7B7368, alpha));
        int fbRightPad = scrollable ? 6 : 0;
        var mcFont = Minecraft.getInstance().font;
        for (int row = 0; row < visibleCount; row++) {
            int i = popupScrollOffset + row;
            int itemY = fbTop + (row * ITEM_HEIGHT);
            if (itemY + ITEM_HEIGHT > fbTop + fbH + 1) break;
            boolean hovered = open && mouseX >= boxX && mouseX <= boxX + boxW - fbRightPad && mouseY >= itemY && mouseY < itemY + ITEM_HEIGHT;
            boolean selected = (i == selectedIndex);
            if (hovered) {
                guiGraphics.fill(boxX + 1, itemY + 1, boxX + boxW - 1 - fbRightPad, itemY + ITEM_HEIGHT - 1,
                        JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_00337C, alpha));
            } else if (selected) {
                guiGraphics.fill(boxX + 1, itemY + 1, boxX + boxW - 1 - fbRightPad, itemY + ITEM_HEIGHT - 1,
                        JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_002258, alpha));
            }
            int textColor = hovered ? JZVideoPalette.PALETTE_8D8477 : (selected ? JZVideoPalette.PALETTE_7A7164 : JZVideoPalette.PALETTE_696259);
            if (mcFont != null && alpha > 0.15f) {
                String label = options.get(i);
                int maxW = Math.max(12, boxW - 16 - fbRightPad);
                if (mcFont.width(label) > maxW) {
                    label = mcFont.plainSubstrByWidth(label, Math.max(8, maxW - 8)) + "...";
                }
                guiGraphics.drawString(mcFont, label, boxX + 8, itemY + (ITEM_HEIGHT - 8) / 2,
                        JZUiAnimator.scaleAlpha(textColor, alpha), true);
            }
        }
        if (scrollable && fbH >= 16) {
            int trackX = boxX + boxW - 5;
            int trackY = fbTop + 3;
            int trackH = Math.max(8, fbH - 6);
            guiGraphics.fill(trackX, trackY, trackX + 2, trackY + trackH, JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_002258, alpha));
            int maxOff = Math.max(1, options.size() - visibleCount);
            int thumbH = Math.max(8, (int) (trackH * ((float) visibleCount / (float) options.size())));
            int thumbY = trackY + (int) ((trackH - thumbH) * ((float) popupScrollOffset / (float) maxOff));
            guiGraphics.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_7A7164, alpha));
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        defaultButtonNarrationText(narrationElementOutput);
    }
}
