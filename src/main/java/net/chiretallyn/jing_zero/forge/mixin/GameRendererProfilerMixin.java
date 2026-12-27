package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.profiler.JzProfilerManager;
import net.chiretallyn.jing_zero.profiler.ProfilerDomain;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Instruments {@link GameRenderer#render(float, long, boolean)} and
 * {@link GameRenderer#renderLevel(float, long, PoseStack)} across Intel VTune, Intel Advisor,
 * NVIDIA NVTX v3, and Perfetto JSON traces.
 */
@Mixin(value = GameRenderer.class, remap = false)
public abstract class GameRendererProfilerMixin {

    @Unique
    private long jz$renderStartNs = 0L;

    @Unique
    private long jz$renderLevelStartNs = 0L;

    @Unique
    private long jz$guiStartNs = 0L;

    @Unique
    private long jz$drawScreenStartNs = 0L;

    @Unique
    private long jz$toastsStartNs = 0L;

    @Unique
    private long jz$guiFlushStartNs = 0L;

    @Inject(method = {"render", "m_109093_"}, at = @At("HEAD"), require = 0)
    private void jz$onRenderHead(float partialTicks, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        this.jz$renderStartNs = JzProfilerManager.getInstance().begin(ProfilerDomain.MC_RENDER, "GameRenderer::render");
    }

    @Inject(method = {"render", "m_109093_"}, at = @At("RETURN"), require = 0)
    private void jz$onRenderReturn(float partialTicks, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        JzProfilerManager.getInstance().end(ProfilerDomain.MC_RENDER, this.jz$renderStartNs, "GameRenderer::render");
    }

    @Inject(method = {"renderLevel", "m_109089_"}, at = @At("HEAD"), require = 0)
    private void jz$onRenderLevelHead(float partialTicks, long finishTimeNano, PoseStack poseStack, CallbackInfo ci) {
        this.jz$renderLevelStartNs = JzProfilerManager.getInstance().begin(ProfilerDomain.MC_RENDER, "GameRenderer::renderLevel");
    }

    @Inject(method = {"renderLevel", "m_109089_"}, at = @At("RETURN"), require = 0)
    private void jz$onRenderLevelReturn(float partialTicks, long finishTimeNano, PoseStack poseStack, CallbackInfo ci) {
        JzProfilerManager.getInstance().end(ProfilerDomain.MC_RENDER, this.jz$renderLevelStartNs, "GameRenderer::renderLevel");
    }

    @Inject(method = {"render", "m_109093_"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/Gui;render(Lnet/minecraft/client/gui/GuiGraphics;F)V",
                    shift = At.Shift.BEFORE),
            require = 0)
    private void jz$beforeGuiRender(float partialTicks, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        this.jz$guiStartNs = JzProfilerManager.getInstance().begin(ProfilerDomain.JZ_UI_SKIA, "2D::ForgeGui::render");
    }

    @Inject(method = {"render", "m_109093_"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/Gui;render(Lnet/minecraft/client/gui/GuiGraphics;F)V",
                    shift = At.Shift.AFTER),
            require = 0)
    private void jz$afterGuiRender(float partialTicks, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        JzProfilerManager.getInstance().end(ProfilerDomain.JZ_UI_SKIA, this.jz$guiStartNs, "2D::ForgeGui::render");
    }

    @Inject(method = {"render", "m_109093_"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraftforge/client/ForgeHooksClient;drawScreen(Lnet/minecraft/client/gui/screens/Screen;Lnet/minecraft/client/gui/GuiGraphics;IIF)V",
                    shift = At.Shift.BEFORE),
            require = 0)
    private void jz$beforeDrawScreen(float partialTicks, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        this.jz$drawScreenStartNs = JzProfilerManager.getInstance().begin(ProfilerDomain.JZ_UI_SKIA, "2D::ForgeHooks::drawScreen");
    }

    @Inject(method = {"render", "m_109093_"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraftforge/client/ForgeHooksClient;drawScreen(Lnet/minecraft/client/gui/screens/Screen;Lnet/minecraft/client/gui/GuiGraphics;IIF)V",
                    shift = At.Shift.AFTER),
            require = 0)
    private void jz$afterDrawScreen(float partialTicks, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        JzProfilerManager.getInstance().end(ProfilerDomain.JZ_UI_SKIA, this.jz$drawScreenStartNs, "2D::ForgeHooks::drawScreen");
    }

    @Inject(method = {"render", "m_109093_"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/toasts/ToastComponent;render(Lnet/minecraft/client/gui/GuiGraphics;)V",
                    shift = At.Shift.BEFORE),
            require = 0)
    private void jz$beforeToasts(float partialTicks, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        this.jz$toastsStartNs = JzProfilerManager.getInstance().begin(ProfilerDomain.JZ_UI_SKIA, "2D::Toasts::render");
    }

    @Inject(method = {"render", "m_109093_"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/toasts/ToastComponent;render(Lnet/minecraft/client/gui/GuiGraphics;)V",
                    shift = At.Shift.AFTER),
            require = 0)
    private void jz$afterToasts(float partialTicks, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        JzProfilerManager.getInstance().end(ProfilerDomain.JZ_UI_SKIA, this.jz$toastsStartNs, "2D::Toasts::render");
    }

    @Inject(method = {"render", "m_109093_"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/GuiGraphics;flush()V",
                    shift = At.Shift.BEFORE),
            require = 0)
    private void jz$beforeGuiFlush(float partialTicks, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        this.jz$guiFlushStartNs = JzProfilerManager.getInstance().begin(ProfilerDomain.JZ_UI_SKIA, "2D::GuiGraphics::flush");
    }

    @Inject(method = {"render", "m_109093_"},
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/GuiGraphics;flush()V",
                    shift = At.Shift.AFTER),
            require = 0)
    private void jz$afterGuiFlush(float partialTicks, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        JzProfilerManager.getInstance().end(ProfilerDomain.JZ_UI_SKIA, this.jz$guiFlushStartNs, "2D::GuiGraphics::flush");
    }
}
