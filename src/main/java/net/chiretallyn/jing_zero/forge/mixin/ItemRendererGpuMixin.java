package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * <h1>ItemRendererGpuMixin</h1>
 * Hooks Minecraft's {@link ItemRenderer#render} for both:
 * <ul>
 *   <li><b>World / First-Person / Ground / Armor / Frame items &amp; blocks:</b> Submits cached
 *       16-bit GPU VRAM {@code VulkanBLAS} geometry directly into the active {@code VulkanTLAS}
 *       with full Materialize PBR &amp; IBL ray tracing.</li>
 *   <li><b>Inventory / Hotbar GUI items ({@code ItemDisplayContext.GUI}):</b> Activates
 *       {@link VulkanDrawBridge#setGuiItemPbrActive(boolean)} so inventory items &amp; blocks
 *       receive analytical Studio IBL + GGX specular PBR shading.</li>
 * </ul>
 */
@Mixin(value = ItemRenderer.class, remap = false)
public abstract class ItemRendererGpuMixin {

    @Inject(method = {"render", "m_115143_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$onRenderItemHead(
            ItemStack itemStack,
            ItemDisplayContext displayContext,
            boolean leftHand,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            int combinedLight,
            int combinedOverlay,
            BakedModel model,
            CallbackInfo ci) {
        if (itemStack == null || itemStack.isEmpty()) {
            return;
        }
        if (displayContext == ItemDisplayContext.GUI) {
            VulkanDrawBridge.getInstance().setGuiItemPbrActive(true);
            return;
        }
        GpuEntityModelCompiler compiler = GpuEntityModelCompiler.getInstance();
        if (compiler.isWorldOrViewmodelActive()
                && compiler.submitBakedItemModelToTlas(model, itemStack, poseStack, combinedLight, combinedOverlay)) {
            // Cancel duplicate albedo-only vanilla raster draw so ONLY the ray-traced PBR BLAS/TLAS item renders!
            ci.cancel();
        }
    }

    @Inject(method = {"render", "m_115143_"}, at = @At("RETURN"))
    private void jingZero$onRenderItemReturn(
            ItemStack itemStack,
            ItemDisplayContext displayContext,
            boolean leftHand,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            int combinedLight,
            int combinedOverlay,
            BakedModel model,
            CallbackInfo ci) {
        if (displayContext == ItemDisplayContext.GUI) {
            VulkanDrawBridge.getInstance().setGuiItemPbrActive(false);
        }
    }
}
