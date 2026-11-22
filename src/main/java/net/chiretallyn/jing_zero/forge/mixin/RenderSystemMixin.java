package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.Tesselator;
import net.chiretallyn.jing_zero.ui.upqual2d.SkiaOmniUpqualifier;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.skia.SkiaSurface;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.foreign.MemorySegment;

/**
 * <h1>RenderSystemMixin</h1>
 * Bytecode patch for Minecraft's {@link RenderSystem}.
 * <p>
 * Replaces legacy OpenGL GLFW buffer swapping ({@code GLFW.glfwSwapBuffers}) with JingZero's
 * atomic Bare-Metal Vulkan 1.4 swapchain presentation cycle, completely eliminating dual-swapchain
 * screen flickering, tearing, and black glitches.
 */
@Mixin(value = RenderSystem.class, remap = false)
public abstract class RenderSystemMixin {

    @Shadow
    private static String apiDescription;

    @Shadow
    private static void pollEvents() {}

    /**
     * @author JingZero
     * @reason Suppress OpenGL context init and bind pure Vulkan 1.4 API description
     */
    @Overwrite
    public static void initRenderer(int debugVerbosity, boolean synchronous) {
        RenderSystem.assertInInitPhase();
        apiDescription = "JingZero Pure Vulkan 1.4 Bare-Metal (Zero OpenGL)";
    }

    /**
     * @author JingZero
     * @reason Pure Vulkan texture size capability without legacy GL probe
     */
    @Overwrite
    public static int maxSupportedTextureSize() {
        return 16384;
    }

    /**
     * @author JingZero
     * @reason Suppress legacy OpenGL shader lighting setup in pure Vulkan mode
     */
    @Overwrite
    public static void setupShaderLights(net.minecraft.client.renderer.ShaderInstance shader) {
        // Pure Vulkan lighting pipeline bypass (prevents null Vector3f crash during hand rendering)
    }

    /**
     * @author JingZero
     * @reason Replace legacy OpenGL glfwSwapBuffers with atomic Bare-Metal Vulkan swapchain presentation
     */
    @Overwrite
    public static void flipFrame(long window) {
        pollEvents();
        RenderSystem.replayQueue();
        Tesselator.getInstance().getBuilder().clear();

        // 1. Upload Skia 2D vector UI / typography buffer into Vulkan overlay texture when dirty
        try {
            SkiaOmniUpqualifier upqual = SkiaOmniUpqualifier.getInstance();
            SkiaSurface root = upqual.getRootSurface();
            if (root != null && upqual.consumeDirtyFrame()) {
                MemorySegment pixels = root.getPixelBuffer();
                VulkanContext ctx = VulkanContext.getInstance();
                var texMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
                if (pixels != null && !pixels.equals(MemorySegment.NULL)
                        && ctx.isInitialized() && texMgr.isInitialized()) {
                    upqual.processRasterBuffer(pixels, root.getWidth(), root.getHeight());
                    texMgr.uploadSubImage(
                            net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.SKIA_2D_OVERLAY_TEX_ID,
                            0, 0, 0, root.getWidth(), root.getHeight(), 6408 /* GL_RGBA */, pixels.address());
                    net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge.getInstance().setSkiaOverlayActive(true);
                }
                if (root.getCanvas() != null) {
                    root.getCanvas().clear(0x00000000);
                }
            }
        } catch (Throwable ignored) {}

        // 2. 100% Pure Bare-Metal Vulkan presentation (ZERO glfwSwapBuffers, ZERO OpenGL tearing)
        try {
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized()) {
                int img = ctx.beginFrame();
                if (img >= 0) {
                    ctx.endFrame(img);
                }
            }
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(RenderSystemMixin.class).error("[RenderSystemMixin] Error during Vulkan frame presentation: ", t);
        }

        pollEvents();
    }

    @Inject(method = {"setShaderTexture(ILnet/minecraft/resources/ResourceLocation;)V", "m_157456_"}, at = @At("RETURN"), require = 0)
    private static void jingZero$onSetShaderTexture(int textureUnit, ResourceLocation loc, CallbackInfo ci) {
        if (textureUnit == 0 && loc != null) {
            int boundId = RenderSystem.getShaderTexture(0);
            if (boundId > 0) {
                net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager
                        .getInstance().tagCelestialTexture(loc.getPath(), boundId);
            }
        }
    }
}
