package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanWindowBridge;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Mixin into Forge's Early Progress Display Window (fmlearlydisplay).
 * <p>
 * Ensures that even in Forge's earliest pre-initialization stage, GLFW is stripped of
 * legacy OpenGL context (GLFW_NO_API) and primed directly for bare-metal Vulkan 1.4 presentation.
 */
@Pseudo
@Mixin(targets = "net.minecraftforge.fml.earlydisplay.DisplayWindow", remap = false)
public abstract class DisplayWindowMixin {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-EarlyDisplay");

    @Shadow
    private long window;

    @Inject(method = "initWindow", at = @At("HEAD"))
    private void onEarlyWindowInit(String title, CallbackInfo ci) {
        try {
            LOGGER.info("[DisplayWindowMixin] Intercepting FML early progress window. Applying bare-metal Vulkan hints (GLFW_NO_API)...");
            VulkanWindowBridge.configureBareMetalWindowHints();
            NativeAPIEventHandler.info(NativeAPIEventHandler.NativeAPI.VULKAN,
                    "Early FML Display Window intercepted: OpenGL stripped, Vulkan surface primed.");
        } catch (Throwable t) {
            LOGGER.warn("[DisplayWindowMixin] Failed applying early bare-metal window hints:", t);
        }
    }

    @Inject(method = "setupMinecraftWindow", at = @At("RETURN"))
    private void onSetupMinecraftWindow(IntSupplier width, IntSupplier height, Supplier<String> title, LongSupplier monitor, CallbackInfoReturnable<Long> cir) {
        long hwnd = cir.getReturnValue();
        if (hwnd != 0L) {
            try {
                LOGGER.info("[DisplayWindowMixin] FML handed over window 0x{} to Minecraft. Priming Vulkan context...",
                        Long.toHexString(hwnd));
                VulkanWindowBridge.configureBareMetalWindowHints();
                if (!VulkanContext.getInstance().isInitialized()) {
                    VulkanContext.getInstance().init(hwnd, width.getAsInt(), height.getAsInt());
                }
            } catch (Throwable t) {
                LOGGER.warn("[DisplayWindowMixin] Failed early Vulkan context bind:", t);
            }
        }
    }
}
