package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LeashKnotRenderer;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Routes {@link LeashKnotRenderer} through JingZero's converted 1K 5-channel UASTC->BC7 KTX2
 * {@code lead_knot} PBR material ({@code assets/jing_zero/textures/entity/lead/lead_knot_*.ktx2}).
 */
@Mixin(value = LeashKnotRenderer.class, remap = false)
public abstract class LeashKnotRendererMixin {

    @Inject(
            method = {"render(Lnet/minecraft/world/entity/decoration/LeashFenceKnotEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V", "m_7392_"},
            at = @At("HEAD"),
            require = 0
    )
    private void jingZero$onRenderKnotHead(
            LeashFenceKnotEntity entity,
            float entityYaw,
            float partialTicks,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            int packedLight,
            CallbackInfo ci) {
        VulkanPbrMaterialManager pbr = VulkanPbrMaterialManager.getInstance();
        VulkanPbrMaterialManager.PbrMaterialBinding binding = pbr.lookupEntityPbrMaterial("lead_knot");
        if (binding == null || !binding.has5ChannelArray()) {
            binding = pbr.lookupEntityPbrMaterial("textures/entity/lead_knot.png");
        }
        if (binding != null && binding.has5ChannelArray()) {
            GpuEntityModelCompiler.getInstance().setActiveEntityPbrOverride(binding);
        }
    }

    @Inject(
            method = {"render(Lnet/minecraft/world/entity/decoration/LeashFenceKnotEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V", "m_7392_"},
            at = @At("RETURN"),
            require = 0
    )
    private void jingZero$onRenderKnotReturn(
            LeashFenceKnotEntity entity,
            float entityYaw,
            float partialTicks,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            int packedLight,
            CallbackInfo ci) {
        GpuEntityModelCompiler.getInstance().clearActiveEntityPbrOverride();
    }
}
