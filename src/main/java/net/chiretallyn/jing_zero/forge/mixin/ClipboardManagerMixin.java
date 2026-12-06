package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.ClipboardManager;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
import org.lwjgl.glfw.GLFWErrorCallbackI;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import java.nio.ByteBuffer;

/**
 * Pure {@code @Overwrite} Mixin routing {@link ClipboardManager} directly to {@link PanamaGlfwBridge}.
 */
@Mixin(value = ClipboardManager.class, remap = false)
public abstract class ClipboardManagerMixin {

    /**
     * @author JingZero
     * @reason Route clipboard write directly to Panama GLFW
     */
    @Overwrite(aliases = {"m_83991_"})
    private static void pushClipboard(long window, ByteBuffer buffer, byte[] utf8Bytes) {
        buffer.clear();
        buffer.put(utf8Bytes);
        buffer.put((byte) 0);
        buffer.flip();
        PanamaGlfwBridge.glfwSetClipboardString(window, buffer);
    }

    /**
     * @author JingZero
     * @reason Route clipboard read directly to Panama GLFW
     */
    @Overwrite(aliases = {"m_83995_"})
    public String getClipboard(long window, GLFWErrorCallbackI errorCallback) {
        PanamaGlfwBridge.glfwSetErrorCallback(errorCallback);
        String text = PanamaGlfwBridge.glfwGetClipboardString(window);
        PanamaGlfwBridge.glfwSetErrorCallback(null);
        return text == null ? "" : text;
    }
}
