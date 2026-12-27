package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <h1>BufferSourceMixin</h1>
 * Tracks the exact bound {@link ResourceLocation} texture ID for every {@link RenderType}
 * requested through {@link MultiBufferSource.BufferSource#getBuffer(RenderType)}.
 * <p>
 * Eliminates the black/striped entity silhouette bug in {@link GpuEntityModelCompiler}:
 * previously {@code ModelPart.compile(...)} sampled {@code VulkanTextureManager.getBoundTexture()},
 * which is stale because Blaze3D defers {@code RenderType.setupRenderState()} until {@code endBatch()}.
 */
@Mixin(value = MultiBufferSource.BufferSource.class, remap = false)
public abstract class BufferSourceMixin {

    @Unique
    private static final VarHandle VH_COMP_STATE;
    @Unique
    private static final VarHandle VH_TEX_STATE;
    @Unique
    private static final VarHandle VH_OPT_TEX;
    @Unique
    private static final Map<RenderType, Optional<ResourceLocation>> JZ_RT_TEX_CACHE = new ConcurrentHashMap<>();

    static {
        VarHandle vhCompState = null;
        VarHandle vhTexState = null;
        VarHandle vhOptTex = null;
        try {
            Class<?> crtCls = Class.forName("net.minecraft.client.renderer.RenderType$CompositeRenderType");
            Class<?> csCls = Class.forName("net.minecraft.client.renderer.RenderType$CompositeState");
            Class<?> tssCls = Class.forName("net.minecraft.client.renderer.RenderStateShard$TextureStateShard");
            Class<?> etssCls = Class.forName("net.minecraft.client.renderer.RenderStateShard$EmptyTextureStateShard");

            MethodHandles.Lookup lCrt = MethodHandles.privateLookupIn(crtCls, MethodHandles.lookup());
            MethodHandles.Lookup lCs = MethodHandles.privateLookupIn(csCls, MethodHandles.lookup());
            MethodHandles.Lookup lTss = MethodHandles.privateLookupIn(tssCls, MethodHandles.lookup());

            vhCompState = jzFindField(lCrt, crtCls, csCls, "state", "f_110511_");
            vhTexState = jzFindField(lCs, csCls, etssCls, "textureState", "f_110576_");
            vhOptTex = jzFindField(lTss, tssCls, Optional.class, "texture", "f_110328_");
        } catch (Throwable ignored) {
        }
        VH_COMP_STATE = vhCompState;
        VH_TEX_STATE = vhTexState;
        VH_OPT_TEX = vhOptTex;
        if (VH_COMP_STATE == null || VH_TEX_STATE == null || VH_OPT_TEX == null) {
            org.slf4j.LoggerFactory.getLogger(BufferSourceMixin.class).warn(
                    "[BufferSourceMixin] RenderType texture reflection incomplete (comp={}, tex={}, opt={}); entity KTX2 lookup may fall back.",
                    VH_COMP_STATE != null, VH_TEX_STATE != null, VH_OPT_TEX != null);
        }
    }

    @Unique
    private static VarHandle jzFindField(MethodHandles.Lookup lookup, Class<?> owner, Class<?> type, String mojang, String srg) {
        try {
            return lookup.findVarHandle(owner, mojang, type);
        } catch (NoSuchFieldException ignored) {
            try {
                return lookup.findVarHandle(owner, srg, type);
            } catch (Throwable ignored2) {
                return null;
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Unique
    @SuppressWarnings("unchecked")
    private static Optional<ResourceLocation> jzExtractRenderTypeTexture(RenderType rt) {
        if (rt == null || VH_COMP_STATE == null || VH_TEX_STATE == null || VH_OPT_TEX == null) {
            return Optional.empty();
        }
        return JZ_RT_TEX_CACHE.computeIfAbsent(rt, key -> {
            try {
                Object state = VH_COMP_STATE.get(key);
                if (state == null) return Optional.empty();
                Object texShard = VH_TEX_STATE.get(state);
                if (texShard instanceof RenderStateShard.TextureStateShard) {
                    Object opt = VH_OPT_TEX.get(texShard);
                    if (opt instanceof Optional<?> o && o.isPresent() && o.get() instanceof ResourceLocation rl) {
                        return Optional.of(rl);
                    }
                }
            } catch (Throwable ignored) {
            }
            return Optional.empty();
        });
    }

    @Inject(method = {"getBuffer", "m_6299_"}, at = @At("RETURN"))
    private void jingZero$onGetBuffer(RenderType renderType, CallbackInfoReturnable<VertexConsumer> cir) {
        VertexConsumer consumer = cir.getReturnValue();
        if (renderType == null || consumer == null) {
            return;
        }
        Optional<ResourceLocation> optLoc = jzExtractRenderTypeTexture(renderType);
        if (optLoc.isEmpty()) {
            GpuEntityModelCompiler.getInstance().clearConsumerPbr(consumer);
            return;
        }
        ResourceLocation loc = optLoc.get();
        String path = loc.getPath();
        if (path != null) {
            String lower = path.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("enchanted_glint") || lower.contains("enchanted_item_glint")) {
                // Never overwrite entity/item base texture with glint overlay
                try {
                    AbstractTexture tex = Minecraft.getInstance().getTextureManager().getTexture(loc);
                    if (tex != null && tex.getId() > 0) {
                        VulkanTextureManager.getInstance().tagCelestialTexture(path, tex.getId());
                    }
                } catch (Throwable ignored) {
                }
                return;
            }
        }
        try {
            boolean boundEntityPbr = false;
            if (path != null && (path.startsWith("textures/entity/") || path.startsWith("entity/"))) {
                var pbrBinding = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager
                        .getInstance().resolveEntityMaterial(loc);
                if (pbrBinding != null && pbrBinding.has5ChannelArray()) {
                    GpuEntityModelCompiler.getInstance().bindConsumerPbr(consumer, pbrBinding);
                    boundEntityPbr = true;
                }
            }
            if (!boundEntityPbr) {
                // Always clear stale KTX2 PBR override when a reused BufferBuilder switches RenderTypes!
                GpuEntityModelCompiler.getInstance().clearConsumerPbr(consumer);
            }
            AbstractTexture tex = Minecraft.getInstance().getTextureManager().getTexture(loc);
            if (tex != null) {
                int texId = tex.getId();
                if (texId > 0) {
                    GpuEntityModelCompiler.getInstance().bindConsumerTexture(consumer, texId);
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
