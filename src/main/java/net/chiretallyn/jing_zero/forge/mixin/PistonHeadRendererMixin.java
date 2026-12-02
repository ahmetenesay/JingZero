package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.PistonHeadRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Submits moving piston heads and pushed blocks directly into Tier 2 dynamic {@code VulkanTLAS}
 * every frame so active pistons ray-trace smoothly without vanishing during extension/retraction.
 */
@Mixin(value = PistonHeadRenderer.class, remap = false)
public abstract class PistonHeadRendererMixin {

    @Shadow(aliases = {"f_112441_", "blockRenderer"})
    @Final
    private BlockRenderDispatcher blockRenderer;

    @Inject(method = {"renderBlock", "m_112458_"}, at = @At("HEAD"))
    private void jingZero$onRenderMovingPistonBlock(
            BlockPos pos,
            BlockState state,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            Level level,
            boolean extended,
            int packedOverlay,
            CallbackInfo ci) {
        if (state == null || state.isAir() || this.blockRenderer == null) {
            return;
        }
        GpuEntityModelCompiler compiler = GpuEntityModelCompiler.getInstance();
        if (!compiler.isWorldOrViewmodelActive()) {
            return;
        }
        try {
            BakedModel model = this.blockRenderer.getBlockModel(state);
            int packedLight = (level != null && pos != null)
                    ? LevelRenderer.getLightColor(level, state, pos)
                    : 0x00F000F0;
            compiler.submitBakedBlockStateToTlas(state, model, poseStack, packedLight, OverlayTexture.NO_OVERLAY);
        } catch (Throwable ignored) {
        }
    }
}
