package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.controls.JZGamepadControlsScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.OptionsSubScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.controls.KeyBindsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts {@link KeyBindsScreen#init()} and opens JingZero's Skia {@link JZGamepadControlsScreen}
 * directly on the Keyboard Key-Bindings tab.
 */
@Mixin(value = KeyBindsScreen.class, remap = false)
public abstract class KeyBindsScreenMixin extends OptionsSubScreen {

    protected KeyBindsScreenMixin(Screen lastScreen, Options options, Component title) {
        super(lastScreen, options, title);
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("HEAD"), cancellable = true)
    private void onKeyBindsInit(CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            ci.cancel();
            mc.setScreen(new JZGamepadControlsScreen(this.lastScreen, this.options, 2));
        }
    }
}
