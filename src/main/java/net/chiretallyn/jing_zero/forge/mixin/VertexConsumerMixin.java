package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.SheetedDecalTextureGenerator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.math.MklMath;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hardware-accelerates Minecraft's VertexConsumer matrix transformations using Intel oneMKL.
 * <p>
 * Replaces scalar Java CPU matrix-vector multiplications for all GUI, font, and quad rendering
 * with Intel oneMKL AVX-512/AVX2 - AMX hardware acceleration with zero external math library imports.
 */
@Mixin(value = {BufferBuilder.class, SheetedDecalTextureGenerator.class}, remap = false)
public abstract class VertexConsumerMixin implements VertexConsumer {

    @Inject(method = {"vertex(Lorg/joml/Matrix4f;FFF)Lcom/mojang/blaze3d/vertex/VertexConsumer;", "m_252986_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void onVertex(@Coerce Object matrix, float x, float y, float z, CallbackInfoReturnable<VertexConsumer> cir) {
        float[] mat = MklMath.extractMatrix4x4(matrix);
        float[] v = { x, y, z, 1.0f };
        float[] out = new float[4];
        MklMath.transformVector4(mat, v, out);
        cir.setReturnValue(this.vertex(out[0], out[1], out[2]));
    }
}
