package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Pure GPU Skia Vector Slidebar Widget using strictly the 31-color Acacia Bark & Dark Diamond Blue palette.
 */
public class CyberSliderWidget extends AbstractSliderButton {

    private final String prefix;
    private final Function<Double, String> valueFormatter;
    private final Consumer<Double> onValueChange;
    private final String description;
    private final Consumer<String> onHover;
    private double[] markerPositions = null;
    private int[] markerColors = null;
    private float hoverAnim = 0.0f;
    private float visualValue;
    private long lastAnimNanos = 0L;

    /**
     * Attaches thin vertical rectangle tick markers along the slider track using palette colors
     * (e.g. Zstd canonical compression levels 1, 3, 9, 13, 16, 19, 20, 22).
     */
    public CyberSliderWidget withMarkers(double[] normalizedPositions, int[] argbColors) {
        if (normalizedPositions != null && argbColors != null && normalizedPositions.length == argbColors.length) {
            this.markerPositions = normalizedPositions.clone();
            this.markerColors = argbColors.clone();
        }
        return this;
    }

    public CyberSliderWidget(
            int x,
            int y,
            int width,
            int height,
            String prefix,
            double initialValue,
            Function<Double, String> valueFormatter,
            Consumer<Double> onValueChange,
            String description,
            Consumer<String> onHover
    ) {
        super(x, y, width, height, Component.empty(), Math.max(0.0, Math.min(1.0, initialValue)));
        this.prefix = prefix;
        this.valueFormatter = valueFormatter;
        this.onValueChange = onValueChange;
        this.description = description;
        this.onHover = onHover;
        this.visualValue = (float) Math.max(0.0, Math.min(1.0, initialValue));
        updateMessage();
    }

    public CyberSliderWidget(
            int x,
            int y,
            int width,
            int height,
            String prefix,
            double initialValue,
            Function<Double, String> valueFormatter,
            Consumer<Double> onValueChange
    ) {
        this(x, y, width, height, prefix, initialValue, valueFormatter, onValueChange, null, null);
    }

    public String getDescription() {
        return description;
    }

    public double getNormalizedValue() {
        return this.value;
    }

    public void setNormalizedValue(double next) {
        double clamped = Math.max(0.0, Math.min(1.0, next));
        if (Math.abs(clamped - this.value) > 1e-6) {
            this.value = clamped;
            applyValue();
            updateMessage();
        }
    }

    @Override
    protected void updateMessage() {
        String formatted = valueFormatter != null ? valueFormatter.apply(this.value) : String.format("%.2f", this.value);
        setMessage(Component.literal(prefix + ": " + formatted));
    }

    @Override
    protected void applyValue() {
        if (onValueChange != null) {
            onValueChange.accept(this.value);
        }
    }

    @Override
    public void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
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
        double clampedValue = Math.max(0.0, Math.min(1.0, this.value));
        boolean enabled = this.active;
        boolean activeHover = enabled && isHoveredOrFocused();
        hoverAnim = JZUiAnimator.approach(hoverAnim, activeHover ? 1.0f : 0.0f, dtSec, 15.0f);
        visualValue = JZUiAnimator.approach(visualValue, (float) clampedValue, dtSec, 24.0f);
        float hT = JZUiAnimator.smoothstep(hoverAnim);

