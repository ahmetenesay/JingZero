package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.font.FontRouter;
import net.chiretallyn.jing_zero.ui.upqual2d.SkiaOmniUpqualifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.SignRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * <h1>SignRendererMixin</h1>
 * Distance-adaptive 3D Level-of-Detail (LOD) hook for in-world signs.
 * Computes exact Euclidean distance from camera to the sign block and updates
 * {@link SkiaOmniUpqualifier} to dynamically apply 16x/8x Anisotropic or Trilinear filtering.
 */
@Mixin(value = SignRenderer.class, remap = false)
public class SignRendererMixin {

    @Inject(method = {"renderSignText", "m_278841_"}, at = @At("HEAD"))
    private void onRenderSignTextHead(BlockPos pos, SignText text, PoseStack poseStack,
                                     MultiBufferSource bufferSource, int packedLight,
                                     int lineHeight, int maxWidth, boolean front, CallbackInfo ci) {
        FontRouter.IS_RENDERING_SIGN.set(true);
        FontRouter.pushContext(FontRouter.FontContext.BOOK_SIGN);

        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null) {
                Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
                double dx = (pos.getX() + 0.5) - camPos.x;
                double dy = (pos.getY() + 0.5) - camPos.y;
                double dz = (pos.getZ() + 0.5) - camPos.z;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                SkiaOmniUpqualifier.getInstance().setCurrentSignDistance(dist);
            }
        } catch (Throwable ignored) {}
    }

    @Inject(method = {"renderSignText", "m_278841_"}, at = @At("RETURN"))
    private void onRenderSignTextReturn(BlockPos pos, SignText text, PoseStack poseStack,
                                       MultiBufferSource bufferSource, int packedLight,
                                       int lineHeight, int maxWidth, boolean front, CallbackInfo ci) {
        FontRouter.IS_RENDERING_SIGN.set(false);
        FontRouter.popContext();
        SkiaOmniUpqualifier.getInstance().setCurrentSignDistance(0.0);
    }
}
