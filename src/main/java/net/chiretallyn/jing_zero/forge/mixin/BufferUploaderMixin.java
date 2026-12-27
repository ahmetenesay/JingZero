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
    private static void _drawWithShader(BufferBuilder.RenderedBuffer renderedBuffer) {
        if (renderedBuffer == null || renderedBuffer.isEmpty()) {
            if (renderedBuffer != null) renderedBuffer.release();
            return;
        }

        try {
            // BRUTE-FORCE GUARD: In pure Vulkan 1.4, MainRenderTarget.blitToScreen() and vanilla PostPass
            // fullscreen blits target Minecraft's dummy GL FBO while leaving RenderSystem.getShaderTexture(0)
            // pointing at stale block/item/GUI atlases — causing full-screen texture atlas flashes!
            if (net.chiretallyn.jing_zero.vulkan.VulkanGlBridge.getActiveOffscreenColorTexId() == 0) {
                net.minecraft.client.renderer.ShaderInstance activeShader = RenderSystem.getShader();
                if (activeShader != null) {
                    net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                    if (mc != null && mc.gameRenderer != null && activeShader == mc.gameRenderer.blitShader) {
                        return;
                    }
                    String sName = activeShader.getName();
                    if (sName != null) {
                        String low = sName.toLowerCase(java.util.Locale.ROOT);
                        if (low.equals("blit_screen") || low.equals("blit") || low.equals("entity_outline")
                                || low.equals("sobel") || low.equals("blur") || low.equals("phosphor")
                                || low.equals("bits") || low.equals("color_convolve") || low.equals("transparency")) {
                            return;
                        }
                    }
                }
            }

            Matrix4f modelView = RenderSystem.getModelViewMatrix();
            Matrix4f projection = RenderSystem.getProjectionMatrix();
            Matrix4f mvp = new Matrix4f(projection).mul(modelView);
            int textureId = RenderSystem.getShaderTexture(0);
            if (textureId <= 0) {
                textureId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getUnit0BoundTexture();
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
