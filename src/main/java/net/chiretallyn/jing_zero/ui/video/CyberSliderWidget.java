package net.chiretallyn.jing_zero.ui.video;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Slidebar Widget using strictly the 37-color palette (Acacia Bark & Dark Diamond Blue).
 * <p>
 * Requirements:
 * - Active left side: Dark diamond blue (BLUE_500 / BLUE_400)
 * - Inactive right side: Acacia bark (BARK_700 / BARK_600)
 * - Oval / round thumb: BLUE_250 / BARK_200 with soft contour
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
        super(x, y, width, height, Component.empty(), initialValue);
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

        // 1. Inactive Right Side: Acacia wood bark (#2F2829)
        guiGraphics.fill(x, y, x + w, y + h, JZVideoPalette.PALETTE_2F2829);

        // 2. Active Left Side: Dark diamond blue (#00337C)
        int fillW = (int) (w * Math.max(0.0, Math.min(1.0, this.value)));
        if (fillW > 0) {
            guiGraphics.fill(x, y, x + fillW, y + h, JZVideoPalette.PALETTE_00337C);
            // Subtle highlight on active top
            guiGraphics.fill(x, y, x + fillW, y + 1, JZVideoPalette.PALETTE_003D7C);
        }

        // 3. Track Border: Acacia Bark (#504B40) when idle, Blue (#003D7C) when hovered
        int borderColor = isHoveredOrFocused() ? JZVideoPalette.PALETTE_003D7C : JZVideoPalette.PALETTE_504B40;
        guiGraphics.renderOutline(x, y, w, h, borderColor);

        // 4. Oval / Round Thumb
        int thumbW = 10;
        int thumbX = (int) (x + (w - thumbW) * this.value);
        int thumbTop = y + 1;
        int thumbBot = y + h - 1;

        // Draw rounded thumb using stepped layers (oval shape)
        int thumbFill = isHoveredOrFocused() ? JZVideoPalette.PALETTE_17458F : JZVideoPalette.PALETTE_133A72;
        int thumbBorder = isHoveredOrFocused() ? JZVideoPalette.PALETTE_17458F : JZVideoPalette.PALETTE_003D7D;

        // Stepped rounded oval:
        guiGraphics.fill(thumbX + 1, thumbTop, thumbX + thumbW - 1, thumbBot, thumbFill);
        guiGraphics.fill(thumbX, thumbTop + 2, thumbX + thumbW, thumbBot - 2, thumbFill);
        guiGraphics.renderOutline(thumbX, thumbTop, thumbW, thumbBot - thumbTop, thumbBorder);

        // Inner vertical notch in center of thumb
        int midX = thumbX + thumbW / 2;
        guiGraphics.fill(midX - 1, thumbTop + 3, midX + 1, thumbBot - 3, JZVideoPalette.PALETTE_17458F);

        // 5. Centered Value & Label Text in Dark Diamond Blue (#17458F)
        int textColor = JZVideoPalette.PALETTE_17458F;
        guiGraphics.drawCenteredString(
                Minecraft.getInstance().font,
                getMessage(),
                x + w / 2,
                y + (h - 8) / 2,
                textColor
        );
    }
}
