package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.upqual2d.SkiaOmniUpqualifier;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import javax.annotation.Nullable;

/**
 * <h1>GuiGraphicsMixin</h1>
 * Direct bytecode patch for Minecraft's {@link GuiGraphics}.
 * <p>
 * Completely replaces legacy CPU font rasterization with JingZero's 2K reference
 * GPU Skia typography pipeline. Enforces direct calls with ZERO interception or indirection,
 * adhering strictly to project architecture rules.
 */
@Mixin(value = GuiGraphics.class, remap = false)
public abstract class GuiGraphicsMixin {

    /**
     * Direct bytecode patch for GuiGraphics string drawing.
     * Routes directly to JingZero's 2K reference SkiaOmniUpqualifier pipeline.
     *
     * @author JingZero
     * @reason Direct 2K Skia GPU typography pipeline routing
     */
    @Overwrite(aliases = {"m_280145_"})
    public int drawString(Font font, @Nullable String text, float x, float y, int color, boolean dropShadow) {
        if (text == null || text.isEmpty()) return 0;
        return SkiaOmniUpqualifier.getInstance().drawFormattedText(text, x, y, color, dropShadow);
    }

    /**
     * Direct bytecode patch for GuiGraphics FormattedCharSequence drawing.
     *
     * @author JingZero
     * @reason Direct 2K Skia GPU typography pipeline routing
     */
    @Overwrite(aliases = {"m_280456_"})
    public int drawString(Font font, FormattedCharSequence text, float x, float y, int color, boolean dropShadow) {
        if (text == null) return 0;
        return SkiaOmniUpqualifier.getInstance().drawFormattedSequence(text, x, y, color, dropShadow);
    }

    /**
     * Direct bytecode patch for GuiGraphics word wrap drawing.
     *
     * @author JingZero
     * @reason Direct 2K Skia GPU typography pipeline routing
     */
    @Overwrite(aliases = {"m_280036_"})
    public void drawWordWrap(Font font, FormattedText text, int x, int y, int lineWidth, int color) {
        if (text == null || font == null) return;
        SkiaOmniUpqualifier.getInstance().drawWordWrap(text, font, (float) x, (float) y, (float) lineWidth, color);
    }
}
