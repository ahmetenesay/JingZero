package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.font.FontRouter;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.SignRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.SignText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SignRenderer.class, remap = false)
public class SignRendererMixin {

    @Inject(method = {"renderSignText", "m_278841_"}, at = @At("HEAD"))
    private void onRenderSignTextHead(BlockPos pos, SignText text, PoseStack poseStack, MultiBufferSource bufferSource, int packedLight, int lineHeight, int maxWidth, boolean front, CallbackInfo ci) {
        FontRouter.IS_RENDERING_SIGN.set(true);
        FontRouter.pushContext(FontRouter.FontContext.BOOK_SIGN);
    }

    @Inject(method = {"renderSignText", "m_278841_"}, at = @At("RETURN"))
    private void onRenderSignTextReturn(BlockPos pos, SignText text, PoseStack poseStack, MultiBufferSource bufferSource, int packedLight, int lineHeight, int maxWidth, boolean front, CallbackInfo ci) {
        FontRouter.IS_RENDERING_SIGN.set(false);
        FontRouter.popContext();
    }
}
