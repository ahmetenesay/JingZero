package net.chiretallyn.jing_zero.forge.mixin.jei;

import mezz.jei.common.util.ImmutableRect2i;
import mezz.jei.gui.overlay.ingredients.IngredientGridBackgroundRenderer;
import net.chiretallyn.jing_zero.compat.jei.JeiSkiaOverlayBridge;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Set;

/**
 * Replaces JEI's default nine-slice ingredient &amp; bookmark drawer backgrounds with JingZero's
 * Skia vector cards using the authoritative Acacia Bark &amp; Dark Diamond Blue palette.
 */
@Mixin(value = IngredientGridBackgroundRenderer.class, remap = false)
public abstract class JeiIngredientGridBackgroundMixin {

    @Inject(method = "draw", at = @At("HEAD"), cancellable = true, require = 0)
    private void jz$drawSkiaPanels(GuiGraphics guiGraphics,
                                   List<IngredientGridBackgroundRenderer.Panel> panels,
                                   Set<ImmutableRect2i> exclusionAreas,
                                   CallbackInfo ci) {
        JeiSkiaOverlayBridge bridge = JeiSkiaOverlayBridge.getInstance();
        if (!bridge.isEnabled() || panels == null || panels.isEmpty()) {
            return;
        }
        for (IngredientGridBackgroundRenderer.Panel panel : panels) {
            if (panel == null) continue;
            ImmutableRect2i bg = panel.backgroundArea();
            if (bg != null && !bg.isEmpty()) {
                bridge.renderPanelFrame(bg.getX(), bg.getY(), bg.getWidth(), bg.getHeight(), 6.0f);
            }
            ImmutableRect2i slots = panel.slotBackgroundArea();
            if (slots != null && !slots.isEmpty()) {
                int cols = Math.max(1, slots.getWidth() / 18);
                int rows = Math.max(1, slots.getHeight() / 18);
                for (int r = 0; r < rows; r++) {
                    for (int c = 0; c < cols; c++) {
                        bridge.renderIngredientSlot(slots.getX() + c * 18, slots.getY() + r * 18, 17.0f, false);
                    }
                }
            }
        }
        ci.cancel();
    }
}
