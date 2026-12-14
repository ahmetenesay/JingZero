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
    private float hoverAnim = 0.0f;
    private float focusAnim = 0.0f;
    private long lastAnimNanos = 0L;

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

    public String getDescription() {
        return description;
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
        long now = System.nanoTime();
        float dtSec = JZUiAnimator.computeDtSec(lastAnimNanos, now);
        lastAnimNanos = now;

        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        boolean hover = isHoveredOrFocused();
        hoverAnim = JZUiAnimator.approach(hoverAnim, hover ? 1.0f : 0.0f, dtSec, 15.0f);
        focusAnim = JZUiAnimator.approach(focusAnim, focusedInput ? 1.0f : 0.0f, dtSec, 16.0f);
        float hT = JZUiAnimator.smoothstep(hoverAnim);
        float fT = JZUiAnimator.smoothstep(focusAnim);

        int boxW = Math.min(126, Math.max(94, w / 3));
        int boxX = x + w - boxW;
        int swatchSize = Math.max(10, h - 8);
        int swatchX = boxX + 5;
        int swatchY = y + (h - swatchSize) / 2;
        int rgb = JZVideoConfig.parseHexRgb(value, 0x00E5FF);
        int swatchArgb = 0xFF000000 | rgb;

        int baseFill = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_00082E, JZVideoPalette.PALETTE_001352, hT);
        int fill = JZUiAnimator.lerpArgb(baseFill, JZVideoPalette.PALETTE_071953, fT);
        int baseBorder = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_696259, JZVideoPalette.PALETTE_7B7368, hT);
        int border = JZUiAnimator.lerpArgb(baseBorder, JZVideoPalette.PALETTE_8D8477, fT);
        int labelCol = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_7B7368, JZVideoPalette.PALETTE_8D8477, Math.max(hT, fT));
        String cursor = (focusedInput && ((System.currentTimeMillis() / 450L) % 2L == 0L)) ? "_" : "";

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            int rowBg = JZUiAnimator.lerpArgb(
                    JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_00082E, 140),
                    JZVideoPalette.PALETTE_000E3C, hT);
            int rowBorder = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_000B45, JZVideoPalette.PALETTE_003D7C, hT);
            skia.drawVectorCard(x, y, w, h, 4.0f, rowBg, rowBorder, 0.9f + 0.25f * hT, false);
            skia.drawVectorCard(boxX, y + 1.0f, boxW, h - 2.0f, 4.0f, fill, border, 1.15f, false);
            skia.drawVectorCard(swatchX, swatchY, swatchSize, swatchSize, 3.0f, swatchArgb, JZVideoPalette.PALETTE_8D8477, 1.0f, false);
            float textY = y + (h - 8.0f) * 0.5f;
            skia.drawText(label, x + 8.0f, textY, labelCol, hover, true);
            skia.drawText(value + cursor, swatchX + swatchSize + 6.0f, textY, JZVideoPalette.PALETTE_8D8477, true, true);
            return;
        }

        guiGraphics.fill(boxX, y + 1, boxX + boxW, y + h - 1, fill);
        guiGraphics.renderOutline(boxX, y + 1, boxW, h - 2, border);
        guiGraphics.fill(swatchX, swatchY, swatchX + swatchSize, swatchY + swatchSize, swatchArgb);
        var font = Minecraft.getInstance().font;
        int ty = y + (h - font.lineHeight) / 2;
        guiGraphics.drawString(font, label, x + 4, ty, labelCol, false);
        guiGraphics.drawString(font, value + cursor, swatchX + swatchSize + 6, ty, JZVideoPalette.PALETTE_8D8477, false);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        defaultButtonNarrationText(narrationElementOutput);
    }
}
