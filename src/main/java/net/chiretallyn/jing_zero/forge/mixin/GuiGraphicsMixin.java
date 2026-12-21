package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.SkiaImagePipeline;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import javax.annotation.Nullable;

/**
 * <h1>GuiGraphicsMixin</h1>
 * Direct {@link Overwrite} bytecode patches on {@link GuiGraphics} eliminating ALL legacy
 * Blaze3D / vanilla {@code BakedGlyph} leakage across GUI typography and GUI/HUD/menu/container/F3 PNGs:
 * <ul>
 *   <li>Typography: overwrites Forge {@code drawString(Font, String, float, float, int, boolean)},
 *       Forge {@code drawString(Font, FormattedCharSequence, float, float, int, boolean)}, and vanilla
 *       {@code drawWordWrap(Font, FormattedText, int, int, int, int)} ({@code m_280554_}) so every
 *       string/component/centered-string/word-wrap call renders directly via {@link Skia2DRenderer}.</li>
 *   <li>GUI PNGs: overwrites both 10-arg ({@code m_280444_}) and 14-arg tinted ({@code m_280479_})
 *       {@code innerBlit} overloads so every {@code textures/gui/**} and {@code textures/gui_f3/**}
 *       PNG (untinted, alpha-faded, color-modulated, or tiled) is rasterized via native Skia
 *       ({@link SkiaImagePipeline}) with 16x Anisotropic sampling and emitted in exact Z-order via
 *       {@code VulkanDrawBridge.recordSkiaTexturedQuad}.</li>
 * </ul>
 */
@Mixin(value = GuiGraphics.class, remap = false)
public abstract class GuiGraphicsMixin {

    @Shadow(aliases = {"f_279612_", "pose"})
    @Final
    private PoseStack pose;

    private static final java.util.concurrent.ConcurrentHashMap<Long, HoverAnimState> jingZero$buttonHoverAnim =
            new java.util.concurrent.ConcurrentHashMap<>(64);

    private static void jingZero$renderSmoothButtonHoverEdge(
            float sx1, float sy1, float w, float h, float minU, float maxU, boolean hovered, float baseAlpha) {
        if (jingZero$buttonHoverAnim.size() > 256) {
            jingZero$buttonHoverAnim.clear();
        }
        long key = (((long) Math.round(sx1) & 0xFFFFL) << 32)
                | (((long) Math.round(sy1) & 0xFFFFL) << 16)
                | ((long) Math.round(h) & 0xFFFFL);
        long now = System.nanoTime();
        HoverAnimState state = jingZero$buttonHoverAnim.computeIfAbsent(key, k -> new HoverAnimState());
        float dtSec = (state.lastNanos == 0L)
                ? (1.0f / 60.0f)
                : Math.max(0.001f, Math.min(0.05f, (now - state.lastNanos) * 1.0e-9f));
        state.lastNanos = now;
        state.progress = net.chiretallyn.jing_zero.ui.video.JZUiAnimator.approach(
                state.progress, hovered ? 1.0f : 0.0f, dtSec, 15.0f);
        float alpha = net.chiretallyn.jing_zero.ui.video.JZUiAnimator.smoothstep(state.progress) * baseAlpha;
        if (alpha <= 0.01f) {
            return;
        }
        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (!skia.isVectorUiReady()) {
            return;
        }
        int wash = net.chiretallyn.jing_zero.ui.video.JZUiAnimator.scaleAlpha(0x5538B6FF, alpha);
        skia.drawVectorRect(sx1, sy1, w, h, wash);
        int outerOutline = net.chiretallyn.jing_zero.ui.video.JZUiAnimator.scaleAlpha(0xFF4FD1FF, alpha);
        int innerGlow = net.chiretallyn.jing_zero.ui.video.JZUiAnimator.scaleAlpha(0xCCE0F7FF, alpha);
        // Crisp 2px outer focus/hover rim + 1px bright inner highlight so stone textures unmistakably light up
        skia.drawVectorLine(sx1, sy1 + 1.0f, sx1 + w, sy1 + 1.0f, outerOutline, 2.0f);
        skia.drawVectorLine(sx1, sy1 + h - 1.0f, sx1 + w, sy1 + h - 1.0f, outerOutline, 2.0f);
        skia.drawVectorLine(sx1, sy1 + 2.2f, sx1 + w, sy1 + 2.2f, innerGlow, 0.9f);
        if (minU <= 0.02f) {
            skia.drawVectorLine(sx1 + 1.0f, sy1, sx1 + 1.0f, sy1 + h, outerOutline, 2.0f);
            skia.drawVectorLine(sx1 + 2.2f, sy1 + 2.0f, sx1 + 2.2f, sy1 + h - 2.0f, innerGlow, 0.9f);
        }
        if (maxU >= 0.98f) {
            skia.drawVectorLine(sx1 + w - 1.0f, sy1, sx1 + w - 1.0f, sy1 + h, outerOutline, 2.0f);
            skia.drawVectorLine(sx1 + w - 2.2f, sy1 + 2.0f, sx1 + w - 2.2f, sy1 + h - 2.0f, innerGlow, 0.9f);
        }
    }

