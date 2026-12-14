package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.Window;
import net.chiretallyn.glfw.GLFW;
import net.chiretallyn.glfw.GlfwLoader;
import com.mojang.blaze3d.platform.IconSet;
import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.ScreenManager;
import com.mojang.blaze3d.platform.VideoMode;
import com.mojang.blaze3d.platform.Window;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.minecraft.server.packs.PackResources;
import org.lwjgl.glfw.GLFWErrorCallback;
import org.spongepowered.asm.mixin.Final;

import java.util.Optional;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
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

            GlfwLoader.ensureLoaded();
            java.lang.foreign.MemorySegment winSeg = java.lang.foreign.MemorySegment.ofAddress(handle);
            GLFW.glfwShowWindow(winSeg);
            GLFW.glfwFocusWindow(winSeg);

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

    /**
     * @author JingZero
     * @reason Route GLFW errors directly into NativeAPIEventHandler
     */
    @Overwrite(aliases = {"m_85382_", "defaultErrorCallback"})
    public void defaultErrorCallback(int error, long description) {
        try {
            net.chiretallyn.jing_zero.NativeAPIEventHandler.handleGlfwError(error, description);
        } catch (Throwable ignored) {}
    }

    @Shadow
    @Final
    private long window;
    @Shadow
    @Final
    private GLFWErrorCallback defaultErrorCallback;
    @Shadow
    @Final
    private ScreenManager screenManager;
    @Shadow
    private int windowedX;
    @Shadow
    private int windowedY;
    @Shadow
    private int windowedWidth;
    @Shadow
    private int windowedHeight;
    @Shadow
    private Optional<VideoMode> preferredFullscreenVideoMode;
    @Shadow
    private boolean fullscreen;
    @Shadow
    private boolean actuallyFullscreen;
    @Shadow
    private int x;
    @Shadow
    private int y;
    @Shadow
    private int width;
    @Shadow
    private int height;
    @Shadow
    private int framebufferWidth;
    @Shadow
    private int framebufferHeight;
    @Shadow
    private boolean vsync;

    /**
     * @author JingZero
     * @reason Route boot error callback directly via Panama GLFW
     */
    @Overwrite(aliases = {"m_85374_"})
    private void setBootErrorCallback() {
        PanamaGlfwBridge.glfwSetErrorCallback(WindowMixin::bootCrash);
    }

    /**
     * @author JingZero
     * @reason Route default error callback directly via Panama GLFW (never LWJGL Callback.get)
     */
    @Overwrite(aliases = {"m_85408_"})
    public void setDefaultErrorCallback() {
        PanamaGlfwBridge.glfwSetErrorCallback(this.defaultErrorCallback);
    }

    /**
     * @author JingZero
     * @reason Report GLFW boot crash directly via Panama GLFW
     */
    @Overwrite(aliases = {"m_85412_"})
    private static void bootCrash(int error, long description) {
        String descStr = "";
        if (description != 0L) {
            try {
                descStr = java.lang.foreign.MemorySegment.ofAddress(description).reinterpret(4096L).getString(0L);
            } catch (Throwable ignored) {
            }
        }
        String msg = "GLFW error " + error + ": " + descStr;
        try {
            if (GlfwLoader.isLoaded()) {
                GLFW.glfwGetError(java.lang.foreign.MemorySegment.NULL);
            }
        } catch (Throwable ignored) {
        }
        throw new IllegalStateException(msg);
    }

    @Inject(method = "close", at = @At("HEAD"), cancellable = true)
    private void onWindowClose(CallbackInfo ci) {
        try {
            LOGGER.info("[WindowMixin] Minecraft Window closing. Releasing Vulkan resources...");
            VulkanContext.getInstance().destroy();
        } catch (Throwable t) {
            LOGGER.error("[WindowMixin] Error during Vulkan context shutdown:", t);
        }
        try {
            PanamaGlfwBridge.glfwFreeCallbacks(this.window);
            PanamaGlfwBridge.closeErrorCallback(this.defaultErrorCallback);
            PanamaGlfwBridge.glfwDestroyWindow(this.window);
            PanamaGlfwBridge.glfwTerminate();
        } catch (Throwable ignored) {
        }
        ci.cancel();
    }

    /**
     * @author JingZero
     * @reason Skip LWJGL GLFWImage struct allocation for taskbar icon in pure Panama mode
     */
    @Overwrite(aliases = {"m_85386_"})
    public void setIcon(PackResources resources, IconSet iconSet) {
        // Pure Vulkan / Panama GLFW window
    }

    /**
     * @author JingZero
     * @reason Route VSync updates through Panama GLFW / VulkanSwapchain
     */
    @Overwrite(aliases = {"m_85409_"})
    public void updateVsync(boolean vsync) {
        this.vsync = vsync;
        PanamaGlfwBridge.glfwSwapInterval(vsync ? 1 : 0);
    }

    /**
     * @author JingZero
     * @reason Query framebuffer dimensions directly via Panama GLFW
     */
    @Overwrite(aliases = {"m_85436_"})
    private void refreshFramebufferSize() {
        int[] aw = new int[1];
        int[] ah = new int[1];
        PanamaGlfwBridge.glfwGetFramebufferSize(this.window, aw, ah);
        this.framebufferWidth = aw[0] > 0 ? aw[0] : 1;
        this.framebufferHeight = ah[0] > 0 ? ah[0] : 1;
    }

    /**
     * @author JingZero
     * @reason Switch fullscreen / windowed mode directly via Panama GLFW
     */
    @Overwrite(aliases = {"m_85440_"})
    private void setMode() {
        boolean wasFullscreen = PanamaGlfwBridge.glfwGetWindowMonitor(this.window) != 0L;
        if (this.fullscreen) {
            Monitor monitor = this.screenManager.findBestMonitor((Window) (Object) this);
            if (monitor == null) {
                this.fullscreen = false;
                this.actuallyFullscreen = false;
            } else {
                VideoMode mode = monitor.getPreferredVidMode(this.preferredFullscreenVideoMode);
                if (!wasFullscreen) {
                    this.windowedX = this.x;
                    this.windowedY = this.y;
                    this.windowedWidth = this.width;
                    this.windowedHeight = this.height;
                }
                this.x = 0;
                this.y = 0;
                this.width = mode.getWidth();
                this.height = mode.getHeight();
                PanamaGlfwBridge.glfwSetWindowMonitor(
                        this.window, monitor.getMonitor(), this.x, this.y, this.width, this.height, mode.getRefreshRate());
                this.actuallyFullscreen = true;
            }
        } else {
            this.x = this.windowedX;
            this.y = this.windowedY;
            this.width = this.windowedWidth;
            this.height = this.windowedHeight;
            PanamaGlfwBridge.glfwSetWindowMonitor(this.window, 0L, this.x, this.y, this.width, this.height, -1);
            this.actuallyFullscreen = false;
        }
    }

    /**
     * @author JingZero
     * @reason Set window title directly via Panama GLFW
     */
    @Overwrite(aliases = {"m_85422_"})
    public void setTitle(String title) {
        PanamaGlfwBridge.glfwSetWindowTitle(this.window, title);
    }
}
