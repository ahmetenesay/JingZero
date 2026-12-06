package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.glfw.GLFW;
import net.chiretallyn.glfw.GlfwLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GLCapabilities;

/**
 * <h1>VulkanWindowBootstrap</h1>
 * Direct window-creation entrypoints called from rewritten {@code com.mojang.blaze3d.platform.Window.<init>}
 * bytecode via {@code JingZeroMixinPlugin}, keeping GLFW window initialization 100% OpenGL-free for
 * Pure Bare-Metal Vulkan 1.4 without Mixin call-site {@code @Redirect} hooks.
 */
public final class VulkanWindowBootstrap {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");

    private VulkanWindowBootstrap() {
    }

    /**
     * Enforces {@code GLFW_NO_API} and suppresses OpenGL context-creation hints during GLFW window setup
     * using cross-platform Panama FFM {@link GLFW} bindings.
     */
    public static void onWindowHint(int hint, int value) {
        GlfwLoader.ensureLoaded();
        if (hint == GLFW.GLFW_CLIENT_API()) {
            LOGGER.info("[VulkanWindowBootstrap] Setting GLFW_CLIENT_API ({}) -> GLFW_NO_API for 100% Pure Bare-Metal Vulkan Window (Panama GLFW).", value);
            GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API(), GLFW.GLFW_NO_API());
            GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE(), GLFW.GLFW_TRUE());
            return;
        }
        if (hint == GLFW.GLFW_OPENGL_PROFILE()
                || hint == GLFW.GLFW_OPENGL_FORWARD_COMPAT()
                || hint == GLFW.GLFW_CONTEXT_VERSION_MAJOR()
                || hint == GLFW.GLFW_CONTEXT_VERSION_MINOR()
                || hint == GLFW.GLFW_CONTEXT_CREATION_API()) {
            return;
        }
        GLFW.glfwWindowHint(hint, value);
    }

    /**
     * Suppresses {@code GLFW.glfwMakeContextCurrent} because no OpenGL context is created in Vulkan mode.
     */
    public static void suppressMakeContextCurrent(long window) {
        LOGGER.info("[VulkanWindowBootstrap] Bare-metal Vulkan active: Skipped GLFW.glfwMakeContextCurrent(0x{}).", Long.toHexString(window));
    }

    /**
     * Suppresses {@code GL.createCapabilities} because JingZero renders purely via Vulkan 1.4.
     */
    public static GLCapabilities suppressCreateCapabilities() {
        LOGGER.info("[VulkanWindowBootstrap] Bare-metal Vulkan active: Skipped GL.createCapabilities().");
        return null;
    }
}
