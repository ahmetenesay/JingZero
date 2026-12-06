package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.GLX;
import com.mojang.blaze3d.platform.Window;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
import org.lwjgl.glfw.GLFWErrorCallbackI;
import org.lwjgl.glfw.GLFWVidMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import java.util.function.LongSupplier;

/**
 * Pure {@code @Overwrite} Mixin routing {@link GLX} directly to {@link PanamaGlfwBridge}.
 */
@Mixin(value = GLX.class, remap = false)
public abstract class GlxMixin {

    /**
     * @author JingZero
     * @reason Report JingZero Vulkan 1.4 backend without glfwGetCurrentContext
     */
    @Overwrite
    public static String getOpenGLVersionString() {
        return "JingZero Vulkan 1.4 Bare-Metal (Zero OpenGL)";
    }

    /**
     * @author JingZero
     * @reason Query monitor refresh rate directly via Panama GLFW
     */
    @Overwrite
    public static int _getRefreshRate(Window window) {
        long monitor = PanamaGlfwBridge.glfwGetWindowMonitor(window.getWindow());
        if (monitor == 0L) {
            monitor = PanamaGlfwBridge.glfwGetPrimaryMonitor();
        }
        return monitor == 0L ? 60 : PanamaGlfwBridge.getVideoModeRefreshRate(monitor);
    }

    /**
     * @author JingZero
     * @reason Initialize GLFW directly via Panama FFM
     */
    @Overwrite
    public static LongSupplier _initGlfw() {
        if (!PanamaGlfwBridge.glfwInit()) {
            throw new IllegalStateException("Failed to initialize Panama GLFW");
        }
        return () -> (long) (PanamaGlfwBridge.glfwGetTime() * 1.0E9D);
    }

    /**
     * @author JingZero
     * @reason Route GLFW error callback directly to Panama GLFW
     */
    @Overwrite
    public static void _setGlfwErrorCallback(GLFWErrorCallbackI callback) {
        PanamaGlfwBridge.glfwSetErrorCallback(callback);
    }

    /**
     * @author JingZero
     * @reason Query window close state directly via Panama GLFW
     */
    @Overwrite
    public static boolean _shouldClose(Window window) {
        return PanamaGlfwBridge.glfwWindowShouldClose(window.getWindow());
    }
}
