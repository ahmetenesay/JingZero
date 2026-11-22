package net.chiretallyn.jing_zero.ui;

import net.chiretallyn.jing_zero.ui.upqual2d.SkiaOmniUpqualifier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;

/**
 * High-performance vector GUI rendering pipeline powered by JingZero's Skia architecture.
 * Uses native {@link SkiaOmniUpqualifier} vector primitives (anti-aliased rounded rectangles,
 * soft elevation shadows, crisp strokes) composited directly via Vulkan, with a minimal
 * {@link GuiGraphics} fallback before Skia surface init.
 */
public final class SkiaGuiRenderer {

    private static final int GLOW_ACCENT_COLOR = 0x5500E5FF;
    private static final int BORDER_OUTLINE_COLOR = 0xAAFFFFFF;
    private static final int INNER_GRADIENT_TOP = 0x45FFFFFF;
    private static final int INNER_GRADIENT_BOTTOM = 0x20FFFFFF;

    private SkiaGuiRenderer() {}

    /**
     * Renders a soft, multi-stage ambient drop shadow behind container panels via GPU Skia vectors.
     */
    public static void renderPanelElevation(GuiGraphics guiGraphics, int x, int y, int width, int height) {
        SkiaOmniUpqualifier skia = SkiaOmniUpqualifier.getInstance();
        if (skia.isVectorUiReady()) {
            skia.drawVectorCard(x, y, width, height, 6.0f, 0x00000000, 0x40000000, 1.0f, true);
            return;
        }
        if (guiGraphics == null) return;
        guiGraphics.fill(x - 6, y - 6, x + width + 6, y + height + 6, 0x0C000000);
        guiGraphics.fill(x - 4, y - 4, x + width + 4, y + height + 4, 0x16000000);
        guiGraphics.fill(x - 2, y - 2, x + width + 2, y + height + 2, 0x28000000);
        guiGraphics.fill(x - 1, y - 1, x + width + 1, y + height + 1, 0x40000000);
    }

    /**
     * Renders an anti-aliased glowing rounded-corner vector highlight over a hovered container slot.
     */
    public static void renderSlotHighlight(GuiGraphics guiGraphics, int x, int y, int width, int height, int blitOffset, int slotColor) {
        int glowColor = (slotColor != -2130706433 && slotColor != 0)
                ? ((slotColor & 0x00FFFFFF) | 0x40000000)
                : GLOW_ACCENT_COLOR;
        int topFill = (slotColor != -2130706433 && slotColor != 0) ? slotColor : INNER_GRADIENT_TOP;
        int botFill = (slotColor != -2130706433 && slotColor != 0) ? ((slotColor & 0x00FFFFFF) | 0x25000000) : INNER_GRADIENT_BOTTOM;

        SkiaOmniUpqualifier skia = SkiaOmniUpqualifier.getInstance();
        if (skia.isVectorUiReady()) {
            skia.drawVectorCard(x - 1.0f, y - 1.0f, width + 2.0f, height + 2.0f, 3.0f, glowColor, 0, 0f, false);
            skia.drawVectorVerticalFade(x + 1.0f, y + 1.0f, Math.max(0f, width - 2.0f), Math.max(0f, height - 2.0f), topFill, botFill, 6);
            skia.drawVectorRoundRectOutline(x, y, width, height, 2.5f, BORDER_OUTLINE_COLOR, 1.0f);
            return;
        }
        if (guiGraphics == null) return;
        guiGraphics.fill(x - 1, y, x, y + height, glowColor);
        guiGraphics.fill(x + width, y, x + width + 1, y + height, glowColor);
        guiGraphics.fill(x, y - 1, x + width, y, glowColor);
        guiGraphics.fill(x, y + height, x + width, y + height + 1, glowColor);
        guiGraphics.fillGradient(RenderType.guiOverlay(), x + 1, y + 1, x + width - 1, y + height - 1, topFill, botFill, blitOffset);
        guiGraphics.fill(x + 1, y, x + width - 1, y + 1, BORDER_OUTLINE_COLOR);
        guiGraphics.fill(x + 1, y + height - 1, x + width - 1, y + height, BORDER_OUTLINE_COLOR);
        guiGraphics.fill(x, y + 1, x + 1, y + height - 1, BORDER_OUTLINE_COLOR);
        guiGraphics.fill(x + width - 1, y + 1, x + width, y + height - 1, BORDER_OUTLINE_COLOR);
    }

    public static void renderSlotHighlight(GuiGraphics guiGraphics, int x, int y, int blitOffset, int slotColor) {
        renderSlotHighlight(guiGraphics, x, y, 16, 16, blitOffset, slotColor);
    }
}
