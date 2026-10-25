package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * <h1>BufferUploaderMixin</h1>
 * Bytecode patch for Minecraft's {@link BufferUploader}.
 * <p>
 * Directly captures all immediate UI, HUD, and text RenderedBuffers from Blaze3D
 * and feeds them directly into JingZero's Bare-Metal Vulkan 1.4 Draw Bridge (Zero OpenGL / Zero LWJGL).
 */
@Mixin(value = BufferUploader.class, remap = false)
public abstract class BufferUploaderMixin {

    /**
     * @author JingZero
     * @reason Route immediate Blaze3D RenderedBuffer submissions directly to pure Vulkan draw bridge
     */
    @Overwrite(aliases = {"m_231201_", "m_231202_", "drawWithShader", "m_231211_"})
    public static void _drawWithShader(BufferBuilder.RenderedBuffer renderedBuffer) {
        if (renderedBuffer == null || renderedBuffer.isEmpty()) {
            if (renderedBuffer != null) renderedBuffer.release();
            return;
        }

        try {
            Matrix4f modelView = RenderSystem.getModelViewMatrix();
            Matrix4f projection = RenderSystem.getProjectionMatrix();
            Matrix4f mvp = new Matrix4f(projection).mul(modelView);
            int textureId = RenderSystem.getShaderTexture(0);
            if (textureId <= 0) {
                textureId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getBoundTexture();
            }

            VulkanDrawBridge.getInstance().recordDraw(renderedBuffer, mvp, textureId);
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(BufferUploaderMixin.class).error("[BufferUploaderMixin] Error recording draw: ", t);
        } finally {
            renderedBuffer.release();
        }
    }

    /**
     * @author JingZero
     * @reason Route immediate Blaze3D RenderedBuffer submissions directly to pure Vulkan draw bridge
     */
    @Overwrite(aliases = {"m_231203_", "m_231209_", "draw"})
    public static void draw(BufferBuilder.RenderedBuffer renderedBuffer) {
        _drawWithShader(renderedBuffer);
    }
}
