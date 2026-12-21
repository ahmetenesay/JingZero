package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * Pure GPU Skia Vector Switch Widget using strictly the 31-color Acacia Bark & Dark Diamond Blue palette.
 */
public class CyberSwitchWidget extends AbstractWidget {

    private boolean state;
    private float animationProgress;
    private float hoverAnim = 0.0f;
    private long lastAnimNanos = 0L;
    private final Consumer<Boolean> onToggle;
    private final Consumer<String> onHover;
    private final String description;

    public CyberSwitchWidget(int x, int y, int width, int height, Component label,
                              boolean initialState, Consumer<Boolean> onToggle,
                              String description, Consumer<String> onHover) {
        super(x, y, width, height, label);
        this.state = initialState;
        this.animationProgress = initialState ? 1.0f : 0.0f;
        this.onToggle = onToggle;
        this.description = description;
        this.onHover = onHover;
    }

    public CyberSwitchWidget(int x, int y, int width, int height, Component label,
                              boolean initialState, Consumer<Boolean> onToggle) {
        this(x, y, width, height, label, initialState, onToggle, null, null);
    }

    public boolean getState() {
        return state;
    }

    public String getDescription() {
        return description;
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
        if (isHoveredOrFocused() && onHover != null && description != null) {
            onHover.accept(description);
        }

        long now = System.nanoTime();
        float dtSec = JZUiAnimator.computeDtSec(lastAnimNanos, now);
        lastAnimNanos = now;

        float target = state ? 1.0f : 0.0f;
        animationProgress = JZUiAnimator.approach(animationProgress, target, dtSec, 16.0f);

        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        boolean enabled = this.active;
        boolean hover = enabled && isHoveredOrFocused();
        hoverAnim = JZUiAnimator.approach(hoverAnim, hover ? 1.0f : 0.0f, dtSec, 15.0f);
        float hT = JZUiAnimator.smoothstep(hoverAnim);
        float sT = JZUiAnimator.smoothstep(animationProgress);

        int textColor = enabled
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_7B7368, JZVideoPalette.PALETTE_8D8477, Math.max(hT, sT))
                : JZVideoPalette.PALETTE_696259;

        int trackW = 48;
        int trackH = Math.min(16, h - 4);
        int trackX = x + w - trackW - 6;
        int trackY = y + (h - trackH) / 2;

        int offTrackBg = enabled
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_00082E, JZVideoPalette.PALETTE_000E3C, hT)
                : JZVideoPalette.PALETTE_484336;
        int onTrackBg = enabled
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_001352, JZVideoPalette.PALETTE_071953, hT)
                : JZVideoPalette.PALETTE_524C40;
        int trackBg = JZUiAnimator.lerpArgb(offTrackBg, onTrackBg, sT);

        int offTrackBorder = enabled
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_696259, JZVideoPalette.PALETTE_8D8477, hT)
                : JZVideoPalette.PALETTE_585349;
        int onTrackBorder = enabled
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_003D7D, JZVideoPalette.PALETTE_8D8477, hT)
                : JZVideoPalette.PALETTE_655D53;
        int trackBorder = JZUiAnimator.lerpArgb(offTrackBorder, onTrackBorder, sT);

        float thumbW = 16.0f;
        float thumbH = trackH - 3.0f;
        float thumbMinX = trackX + 1.5f;
        float thumbMaxX = trackX + trackW - thumbW - 1.5f;
        float thumbX = thumbMinX + (thumbMaxX - thumbMinX) * animationProgress;
        float thumbY = trackY + 1.5f;

        int thumbColor = enabled
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_585349, JZVideoPalette.PALETTE_17458F, sT)
                : JZVideoPalette.PALETTE_585349;
        int coreColor = enabled
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_484336, JZVideoPalette.PALETTE_003464, sT)
                : JZVideoPalette.PALETTE_484336;
        int textDrawColor = enabled ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_696259;
        float switchTextX = (trackX + trackW - 19.0f) + ((trackX + 6.0f) - (trackX + trackW - 19.0f)) * sT;

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            // Row card backdrop (alternating contrast & smooth hover strip)
            int rowBg = JZUiAnimator.lerpArgb(
                    JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_00082E, 140),
                    JZVideoPalette.PALETTE_000E3C, hT);
            int rowBorder = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_000B45, JZVideoPalette.PALETTE_003D7C, hT);
            skia.drawVectorCard(x, y, w, h, 4.0f, rowBg, rowBorder, 0.9f + 0.25f * hT, false);
            if (sT > 0.02f) {
                skia.drawVectorRoundRect(x + 2.0f, y + 4.0f, 2.0f, h - 8.0f, 1.0f,
                        JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_17458F, sT));
            }

            // Label
            skia.drawText(getMessage().getString(), x + 8.0f, y + (h - 8.0f) * 0.5f, textColor, hover, true);

            // Pill switch track
            float trackRadius = trackH * 0.5f;
            skia.drawVectorCard(trackX, trackY, trackW, trackH, trackRadius, trackBg, trackBorder, 1.15f, false);

            // Smooth animated pill thumb + inner core
            float thumbRadius = thumbH * 0.5f;
            skia.drawVectorRoundRect(thumbX, thumbY, thumbW, thumbH, thumbRadius, thumbColor);
            skia.drawVectorRoundRect(thumbX + 2.0f, thumbY + 2.0f, thumbW - 4.0f, thumbH - 4.0f,
                    Math.max(1.0f, thumbRadius - 2.0f), coreColor);

            // "0 |" indicator
            skia.drawText("0 |", switchTextX, trackY + (trackH - 8.0f) * 0.5f, textDrawColor, true, true);
            return;
        }

        guiGraphics.drawString(Minecraft.getInstance().font, getMessage(), x + 8, y + (h - 8) / 2, textColor, true);
        guiGraphics.fill(trackX, trackY, trackX + trackW, trackY + trackH, trackBg);
        guiGraphics.renderOutline(trackX, trackY, trackW, trackH, trackBorder);
        guiGraphics.fill((int) thumbX, (int) thumbY, (int) (thumbX + thumbW), (int) (thumbY + thumbH), thumbColor);
        guiGraphics.drawString(Minecraft.getInstance().font, "0 |", (int) switchTextX, trackY + (trackH - 8) / 2, textDrawColor, false);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        defaultButtonNarrationText(narrationElementOutput);
    }
}
