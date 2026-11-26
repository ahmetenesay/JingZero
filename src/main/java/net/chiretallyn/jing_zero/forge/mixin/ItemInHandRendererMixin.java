package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * <h1>ItemInHandRendererMixin</h1>
 * Marks the first-person arm and held item/block rendering window so
 * {@link GpuEntityModelCompiler} transforms View-Space matrices via inverse camera view
 * into the active World {@code VulkanTLAS} with full ray-traced IBL + PBR lighting.
 */
@Mixin(value = ItemInHandRenderer.class, remap = false)
public abstract class ItemInHandRendererMixin {

    @Inject(method = {"renderHandsWithItems", "m_109314_"}, at = @At("HEAD"))
    private void jingZero$beginViewmodelPass(
            float partialTick,
            PoseStack poseStack,
            MultiBufferSource.BufferSource bufferSource,
            LocalPlayer player,
            int combinedLight,
            CallbackInfo ci) {
        GpuEntityModelCompiler.getInstance().setViewmodelRecording(true);
    }

    @Inject(method = {"renderHandsWithItems", "m_109314_"}, at = @At("RETURN"))
    private void jingZero$endViewmodelPass(
            float partialTick,
            PoseStack poseStack,
            MultiBufferSource.BufferSource bufferSource,
            LocalPlayer player,
            int combinedLight,
            CallbackInfo ci) {
        GpuEntityModelCompiler.getInstance().setViewmodelRecording(false);
    }
}
