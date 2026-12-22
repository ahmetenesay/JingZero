package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.input.GlfwGamepadManager;
import net.chiretallyn.jing_zero.input.JZInputConfig;
import net.chiretallyn.jing_zero.ui.JZTelemetryController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents camera rotation and physical mouse input when Alt telemetry cursor is unlocked
 * OR when Input Device Mode is set to Gamepad-only ({@link JZInputConfig.InputDeviceMode#GAMEPAD}),
 * while driving native Panama GLFW/SDL3 gamepad polling each frame.
 */
@Mixin(value = MouseHandler.class, remap = false)
public class MouseHandlerMixin {

    @Inject(method = {"turnPlayer", "m_91523_"}, at = @At("HEAD"), cancellable = true)
    private void onTurnPlayer(CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        GlfwGamepadManager.getInstance().pollFrame(mc);
        if (JZTelemetryController.isAltCursorUnlocked()) {
            ci.cancel();
            return;
        }
        if (JZInputConfig.getInstance().isPhysicalKeyboardMouseBlocked()) {
            ci.cancel();
        }
    }

    @Inject(method = {"onPress", "m_91530_"}, at = @At("HEAD"), cancellable = true)
    private void onMousePress(long windowPointer, int button, int action, int modifiers, CallbackInfo ci) {
        if (JZTelemetryController.isAltCursorUnlocked()) {
            JZTelemetryController.handleMousePress(button, action);
            ci.cancel();
            return;
        }
        if (JZInputConfig.getInstance().isPhysicalKeyboardMouseBlocked()) {
            ci.cancel();
            return;
        }
        if (action == 1) {
            GlfwGamepadManager.getInstance().notifyPhysicalMouseInput();
        }
    }

    @Inject(method = {"onMove", "m_91561_"}, at = @At("HEAD"), cancellable = true)
    private void onMouseMove(long windowPointer, double xpos, double ypos, CallbackInfo ci) {
        if (JZInputConfig.getInstance().isPhysicalKeyboardMouseBlocked()
                && !GlfwGamepadManager.getInstance().isSyntheticMouseMove(xpos, ypos)) {
            ci.cancel();
            return;
        }
        if (!GlfwGamepadManager.getInstance().isSyntheticMouseMove(xpos, ypos)) {
            GlfwGamepadManager.getInstance().notifyPhysicalMouseInput();
        }
    }

    @Inject(method = {"onScroll", "m_91526_"}, at = @At("HEAD"), cancellable = true)
    private void onMouseScroll(long windowPointer, double xoffset, double yoffset, CallbackInfo ci) {
        if (JZInputConfig.getInstance().isPhysicalKeyboardMouseBlocked()) {
            ci.cancel();
        }
    }
}
