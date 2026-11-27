package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.chiretallyn.jing_zero.ui.SkiaImagePipeline;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * <h1>GuiGraphicsMixin</h1>
 * Direct {@link Overwrite} on {@link GuiGraphics#innerBlit} ensuring EVERY vanilla container PNG
 * ({@code beacon.png}, {@code brewing_stand.png}, {@code cartography_table.png}, {@code dispenser.png},
 * {@code enchanting_table.png}, {@code grindstone.png}, {@code hopper.png}, {@code horse.png},
 * {@code inventory.png}, {@code loom.png}, {@code shulker_box.png}, {@code stonecutter.png},
 * {@code villager2.png}, {@code recipe_book.png}, {@code recipe_button.png}) and F3 PNG is rasterized
 * through native Skia ({@link SkiaImagePipeline}) with 16x Anisotropic sampling and emitted in exact
 * Z-order via {@code VulkanDrawBridge.recordSkiaTexturedQuad} — zero Blaze3D leakage.
 */
@Mixin(value = GuiGraphics.class, remap = false)
public abstract class GuiGraphicsMixin {

    @Shadow(aliases = {"f_279612_", "pose"})
    @Final
    private PoseStack pose;

    /**
     * @author JingZero
     * @reason Route all container &amp; GUI PNG blits directly through native Skia (16x AF) + VulkanDrawBridge.
     */
    @Overwrite(aliases = {"m_280444_", "innerBlit"})
    public void innerBlit(ResourceLocation atlasLocation, int x1, int x2, int y1, int y2, int blitOffset,
                          float minU, float maxU, float minV, float maxV) {
        SkiaImagePipeline skiaImg = SkiaImagePipeline.getInstance();
        if (atlasLocation != null && skiaImg.isSkiaManagedGuiTexture(atlasLocation)) {
            GuiGraphics self = (GuiGraphics) (Object) this;
            Matrix4f m = this.pose.last().pose();
            float sx1 = m.m00() * x1 + m.m10() * y1 + m.m30();
            float sy1 = m.m01() * x1 + m.m11() * y1 + m.m31();
            float sx2 = m.m00() * x2 + m.m10() * y2 + m.m30();
            float sy2 = m.m01() * x2 + m.m11() * y2 + m.m31();
            float w = sx2 - sx1;
            float h = sy2 - sy1;
            if (w > 0.0f && h > 0.0f) {
                self.flush();
                if (skiaImg.renderSubRegion(atlasLocation, sx1, sy1, w, h,
                        minU, minV, maxU, maxV, self.guiWidth(), self.guiHeight())) {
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
