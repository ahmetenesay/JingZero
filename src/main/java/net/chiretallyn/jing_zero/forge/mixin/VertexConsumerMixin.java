package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.math.MklMath;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Hardware-accelerates Minecraft's VertexConsumer matrix transformations using Intel oneMKL.
 * <p>
 * Replaces scalar Java CPU matrix-vector multiplications for all GUI, font, and quad rendering
 * with Intel oneMKL AVX-512/AVX2 - AMX hardware acceleration with zero external math library imports.
 */
@Mixin(value = VertexConsumer.class, remap = false)
public interface VertexConsumerMixin {

    @Shadow(aliases = {"m_5483_"})
    VertexConsumer vertex(double x, double y, double z);

    @Shadow(aliases = {"m_5601_"})
    VertexConsumer normal(float x, float y, float z);

    /**
     * @author JingZero
     * @reason MKL AVX-512/AVX2 hardware acceleration for vertex matrix transform
     */
    @Overwrite(aliases = {"m_252986_"})
    default VertexConsumer vertex(Matrix4f matrix, float x, float y, float z) {
        float[] mat = MklMath.extractMatrix4x4(matrix);
        float[] v = { x, y, z, 1.0f };
        float[] out = new float[4];
        MklMath.transformVector4(mat, v, out);
        return this.vertex((double) out[0], (double) out[1], (double) out[2]);
    }

    /**
     * @author JingZero
     * @reason MKL AVX-512/AVX2 hardware acceleration for normal matrix transform
     */
    @Overwrite(aliases = {"m_252939_"})
    default VertexConsumer normal(Matrix3f matrix, float x, float y, float z) {
        float[] mat = MklMath.extractMatrix3x3(matrix);
        float[] v = { x, y, z };
        float[] out = new float[3];
        MklMath.transformVector3(mat, v, out);
        return this.normal(out[0], out[1], out[2]);
    }
}
