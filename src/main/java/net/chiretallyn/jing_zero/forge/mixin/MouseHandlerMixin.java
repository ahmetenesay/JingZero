package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.JZTelemetryController;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents camera rotation and block interaction while holding Alt to click F3 telemetry graphs.
 * Uses only cancellable @Inject (zero @Redirect/@ModifyVariable).
 */
@Mixin(value = MouseHandler.class, remap = false)
public class MouseHandlerMixin {

    @Inject(method = {"turnPlayer", "m_91523_"}, at = @At("HEAD"), cancellable = true)
    private void onTurnPlayer(CallbackInfo ci) {
        if (JZTelemetryController.isAltCursorUnlocked()) {
            ci.cancel();
        }
    }

    @Inject(method = {"onPress", "m_91530_"}, at = @At("HEAD"), cancellable = true)
    private void onMousePress(long windowPointer, int button, int action, int modifiers, CallbackInfo ci) {
        if (JZTelemetryController.isAltCursorUnlocked()) {
            JZTelemetryController.handleMousePress(button, action);
            ci.cancel();
        }
    }
}
