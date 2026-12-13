package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.physics.LeashRenderer3D;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replaces Minecraft's static parabolic untextured {@code renderLeash} strip with
 * BEPUphysics v2 simulated 3D rope physics and 1K 5-channel UASTC->BC7 KTX2 PBR textures.
 */
@Mixin(value = MobRenderer.class, remap = false)
public abstract class MobRendererMixin<T extends Mob> {

    @Inject(
            method = {"renderLeash", "m_115461_"},
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private <E extends Entity> void jingZero$onRenderLeash(
            T mob,
            float partialTick,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            E leashHolder,
            CallbackInfo ci) {
        if (mob != null && leashHolder != null) {
            LeashRenderer3D.renderBepuLeash(mob, partialTick, poseStack, bufferSource, leashHolder);
            ci.cancel();
        }
    }

    @Inject(
            method = {"shouldRender(Lnet/minecraft/world/entity/Mob;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z", "m_5523_"},
            at = @At("RETURN"),
            cancellable = true,
            require = 0
    )
    private void jingZero$expandShouldRenderForSaggingLeash(
            T mob,
            Frustum frustum,
            double camX, double camY, double camZ,
            CallbackInfoReturnable<Boolean> cir) {
        if (Boolean.TRUE.equals(cir.getReturnValue()) || mob == null || frustum == null) {
            return;
        }
        Entity holder = mob.getLeashHolder();
        if (holder != null) {
            double midX = (mob.getX() + holder.getX()) * 0.5;
            double midY = (mob.getY() + holder.getY()) * 0.5 - 1.0;
            double midZ = (mob.getZ() + holder.getZ()) * 0.5;
            AABB spanBox = new AABB(midX - 2.5, midY - 2.5, midZ - 2.5,
                    midX + 2.5, midY + 2.5, midZ + 2.5);
            if (frustum.isVisible(spanBox)) {
                cir.setReturnValue(true);
            }
        }
    }
}
