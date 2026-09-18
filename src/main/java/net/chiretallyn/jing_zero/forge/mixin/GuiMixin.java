package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.font.FontRouter;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Gui.class, remap = false)
public class GuiMixin {

    @Inject(method = {"render", "m_280421_"}, at = @At("HEAD"))
    private void onRenderHead(GuiGraphics guiGraphics, float partialTick, CallbackInfo ci) {
        FontRouter.pushContext(FontRouter.FontContext.HUD);
    }

    @Inject(method = {"render", "m_280421_"}, at = @At("RETURN"))
    private void onRenderReturn(GuiGraphics guiGraphics, float partialTick, CallbackInfo ci) {
        FontRouter.popContext();
    }
}
