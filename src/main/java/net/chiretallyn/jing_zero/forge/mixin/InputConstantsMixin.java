package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
import org.lwjgl.glfw.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * Pure {@code @Overwrite} Mixin routing {@link InputConstants} directly to {@link PanamaGlfwBridge}.
 */
@Mixin(value = InputConstants.class, remap = false)
public abstract class InputConstantsMixin {

    private static final int GLFW_PRESS = 1;
    private static final int GLFW_CURSOR = 208897;
    private static final int GLFW_RAW_MOUSE_MOTION = 208901;

    /**
     * @author JingZero
     * @reason Route key state polling directly to Panama GLFW
     */
    @Overwrite(aliases = {"m_84830_"})
    public static boolean isKeyDown(long window, int key) {
        return PanamaGlfwBridge.glfwGetKey(window, key) == GLFW_PRESS;
    }

    /**
     * @author JingZero
     * @reason Route keyboard callbacks directly to Panama GLFW upcalls
     */
    @Overwrite(aliases = {"m_84844_"})
    public static void setupKeyboardCallbacks(long window, GLFWKeyCallbackI keyCb, GLFWCharModsCallbackI charModsCb) {
        PanamaGlfwBridge.glfwSetKeyCallback(window, keyCb);
        PanamaGlfwBridge.glfwSetCharModsCallback(window, charModsCb);
    }

    /**
     * @author JingZero
     * @reason Route mouse callbacks directly to Panama GLFW upcalls (SRG m_84838_ verified in output.srg)
     */
    @Overwrite(aliases = {"m_84838_"})
    public static void setupMouseCallbacks(
            long window,
            GLFWCursorPosCallbackI cursorPosCb,
            GLFWMouseButtonCallbackI mouseButtonCb,
            GLFWScrollCallbackI scrollCb,
            GLFWDropCallbackI dropCb) {
        PanamaGlfwBridge.glfwSetCursorPosCallback(window, cursorPosCb);
        PanamaGlfwBridge.glfwSetMouseButtonCallback(window, mouseButtonCb);
        PanamaGlfwBridge.glfwSetScrollCallback(window, scrollCb);
        PanamaGlfwBridge.glfwSetDropCallback(window, dropCb);
    }

    /**
     * @author JingZero
     * @reason Route mouse grab/release directly to Panama GLFW (SRG m_84833_ verified in output.srg)
     */
    @Overwrite(aliases = {"m_84833_"})
    public static void grabOrReleaseMouse(long window, int inputModeValue, double x, double y) {
        PanamaGlfwBridge.glfwSetCursorPos(window, x, y);
        PanamaGlfwBridge.glfwSetInputMode(window, GLFW_CURSOR, inputModeValue);
    }

    /**
     * @author JingZero
     * @reason Route raw mouse motion support query directly to Panama GLFW (SRG m_84826_ verified in output.srg)
     */
    @Overwrite(aliases = {"m_84826_"})
    public static boolean isRawMouseInputSupported() {
        return PanamaGlfwBridge.glfwRawMouseMotionSupported();
    }

    /**
     * @author JingZero
     * @reason Route raw mouse motion toggle directly to Panama GLFW (SRG m_84848_ verified in output.srg)
     */
    @Overwrite(aliases = {"m_84848_"})
    public static void updateRawMouseInput(long window, boolean enable) {
        if (PanamaGlfwBridge.glfwRawMouseMotionSupported()) {
            PanamaGlfwBridge.glfwSetInputMode(window, GLFW_RAW_MOUSE_MOTION, enable ? 1 : 0);
        }
    }
}
