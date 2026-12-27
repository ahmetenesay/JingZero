package net.chiretallyn.jing_zero.entity;

import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Resilient {@link RenderType} &rarr; {@link ResourceLocation} texture extractor shared by
 * {@code BufferSourceMixin} and unit tests. Supports both {@code TextureStateShard} and
 * {@code MultiTextureStateShard} with {@code privateLookupIn} + {@code setAccessible} fallback
 * for Java 25 / Forge JPMS module layouts.
 */
public final class RenderTypeTextureExtractor {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-RenderTypeTex");

    private static final VarHandle VH_COMP_STATE;
    private static final VarHandle VH_TEX_STATE;
    private static final VarHandle VH_OPT_TEX;
    private static final VarHandle VH_MULTI_CUTOUT_TEX;
    private static final Map<RenderType, Optional<ResourceLocation>> CACHE = new ConcurrentHashMap<>();

    static {
        VarHandle vhCompState = null;
        VarHandle vhTexState = null;
        VarHandle vhOptTex = null;
        VarHandle vhMultiCutout = null;
        try {
            // CRITICAL: initialize = false! Never trigger RenderType.<clinit> when BufferSourceMixin
            // loads early during startup (calling 1-arg Class.forName triggers RenderType.<clinit>
            // before Minecraft/RenderSystem is ready, throwing ExceptionInInitializerError and
            // permanently breaking 100% of entity KTX2 PBR texture lookups!).
            ClassLoader cl = RenderType.class.getClassLoader();
            Class<?> crtCls = Class.forName("net.minecraft.client.renderer.RenderType$CompositeRenderType", false, cl);
            Class<?> csCls = Class.forName("net.minecraft.client.renderer.RenderType$CompositeState", false, cl);
            Class<?> tssCls = Class.forName("net.minecraft.client.renderer.RenderStateShard$TextureStateShard", false, cl);
            Class<?> etssCls = Class.forName("net.minecraft.client.renderer.RenderStateShard$EmptyTextureStateShard", false, cl);

            vhCompState = resolveVarHandle(crtCls, csCls, "state", "f_110511_");
            vhTexState = resolveVarHandle(csCls, etssCls, "textureState", "f_110576_");
            vhOptTex = resolveVarHandle(tssCls, Optional.class, "texture", "f_110328_");
            try {
                Class<?> mtssCls = Class.forName("net.minecraft.client.renderer.RenderStateShard$MultiTextureStateShard", false, cl);
                vhMultiCutout = resolveVarHandle(mtssCls, Optional.class, "cutoutTexture", "f_173121_");
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            LOGGER.warn("[RenderTypeTextureExtractor] Reflection init error: {} (cause={})", t.toString(), t.getCause());
        }
        VH_COMP_STATE = vhCompState;
        VH_TEX_STATE = vhTexState;
        VH_OPT_TEX = vhOptTex;
        VH_MULTI_CUTOUT_TEX = vhMultiCutout;
        if (VH_COMP_STATE == null || VH_TEX_STATE == null || VH_OPT_TEX == null) {
            LOGGER.warn("[RenderTypeTextureExtractor] Incomplete RenderType reflection (comp={}, tex={}, opt={}); entity KTX2 lookup may fall back.",
                    VH_COMP_STATE != null, VH_TEX_STATE != null, VH_OPT_TEX != null);
        }
    }

    private RenderTypeTextureExtractor() {
    }

    private static VarHandle resolveVarHandle(Class<?> owner, Class<?> fieldType, String... names) {
        // Use Field.setAccessible(true) + unreflectVarHandle first (never triggers class <clinit> on instance fields!)
        for (String n : names) {
            try {
                Field f = owner.getDeclaredField(n);
                f.setAccessible(true);
                return MethodHandles.lookup().unreflectVarHandle(f);
            } catch (Throwable ignored) {
            }
        }
        try {
            MethodHandles.Lookup priv = MethodHandles.privateLookupIn(owner, MethodHandles.lookup());
            for (String n : names) {
                try {
                    return priv.findVarHandle(owner, n, fieldType);
                } catch (NoSuchFieldException ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        for (Field f : owner.getDeclaredFields()) {
            if (fieldType.isAssignableFrom(f.getType())) {
                try {
                    f.setAccessible(true);
                    return MethodHandles.lookup().unreflectVarHandle(f);
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    public static boolean isReflectionReady() {
        return VH_COMP_STATE != null && VH_TEX_STATE != null && VH_OPT_TEX != null;
    }

    public static Optional<ResourceLocation> extractTextureFromCompositeState(Object state) {
        if (state == null || VH_TEX_STATE == null) {
            return Optional.empty();
        }
        try {
            Object texShard = VH_TEX_STATE.get(state);
            if (texShard instanceof RenderStateShard.TextureStateShard && VH_OPT_TEX != null) {
                Object opt = VH_OPT_TEX.get(texShard);
                if (opt instanceof Optional<?> o && o.isPresent() && o.get() instanceof ResourceLocation rl) {
                    return Optional.of(rl);
                }
            } else if (texShard != null && VH_MULTI_CUTOUT_TEX != null
                    && texShard.getClass().getName().endsWith("$MultiTextureStateShard")) {
                Object opt = VH_MULTI_CUTOUT_TEX.get(texShard);
                if (opt instanceof Optional<?> o && o.isPresent() && o.get() instanceof ResourceLocation rl) {
                    return Optional.of(rl);
                }
            }
        } catch (Throwable ignored) {
        }
        return Optional.empty();
    }

    public static Optional<ResourceLocation> extractTexture(RenderType rt) {
        if (rt == null || VH_COMP_STATE == null || VH_TEX_STATE == null) {
            return Optional.empty();
        }
        return CACHE.computeIfAbsent(rt, key -> {
            try {
                return extractTextureFromCompositeState(VH_COMP_STATE.get(key));
            } catch (Throwable ignored) {
                return Optional.empty();
            }
        });
    }
}
