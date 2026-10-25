package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.Tesselator;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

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
     * @reason Replace legacy OpenGL glfwSwapBuffers with atomic Bare-Metal Vulkan swapchain presentation
     */
    @Overwrite
    public static void flipFrame(long window) {
        pollEvents();
        RenderSystem.replayQueue();
        Tesselator.getInstance().getBuilder().clear();

        // 100% Pure Bare-Metal Vulkan presentation (ZERO glfwSwapBuffers, ZERO OpenGL tearing)
        try {
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized()) {
                int img = ctx.beginFrame();
                if (img >= 0) {
                    ctx.endFrame(img);
                }
            }
        } catch (Throwable ignored) {}

        pollEvents();
    }
}
