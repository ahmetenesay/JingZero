package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.JingZeroSplashRenderer;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.server.packs.resources.ReloadInstance;
import net.minecraft.util.Mth;
import net.minecraftforge.client.loading.ForgeLoadingOverlay;
import net.minecraftforge.fml.earlydisplay.DisplayWindow;
import net.minecraftforge.fml.loading.progress.ProgressMeter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * Replaces Forge's OpenGL/GL30C {@link ForgeLoadingOverlay} render loop with
 * JingZero's bare-metal Skia 2D + Vulkan 1.4 Mojang Studios splash screen.
 */
@Mixin(value = ForgeLoadingOverlay.class, remap = false)
public abstract class ForgeLoadingOverlayMixin {

    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private ReloadInstance reload;
    @Shadow @Final private Consumer<Optional<Throwable>> onFinish;
    @Shadow @Final private DisplayWindow displayWindow;
    @Shadow @Final private ProgressMeter progress;
    @Shadow private long fadeOutStart;

    @Inject(method = {"render", "m_88315_"}, at = @At("HEAD"), cancellable = true)
    private void onRenderSplash(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        var introPlayer = net.chiretallyn.jing_zero.video.VulkanIntroVideoPlayer.getInstance();
        introPlayer.ensureStarted();
        if (introPlayer.isPlaying()) {
            long win = this.minecraft.getWindow().getWindow();
            if (com.mojang.blaze3d.platform.InputConstants.isKeyDown(win, 256) // ESC
                    || com.mojang.blaze3d.platform.InputConstants.isKeyDown(win, 32) // SPACE
                    || com.mojang.blaze3d.platform.InputConstants.isKeyDown(win, 257)) { // ENTER
                introPlayer.skip();
            } else {
                this.fadeOutStart = -1L;
                ci.cancel();
                return;
            }
        }

        long millis = Util.getMillis();
        float fadeOutTimer = this.fadeOutStart > -1L ? (float) (millis - this.fadeOutStart) / 1000.0F : -1.0F;
        float actualProgress = this.reload.getActualProgress();
        this.progress.setAbsolute(Mth.clamp((int) (actualProgress * 100.0F), 0, 100));
        float fade = 1.0F - Mth.clamp(fadeOutTimer - 1.0F, 0.0F, 1.0F);

        if (fadeOutTimer >= 1.0F && this.minecraft.screen != null) {
            this.minecraft.screen.render(guiGraphics, 0, 0, partialTick);
        }

        boolean rendered = JingZeroSplashRenderer.renderMojangSplash(
                guiGraphics.guiWidth(), guiGraphics.guiHeight(), actualProgress, fade, true);

        if (rendered) {
            if (fadeOutTimer >= 2.0F) {
                this.minecraft.setOverlay(null);
                try {
                    this.displayWindow.close();
                } catch (Throwable ignored) {}
                JingZeroSplashRenderer.resetProgress();
            }

            if (this.fadeOutStart == -1L && this.reload.isDone()) {
                this.progress.complete();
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
