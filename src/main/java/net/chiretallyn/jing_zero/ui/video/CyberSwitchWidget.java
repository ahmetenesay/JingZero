package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.ui.upqual2d.SkiaOmniUpqualifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * Pure GPU Skia Vector Switch Widget using strictly the 37-color Acacia Bark & Dark Diamond Blue palette.
 */
public class CyberSwitchWidget extends AbstractWidget {

    private boolean state;
    private float animationProgress;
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
        boolean hover = isHoveredOrFocused();

        int textColor = hover ? JZVideoPalette.PALETTE_8D8477
                : (state ? JZVideoPalette.PALETTE_7B7368 : JZVideoPalette.PALETTE_696259);

        int trackW = 48;
        int trackH = Math.min(16, h - 4);
        int trackX = x + w - trackW - 6;
        int trackY = y + (h - trackH) / 2;

        int trackBg = state
                ? (hover ? JZVideoPalette.PALETTE_071953 : JZVideoPalette.PALETTE_001352)
                : (hover ? JZVideoPalette.PALETTE_484336 : JZVideoPalette.PALETTE_2F2829);
        int trackBorder = state
                ? (hover ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_003D7D)
                : (hover ? JZVideoPalette.PALETTE_7A7164 : JZVideoPalette.PALETTE_585349);

        float thumbW = 16.0f;
        float thumbH = trackH - 3.0f;
        float thumbMinX = trackX + 1.5f;
        float thumbMaxX = trackX + trackW - thumbW - 1.5f;
        float thumbX = thumbMinX + (thumbMaxX - thumbMinX) * animationProgress;
        float thumbY = trackY + 1.5f;

        int thumbColor = state ? JZVideoPalette.PALETTE_17458F : JZVideoPalette.PALETTE_696259;
        int coreColor = state ? JZVideoPalette.PALETTE_003464 : JZVideoPalette.PALETTE_504B40;
        int textDrawColor = state ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7A7164;
        float switchTextX = state ? (trackX + 6.0f) : (trackX + trackW - 19.0f);

        SkiaOmniUpqualifier skia = SkiaOmniUpqualifier.getInstance();
        if (skia.isVectorUiReady()) {
            // Row card backdrop (alternating contrast & clear hover strip)
            int rowBg = hover ? JZVideoPalette.PALETTE_000E3C : JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_00082E, 140);
            int rowBorder = hover ? JZVideoPalette.PALETTE_003D7C : JZVideoPalette.PALETTE_000B45;
            skia.drawVectorCard(x, y, w, h, 4.0f, rowBg, rowBorder, 0.9f, false);
            if (state) {
                skia.drawVectorRoundRect(x + 2.0f, y + 4.0f, 2.0f, h - 8.0f, 1.0f, JZVideoPalette.PALETTE_17458F);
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
