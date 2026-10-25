package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.Window;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Window.class, remap = false)
public abstract class WindowMixin {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");

    @Shadow public abstract long getWindow();
    @Shadow public abstract int getWidth();
    @Shadow public abstract int getHeight();

    private int lastWidth = 0;
    private int lastHeight = 0;

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwWindowHint(II)V"))
    private void redirectGlfwWindowHint(int hint, int value) {
        if (hint == GLFW.GLFW_CLIENT_API) {
            LOGGER.info("[WindowMixin] Overriding GLFW_CLIENT_API ({}) -> GLFW_NO_API for 100% Pure Bare-Metal Vulkan Window!", value);
            GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_NO_API);
            GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_TRUE);
            return;
        }
        if (hint == GLFW.GLFW_OPENGL_PROFILE || hint == GLFW.GLFW_OPENGL_FORWARD_COMPAT ||
            hint == GLFW.GLFW_CONTEXT_VERSION_MAJOR || hint == GLFW.GLFW_CONTEXT_VERSION_MINOR ||
            hint == GLFW.GLFW_CONTEXT_CREATION_API) {
            // Suppress OpenGL context hints in pure Vulkan mode
            return;
        }
        GLFW.glfwWindowHint(hint, value);
    }

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwMakeContextCurrent(J)V"))
    private void redirectMakeContextCurrent(long window) {
        LOGGER.info("[WindowMixin] Bare-metal Vulkan active: Suppressed GLFW.glfwMakeContextCurrent(0x{})!", Long.toHexString(window));
    }

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL;createCapabilities()Lorg/lwjgl/opengl/GLCapabilities;"))
    private GLCapabilities redirectCreateCapabilities() {
        LOGGER.info("[WindowMixin] Bare-metal Vulkan active: Suppressed GL.createCapabilities()!");
        return null;
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void onWindowInit(CallbackInfo ci) {
        try {
            long handle = this.getWindow();
            int w = Math.max(this.getWidth(), 854);
            int h = Math.max(this.getHeight(), 480);
            this.lastWidth = w;
            this.lastHeight = h;

            LOGGER.info("[WindowMixin] Minecraft Window created (GLFW: 0x{}, Viewport: {}x{}). Linking Vulkan Bare-Metal Context...",
                    Long.toHexString(handle), w, h);

            GLFW.glfwShowWindow(handle);
            GLFW.glfwFocusWindow(handle);

            VulkanContext.getInstance().init(handle, w, h);
        } catch (Throwable t) {
            LOGGER.error("[WindowMixin] Failed initializing Vulkan pipeline on Minecraft window:", t);
        }
    }

    @Inject(method = "updateDisplay", at = @At("HEAD"))
    private void onUpdateDisplay(CallbackInfo ci) {
        int w = this.getWidth();
        int h = this.getHeight();
        if (w != lastWidth || h != lastHeight) {
            this.lastWidth = w;
            this.lastHeight = h;
            LOGGER.info("[WindowMixin] Viewport dimension changed to {}x{}. Rebuilding swapchain...", w, h);
            VulkanContext.getInstance().resize(w, h);
        }
        JZMemoryEngine.onFrameEnd();
    }

    @Inject(method = "defaultErrorCallback", at = @At("HEAD"), cancellable = true)
    private void onDefaultErrorCallback(int error, long description, CallbackInfo ci) {
        try {
            net.chiretallyn.jing_zero.NativeAPIEventHandler.handleGlfwError(error, description);
        } catch (Throwable ignored) {}
        ci.cancel();
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void onWindowClose(CallbackInfo ci) {
        try {
            LOGGER.info("[WindowMixin] Minecraft Window closing. Releasing Vulkan resources...");
            VulkanContext.getInstance().destroy();
        } catch (Throwable t) {
            LOGGER.error("[WindowMixin] Error during Vulkan context shutdown:", t);
        }
    }
}
