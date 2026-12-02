package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.font.FontRouter;
import net.chiretallyn.jing_zero.font.GlyphBatchBuffer;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * <h1>BakedGlyphMixin</h1>
 * Hardware-accelerates Minecraft 3D glyph rendering using batched Intel oneMKL BLAS
 * ({@code cblas_sgemm}) via {@link GlyphBatchBuffer}.
 * <p>
 * Inside a {@code Font$StringRenderOutput} string run, consecutive glyphs are accumulated into
 * primitive buffers and transformed together in ONE {@code [4x4] * [4x(4*N)]} MKL SGEMM call;
 * standalone single-glyph calls use zero-allocation inline FMA math.
 */
@Mixin(value = BakedGlyph.class, remap = false)
public abstract class BakedGlyphMixin {

    @Shadow(aliases = {"f_95205_", "left"})
    private float left;
    @Shadow(aliases = {"f_95206_", "right"})
    private float right;
    @Shadow(aliases = {"f_95207_", "up"})
    private float up;
    @Shadow(aliases = {"f_95208_", "down"})
    private float down;
    @Shadow(aliases = {"f_95201_", "u0"})
    private float u0;
    @Shadow(aliases = {"f_95203_", "v0"})
    private float v0;
    @Shadow(aliases = {"f_95202_", "u1"})
    private float u1;
    @Shadow(aliases = {"f_95204_", "v1"})
    private float v1;

    @Inject(method = {"render", "m_252962_"}, at = @At("HEAD"), cancellable = true)
    private void onRender(boolean italic, float x, float y, @Coerce Object matrix, VertexConsumer buffer,
                          float red, float green, float blue, float alpha, int packedLight, CallbackInfo ci) {
        ci.cancel();
        if ((Object) this == FontRouter.EMPTY_BAKED_GLYPH) {
            return;
        }

        float f = x + this.left;
        float g = x + this.right;
        float h = this.up - 3.0F;
        float i = this.down - 3.0F;
        float j = y + h;
        float k = y + i;
        float l = italic ? 1.0F - 0.25F * h : 0.0F;
        float m = italic ? 1.0F - 0.25F * i : 0.0F;

        GlyphBatchBuffer.submitGlyphQuad(
                f + l, j,
                f + m, k,
                g + m, k,
                g + l, j,
                this.u0, this.v0, this.u1, this.v1,
                matrix, buffer, red, green, blue, alpha, packedLight);
    }
}
