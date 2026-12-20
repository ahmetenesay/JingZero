package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * <h1>ItemRendererGpuMixin</h1>
 * Hooks Minecraft's {@link ItemRenderer} so that:
 * <ul>
 *   <li><b>World / First-Person / Third-Person / Ground / Frame items &amp; blocks:</b>
 *       {@link net.minecraftforge.client.ForgeHooksClient#handleCameraTransforms} and
 *       {@code poseStack.translate(-0.5, -0.5, -0.5)} execute <b>FIRST</b> inside {@code render()},
 *       preserving 100% authentic vanilla position, rotation, and scale.
 *       Then {@code renderModelLists} submits the transformed 16-bit GPU VRAM {@code VulkanBLAS}
 *       directly into the active {@code VulkanTLAS} with full Materialize PBR &amp; IBL ray tracing,
 *       while preserving custom renderers and the procedural Storm-Vortex Electric Glint overlay.</li>
 *   <li><b>Inventory / Hotbar GUI items ({@code ItemDisplayContext.GUI}):</b> Activates
 *       {@link VulkanDrawBridge#setGuiItemPbrActive(boolean)} for Studio IBL + GGX specular PBR shading.</li>
 * </ul>
 */
@Mixin(value = ItemRenderer.class, remap = false)
public abstract class ItemRendererGpuMixin {

    @Unique
    private static final ThreadLocal<Deque<ItemDisplayContext>> JZ_DISPLAY_CTX_STACK =
            ThreadLocal.withInitial(ArrayDeque::new);

    @Unique
    private static final ThreadLocal<Deque<MultiBufferSource>> JZ_BUFFER_SRC_STACK =
            ThreadLocal.withInitial(ArrayDeque::new);

    @Unique
    private static final ThreadLocal<Boolean> JZ_EMITTING_GLINT_ONLY =
            ThreadLocal.withInitial(() -> Boolean.FALSE);

    @Inject(method = {"render", "m_115143_"}, at = @At("HEAD"))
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
        JZ_DISPLAY_CTX_STACK.get().push(displayContext);
        JZ_BUFFER_SRC_STACK.get().push(bufferSource);
        if (displayContext == ItemDisplayContext.GUI && itemStack != null && !itemStack.isEmpty()) {
            VulkanDrawBridge.getInstance().setGuiItemPbrActive(true);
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
        Deque<ItemDisplayContext> ctxStack = JZ_DISPLAY_CTX_STACK.get();
        if (!ctxStack.isEmpty()) {
            ctxStack.pop();
        }
        Deque<MultiBufferSource> bufStack = JZ_BUFFER_SRC_STACK.get();
        if (!bufStack.isEmpty()) {
            bufStack.pop();
        }
        boolean stillInGui = !ctxStack.isEmpty() && ctxStack.peek() == ItemDisplayContext.GUI;
        if (displayContext == ItemDisplayContext.GUI && !stillInGui) {
            VulkanDrawBridge.getInstance().setGuiItemPbrActive(false);
        }
    }

    @Inject(method = {"renderModelLists", "m_115189_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$onRenderModelListsHead(
            BakedModel model,
            ItemStack itemStack,
            int combinedLight,
            int combinedOverlay,
            PoseStack poseStack,
            VertexConsumer buffer,
            CallbackInfo ci) {
        if (Boolean.TRUE.equals(JZ_EMITTING_GLINT_ONLY.get())) {
            return;
        }
        if (model == null || itemStack == null || itemStack.isEmpty() || poseStack == null) {
            return;
        }
        Deque<ItemDisplayContext> ctxStack = JZ_DISPLAY_CTX_STACK.get();
        ItemDisplayContext displayContext = ctxStack.isEmpty() ? null : ctxStack.peek();
        if (displayContext == null || displayContext == ItemDisplayContext.GUI) {
            return;
        }
        // Only intercept inside active world or first-person hand pass AFTER handleCameraTransforms + (-0.5,-0.5,-0.5)
        GpuEntityModelCompiler compiler = GpuEntityModelCompiler.getInstance();
        if (!compiler.isWorldOrViewmodelActive()) {
            return;
        }
        if (!compiler.submitBakedItemModelToTlas(model, itemStack, poseStack, combinedLight, combinedOverlay)) {
            return;
        }
        // If enchanted, still emit the glint-only pass so our Storm-Vortex Electric Glint renders over the ray-traced item
        if (itemStack.hasFoil()) {
            MultiBufferSource src = JZ_BUFFER_SRC_STACK.get().isEmpty() ? null : JZ_BUFFER_SRC_STACK.get().peek();
            if (src != null) {
                try {
                    JZ_EMITTING_GLINT_ONLY.set(Boolean.TRUE);
                    VertexConsumer glintBuf = src.getBuffer(RenderType.glintDirect());
                    ((ItemRenderer) (Object) this).renderModelLists(
                            model, itemStack, combinedLight, combinedOverlay, poseStack, glintBuf);
                } finally {
                    JZ_EMITTING_GLINT_ONLY.set(Boolean.FALSE);
                }
            }
        }
        // Cancel duplicate albedo-only vanilla raster draw so ONLY the ray-traced PBR BLAS/TLAS item renders!
        ci.cancel();
    }
}
