package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.Tesselator;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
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

    private static long jingZero$lastFlipFrameNanos = 0L;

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
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long tFlip = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.MC_RENDER, "RenderSystem::flipFrame");
        try {
            VulkanContext ctx = VulkanContext.getInstance();
            boolean vkReady = ctx.isInitialized();
            if (vkReady) {
                // NVIDIA Reflex / VK_NV_low_latency2: sleep BEFORE input sampling so polled input is fresh!
                ctx.runLowLatencySleepBeforeInput();
            }
            pollEvents();
            RenderSystem.replayQueue();
            Tesselator.getInstance().getBuilder().clear();

            // 1. Acquire Vulkan swapchain image FIRST so Skia overlay buffer is never cleared on skipped frames
            int acquiredImage = -1;
            if (vkReady) {
                try {
                    acquiredImage = ctx.beginFrame();
                } catch (net.chiretallyn.jing_zero.vulkan.VulkanException ve) {
                    throw ve;
                } catch (Throwable t) {
                    org.slf4j.LoggerFactory.getLogger(RenderSystemMixin.class).error("[RenderSystemMixin] Error during Vulkan beginFrame: ", t);
                    acquiredImage = -1;
                }
            }

            if (vkReady && acquiredImage < 0) {
                net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge.getInstance().discardPendingFrame();
                if (ctx.isWindowMinimized()) {
                    // Sleep up to 16 ms while minimized/occluded, waking instantly on restore/focus/resize events
                    PanamaGlfwBridge.glfwWaitEventsTimeout(0.016);
                } else {
                    pollEvents();
                }
                return;
            }

            // 2. Route Skia 2D overlay either directly through Ganesh GPU Swapchain compositing or raster fallback
            boolean preparedOverlay = false;
            long tSkia = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_UI_SKIA, "Skia2D::prepareOverlay");
            try {
                preparedOverlay = Skia2DRenderer.getInstance().prepareOverlayForPresent(acquiredImage, vkReady);
            } catch (Throwable ignored) {
            } finally {
                prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_UI_SKIA, tSkia, "Skia2D::prepareOverlay");
            }

            // 3. 100% Pure Bare-Metal Vulkan presentation (ZERO glfwSwapBuffers, ZERO OpenGL tearing)
            try {
                if (vkReady && acquiredImage >= 0) {
                    ctx.endFrame(acquiredImage);
                }
            } catch (net.chiretallyn.jing_zero.vulkan.VulkanException ve) {
                throw ve;
            } catch (Throwable t) {
                org.slf4j.LoggerFactory.getLogger(RenderSystemMixin.class).error("[RenderSystemMixin] Error during Vulkan frame presentation: ", t);
            } finally {
                if (preparedOverlay) {
                    Skia2DRenderer.getInstance().clearOverlayAfterPresent();
                }
            }

            pollEvents();
            long nowFlipNanos = System.nanoTime();
            long prevFlipNanos = jingZero$lastFlipFrameNanos;
            jingZero$lastFlipFrameNanos = nowFlipNanos;
            if (prevFlipNanos > 0L) {
                net.chiretallyn.jing_zero.server.tick.AdaptiveTickPriorityGovernor
                        .getInstance().recordClientFrameNanos(nowFlipNanos - prevFlipNanos);
            }
        } finally {
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.MC_RENDER, tFlip, "RenderSystem::flipFrame");
        }
    }

    @Inject(method = {"setShaderTexture(ILnet/minecraft/resources/ResourceLocation;)V", "m_157456_"}, at = @At("RETURN"), require = 0)
    private static void jingZero$onSetShaderTexture(int textureUnit, ResourceLocation loc, CallbackInfo ci) {
        if (textureUnit == 0 && loc != null) {
            String path = loc.getPath();
            if ("textures/entity/lead_knot.png".equals(path) || "textures/entity/lead.png".equals(path)) {
                var pbr = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance();
                var binding = pbr.lookupEntityPbrMaterial(path);
                if (binding != null && binding.has5ChannelArray()) {
                    int ktx2TexId = pbr.getOrCreate2dDiffuseSliceTextureId(binding.topSlice());
                    if (ktx2TexId > 0) {
                        RenderSystem.setShaderTexture(0, ktx2TexId);
                        net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().bindTexture(ktx2TexId);
                        return;
                    }
                }
            }
            int boundId = RenderSystem.getShaderTexture(0);
            if (boundId > 0) {
                net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager
                        .getInstance().tagCelestialTexture(path, boundId);
            }
        }
    }
}
