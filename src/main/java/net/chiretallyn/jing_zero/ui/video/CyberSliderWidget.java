package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.ui.upqual2d.SkiaOmniUpqualifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Pure GPU Skia Vector Slidebar Widget using strictly the 37-color Acacia Bark & Dark Diamond Blue palette.
 */
public class CyberSliderWidget extends AbstractSliderButton {

    private final String prefix;
    private final Function<Double, String> valueFormatter;
    private final Consumer<Double> onValueChange;
    private final String description;
    private final Consumer<String> onHover;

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

        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        double clampedValue = Math.max(0.0, Math.min(1.0, this.value));
        boolean activeHover = isHoveredOrFocused();
        int borderColor = activeHover ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_696259;

        float thumbW = 11.0f;
        float thumbX = (float) (x + (w - thumbW) * clampedValue);
        float midX = thumbX + thumbW * 0.5f;
        int fillW = Math.round(midX - x);
        float thumbTop = y + 1.5f;
        float thumbH = Math.max(4.0f, h - 3.0f);
        int thumbFill = activeHover ? JZVideoPalette.PALETTE_17458F : JZVideoPalette.PALETTE_003D7D;
        int thumbBorder = activeHover ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7A7164;
        int trackBg = activeHover ? JZVideoPalette.PALETTE_3C3232 : JZVideoPalette.PALETTE_2F2829;
        int activeFill = activeHover ? JZVideoPalette.PALETTE_00337C : JZVideoPalette.PALETTE_00285F;
        int activeRim = activeHover ? JZVideoPalette.PALETTE_17458F : JZVideoPalette.PALETTE_133A72;
        int textColor = activeHover ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7B7368;

        SkiaOmniUpqualifier skia = SkiaOmniUpqualifier.getInstance();
        if (skia.isVectorUiReady()) {
            // 1. Track Background (Acacia Wood Bark inactive right side + subtle inner shade)
            skia.drawVectorRoundRect(x, y, w, h, 4.0f, trackBg);
            skia.drawVectorLine(x + 3, y + h - 2.0f, x + w - 3, y + h - 2.0f, JZVideoPalette.PALETTE_484336, 1.0f);

            // 2. Active Fill (extends cleanly to thumb center midX so no gap ever appears beside the pill thumb)
            if (clampedValue > 0.001) {
                float fillSpan = Math.max(1.0f, midX - (x + 1.0f));
                skia.drawVectorRoundRect(x + 1.0f, y + 1.0f, fillSpan, h - 2.0f, 3.0f, activeFill);
                if (midX > x + 3.5f) {
                    skia.drawVectorLine(x + 3.0f, y + 2.0f, midX, y + 2.0f, activeRim, 1.25f);
                }
            }

            // 3. Outer Track Contour
            skia.drawVectorRoundRectOutline(x, y, w, h, 4.0f, borderColor, activeHover ? 1.25f : 1.0f);

            // 4. High-Contrast Rounded Pill Thumb + Dark Center Notch
            skia.drawVectorCard(thumbX, thumbTop, thumbW, thumbH, 4.5f, thumbFill, thumbBorder, 1.25f, false);
            skia.drawVectorLine(midX, thumbTop + 3.0f, midX, thumbTop + thumbH - 3.0f, JZVideoPalette.PALETTE_00000F, 1.5f);

            // 5. Crisp High-Contrast Skia LCD Text with dark drop shadow
            skia.drawCenteredText(getMessage().getString(), x + w * 0.5f, y + (h - 8.0f) * 0.5f,
                    textColor, activeHover, true);
            return;
        }

        // Minimal fallback if Skia isn't ready yet
        guiGraphics.fill(x, y, x + w, y + h, trackBg);
        if (fillW > 0) {
            guiGraphics.fill(x, y, x + fillW, y + h, activeFill);
        }
        guiGraphics.renderOutline(x, y, w, h, borderColor);
        guiGraphics.drawCenteredString(Minecraft.getInstance().font, getMessage(), x + w / 2, y + (h - 8) / 2, textColor);
    }
}
