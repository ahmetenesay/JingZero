package net.chiretallyn.jing_zero.forge.mixin.jei;

import mezz.jei.common.util.ImmutableRect2i;
import mezz.jei.gui.recipes.RecipeGuiTab;
import net.chiretallyn.jing_zero.compat.jei.JeiSkiaOverlayBridge;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds JingZero Acacia Bark Skia tab backgrounds underneath JEI recipe category tabs.
 */
@Mixin(value = RecipeGuiTab.class, remap = false)
public abstract class JeiRecipeTabMixin {

    @Shadow
    @Final
    protected ImmutableRect2i area;

    @Inject(method = "draw", at = @At("HEAD"), require = 0)
    private void jz$drawSkiaTabBackdrop(boolean selected, GuiGraphics guiGraphics, int mouseX, int mouseY, CallbackInfo ci) {
        JeiSkiaOverlayBridge bridge = JeiSkiaOverlayBridge.getInstance();
        if (!bridge.isEnabled() || area == null || area.isEmpty()) {
            return;
        }
        bridge.renderCategoryTab(area.getX(), area.getY(), area.getWidth(), area.getHeight(), selected);
    }
}
