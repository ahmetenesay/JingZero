package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.function.Consumer;

/**
 * Skia vector Hexadecimal (#RRGGBB) color input widget with live color swatch preview.
 */
public class CyberHexInputWidget extends AbstractWidget {

    private final String label;
    private final Consumer<String> onValidHex;
    private final String description;
    private final Consumer<String> onHover;
    private String value;
    private boolean focusedInput = false;

    public CyberHexInputWidget(
            int x,
            int y,
            int width,
            int height,
            String label,
            String initialHex,
            Consumer<String> onValidHex,
            String description,
            Consumer<String> onHover) {
        super(x, y, width, height, Component.literal(label));
        this.label = label;
        this.value = JZVideoConfig.normalizeHexColor(initialHex, "#00E5FF");
        this.onValidHex = onValidHex;
        this.description = description;
        this.onHover = onHover;
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        this.focusedInput = true;
        this.setFocused(true);
    }

    @Override
    public void setFocused(boolean focused) {
        super.setFocused(focused);
        this.focusedInput = focused;
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (!focusedInput || !this.active || !this.visible) {
            return false;
        }
        char upper = Character.toUpperCase(codePoint);
        boolean isHex = (upper >= '0' && upper <= '9') || (upper >= 'A' && upper <= 'F');
        if (!isHex) {
            return false;
        }
        String digits = value.startsWith("#") ? value.substring(1) : value;
        if (digits.length() >= 6) {
            digits = digits.substring(1) + upper;
        } else {
            digits = digits + upper;
        }
        value = "#" + digits.toUpperCase(Locale.ROOT);
        if (digits.length() == 6 && onValidHex != null) {
            onValidHex.accept(value);
        }
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!focusedInput || !this.active || !this.visible) {
            return false;
        }
        if (keyCode == 259 /* GLFW_KEY_BACKSPACE */) {
            if (value.length() > 1) {
                value = value.substring(0, value.length() - 1);
            }
            return true;
        }
        if (keyCode == 257 /* GLFW_KEY_ENTER */ || keyCode == 335 /* GLFW_KEY_KP_ENTER */) {
            value = JZVideoConfig.normalizeHexColor(value, "#00E5FF");
            if (onValidHex != null) {
                onValidHex.accept(value);
            }
            this.focusedInput = false;
            this.setFocused(false);
            return true;
        }
        if (keyCode == 86 /* V */ && (modifiers & 2 /* CTRL */) != 0) {
            String clip = Minecraft.getInstance().keyboardHandler.getClipboard();
            String norm = JZVideoConfig.normalizeHexColor(clip, null);
            if (norm != null) {
                value = norm;
                if (onValidHex != null) {
                    onValidHex.accept(value);
                }
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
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

        int boxW = Math.min(126, Math.max(94, w / 3));
        int boxX = x + w - boxW;
        int swatchSize = Math.max(10, h - 8);
        int swatchX = boxX + 5;
        int swatchY = y + (h - swatchSize) / 2;
        int rgb = JZVideoConfig.parseHexRgb(value, 0x00E5FF);
        int swatchArgb = 0xFF000000 | rgb;

        int fill = focusedInput ? JZVideoPalette.PALETTE_071953 : (hover ? JZVideoPalette.PALETTE_001352 : JZVideoPalette.PALETTE_000B38);
        int border = focusedInput ? JZVideoPalette.PALETTE_8D8477 : (hover ? JZVideoPalette.PALETTE_7B7368 : JZVideoPalette.PALETTE_696259);
        int labelCol = hover ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7B7368;

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isRenderingActive()) {
            skia.drawVectorCard(boxX, y + 1, boxW, h - 2, 4.0f, fill, border, 1.15f, false);
            skia.drawVectorCard(swatchX, swatchY, swatchSize, swatchSize, 3.0f, swatchArgb, JZVideoPalette.PALETTE_8D8477, 1.0f, false);
        } else {
            guiGraphics.fill(boxX, y + 1, boxX + boxW, y + h - 1, fill);
            guiGraphics.renderOutline(boxX, y + 1, boxW, h - 2, border);
            guiGraphics.fill(swatchX, swatchY, swatchX + swatchSize, swatchY + swatchSize, swatchArgb);
        }

        var font = Minecraft.getInstance().font;
        int ty = y + (h - font.lineHeight) / 2;
        guiGraphics.drawString(font, label, x + 4, ty, labelCol, false);
        String cursor = (focusedInput && ((System.currentTimeMillis() / 450L) % 2L == 0L)) ? "_" : "";
        guiGraphics.drawString(font, value + cursor, swatchX + swatchSize + 6, ty, JZVideoPalette.PALETTE_8D8477, false);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        defaultButtonNarrationText(narrationElementOutput);
    }
}
