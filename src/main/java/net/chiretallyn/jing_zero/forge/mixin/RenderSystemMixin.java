package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.Tesselator;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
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
import java.util.concurrent.atomic.AtomicLong;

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
    private static double lastDrawTime;

    @Shadow
    private static AtomicLong pollEventsWaitStart;

    /**
     * @author JingZero
     * @reason Poll window/input events directly via Panama GLFW
     */
    @Overwrite
    private static void pollEvents() {
        pollEventsWaitStart.set(System.currentTimeMillis());
        PanamaGlfwBridge.glfwPollEvents();
        pollEventsWaitStart.set(0L);
    }

    /**
     * @author JingZero
     * @reason Frame pacing wait loop directly via Panama GLFW
     */
    @Overwrite
    public static void limitDisplayFPS(int fps) {
        double target = lastDrawTime + 1.0D / (double) fps;
        double now = PanamaGlfwBridge.glfwGetTime();
        while (now < target) {
            PanamaGlfwBridge.glfwWaitEventsTimeout(target - now);
            now = PanamaGlfwBridge.glfwGetTime();
        }
        lastDrawTime = now;
    }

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

        // 1. Acquire Vulkan swapchain image FIRST so Skia overlay buffer is never cleared on skipped frames
        VulkanContext ctx = VulkanContext.getInstance();
        boolean vkReady = ctx.isInitialized();
        int acquiredImage = -1;
        if (vkReady) {
            try {
                acquiredImage = ctx.beginFrame();
            } catch (Throwable t) {
                org.slf4j.LoggerFactory.getLogger(RenderSystemMixin.class).error("[RenderSystemMixin] Error during Vulkan beginFrame: ", t);
                acquiredImage = -1;
            }
        }

        if (vkReady && acquiredImage < 0) {
            net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge.getInstance().discardPendingFrame();
            pollEvents();
            return;
        }

        // 2. Route Skia 2D overlay either directly through Ganesh GPU Swapchain compositing or raster fallback
        SkiaSurface rootToClear = null;
        try {
            Skia2DRenderer skiaUi = Skia2DRenderer.getInstance();
            SkiaSurface root = skiaUi.getRootSurface();
            if (root != null && skiaUi.consumeDirtyFrame()) {
                if (vkReady && root.isGpuBacked()
                        && net.chiretallyn.skia.SkiaVulkanContext.isSwapchainWrapped(acquiredImage)) {
                    net.chiretallyn.skia.SkiaVulkanContext.setPendingSwapchainOverlay(root);
                    net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge.getInstance().setSkiaOverlayActive(false);
                } else {
                    MemorySegment pixels = root.getPixelBuffer();
                    var texMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
                    if (pixels != null && !pixels.equals(MemorySegment.NULL)
                            && vkReady && texMgr.isInitialized()) {
                        texMgr.uploadSubImage(
                                net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.SKIA_2D_OVERLAY_TEX_ID,
                                0, 0, 0, root.getWidth(), root.getHeight(), 6408 /* GL_RGBA */, pixels.address());
                        net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge.getInstance().setSkiaOverlayActive(true);
                    }
                }
                rootToClear = root;
            }
        } catch (Throwable ignored) {}

        // 3. 100% Pure Bare-Metal Vulkan presentation (ZERO glfwSwapBuffers, ZERO OpenGL tearing)
        try {
            if (vkReady && acquiredImage >= 0) {
                ctx.endFrame(acquiredImage);
            }
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(RenderSystemMixin.class).error("[RenderSystemMixin] Error during Vulkan frame presentation: ", t);
        } finally {
            if (rootToClear != null && rootToClear.getCanvas() != null) {
                if (rootToClear.getCanvas().getSaveCount() > 1) {
                    rootToClear.getCanvas().restoreToCount(1);
                }
                rootToClear.getCanvas().resetMatrix();
                rootToClear.getCanvas().clear(0x00000000);
            }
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