        int borderColor = enabled
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_696259, JZVideoPalette.PALETTE_8D8477, hT)
                : JZVideoPalette.PALETTE_585349;

        float thumbW = 11.0f;
        float thumbX = x + (w - thumbW) * visualValue;
        float midX = thumbX + thumbW * 0.5f;
        int fillW = Math.round(midX - x);
        float thumbTop = y + 1.5f;
        float thumbH = Math.max(4.0f, h - 3.0f);
        int thumbFill = enabled
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_003D7D, JZVideoPalette.PALETTE_17458F, hT)
                : JZVideoPalette.PALETTE_585349;
        int thumbBorder = enabled ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_696259;
        int trackBg = enabled
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_00082E, JZVideoPalette.PALETTE_001352, hT)
                : JZVideoPalette.PALETTE_484336;
        int activeFill = enabled
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_00285F, JZVideoPalette.PALETTE_00337C, hT)
                : JZVideoPalette.PALETTE_524C40;
        int activeRim = enabled
                ? JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_133A72, JZVideoPalette.PALETTE_17458F, hT)
                : JZVideoPalette.PALETTE_655D53;
        int textColor = enabled ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_696259;

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            // 1. Track Background (High-contrast Deep Diamond Blue unfilled track + crisp lower rim)
            skia.drawVectorRoundRect(x, y, w, h, 4.0f, trackBg);
            skia.drawVectorLine(x + 3, y + h - 2.0f, x + w - 3, y + h - 2.0f, JZVideoPalette.PALETTE_000020, 1.0f);

            // 2. Active Fill (extends cleanly to thumb center midX so no gap ever appears beside the pill thumb)
            if (clampedValue > 0.001) {
                float fillSpan = Math.max(1.0f, midX - (x + 1.0f));
                skia.drawVectorRoundRect(x + 1.0f, y + 1.0f, fillSpan, h - 2.0f, 3.0f, activeFill);
                if (midX > x + 3.5f) {
                    skia.drawVectorLine(x + 3.0f, y + 2.0f, midX, y + 2.0f, activeRim, 1.25f);
                }
            }

            // 3. Thin vertical palette-colored marker rectangles (e.g. Zstd canonical levels 1,3,9,13,16,19,20,22)
            if (markerPositions != null && markerColors != null) {
                float usableSpan = Math.max(1.0f, w - thumbW);
                float tickW = 2.4f;
                float tickH = Math.max(4.0f, h - 5.0f);
                float tickY = y + (h - tickH) * 0.5f;
                for (int i = 0; i < markerPositions.length; i++) {
                    float mp = (float) Math.max(0.0, Math.min(1.0, markerPositions[i]));
                    float mx = x + thumbW * 0.5f + usableSpan * mp - tickW * 0.5f;
                    skia.drawVectorRoundRect(mx, tickY, tickW, tickH, 0.8f, markerColors[i]);
                }
            }

            // 4. Outer Track Contour
            skia.drawVectorRoundRectOutline(x, y, w, h, 4.0f, borderColor, activeHover ? 1.25f : 1.0f);

            // 5. High-Contrast Rounded Pill Thumb + Dark Center Notch
            skia.drawVectorCard(thumbX, thumbTop, thumbW, thumbH, 4.5f, thumbFill, thumbBorder, 1.25f, false);
            skia.drawVectorLine(midX, thumbTop + 3.0f, midX, thumbTop + thumbH - 3.0f, JZVideoPalette.PALETTE_00000F, 1.5f);

            // 6. Crisp High-Contrast Skia LCD Text with dark drop shadow
            skia.drawCenteredText(getMessage().getString(), x + w * 0.5f, y + (h - 8.0f) * 0.5f,
                    textColor, activeHover, true);
            return;
        }

        // Minimal fallback if Skia isn't ready yet
        guiGraphics.fill(x, y, x + w, y + h, trackBg);
        if (fillW > 0) {
            guiGraphics.fill(x, y, x + fillW, y + h, activeFill);
        }
        if (markerPositions != null && markerColors != null) {
            int usable = Math.max(1, w - 10);
            for (int i = 0; i < markerPositions.length; i++) {
                int mx = x + 5 + (int) Math.round(usable * Math.max(0.0, Math.min(1.0, markerPositions[i])));
                guiGraphics.fill(mx - 1, y + 2, mx + 1, y + h - 2, markerColors[i]);
            }
        }
        guiGraphics.renderOutline(x, y, w, h, borderColor);
        guiGraphics.drawCenteredString(Minecraft.getInstance().font, getMessage(), x + w / 2, y + (h - 8) / 2, textColor);
    }
}
