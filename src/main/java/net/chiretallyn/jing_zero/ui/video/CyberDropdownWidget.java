package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.ui.upqual2d.SkiaOmniUpqualifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;

/**
 * Pure GPU Skia Vector Dropdown Widget using strictly the 37-color Acacia Bark & Dark Diamond Blue palette.
 */
public class CyberDropdownWidget extends AbstractWidget {

    private static final int ITEM_HEIGHT = 18;

    private final String title;
    private final List<String> options;
    private int selectedIndex;
    private boolean open = false;
    private int popupScrollOffset = 0;
    private final Consumer<Integer> onSelect;
    private final String description;
    private final Consumer<String> onHover;

    public CyberDropdownWidget(
            int x, int y, int width, int height,
            String title, List<String> options, int initialIndex,
            Consumer<Integer> onSelect, String description, Consumer<String> onHover
    ) {
        super(x, y, width, height, Component.literal(title));
        this.title = title;
        this.options = options;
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

    public String getSelectedValue() {
        return (selectedIndex >= 0 && selectedIndex < options.size()) ? options.get(selectedIndex) : "";
    }

    public boolean isOpen() {
        return open;
    }

    public String getDescription() {
        return description;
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

        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        boolean hover = isHoveredOrFocused();

        int labelColor = hover ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7B7368;
        int boxW = computeBoxWidth();
        int boxX = x + w - boxW;
        int boxFill = open ? JZVideoPalette.PALETTE_00214A
                : (hover ? JZVideoPalette.PALETTE_001D45 : JZVideoPalette.PALETTE_000B45);
        int outlineColor = (open || hover) ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_655D53;
        int valueColor = (open || hover) ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7A7164;
        int arrowColor = open ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7B7368;

        SkiaOmniUpqualifier skia = SkiaOmniUpqualifier.getInstance();
        if (skia.isVectorUiReady()) {
            int rowBg = hover ? JZVideoPalette.PALETTE_000E3C : JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_000936, 130);
            int rowBorder = hover ? JZVideoPalette.PALETTE_003D7C : JZVideoPalette.PALETTE_000B2D;
            skia.drawVectorCard(x, y, w, h, 4.0f, rowBg, rowBorder, 0.9f, false);

            String labelText = skia.truncateToWidth(title, Math.max(40.0f, (boxX - x) - 12.0f));
            skia.drawText(labelText, x + 8.0f, y + (h - 8.0f) * 0.5f, labelColor, hover, true);

            // Dropdown rounded box (deep sapphire fill + distinct Acacia contour + arrow divider)
            skia.drawVectorCard(boxX, y + 1, boxW, h - 2, 4.0f, boxFill, outlineColor, 1.1f, false);
            skia.drawVectorLine(boxX + boxW - 18.0f, y + 4.0f, boxX + boxW - 18.0f, y + h - 4.0f,
                    JZVideoPalette.PALETTE_524C40, 1.0f);

            String selText = skia.truncateToWidth(getSelectedValue(), boxW - 26.0f);
            skia.drawText(selText, boxX + 7.0f, y + (h - 8.0f) * 0.5f, valueColor, false, true);

            // Crisp Skia Vector Chevron
            skia.drawVectorChevron(boxX + boxW - 9.5f, y + h * 0.5f, 3.5f, open, arrowColor, 1.5f);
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
        guiGraphics.drawString(Minecraft.getInstance().font, open ? "▲" : "▼", boxX + boxW - 14, y + (h - 8) / 2, arrowColor, false);
    }

    /**
     * Renders the open dropdown menu on top of all other widgets with Skia drop shadow.
     */
    public void renderDropdownOverlay(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        if (!open || options.isEmpty()) return;

        int x = getX();
        int w = getWidth();
        int boxW = computeBoxWidth();
        int boxX = x + w - boxW;
        int screenH = getScreenHeight();
        int visibleCount = computeVisibleCount(screenH);
        clampScrollAndCenterSelected(false, screenH);
        int popupH = visibleCount * ITEM_HEIGHT;
        int popupTop = computePopupTop(popupH, screenH);
        boolean scrollable = options.size() > visibleCount;
        float contentRightPad = scrollable ? 6.0f : 0.0f;

        SkiaOmniUpqualifier skia = SkiaOmniUpqualifier.getInstance();
        if (skia.isVectorUiReady()) {
            // Elevated popup card with soft Skia drop shadow
            skia.drawVectorCard(boxX, popupTop, boxW, popupH, 4.0f, JZVideoPalette.PALETTE_00082E, JZVideoPalette.PALETTE_7B7368, 1.15f, true);

            float rowHighlightW = Math.max(8.0f, boxW - 4.0f - contentRightPad);
            for (int row = 0; row < visibleCount; row++) {
                int i = popupScrollOffset + row;
                int itemY = popupTop + (row * ITEM_HEIGHT);
                boolean hovered = mouseX >= boxX && mouseX <= boxX + boxW - contentRightPad && mouseY >= itemY && mouseY < itemY + ITEM_HEIGHT;
                boolean selected = (i == selectedIndex);

                if (hovered) {
                    skia.drawVectorRoundRect(boxX + 2.0f, itemY + 1.5f, rowHighlightW, ITEM_HEIGHT - 3.0f, 3.0f, JZVideoPalette.PALETTE_00337C);
                } else if (selected) {
                    skia.drawVectorRoundRect(boxX + 2.0f, itemY + 1.5f, rowHighlightW, ITEM_HEIGHT - 3.0f, 3.0f, JZVideoPalette.PALETTE_002258);
                    skia.drawVectorRoundRect(boxX + 3.0f, itemY + 4.0f, 2.0f, ITEM_HEIGHT - 8.0f, 1.0f, JZVideoPalette.PALETTE_8D8477);
                }

                if (row > 0) {
                    skia.drawVectorLine(boxX + 4.0f, itemY, boxX + boxW - 4.0f - contentRightPad, itemY, JZVideoPalette.PALETTE_585349, 0.75f);
                }

                int textColor = hovered ? JZVideoPalette.PALETTE_8D8477 : (selected ? JZVideoPalette.PALETTE_7A7164 : JZVideoPalette.PALETTE_696259);
                String itemText = skia.truncateToWidth(options.get(i), Math.max(16.0f, boxW - 16.0f - contentRightPad));
                skia.drawText(itemText, boxX + 8.0f, itemY + (ITEM_HEIGHT - 8.0f) * 0.5f, textColor, selected || hovered, true);
            }

            if (scrollable) {
                float trackX = boxX + boxW - 5.0f;
                float trackY = popupTop + 3.0f;
                float trackH = Math.max(8.0f, popupH - 6.0f);
                skia.drawVectorRoundRect(trackX, trackY, 2.5f, trackH, 1.25f, JZVideoPalette.PALETTE_002258);
                int maxOff = Math.max(1, options.size() - visibleCount);
                float thumbH = Math.max(8.0f, trackH * ((float) visibleCount / (float) options.size()));
                float thumbY = trackY + (trackH - thumbH) * ((float) popupScrollOffset / (float) maxOff);
                skia.drawVectorRoundRect(trackX, thumbY, 2.5f, thumbH, 1.25f, JZVideoPalette.PALETTE_7A7164);
            }
            return;
        }

        guiGraphics.fill(boxX, popupTop, boxX + boxW, popupTop + popupH, JZVideoPalette.PALETTE_00082E);
        guiGraphics.renderOutline(boxX, popupTop, boxW, popupH, JZVideoPalette.PALETTE_7B7368);
        int fbRightPad = scrollable ? 6 : 0;
        var mcFont = Minecraft.getInstance().font;
        for (int row = 0; row < visibleCount; row++) {
            int i = popupScrollOffset + row;
            int itemY = popupTop + (row * ITEM_HEIGHT);
            boolean hovered = mouseX >= boxX && mouseX <= boxX + boxW - fbRightPad && mouseY >= itemY && mouseY < itemY + ITEM_HEIGHT;
            boolean selected = (i == selectedIndex);
            if (hovered) {
                guiGraphics.fill(boxX + 1, itemY + 1, boxX + boxW - 1 - fbRightPad, itemY + ITEM_HEIGHT - 1, JZVideoPalette.PALETTE_00337C);
            } else if (selected) {
                guiGraphics.fill(boxX + 1, itemY + 1, boxX + boxW - 1 - fbRightPad, itemY + ITEM_HEIGHT - 1, JZVideoPalette.PALETTE_002258);
            }
            int textColor = hovered ? JZVideoPalette.PALETTE_8D8477 : (selected ? JZVideoPalette.PALETTE_7A7164 : JZVideoPalette.PALETTE_696259);
            if (mcFont != null) {
                String label = options.get(i);
                int maxW = Math.max(12, boxW - 16 - fbRightPad);
                if (mcFont.width(label) > maxW) {
                    label = mcFont.plainSubstrByWidth(label, Math.max(8, maxW - 8)) + "...";
                }
                guiGraphics.drawString(mcFont, label, boxX + 8, itemY + (ITEM_HEIGHT - 8) / 2, textColor, true);
            }
        }
        if (scrollable) {
            int trackX = boxX + boxW - 5;
            int trackY = popupTop + 3;
            int trackH = Math.max(8, popupH - 6);
            guiGraphics.fill(trackX, trackY, trackX + 2, trackY + trackH, JZVideoPalette.PALETTE_002258);
            int maxOff = Math.max(1, options.size() - visibleCount);
            int thumbH = Math.max(8, (int) (trackH * ((float) visibleCount / (float) options.size())));
            int thumbY = trackY + (int) ((trackH - thumbH) * ((float) popupScrollOffset / (float) maxOff));
            guiGraphics.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, JZVideoPalette.PALETTE_7A7164);
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        defaultButtonNarrationText(narrationElementOutput);
    }
}
