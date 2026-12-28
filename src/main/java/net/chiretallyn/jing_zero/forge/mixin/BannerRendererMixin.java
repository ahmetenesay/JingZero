package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.chiretallyn.jing_zero.physics.BepuClothGrid;
import net.chiretallyn.jing_zero.physics.ClothPhysicsManager;
import net.chiretallyn.jing_zero.physics.ClothRenderer3D;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BannerRenderer;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.BannerBlock;
import net.minecraft.world.level.block.WallBannerBlock;
import net.minecraft.world.level.block.entity.BannerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces vanilla rigid swinging banner cloth with BEPUphysics v2 volumetric 3D cloth
 * (up to 256 x 128 x 16 resolution, synchronized CPU-GPU wind, and block/entity collision).
 */
@Mixin(value = BannerRenderer.class, remap = false)
public abstract class BannerRendererMixin {

    @Shadow(aliases = {"f_112046_"})
    @Final
    private ModelPart pole;
    @Shadow(aliases = {"f_112047_"})
    @Final
    private ModelPart bar;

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

        // Render wooden pole (standing) and crossbar (both standing & wall)
        poseStack.pushPose();
        poseStack.translate(0.5F, 0.5F, 0.5F);
        poseStack.mulPose(Axis.YP.rotation(-yawRad));
        if (isWall) {
            poseStack.translate(0.0F, -0.3125F, -0.4375F);
        }
        poseStack.pushPose();
        poseStack.scale(0.6666667F, -0.6666667F, -0.6666667F);
        VertexConsumer baseVc = ModelBakery.BANNER_BASE.buffer(bufferSource, RenderType::entitySolid);
        if (!isWall && this.pole != null) {
            this.pole.render(poseStack, baseVc, packedLight, packedOverlay);
        }
        if (this.bar != null) {
            this.bar.render(poseStack, baseVc, packedLight, packedOverlay);
        }
        poseStack.popPose();
        poseStack.popPose();

        float[] rgb = banner.getBaseColor().getTextureDiffuseColors();
        BlockPos pos = banner.getBlockPos();
        ClothRenderer3D.renderVolumetricCloth(
                pos.asLong(),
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
