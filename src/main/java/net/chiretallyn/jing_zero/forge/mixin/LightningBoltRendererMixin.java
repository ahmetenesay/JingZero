package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.shader.ShaderSystem;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LightningBoltRenderer;
import net.minecraft.world.entity.LightningBolt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppresses vanilla flat unlit lightning ribbons when JingZero HWRT renders procedural
 * 3D branching midpoint-displacement HDR plasma lightning bolts via {@code ProceduralLightningManager}.
 */
@Mixin(value = LightningBoltRenderer.class, remap = false)
public abstract class LightningBoltRendererMixin {

    @Inject(
            method = {"render(Lnet/minecraft/world/entity/LightningBolt;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V", "m_7392_"},
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void jingZero$onRenderLightningHead(
            LightningBolt entity,
            float entityYaw,
            float partialTicks,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            int packedLight,
            CallbackInfo ci) {
        if (ShaderSystem.getInstance().isRtReady()) {
            ci.cancel();
        }
    }
}
