package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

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

    @Unique
    private static final float JZ_GUI_ITEM_FRONT_Z = 8.5f / 16.0f;

    @Unique
    private static final RandomSource JZ_GUI_QUAD_RNG = RandomSource.create(42L);

    // Parallel cached data per BakedModel: Object[]{ int[] tintIndices, TextureAtlasSprite[] sprites }
    // (No nested class/record inside @Mixin to stay 100% SpongePowered Mixin safe.)
    @Unique
    private static final Map<BakedModel, Object[]> JZ_GUI_LAYER_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    @Unique
    private static final Object[] JZ_GUI_SKIP_SENTINEL = new Object[0];

    @Unique
    private static Object[] jz$resolveFlatGuiLayers(BakedModel model) {
        Object[] cached = JZ_GUI_LAYER_CACHE.get(model);
        if (cached != null) {
            return cached;
        }
        List<BakedQuad> quads = model.getQuads(null, null, JZ_GUI_QUAD_RNG);
        if (quads == null || quads.isEmpty()) {
            JZ_GUI_LAYER_CACHE.put(model, JZ_GUI_SKIP_SENTINEL);
            return JZ_GUI_SKIP_SENTINEL;
        }
        Map<String, TextureAtlasSprite> spriteByKey = new LinkedHashMap<>();
        Map<String, Integer> tintByKey = new LinkedHashMap<>();
        for (int i = 0, n = quads.size(); i < n; i++) {
            BakedQuad q = quads.get(i);
            if (q == null || q.getDirection() != Direction.SOUTH) {
                continue;
            }
            TextureAtlasSprite sprite = q.getSprite();
            if (sprite == null) {
                continue;
            }
            int tint = q.getTintIndex();
            String key = tint + "|" + sprite.contents().name();
            if (!spriteByKey.containsKey(key)) {
                spriteByKey.put(key, sprite);
                tintByKey.put(key, tint);
            }
        }
        if (spriteByKey.isEmpty()) {
            JZ_GUI_LAYER_CACHE.put(model, JZ_GUI_SKIP_SENTINEL);
            return JZ_GUI_SKIP_SENTINEL;
        }
        int count = spriteByKey.size();
        int[] tints = new int[count];
        TextureAtlasSprite[] sprites = new TextureAtlasSprite[count];
        int idx = 0;
        for (Map.Entry<String, TextureAtlasSprite> e : spriteByKey.entrySet()) {
            tints[idx] = tintByKey.get(e.getKey());
            sprites[idx] = e.getValue();
            idx++;
        }
        Object[] result = new Object[]{tints, sprites};
        JZ_GUI_LAYER_CACHE.put(model, result);
        return result;
    }

    @Unique
    private static boolean jz$renderFlatGuiItemFast(
            BakedModel model,
            ItemStack itemStack,
            int combinedLight,
            int combinedOverlay,
            PoseStack poseStack,
            VertexConsumer buffer) {
        if (model.isGui3d() || model.isCustomRenderer() || buffer == null) {
            return false;
        }
        Object[] data = jz$resolveFlatGuiLayers(model);
        if (data.length != 2) {
            return false;
        }
        int[] tints = (int[]) data[0];
        TextureAtlasSprite[] sprites = (TextureAtlasSprite[]) data[1];
        PoseStack.Pose pose = poseStack.last();
        Matrix4f mat = pose.pose();
        org.joml.Matrix3f normMat = pose.normal();
        Minecraft mc = Minecraft.getInstance();
        for (int i = 0; i < sprites.length; i++) {
            int tint = tints[i];
            int rgb = 0xFFFFFF;
            if (tint >= 0 && mc != null && mc.getItemColors() != null) {
                rgb = mc.getItemColors().getColor(itemStack, tint);
            }
            int r = (rgb >> 16) & 0xFF;
            int g = (rgb >> 8) & 0xFF;
            int b = rgb & 0xFF;
            TextureAtlasSprite sp = sprites[i];
            float u0, u1, v0, v1;
            if (sp instanceof net.chiretallyn.jing_zero.vulkan.texture.JingZeroKtx2SpriteAccess acc) {
                u0 = acc.jingZero$getRawAtlasU0();
                u1 = acc.jingZero$getRawAtlasU1();
                v0 = acc.jingZero$getRawAtlasV0();
                v1 = acc.jingZero$getRawAtlasV1();
            } else {
                u0 = sp.getU0();
                u1 = sp.getU1();
                v0 = sp.getV0();
                v1 = sp.getV1();
            }
            float z = JZ_GUI_ITEM_FRONT_Z + (i * 0.0005f);
            // Emit 1 full-resolution front-facing quad per layer instead of ~6,104 invisible extruded side/back quads
            buffer.vertex(mat, 0.0f, 1.0f, z).color(r, g, b, 255).uv(u0, v0)
                    .overlayCoords(combinedOverlay).uv2(combinedLight).normal(normMat, 0.0f, 0.0f, 1.0f).endVertex();
            buffer.vertex(mat, 0.0f, 0.0f, z).color(r, g, b, 255).uv(u0, v1)
                    .overlayCoords(combinedOverlay).uv2(combinedLight).normal(normMat, 0.0f, 0.0f, 1.0f).endVertex();
            buffer.vertex(mat, 1.0f, 0.0f, z).color(r, g, b, 255).uv(u1, v1)
                    .overlayCoords(combinedOverlay).uv2(combinedLight).normal(normMat, 0.0f, 0.0f, 1.0f).endVertex();
            buffer.vertex(mat, 1.0f, 1.0f, z).color(r, g, b, 255).uv(u1, v0)
                    .overlayCoords(combinedOverlay).uv2(combinedLight).normal(normMat, 0.0f, 0.0f, 1.0f).endVertex();
        }
        return true;
    }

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

    @Unique
    private static boolean jz$isScaledToolOrWeapon(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        net.minecraft.world.item.Item item = stack.getItem();
        return item instanceof net.minecraft.world.item.TieredItem
                || item instanceof net.minecraft.world.item.TridentItem
                || item instanceof net.minecraft.world.item.BowItem
                || item instanceof net.minecraft.world.item.CrossbowItem
                || item instanceof net.minecraft.world.item.FishingRodItem
                || item instanceof net.minecraft.world.item.ShearsItem
                || item instanceof net.minecraft.world.item.FlintAndSteelItem
                || item instanceof net.minecraft.world.item.BrushItem
                || item instanceof net.minecraft.world.item.SpyglassItem;
    }

    @Unique
    private static boolean jz$isHandDisplayContext(ItemDisplayContext ctx) {
        return ctx == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                || ctx == ItemDisplayContext.FIRST_PERSON_LEFT_HAND
                || ctx == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                || ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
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
        if (displayContext == null) {
            return;
        }
        if (displayContext == ItemDisplayContext.GUI) {
            if (jz$renderFlatGuiItemFast(model, itemStack, combinedLight, combinedOverlay, poseStack, buffer)) {
                ci.cancel();
            }
            return;
        }
        // Only intercept inside active world or first-person hand pass AFTER handleCameraTransforms + (-0.5,-0.5,-0.5)
        GpuEntityModelCompiler compiler = GpuEntityModelCompiler.getInstance();
        if (!compiler.isWorldOrViewmodelActive()) {
            return;
        }
        boolean scaleTool = jz$isHandDisplayContext(displayContext) && jz$isScaledToolOrWeapon(itemStack);
        boolean submitted;
        if (scaleTool) {
            // Scale handheld tools/weapons 1.35x around the handle grip pivot (0.26, 0.26, 0.50)
            // so the wooden handle stays firmly seated inside the player's or mob's fist!
            poseStack.pushPose();
            try {
                poseStack.translate(0.26f, 0.26f, 0.50f);
                poseStack.scale(1.35f, 1.35f, 1.35f);
                poseStack.translate(-0.26f, -0.26f, -0.50f);
                submitted = compiler.submitBakedItemModelToTlas(model, itemStack, poseStack, combinedLight, combinedOverlay);
            } finally {
                poseStack.popPose();
            }
        } else {
            submitted = compiler.submitBakedItemModelToTlas(model, itemStack, poseStack, combinedLight, combinedOverlay);
        }
        if (!submitted) {
            return;
        }
        // Cancel duplicate albedo-only vanilla raster draw (and broken GL_EQUAL 2D glint overlay)
        // so ONLY the ray-traced PBR + HDR Storm-Vortex Electric Glint + Emissive GI renders!
        ci.cancel();
    }
}
