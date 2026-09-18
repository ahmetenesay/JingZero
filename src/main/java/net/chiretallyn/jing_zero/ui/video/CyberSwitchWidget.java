package net.chiretallyn.jing_zero.ui.video;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * Cyberpunk Animated Switch Button for JingZero Settings.
 * <p>
 * Replaces primitive vanilla toggle buttons with high-tech illuminated sliding toggle switches.
 * Styled with Blockbench palette:
 * - Inactive Track: #000722 / #000e3c
 * - Active Track: #00285f / #00337c
 * - Active Glow / Thumb: #17458f / #ffffff
 * - Border / Cyber Accent: #003d7c / #504b40
 */
public class CyberSwitchWidget extends AbstractWidget {

    private boolean state;
    private float animationProgress; // 0.0f = OFF, 1.0f = ON
    private final Consumer<Boolean> onToggle;

    public CyberSwitchWidget(int x, int y, int width, int height, Component label, boolean initialState, Consumer<Boolean> onToggle) {
        super(x, y, width, height, label);
        this.state = initialState;
        this.animationProgress = initialState ? 1.0f : 0.0f;
        this.onToggle = onToggle;
    }

    public boolean getState() {
        return state;
    }

    public void setState(boolean state) {
        this.state = state;
        this.animationProgress = state ? 1.0f : 0.0f;
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        this.state = !this.state;
        if (onToggle != null) {
            onToggle.accept(this.state);
        }
    }

    @Override
    protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        // Smooth linear interpolation for the switch toggle animation
        float target = state ? 1.0f : 0.0f;
        float speed = 0.25f;
        if (Math.abs(animationProgress - target) > 0.001f) {
            animationProgress += (target - animationProgress) * speed;
        } else {
            animationProgress = target;
        }

        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();

        // 1. Label on the left
        int textColor = isHoveredOrFocused() ? 0xFFFFFFFF : 0xFFC5C0B8;
        guiGraphics.drawString(
                net.minecraft.client.Minecraft.getInstance().font,
                getMessage(),
                x + 4,
                y + (h - 8) / 2,
                textColor,
                false
        );

        // 2. Switch track on the right (Width: 38, Height: 16)
        int trackW = 38;
        int trackH = Math.min(16, h - 4);
        int trackX = x + w - trackW - 6;
        int trackY = y + (h - trackH) / 2;

        // Dynamic background color interpolated between OFF (#000e3c) and ON (#00337c)
        int rOff = 0x00, gOff = 0x0E, bOff = 0x3C;
        int rOn  = 0x00, gOn  = 0x33, bOn  = 0x7C;
        int curR = (int) (rOff + (rOn - rOff) * animationProgress);
        int curG = (int) (gOff + (gOn - gOff) * animationProgress);
        int curB = (int) (bOff + (bOn - bOff) * animationProgress);
        int trackColor = 0xFF000000 | (curR << 16) | (curG << 8) | curB;

        // Draw track body
        guiGraphics.fill(trackX, trackY, trackX + trackW, trackY + trackH, trackColor);

        // Track border: #003d7c when hovered/focused, else #00214a
        int borderColor = isHoveredOrFocused() ? 0xFF003D7C : 0xFF00214A;
        guiGraphics.renderOutline(trackX, trackY, trackW, trackH, borderColor);

        // 3. Sliding Thumb / Indicator
        int thumbW = 16;
        int thumbH = trackH - 2;
        int thumbMinX = trackX + 1;
        int thumbMaxX = trackX + trackW - thumbW - 1;
        int thumbX = (int) (thumbMinX + (thumbMaxX - thumbMinX) * animationProgress);
        int thumbY = trackY + 1;

        // Thumb color: Pure White #ffffff with Cyber Cyan accent #17458F when ON
        int thumbColor = state ? 0xFF17458F : 0xFF7A7164;
        guiGraphics.fill(thumbX, thumbY, thumbX + thumbW, thumbY + thumbH, thumbColor);

        // Crisp inner LED core inside thumb
        int coreW = 6;
        int coreH = thumbH - 4;
        int coreX = thumbX + (thumbW - coreW) / 2;
        int coreY = thumbY + 2;
        int ledColor = state ? 0xFFFFFFFF : 0xFF3C3232;
        guiGraphics.fill(coreX, coreY, coreX + coreW, coreY + coreH, ledColor);

        // State indicator text (ON / OFF) inside the switch track
        if (animationProgress < 0.2f) {
            guiGraphics.drawString(
                    net.minecraft.client.Minecraft.getInstance().font,
                    "OFF",
                    trackX + trackW - 18,
                    trackY + (trackH - 7) / 2,
                    0xFF655D53,
                    false
            );
        } else if (animationProgress > 0.8f) {
            guiGraphics.drawString(
                    net.minecraft.client.Minecraft.getInstance().font,
                    "ON",
                    trackX + 5,
                    trackY + (trackH - 7) / 2,
                    0xFFFFFFFF,
                    false
            );
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        defaultButtonNarrationText(narrationElementOutput);
    }
}
