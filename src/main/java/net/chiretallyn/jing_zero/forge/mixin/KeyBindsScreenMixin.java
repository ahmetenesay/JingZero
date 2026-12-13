package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.input.JZInputConfig;
import net.chiretallyn.jing_zero.ui.controls.JZGamepadControlsScreen;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.OptionsSubScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds quick Input Device selector and Gamepad Bindings navigation buttons directly in the Key Binds header.
 */
@Mixin(value = KeyBindsScreen.class, remap = false)
public abstract class KeyBindsScreenMixin extends OptionsSubScreen {

    protected KeyBindsScreenMixin(Screen lastScreen, Options options, Component title) {
        super(lastScreen, options, title);
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("TAIL"))
    private void onKeyBindsInit(CallbackInfo ci) {
        JZInputConfig cfg = JZInputConfig.getInstance();
        this.addRenderableWidget(Button.builder(
                Component.literal("Girdi: " + switch (cfg.inputDeviceMode) {
                    case AUTO -> "Otomatik";
                    case KEYBOARD_MOUSE -> "Klavye+Fare";
                    case GAMEPAD -> "Kumanda";
                }),
                btn -> {
                    cfg.inputDeviceMode = cfg.inputDeviceMode.next();
                    cfg.save();
                    btn.setMessage(Component.literal("Girdi: " + switch (cfg.inputDeviceMode) {
                        case AUTO -> "Otomatik";
                        case KEYBOARD_MOUSE -> "Klavye+Fare";
                        case GAMEPAD -> "Kumanda";
                    }));
                }).bounds(8, 6, 132, 20).build());

        this.addRenderableWidget(Button.builder(
                Component.literal("Kumanda Tuşları..."),
                btn -> {
                    if (this.minecraft != null) {
                        this.minecraft.setScreen(new JZGamepadControlsScreen((Screen) this, this.options));
                    }
                }).bounds(this.width - 140, 6, 132, 20).build());
    }
}
