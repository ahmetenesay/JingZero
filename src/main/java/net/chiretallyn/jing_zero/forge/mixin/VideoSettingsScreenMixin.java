package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.video.JingVideoSettingsScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.OptionsSubScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.VideoSettingsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts VideoSettingsScreen.init() and redirects to JingZero's Cyberpunk JingVideoSettingsScreen.
 */
@Mixin(value = VideoSettingsScreen.class, remap = false)
public abstract class VideoSettingsScreenMixin extends OptionsSubScreen {

    protected VideoSettingsScreenMixin(Screen lastScreen, net.minecraft.client.Options options, net.minecraft.network.chat.Component title) {
        super(lastScreen, options, title);
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("HEAD"), cancellable = true)
    private void onInit(CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            ci.cancel();
            mc.setScreen(new JingVideoSettingsScreen(this.lastScreen, this.options));
        }
    }
}
