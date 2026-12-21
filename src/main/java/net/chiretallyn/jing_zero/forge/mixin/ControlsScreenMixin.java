package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.input.GlfwGamepadManager;
import net.chiretallyn.jing_zero.input.JZInputConfig;
import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.controls.JZGamepadControlsScreen;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.OptionsSubScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.controls.ControlsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds JingZero's Input Device Selector (Keyboard &amp; Mouse / Gamepad / Auto) and
 * Gamepad &amp; Key-Binding Screen directly into Minecraft's Controls menu.
 */
@Mixin(value = ControlsScreen.class, remap = false)
public abstract class ControlsScreenMixin extends OptionsSubScreen {

    protected ControlsScreenMixin(Screen lastScreen, Options options, Component title) {
        super(lastScreen, options, title);
    }

    private static String localizedDeviceLabel(JZInputConfig.InputDeviceMode mode) {
        return switch (mode) {
            case AUTO -> JZLocale.tr("jz.controls.device.auto");
            case KEYBOARD_MOUSE -> JZLocale.tr("jz.controls.device.kbm");
            case GAMEPAD -> JZLocale.tr("jz.controls.device.gamepad");
        };
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("TAIL"))
    private void onControlsInit(CallbackInfo ci) {
        GlfwGamepadManager.getInstance().ensureInitialized();
        JZInputConfig cfg = JZInputConfig.getInstance();
        int leftX = this.width / 2 - 155;
        int rightX = this.width / 2 + 5;
        // Positioned cleanly above vanilla's bottom Done button (height - 29) without overlapping rows 0..4
        int rowY = Math.min(this.height - 56, this.height / 6 + 12 + 24 * 5);

        this.addRenderableWidget(Button.builder(
                Component.literal(JZLocale.tr("jz.controls.device_short") + ": " + localizedDeviceLabel(cfg.inputDeviceMode)),
                btn -> {
                    cfg.inputDeviceMode = cfg.inputDeviceMode.next();
                    cfg.save();
                    btn.setMessage(Component.literal(JZLocale.tr("jz.controls.device_short") + ": " + localizedDeviceLabel(cfg.inputDeviceMode)));
                }).bounds(leftX, rowY, 150, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal(JZLocale.tr("jz.controls.open_button")),
                btn -> {
                    if (this.minecraft != null) {
                        this.minecraft.setScreen(new JZGamepadControlsScreen(this, this.options));
                    }
                }).bounds(rightX, rowY, 150, 20).build());
    }
}
