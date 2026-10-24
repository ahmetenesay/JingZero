package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.Window;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Window.class, remap = false)
public abstract class WindowMixin {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");

    @Shadow public abstract long getWindow();
    @Shadow public abstract int getWidth();
    @Shadow public abstract int getHeight();

    private int lastWidth = 0;
    private int lastHeight = 0;
    @Inject(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/fml/loading/ImmediateWindowHandler;setupMinecraftWindow(Ljava/util/function/IntSupplier;Ljava/util/function/IntSupplier;Ljava/util/function/Supplier;Ljava/util/function/LongSupplier;)J"))
    private void onBeforeWindowCreated(CallbackInfo ci) {
        try {
            LOGGER.info("[WindowMixin] Pre-window creation hook: stripping OpenGL context and configuring pure bare-metal Vulkan hints...");
            net.chiretallyn.jing_zero.vulkan.VulkanWindowBridge.configureBareMetalWindowHints();
        } catch (Throwable t) {
            LOGGER.warn("[WindowMixin] Failed configuring bare-metal window hints:", t);
        }
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void onWindowInit(CallbackInfo ci) {
        try {
            long handle = this.getWindow();
            int w = this.getWidth();
            int h = this.getHeight();
            this.lastWidth = w;
            this.lastHeight = h;

            LOGGER.info("[WindowMixin] Minecraft Window created (GLFW: 0x{}, Viewport: {}x{}). Linking Vulkan Bare-Metal Context...",
                    Long.toHexString(handle), w, h);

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

        try {
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized()) {
                int img = ctx.beginFrame();
                if (img >= 0) {
                    ctx.endFrame(img);
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[WindowMixin] Vulkan frame presentation cycle error:", t);
        } finally {
            JZMemoryEngine.onFrameEnd();
        }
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
