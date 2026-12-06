package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.glfw.GLFW;
import net.chiretallyn.jing_zero.ui.JZTelemetryController;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Routes ESC key presses in expanded F3 telemetry detail views back to the main F3 menu cleanly
 * without triggering the Minecraft pause screen. Uses only cancellable @Inject.
 */
@Mixin(value = KeyboardHandler.class, remap = false)
public class KeyboardHandlerMixin {

    @Inject(method = {"keyPress", "m_90893_"}, at = @At("HEAD"), cancellable = true)
    private void onKeyPress(long windowPointer, int key, int scanCode, int action, int modifiers, CallbackInfo ci) {
        if (key == GLFW.GLFW_KEY_ESCAPE() && action == GLFW.GLFW_PRESS()) {
            if (JZTelemetryController.handleEscapeKey()) {
                ci.cancel();
            }
        }
    }
}
