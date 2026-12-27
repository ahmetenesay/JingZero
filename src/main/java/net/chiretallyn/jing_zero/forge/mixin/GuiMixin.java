package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.font.FontRouter;
import net.chiretallyn.jing_zero.profiler.JzProfilerManager;
import net.chiretallyn.jing_zero.profiler.ProfilerDomain;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Gui.class, remap = false)
public class GuiMixin {

    @Unique
    private long jz$guiRenderStartNs = 0L;

    @Inject(method = {"render", "m_280421_"}, at = @At("HEAD"))
    private void onRenderHead(GuiGraphics guiGraphics, float partialTick, CallbackInfo ci) {
        this.jz$guiRenderStartNs = JzProfilerManager.getInstance().begin(ProfilerDomain.JZ_UI_SKIA, "2D::Gui::render");
        FontRouter.pushContext(FontRouter.FontContext.HUD);
    }

    @Inject(method = {"render", "m_280421_"}, at = @At("RETURN"))
    private void onRenderReturn(GuiGraphics guiGraphics, float partialTick, CallbackInfo ci) {
        FontRouter.popContext();
        JzProfilerManager.getInstance().end(ProfilerDomain.JZ_UI_SKIA, this.jz$guiRenderStartNs, "2D::Gui::render");
    }

    @Inject(method = {"renderVignette", "m_280140_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$cancelVignette(GuiGraphics guiGraphics, Entity entity, CallbackInfo ci) {
        ci.cancel();
    }
}
