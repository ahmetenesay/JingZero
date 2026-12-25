package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.JingZeroSplashRenderer;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.server.packs.resources.ReloadInstance;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * Intercepts vanilla {@link LoadingOverlay} (e.g. F3+T resource reloads) to render
 * JingZero's Skia 2D + Vulkan 1.4 Mojang Studios loading screen.
 */
@Mixin(value = LoadingOverlay.class, remap = false)
public abstract class LoadingOverlayMixin {

    @Shadow(aliases = {"f_96163_", "minecraft"})
    @Final
    private Minecraft minecraft;
    @Shadow(aliases = {"f_96164_", "reload"})
    @Final
    private ReloadInstance reload;
    @Shadow(aliases = {"f_96165_", "onFinish"})
    @Final
    private Consumer<Optional<Throwable>> onFinish;
    @Shadow(aliases = {"f_96166_", "fadeIn"})
    @Final
    private boolean fadeIn;
    @Shadow(aliases = {"f_96167_", "currentProgress"})
    private float currentProgress;
    @Shadow(aliases = {"f_96168_", "fadeOutStart"})
    private long fadeOutStart;
    @Shadow(aliases = {"f_96169_", "fadeInStart"})
    private long fadeInStart;

    @Inject(method = {"render", "m_88315_"}, at = @At("HEAD"), cancellable = true)
    private void onRenderVanillaSplash(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        if ((Object) this instanceof net.minecraftforge.client.loading.ForgeLoadingOverlay) {
            return;
        }

        var introPlayer = net.chiretallyn.jing_zero.video.VulkanIntroVideoPlayer.getInstance();
        introPlayer.ensureStarted();
        if (introPlayer.isPlaying()) {
            long win = this.minecraft.getWindow().getWindow();
            if (com.mojang.blaze3d.platform.InputConstants.isKeyDown(win, 256) // ESC
                    || com.mojang.blaze3d.platform.InputConstants.isKeyDown(win, 32) // SPACE
                    || com.mojang.blaze3d.platform.InputConstants.isKeyDown(win, 257)) { // ENTER
                introPlayer.skip();
            } else {
                this.fadeInStart = -1L;
                this.fadeOutStart = -1L;
                ci.cancel();
                return;
            }
        }

        long millis = Util.getMillis();
        if (this.fadeIn && this.fadeInStart == -1L) {
            this.fadeInStart = millis;
        }

        float fadeOutTimer = this.fadeOutStart > -1L ? (float) (millis - this.fadeOutStart) / 1000.0F : -1.0F;
        float fadeInTimer = this.fadeInStart > -1L ? (float) (millis - this.fadeInStart) / 500.0F : -1.0F;

        float fade;
        if (fadeOutTimer >= 1.0F) {
            if (this.minecraft.screen != null) {
                this.minecraft.screen.render(guiGraphics, 0, 0, partialTick);
            }
            fade = 1.0F - Mth.clamp(fadeOutTimer - 1.0F, 0.0F, 1.0F);
        } else if (this.fadeIn) {
            if (this.minecraft.screen != null && fadeInTimer < 1.0F) {
                this.minecraft.screen.render(guiGraphics, mouseX, mouseY, partialTick);
            }
            fade = Mth.clamp(fadeInTimer, 0.0F, 1.0F);
        } else {
            fade = 1.0F;
        }

        float actual = this.reload.getActualProgress();
        this.currentProgress = Mth.clamp(this.currentProgress * 0.95F + actual * 0.05F, 0.0F, 1.0F);

        if (JingZeroSplashRenderer.renderMojangSplash(
                guiGraphics.guiWidth(), guiGraphics.guiHeight(), this.currentProgress, fade, false)) {

            if (fadeOutTimer >= 2.0F) {
                this.minecraft.setOverlay(null);
                JingZeroSplashRenderer.resetProgress();
            }

            if (this.fadeOutStart == -1L && this.reload.isDone() && (!this.fadeIn || fadeInTimer >= 2.0F)) {
                this.fadeOutStart = Util.getMillis();
                try {
                    this.reload.checkExceptions();
                    this.onFinish.accept(Optional.empty());
                } catch (Throwable throwable) {
                    this.onFinish.accept(Optional.of(throwable));
                }
                if (this.minecraft.screen != null) {
                    this.minecraft.screen.init(this.minecraft, guiGraphics.guiWidth(), guiGraphics.guiHeight());
                }
            }

            ci.cancel();
        }
    }
}
