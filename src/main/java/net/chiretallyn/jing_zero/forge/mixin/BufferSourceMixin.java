package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.chiretallyn.jing_zero.entity.RenderTypeTextureExtractor;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

/**
 * <h1>BufferSourceMixin</h1>
 * Tracks the exact bound {@link ResourceLocation} texture ID for every {@link RenderType}
 * requested through {@link MultiBufferSource.BufferSource#getBuffer(RenderType)}.
 * <p>
 * Eliminates the black/striped entity silhouette bug in {@link GpuEntityModelCompiler}:
 * previously {@code ModelPart.compile(...)} sampled {@code VulkanTextureManager.getBoundTexture()},
 * which is stale because Blaze3D defers {@code RenderType.setupRenderState()} until {@code endBatch()}.
 */
@Mixin(value = MultiBufferSource.BufferSource.class, remap = false)
public abstract class BufferSourceMixin {

    @Inject(method = {"getBuffer", "m_6299_"}, at = @At("RETURN"))
    private void jingZero$onGetBuffer(RenderType renderType, CallbackInfoReturnable<VertexConsumer> cir) {
        VertexConsumer consumer = cir.getReturnValue();
        if (renderType == null || consumer == null) {
            return;
        }
        Optional<ResourceLocation> optLoc = RenderTypeTextureExtractor.extractTexture(renderType);
        if (optLoc.isEmpty()) {
            GpuEntityModelCompiler.getInstance().clearConsumerPbr(consumer);
            return;
        }
        ResourceLocation loc = optLoc.get();
        String path = loc.getPath();
        if (path != null) {
            String lower = path.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("enchanted_glint") || lower.contains("enchanted_item_glint")) {
                // Never overwrite entity/item base texture with glint overlay
                try {
                    AbstractTexture tex = Minecraft.getInstance().getTextureManager().getTexture(loc);
                    if (tex != null && tex.getId() > 0) {
                        VulkanTextureManager.getInstance().tagCelestialTexture(path, tex.getId());
                    }
                } catch (Throwable ignored) {
                }
                return;
            }
        }
        try {
            boolean boundEntityPbr = false;
            if (path != null && (path.startsWith("textures/entity/") || path.startsWith("entity/"))) {
                var pbrBinding = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager
                        .getInstance().resolveEntityMaterial(loc);
                if (pbrBinding != null && pbrBinding.has5ChannelArray()) {
                    GpuEntityModelCompiler.getInstance().bindConsumerPbr(consumer, pbrBinding);
                    boundEntityPbr = true;
                }
            }
            if (!boundEntityPbr) {
                // Always clear stale KTX2 PBR override when a reused BufferBuilder switches RenderTypes!
                GpuEntityModelCompiler.getInstance().clearConsumerPbr(consumer);
            }
            AbstractTexture tex = Minecraft.getInstance().getTextureManager().getTexture(loc);
            if (tex != null) {
                int texId = tex.getId();
                if (texId > 0) {
                    GpuEntityModelCompiler.getInstance().bindConsumerTexture(consumer, texId);
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
