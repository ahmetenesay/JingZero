package net.chiretallyn.jing_zero.ui.video;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Cyberpunk Animated Slider for JingZero Settings.
 * <p>
 * Styled with Blockbench palette:
 * - Inactive Track: #000722 / #000e3c
 * - Fill: #00285f / #00337c
 * - Thumb / Handle: #17458f / #ffffff
 * - Border: #003d7c / #504b40
 */
public class CyberSliderWidget extends AbstractSliderButton {

    private final String prefix;
    private final Function<Double, String> valueFormatter;
    private final Consumer<Double> onValueChange;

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
        super(x, y, width, height, Component.empty(), initialValue);
        this.prefix = prefix;
        this.valueFormatter = valueFormatter;
        this.onValueChange = onValueChange;
        updateMessage();
    }

    @Override
    protected void updateMessage() {
        String formatted = valueFormatter != null ? valueFormatter.apply(this.value) : String.format("%.2f", this.value);
        setMessage(Component.literal(prefix + ": §f" + formatted));
    }

    @Override
    protected void applyValue() {
        if (onValueChange != null) {
            onValueChange.accept(this.value);
        }
    }

    @Override
    public void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();

        // 1. Background Track (#000e3c)
        guiGraphics.fill(x, y, x + w, y + h, 0xFF000E3C);

        // 2. Active Fill Bar (#00285f -> #00337c)
        int fillW = (int) (w * Math.max(0.0, Math.min(1.0, this.value)));
        if (fillW > 0) {
            guiGraphics.fill(x, y, x + fillW, y + h, 0xFF00285F);
            // Highlight bar top
            guiGraphics.fill(x, y, x + fillW, y + 1, 0xFF003D7C);
        }

        // 3. Track Border (#003d7c when hovered, else #00214a)
        int borderColor = isHoveredOrFocused() ? 0xFF003D7C : 0xFF00214A;
        guiGraphics.renderOutline(x, y, w, h, borderColor);

        // 4. Slider Thumb Handle
        int handleW = 6;
        int handleX = (int) (x + (w - handleW) * this.value);
        int handleColor = isHoveredOrFocused() ? 0xFFFFFFFF : 0xFF17458F;
        guiGraphics.fill(handleX, y + 1, handleX + handleW, y + h - 1, handleColor);

        // 5. Center Text
        int textColor = isHoveredOrFocused() ? 0xFFFFFFFF : 0xFFC5C0B8;
        guiGraphics.drawCenteredString(
                net.minecraft.client.Minecraft.getInstance().font,
                getMessage(),
                x + w / 2,
                y + (h - 8) / 2,
                textColor
        );
    }
}
