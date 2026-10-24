package net.chiretallyn.jing_zero.ui.video;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;

/**
 * Dropdown Widget using strictly the 37-color palette (Acacia Bark & Dark Diamond Blue).
 * <p>
 * Requirements:
 * - Distinct outline / contour (BLUE_600 / BLUE_400)
 * - Interior fill (BLUE_900 / BARK_850)
 * - Option separators in dropdown menu (BARK_600)
 * - Right down-arrow (▼ in BLUE_200)
 */
public class CyberDropdownWidget extends AbstractWidget {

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

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!this.active || !this.visible) return false;

        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        int boxW = Math.min(140, w / 2);
        int boxX = x + w - boxW;

        if (this.open) {
            int itemH = 18;
            int popupTop = y + h + 2;
            int popupH = options.size() * itemH;

            // Check if clicked inside the popup menu options
            if (mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= popupTop && mouseY <= popupTop + popupH) {
                int clickedIndex = (int) ((mouseY - popupTop) / itemH);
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

            // Clicked on the header box again -> toggle closed
            if (mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= y && mouseY <= y + h) {
                this.open = false;
                playDownSound(Minecraft.getInstance().getSoundManager());
                return true;
            }

            // Clicked outside while open -> close dropdown and consume event
            this.open = false;
            return true;
        } else {
            // Dropdown is closed: check if clicked on the header box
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
        // Handled directly in mouseClicked for proper popup coordinate support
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

        // 1. Title Label on the left in pale diamond blue
        int labelColor = isHoveredOrFocused() ? JZVideoPalette.BLUE_100 : JZVideoPalette.BLUE_150;
        guiGraphics.drawString(
                Minecraft.getInstance().font,
                title,
                x + 4,
                y + (h - 8) / 2,
                labelColor,
                false
        );

        // 2. Dropdown Button Field on the right
        int boxW = Math.min(140, w / 2);
        int boxX = x + w - boxW;

        // Interior fill: Dark Diamond Blue (#000E3C)
        guiGraphics.fill(boxX, y, boxX + boxW, y + h, JZVideoPalette.PALETTE_000E3C);

        // Distinct contour / outline: Acacia Bark (#655D53)
        int outlineColor = (open || isHoveredOrFocused()) ? JZVideoPalette.PALETTE_7B7368 : JZVideoPalette.PALETTE_655D53;
        guiGraphics.renderOutline(boxX, y, boxW, h, outlineColor);

        // Current Selected Text
        String selText = getSelectedValue();
        if (Minecraft.getInstance().font.width(selText) > boxW - 20) {
            selText = Minecraft.getInstance().font.plainSubstrByWidth(selText, boxW - 24) + "...";
        }
        guiGraphics.drawString(
                Minecraft.getInstance().font,
                selText,
                boxX + 6,
                y + (h - 8) / 2,
                JZVideoPalette.PALETTE_17458F,
                false
        );

        // Right Down-Arrow (▼) inside closed box in distinct Acacia Bark color
        guiGraphics.drawString(
                Minecraft.getInstance().font,
                open ? "▲" : "▼",
                boxX + boxW - 14,
                y + (h - 8) / 2,
                open ? JZVideoPalette.PALETTE_17458F : JZVideoPalette.PALETTE_7A7164,
                false
        );
    }

    /**
     * Renders the open dropdown menu on top of other screen elements.
     */
    public void renderDropdownOverlay(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        if (!open) return;

        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();

        int boxW = Math.min(140, w / 2);
        int boxX = x + w - boxW;

        int itemH = 18;
        int popupTop = y + h + 2;
        int popupH = options.size() * itemH;

        // Popup background: Dark Diamond Blue (#000722)
        guiGraphics.fill(boxX, popupTop, boxX + boxW, popupTop + popupH, JZVideoPalette.PALETTE_000722);
        // Popup outline: Acacia Bark (#655D53)
        guiGraphics.renderOutline(boxX, popupTop, boxW, popupH, JZVideoPalette.PALETTE_655D53);

        for (int i = 0; i < options.size(); i++) {
            int itemY = popupTop + (i * itemH);
            boolean hovered = mouseX >= boxX && mouseX <= boxX + boxW && mouseY >= itemY && mouseY < itemY + itemH;
            boolean selected = (i == selectedIndex);

            // Item background highlight
            if (hovered) {
                guiGraphics.fill(boxX + 1, itemY + 1, boxX + boxW - 1, itemY + itemH - 1, JZVideoPalette.PALETTE_00285F);
            } else if (selected) {
                guiGraphics.fill(boxX + 1, itemY + 1, boxX + boxW - 1, itemY + itemH - 1, JZVideoPalette.PALETTE_001352);
            }

            // Option Separator in distinct Acacia Bark (#524C40)
            if (i > 0) {
                guiGraphics.fill(boxX + 2, itemY, boxX + boxW - 2, itemY + 1, JZVideoPalette.PALETTE_524C40);
            }

            // Option text: Blue for selected/hovered, Acacia for unselected
            int textColor = hovered ? JZVideoPalette.PALETTE_17458F : (selected ? JZVideoPalette.PALETTE_133A72 : JZVideoPalette.PALETTE_7B7368);
            String itemText = options.get(i);
            if (Minecraft.getInstance().font.width(itemText) > boxW - 14) {
                itemText = Minecraft.getInstance().font.plainSubstrByWidth(itemText, boxW - 18) + "...";
            }
            guiGraphics.drawString(
                    Minecraft.getInstance().font,
                    itemText,
                    boxX + 6,
                    itemY + (itemH - 8) / 2,
                    textColor,
                    false
            );
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        defaultButtonNarrationText(narrationElementOutput);
    }
}
