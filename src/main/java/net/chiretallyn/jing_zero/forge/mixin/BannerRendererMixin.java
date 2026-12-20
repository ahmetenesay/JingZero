package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.physics.BepuClothGrid;
import net.chiretallyn.jing_zero.physics.ClothPhysicsManager;
import net.chiretallyn.jing_zero.physics.ClothRenderer3D;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BannerRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.BannerBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces vanilla rigid swinging banner cloth with BEPUphysics v2 volumetric 3D cloth
 * (up to 256 x 128 x 16 resolution, synchronized CPU-GPU wind, and block/entity collision).
 */
@Mixin(value = BannerRenderer.class, remap = false)
public abstract class BannerRendererMixin {

    private static final ResourceLocation BANNER_BASE_TEX =
            ResourceLocation.fromNamespaceAndPath("minecraft", "textures/entity/banner_base.png");

    @Inject(method = {"render(Lnet/minecraft/world/level/block/entity/BannerBlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V", "m_6922_"},
            at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$renderBepuBannerCloth(
            BannerBlockEntity banner,
            float partialTick,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            int packedLight,
            int packedOverlay,
            CallbackInfo ci) {
        if (banner == null || banner.getLevel() == null) return;
        BlockState state = banner.getBlockState();
        boolean isWall = state.getBlock() instanceof WallBannerBlock;
        float yawRad = 0.0f;
        if (isWall && state.hasProperty(WallBannerBlock.FACING)) {
            yawRad = (float) Math.toRadians(state.getValue(WallBannerBlock.FACING).toYRot());
        } else if (state.hasProperty(BannerBlock.ROTATION)) {
            yawRad = (float) Math.toRadians(state.getValue(BannerBlock.ROTATION) * 22.5f);
        }

        double[] nodes = ClothRenderer3D.getNodeScratch();
        BepuClothGrid cloth = ClothPhysicsManager.getInstance()
                .updateAndSampleBanner(banner, yawRad, isWall, partialTick, nodes);
        if (cloth == null) return;

        float[] rgb = banner.getBaseColor().getTextureDiffuseColors();
        BlockPos pos = banner.getBlockPos();
        ClothRenderer3D.renderVolumetricCloth(
                nodes,
                cloth.getClothThickness(),
                pos.getX(), pos.getY(), pos.getZ(),
                poseStack,
                bufferSource,
                BANNER_BASE_TEX,
                packedLight,
                0.0f, 1.0f / 3.0f, 0.0f, 0.65f,
                rgb[0], rgb[1], rgb[2]
        );
        ci.cancel();
    }
}