    /**
     * @author JingZero
     * @reason Route all GuiGraphics String text rendering directly through native Skia2DRenderer
     *         (Forge float overload called by int/Component/centered overloads; no SRG rename on Forge patch).
     */
    @Overwrite
    public int drawString(Font font, @Nullable String text, float x, float y, int color, boolean dropShadow) {
        if (text == null || text.isEmpty()) return 0;
        Matrix4f m = this.pose.last().pose();
        float tx = m.m00() * x + m.m10() * y + m.m30();
        float ty = m.m01() * x + m.m11() * y + m.m31();
        int width = Skia2DRenderer.getInstance().drawFormattedText(text, tx, ty, color, dropShadow);
        return Math.round(x) + width;
    }

    /**
     * @author JingZero
     * @reason Route all GuiGraphics FormattedCharSequence / Component text rendering directly through Skia2DRenderer
     * (Forge float overload called by int and Component overloads; no SRG rename on Forge patch).
     */
    @Overwrite
    public int drawString(Font font, FormattedCharSequence text, float x, float y, int color, boolean dropShadow) {
        if (text == null) return 0;
        Matrix4f m = this.pose.last().pose();
        float tx = m.m00() * x + m.m10() * y + m.m30();
        float ty = m.m01() * x + m.m11() * y + m.m31();
        int width = Skia2DRenderer.getInstance().drawFormattedSequence(text, tx, ty, color, dropShadow);
        return Math.round(x) + width;
    }

    /**
     * @author JingZero
     * @reason Route all GuiGraphics word-wrapped FormattedText directly through Skia2DRenderer
     * (1.20.1 SRG verified in output.srg: m_280554_).
     */
    @Overwrite(aliases = {"m_280554_", "drawWordWrap"})
    public void drawWordWrap(Font font, FormattedText text, int x, int y, int lineWidth, int color) {
        if (text == null || font == null) return;
        Matrix4f m = this.pose.last().pose();
        float tx = m.m00() * x + m.m10() * y + m.m30();
        float ty = m.m01() * x + m.m11() * y + m.m31();
        Skia2DRenderer.getInstance().drawWordWrap(text, font, tx, ty, (float) lineWidth, color);
    }

    private static final class HoverAnimState {
        float progress = 0.0f;
        long lastNanos = 0L;
    }

