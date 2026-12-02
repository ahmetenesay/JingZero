package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Submits dynamic single-block renders (primed TNT, minecart display blocks, enderman held blocks,
 * dynamic block-entities) directly into Tier 2 dynamic {@code VulkanTLAS} during HWRT world rendering.
 */
@Mixin(value = BlockRenderDispatcher.class, remap = false)
public abstract class BlockRenderDispatcherMixin {

    @Shadow(aliases = {"m_110910_", "getBlockModel"})
    public abstract BakedModel getBlockModel(BlockState state);

    @Inject(method = {"renderSingleBlock", "m_110912_"}, at = @At("HEAD"))
    private void jingZero$onRenderSingleBlockHead(
            BlockState state,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            int packedLight,
            int packedOverlay,
            CallbackInfo ci) {
        if (state == null || state.getRenderShape() != RenderShape.MODEL) {
            return;
        }
        GpuEntityModelCompiler compiler = GpuEntityModelCompiler.getInstance();
        if (!compiler.isWorldOrViewmodelActive()) {
            return;
        }
        try {
            BakedModel model = this.getBlockModel(state);
            compiler.submitBakedBlockStateToTlas(state, model, poseStack, packedLight, packedOverlay);
        } catch (Throwable ignored) {
        }
    }
}
