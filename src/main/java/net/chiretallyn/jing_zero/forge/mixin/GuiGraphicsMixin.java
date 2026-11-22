package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.upqual2d.SkiaOmniUpqualifier;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;

import javax.annotation.Nullable;

/**
 * <h1>GuiGraphicsMixin</h1>
 * Direct bytecode patch for Minecraft's {@link GuiGraphics}.
 * <p>
 * Completely replaces legacy CPU font rasterization with JingZero's 2K reference
 * GPU Skia typography pipeline. Applies active {@code PoseStack} translation/scale
 * so container screens, tooltips, and menus align pixel-accurately.
 */
@Mixin(value = GuiGraphics.class, remap = false)
public abstract class GuiGraphicsMixin {

    @Unique
    private float[] jz$transformPoint(float x, float y) {
        GuiGraphics self = (GuiGraphics) (Object) this;
        Matrix4f m = self.pose().last().pose();
        float tx = m.m00() * x + m.m10() * y + m.m30();
        float ty = m.m01() * x + m.m11() * y + m.m31();
        return new float[] { tx, ty };
    }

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
        float[] pt = jz$transformPoint(x, y);
        return SkiaOmniUpqualifier.getInstance().drawFormattedText(text, pt[0], pt[1], color, dropShadow);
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
        float[] pt = jz$transformPoint(x, y);
        return SkiaOmniUpqualifier.getInstance().drawFormattedSequence(text, pt[0], pt[1], color, dropShadow);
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
        float[] pt = jz$transformPoint((float) x, (float) y);
        SkiaOmniUpqualifier.getInstance().drawWordWrap(text, font, pt[0], pt[1], (float) lineWidth, color);
    }
}