    /**
     * @author JingZero
     * @reason Route ALL 14-arg tinted &amp; alpha-modulated GUI/HUD/menu/container/F3 PNG blits directly through
     *         native Skia ({@code SkColorFilters_Blend_2(kModulate)} + paint alpha) with zero Blaze3D leakage.
     */
    @Overwrite(aliases = {"m_280479_", "innerBlit"})
    public void innerBlit(ResourceLocation atlasLocation, int x1, int x2, int y1, int y2, int blitOffset,
                          float minU, float maxU, float minV, float maxV,
                          float red, float green, float blue, float alpha) {
        boolean jingZero$isButtonBlit = false;
        boolean jingZero$buttonHovered = false;
        float jingZero$buttonMinU = minU;
        float jingZero$buttonMaxU = maxU;
        if (atlasLocation != null
                && "minecraft".equals(atlasLocation.getNamespace())
                && "textures/gui/widgets.png".equals(atlasLocation.getPath())
                && maxU <= 0.79f && minV >= 0.17f && maxV <= 0.43f) {
            int theme = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().genericButtonTheme;
            if (theme == 0 || theme == 1 || theme == 2) {
                boolean hovered = minV >= 0.33f;
                jingZero$isButtonBlit = true;
                jingZero$buttonHovered = hovered;
                float bandV0 = hovered ? (86.0f / 256.0f) : (minV >= 0.25f ? (66.0f / 256.0f) : (46.0f / 256.0f));
                float bandH = 20.0f / 256.0f;
                float blitW = Math.max(1.0f, (float) (x2 - x1));
                float blitH = Math.max(1.0f, (float) (y2 - y1));
                float uSpanNorm = Math.max(0.05f, (maxU - minU) * (256.0f / 200.0f));
                float fullAspect = (blitW / uSpanNorm) / blitH;
                atlasLocation = switch (theme) {
                    case 1 -> net.chiretallyn.jing_zero.ui.JZButtonTextures.ACACIA_DIAMOND;
                    case 2 -> net.chiretallyn.jing_zero.ui.JZButtonTextures.SPRUCE_COPPER;
                    default -> net.chiretallyn.jing_zero.ui.JZButtonTextures.selectForAspect(fullAspect);
                };
                minU = Math.max(0.0f, Math.min(1.0f, minU * (256.0f / 200.0f)));
                maxU = Math.max(0.0f, Math.min(1.0f, maxU * (256.0f / 200.0f)));
                minV = Math.max(0.0f, Math.min(1.0f, (minV - bandV0) / bandH));
                maxV = Math.max(0.0f, Math.min(1.0f, (maxV - bandV0) / bandH));
                jingZero$buttonMinU = minU;
                jingZero$buttonMaxU = maxU;
            }
        }
        if (atlasLocation != null) {
            SkiaImagePipeline skiaImg = SkiaImagePipeline.getInstance();
            if (skiaImg.isSkiaManagedGuiTexture(atlasLocation)) {
                GuiGraphics self = (GuiGraphics) (Object) this;
                Matrix4f m = this.pose.last().pose();
                float sx1 = m.m00() * x1 + m.m10() * y1 + m.m30();
                float sy1 = m.m01() * x1 + m.m11() * y1 + m.m31();
                float sx2 = m.m00() * x2 + m.m10() * y2 + m.m30();
                float sy2 = m.m01() * x2 + m.m11() * y2 + m.m31();
                float w = sx2 - sx1;
                float h = sy2 - sy1;
                if (w > 0.0f && h > 0.0f) {
                    float[] sc = RenderSystem.getShaderColor();
                    float r = red * ((sc != null && sc.length >= 4) ? sc[0] : 1.0f);
                    float g = green * ((sc != null && sc.length >= 4) ? sc[1] : 1.0f);
                    float b = blue * ((sc != null && sc.length >= 4) ? sc[2] : 1.0f);
                    float a = alpha * ((sc != null && sc.length >= 4) ? sc[3] : 1.0f);
                    if (jingZero$isButtonBlit && jingZero$buttonHovered) {
                        r = Math.min(1.0f, r * 1.18f + 0.08f);
                        g = Math.min(1.0f, g * 1.20f + 0.10f);
                        b = Math.min(1.0f, b * 1.25f + 0.14f);
                    }
                    self.flush();
                    if (skiaImg.renderSubRegion(atlasLocation, sx1, sy1, w, h,
                            minU, minV, maxU, maxV, r, g, b, a, self.guiWidth(), self.guiHeight())) {
                        if (jingZero$isButtonBlit) {
                            jingZero$renderSmoothButtonHoverEdge(sx1, sy1, w, h, jingZero$buttonMinU, jingZero$buttonMaxU, jingZero$buttonHovered, a);
                        }
                        return;
                    }
                }
            }
        }

        RenderSystem.setShaderTexture(0, atlasLocation);
        RenderSystem.setShader(GameRenderer::getPositionColorTexShader);
        RenderSystem.enableBlend();
        Matrix4f matrix4f = this.pose.last().pose();
        BufferBuilder bufferbuilder = Tesselator.getInstance().getBuilder();
        bufferbuilder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX);
        bufferbuilder.vertex(matrix4f, (float) x1, (float) y1, (float) blitOffset).color(red, green, blue, alpha).uv(minU, minV).endVertex();
        bufferbuilder.vertex(matrix4f, (float) x1, (float) y2, (float) blitOffset).color(red, green, blue, alpha).uv(minU, maxV).endVertex();
        bufferbuilder.vertex(matrix4f, (float) x2, (float) y2, (float) blitOffset).color(red, green, blue, alpha).uv(maxU, maxV).endVertex();
        bufferbuilder.vertex(matrix4f, (float) x2, (float) y1, (float) blitOffset).color(red, green, blue, alpha).uv(maxU, minV).endVertex();
        BufferUploader.drawWithShader(bufferbuilder.end());
        RenderSystem.disableBlend();
    }

    /**
     * @author JingZero
     * @reason Route all GUI, HUD, menu, container, and F3 PNG blits directly through native Skia (16x AF)
     *         + VulkanDrawBridge, honoring active RenderSystem shader color/alpha modulation.
     */
    @Overwrite(aliases = {"m_280444_", "innerBlit"})
    public void innerBlit(ResourceLocation atlasLocation, int x1, int x2, int y1, int y2, int blitOffset,
                          float minU, float maxU, float minV, float maxV) {
        boolean jingZero$isButtonBlit = false;
        boolean jingZero$buttonHovered = false;
        float jingZero$buttonMinU = minU;
        float jingZero$buttonMaxU = maxU;
        if (atlasLocation != null
                && "minecraft".equals(atlasLocation.getNamespace())
                && "textures/gui/widgets.png".equals(atlasLocation.getPath())
                && maxU <= 0.79f && minV >= 0.17f && maxV <= 0.43f) {
            int theme = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().genericButtonTheme;
            if (theme == 0 || theme == 1 || theme == 2) {
                boolean hovered = minV >= 0.33f;
                jingZero$isButtonBlit = true;
                jingZero$buttonHovered = hovered;
                float bandV0 = hovered ? (86.0f / 256.0f) : (minV >= 0.25f ? (66.0f / 256.0f) : (46.0f / 256.0f));
                float bandH = 20.0f / 256.0f;
                float blitW = Math.max(1.0f, (float) (x2 - x1));
                float blitH = Math.max(1.0f, (float) (y2 - y1));
                float uSpanNorm = Math.max(0.05f, (maxU - minU) * (256.0f / 200.0f));
                float fullAspect = (blitW / uSpanNorm) / blitH;
                atlasLocation = switch (theme) {
                    case 1 -> net.chiretallyn.jing_zero.ui.JZButtonTextures.ACACIA_DIAMOND;
                    case 2 -> net.chiretallyn.jing_zero.ui.JZButtonTextures.SPRUCE_COPPER;
                    default -> net.chiretallyn.jing_zero.ui.JZButtonTextures.selectForAspect(fullAspect);
                };
                minU = Math.max(0.0f, Math.min(1.0f, minU * (256.0f / 200.0f)));
                maxU = Math.max(0.0f, Math.min(1.0f, maxU * (256.0f / 200.0f)));
                minV = Math.max(0.0f, Math.min(1.0f, (minV - bandV0) / bandH));
                maxV = Math.max(0.0f, Math.min(1.0f, (maxV - bandV0) / bandH));
                jingZero$buttonMinU = minU;
                jingZero$buttonMaxU = maxU;
            }
        }

        SkiaImagePipeline skiaImg = SkiaImagePipeline.getInstance();
        if (skiaImg.isSkiaManagedGuiTexture(atlasLocation)) {
            GuiGraphics self = (GuiGraphics) (Object) this;
            Matrix4f m = this.pose.last().pose();
            float sx1 = m.m00() * x1 + m.m10() * y1 + m.m30();
            float sy1 = m.m01() * x1 + m.m11() * y1 + m.m31();
            float sx2 = m.m00() * x2 + m.m10() * y2 + m.m30();
            float sy2 = m.m01() * x2 + m.m11() * y2 + m.m31();
            float w = sx2 - sx1;
            float h = sy2 - sy1;
            if (w > 0.0f && h > 0.0f) {
                float[] sc = RenderSystem.getShaderColor();
                float r = (sc != null && sc.length >= 4) ? sc[0] : 1.0f;
                float g = (sc != null && sc.length >= 4) ? sc[1] : 1.0f;
                float b = (sc != null && sc.length >= 4) ? sc[2] : 1.0f;
                float a = (sc != null && sc.length >= 4) ? sc[3] : 1.0f;
                if (jingZero$isButtonBlit && jingZero$buttonHovered) {
                    r = Math.min(1.0f, r * 1.18f + 0.08f);
                    g = Math.min(1.0f, g * 1.20f + 0.10f);
                    b = Math.min(1.0f, b * 1.25f + 0.14f);
                }
                self.flush();
                if (skiaImg.renderSubRegion(atlasLocation, sx1, sy1, w, h,
                        minU, minV, maxU, maxV, r, g, b, a, self.guiWidth(), self.guiHeight())) {
                    if (jingZero$isButtonBlit) {
                        jingZero$renderSmoothButtonHoverEdge(sx1, sy1, w, h, jingZero$buttonMinU, jingZero$buttonMaxU, jingZero$buttonHovered, a);
                    }
                    return;
                }
            }
        }

        RenderSystem.setShaderTexture(0, atlasLocation);
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        Matrix4f matrix4f = this.pose.last().pose();
        BufferBuilder bufferbuilder = Tesselator.getInstance().getBuilder();
        bufferbuilder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        bufferbuilder.vertex(matrix4f, (float) x1, (float) y1, (float) blitOffset).uv(minU, minV).endVertex();
        bufferbuilder.vertex(matrix4f, (float) x1, (float) y2, (float) blitOffset).uv(minU, maxV).endVertex();
        bufferbuilder.vertex(matrix4f, (float) x2, (float) y2, (float) blitOffset).uv(maxU, maxV).endVertex();
        bufferbuilder.vertex(matrix4f, (float) x2, (float) y1, (float) blitOffset).uv(maxU, minV).endVertex();
        BufferUploader.drawWithShader(bufferbuilder.end());
    }
}
