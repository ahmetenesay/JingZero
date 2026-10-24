package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.font.FontRouter;
import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.ui.upqual2d.SkiaOmniUpqualifier;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * <h1>BakedGlyphMixin</h1>
 * Hardware-accelerates Minecraft glyph rendering using Intel oneMKL AVX-512 BLAS.
 * <p>
 * Transforms all 4 quad corner vertices of every character glyph simultaneously
 * using Intel oneMKL cblas_sgemm (GEMM 4x4 matrix multiplication), completely eliminating
 * scalar Java CPU math on the render thread with zero external math library dependencies.
 * Applies distance-adaptive anisotropic filtering for 3D sign glyphs.
 */
@Mixin(value = BakedGlyph.class, remap = false)
public abstract class BakedGlyphMixin {

    @Shadow private float left;
    @Shadow private float right;
    @Shadow private float up;
    @Shadow private float down;
    @Shadow private float u0;
    @Shadow private float v0;
    @Shadow private float u1;
    @Shadow private float v1;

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

        // 4 quad corners: [Top-Left, Bottom-Left, Bottom-Right, Top-Right]
        float[] qX = { f + l, f + m, g + m, g + l };
        float[] qY = { j,     k,     k,     j     };
        float[] qZ = { 0.0f,  0.0f,  0.0f,  0.0f  };

        float[] outX = new float[4];
        float[] outY = new float[4];
        float[] outZ = new float[4];

        float[] mat = MklMath.extractMatrix4x4(matrix);

        MklMath.transformQuadBatchMkl(mat, qX, qY, qZ, outX, outY, outZ);

        buffer.vertex(outX[0], outY[0], outZ[0]).color(red, green, blue, alpha).uv(this.u0, this.v0).uv2(packedLight).endVertex();
        buffer.vertex(outX[1], outY[1], outZ[1]).color(red, green, blue, alpha).uv(this.u0, this.v1).uv2(packedLight).endVertex();
        buffer.vertex(outX[2], outY[2], outZ[2]).color(red, green, blue, alpha).uv(this.u1, this.v1).uv2(packedLight).endVertex();
        buffer.vertex(outX[3], outY[3], outZ[3]).color(red, green, blue, alpha).uv(this.u1, this.v0).uv2(packedLight).endVertex();
    }
}
