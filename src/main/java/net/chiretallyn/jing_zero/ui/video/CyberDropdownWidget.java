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

    public void setOpen(boolean open) {
        this.open = open;
    }

    private int computeBoxWidth() {
        int w = getWidth();
        return Math.min(188, Math.max(120, (int) (w * 0.50f)));
    }

    private int computePopupTop(int popupH) {
        int y = getY();
        int h = getHeight();
        int below = y + h + 2;
        Screen cur = Minecraft.getInstance().screen;
        int screenH = (cur != null) ? cur.height : 360;
        if (below + popupH > screenH - 6 && (y - popupH - 2) >= 6) {
            return y - popupH - 2;
        }
        return below;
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

        if (this.open) {
            int popupH = options.size() * ITEM_HEIGHT;
            int popupTop = computePopupTop(popupH);

            if (mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= popupTop && mouseY <= popupTop + popupH) {
                int clickedIndex = (int) ((mouseY - popupTop) / ITEM_HEIGHT);
                if (clickedIndex >= 0 && clickedIndex < options.size()) {
                    this.selectedIndex = clickedIndex;
                    if (onSelect != null) {
                        onSelect.accept(clickedIndex);
                    }
                }
                this.open = false;
                playDownSound(Minecraft.getInstance().getSoundManager());
                return true;
            }

            if (mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= y && mouseY <= y + h) {
                this.open = false;
                playDownSound(Minecraft.getInstance().getSoundManager());
                return true;
            }

            this.open = false;
            return true;
        } else {
            if (mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= y && mouseY <= y + h) {
                this.open = true;
                playDownSound(Minecraft.getInstance().getSoundManager());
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
        if (!open) return;

        int x = getX();
        int w = getWidth();
        int boxW = computeBoxWidth();
        int boxX = x + w - boxW;
        int popupH = options.size() * ITEM_HEIGHT;
        int popupTop = computePopupTop(popupH);

        SkiaOmniUpqualifier skia = SkiaOmniUpqualifier.getInstance();
        if (skia.isVectorUiReady()) {
            // Elevated popup card with soft Skia drop shadow
            skia.drawVectorCard(boxX, popupTop, boxW, popupH, 4.0f, JZVideoPalette.PALETTE_00082E, JZVideoPalette.PALETTE_7B7368, 1.15f, true);

            for (int i = 0; i < options.size(); i++) {
                int itemY = popupTop + (i * ITEM_HEIGHT);
                boolean hovered = mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= itemY && mouseY < itemY + ITEM_HEIGHT;
                boolean selected = (i == selectedIndex);

                if (hovered) {
                    skia.drawVectorRoundRect(boxX + 2.0f, itemY + 1.5f, boxW - 4.0f, ITEM_HEIGHT - 3.0f, 3.0f, JZVideoPalette.PALETTE_00337C);
                } else if (selected) {
                    skia.drawVectorRoundRect(boxX + 2.0f, itemY + 1.5f, boxW - 4.0f, ITEM_HEIGHT - 3.0f, 3.0f, JZVideoPalette.PALETTE_002258);
                    skia.drawVectorRoundRect(boxX + 3.0f, itemY + 4.0f, 2.0f, ITEM_HEIGHT - 8.0f, 1.0f, JZVideoPalette.PALETTE_8D8477);
                }

                if (i > 0) {
                    skia.drawVectorLine(boxX + 4.0f, itemY, boxX + boxW - 4.0f, itemY, JZVideoPalette.PALETTE_585349, 0.75f);
                }

                int textColor = hovered ? JZVideoPalette.PALETTE_8D8477 : (selected ? JZVideoPalette.PALETTE_7A7164 : JZVideoPalette.PALETTE_696259);
                String itemText = skia.truncateToWidth(options.get(i), boxW - 16.0f);
                skia.drawText(itemText, boxX + 8.0f, itemY + (ITEM_HEIGHT - 8.0f) * 0.5f, textColor, selected || hovered, true);
            }
            return;
        }

        guiGraphics.fill(boxX, popupTop, boxX + boxW, popupTop + popupH, JZVideoPalette.PALETTE_00082E);
        guiGraphics.renderOutline(boxX, popupTop, boxW, popupH, JZVideoPalette.PALETTE_7B7368);
        for (int i = 0; i < options.size(); i++) {
            int itemY = popupTop + (i * ITEM_HEIGHT);
            boolean hovered = mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= itemY && mouseY < itemY + ITEM_HEIGHT;
            boolean selected = (i == selectedIndex);
            if (hovered) {
                guiGraphics.fill(boxX + 1, itemY + 1, boxX + boxW - 1, itemY + ITEM_HEIGHT - 1, JZVideoPalette.PALETTE_00337C);
            } else if (selected) {
                guiGraphics.fill(boxX + 1, itemY + 1, boxX + boxW - 1, itemY + ITEM_HEIGHT - 1, JZVideoPalette.PALETTE_002258);
            }
            int textColor = hovered ? JZVideoPalette.PALETTE_8D8477 : (selected ? JZVideoPalette.PALETTE_7A7164 : JZVideoPalette.PALETTE_696259);
            guiGraphics.drawString(Minecraft.getInstance().font, options.get(i), boxX + 8, itemY + (ITEM_HEIGHT - 8) / 2, textColor, true);
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        defaultButtonNarrationText(narrationElementOutput);
    }
}
