package net.chiretallyn.jing_zero.forge.mixin.jei;

import mezz.jei.gui.input.GuiTextFieldFilter;
import net.chiretallyn.jing_zero.compat.jei.JeiSkiaOverlayBridge;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces JEI's search box background with JingZero's Skia vector search bar.
 */
@Mixin(value = GuiTextFieldFilter.class, remap = false)
public abstract class JeiSearchBoxMixin {

    @Inject(method = "drawBackground", at = @At("HEAD"), cancellable = true, require = 0)
    private void jz$drawSkiaSearchBg(GuiGraphics guiGraphics, CallbackInfo ci) {
        JeiSkiaOverlayBridge bridge = JeiSkiaOverlayBridge.getInstance();
        if (!bridge.isEnabled()) {
            return;
        }
        EditBox self = (EditBox) (Object) this;
        bridge.renderSearchBox(self.getX(), self.getY(), self.getWidth(), self.getHeight(), self.isFocused());
        ci.cancel();
    }
}
