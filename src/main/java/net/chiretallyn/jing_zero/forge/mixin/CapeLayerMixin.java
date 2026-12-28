package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.physics.BepuClothGrid;
import net.chiretallyn.jing_zero.physics.ClothPhysicsManager;
import net.chiretallyn.jing_zero.physics.ClothRenderer3D;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.CapeLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces vanilla rigid hinged player capes with BEPUphysics v2 volumetric 3D cloth
 * (synchronized wind, sprint/elytra airflow, and player torso/leg anti-clipping collision).
 */
@Mixin(value = CapeLayer.class, remap = false)
public abstract class CapeLayerMixin {

    @Inject(method = {"render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/client/player/AbstractClientPlayer;FFFFFF)V", "m_6494_"},
            at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$renderBepuCapeCloth(
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            int packedLight,
            AbstractClientPlayer player,
            float limbSwing,
            float limbSwingAmount,
            float partialTick,
            float ageInTicks,
            float netHeadYaw,
            float headPitch,
            CallbackInfo ci) {
        if (player == null || player.isInvisible() || !player.isModelPartShown(PlayerModelPart.CAPE)) return;
        ResourceLocation capeTex = player.getCloakTextureLocation();
        if (capeTex == null) return;
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        if (chest.is(Items.ELYTRA)) return;

        double[] nodes = ClothRenderer3D.getNodeScratch();
        BepuClothGrid cloth = ClothPhysicsManager.getInstance()
                .updateAndSampleCape(player, partialTick, nodes);
        if (cloth == null) return;

        double px = Mth.lerp(partialTick, player.xo, player.getX());
        double py = Mth.lerp(partialTick, player.yo, player.getY());
        double pz = Mth.lerp(partialTick, player.zo, player.getZ());

        poseStack.pushPose();
        // Undo player body rotation/scale because BEPU cloth nodes are already in world space relative to player pos
        ClothRenderer3D.renderVolumetricCloth(
                0x4341504500000000L | (player.getId() & 0xFFFFFFFFL),
                nodes,
                cloth.getClothThickness(),
                px, py, pz,
                poseStack,
                bufferSource,
                capeTex,
                packedLight,
                0.0f, 10.0f / 64.0f, 0.0f, 16.0f / 32.0f,
                1.0f, 1.0f, 1.0f
        );
        poseStack.popPose();
        ci.cancel();
    }
}
