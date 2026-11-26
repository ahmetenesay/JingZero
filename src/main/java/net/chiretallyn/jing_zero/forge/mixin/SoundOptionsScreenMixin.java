package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.audio.JZAudioSettingsScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.OptionsSubScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.SoundOptionsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts {@link SoundOptionsScreen#init()} and opens JingZero's Skia Cyberpunk
 * {@link JZAudioSettingsScreen} with separate Miniaudio Multichannel/DSP and Embree 4 CPU ART menus.
 */
@Mixin(value = SoundOptionsScreen.class, remap = false)
public abstract class SoundOptionsScreenMixin extends OptionsSubScreen {

    protected SoundOptionsScreenMixin(Screen lastScreen, net.minecraft.client.Options options, net.minecraft.network.chat.Component title) {
        super(lastScreen, options, title);
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("HEAD"), cancellable = true)
    private void onInit(CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            ci.cancel();
            mc.setScreen(new JZAudioSettingsScreen(this.lastScreen, this.options));
        }
    }
}
