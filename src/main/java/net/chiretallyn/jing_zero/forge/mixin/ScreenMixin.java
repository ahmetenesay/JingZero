package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.font.FontRouter;
import net.chiretallyn.jing_zero.input.GlfwGamepadManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Screen.class, remap = false)
public class ScreenMixin {

    @Inject(method = {"render", "m_88315_"}, at = @At("HEAD"))
    private void onRenderHead(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        GlfwGamepadManager.getInstance().pollGuiFrameIfNeeded(Minecraft.getInstance());
        Screen self = (Screen) (Object) this;
        if (FontRouter.isBookOrSignScreen(self)) {
            FontRouter.pushContext(FontRouter.FontContext.BOOK_SIGN);
        } else if (self instanceof AbstractContainerScreen<?> || FontRouter.isInGameInteractionOrHud(self)) {
            FontRouter.pushContext(FontRouter.FontContext.CONTAINER);
        } else {
            FontRouter.pushContext(FontRouter.FontContext.MENU);
        }
    }

    @Inject(method = {"render", "m_88315_"}, at = @At("RETURN"))
    private void onRenderReturn(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        FontRouter.popContext();
    }
}
