package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.CraftingTableLayoutAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = RecipeBookComponent.class, remap = false)
public abstract class RecipeBookComponentMixin {

    @Shadow(aliases = {"f_100286_", "xOffset"}) private int xOffset;
    @Shadow(aliases = {"f_170041_", "widthTooNarrow"}) private boolean widthTooNarrow;

    @Shadow(aliases = {"f_100276_", "width"}) private int width;
    @Shadow(aliases = {"f_100277_", "height"}) private int height;

    @Shadow public abstract boolean isVisible();

    @Inject(method = {"updateScreenPosition", "m_181401_"}, at = @At("HEAD"), cancellable = true)
    public void onUpdateScreenPosition(int screenWidth, int imageWidth, CallbackInfoReturnable<Integer> cir) {
        var screen = Minecraft.getInstance().screen;
        if (screen instanceof CraftingScreen && this.isVisible() && !this.widthTooNarrow) {
            int gap = 4;
            int compoundWidth = 147 + gap + imageWidth;
            int leftPos = (screenWidth - compoundWidth) / 2 + 147 + gap;
            this.xOffset = (imageWidth + gap) / 2;
            cir.setReturnValue(leftPos);
        }
    }

    @Inject(method = {"initVisuals", "m_181404_"}, at = @At("RETURN"))
    private void onInitVisuals(CallbackInfo ci) {
        var screen = Minecraft.getInstance().screen;
        if (screen instanceof CraftingScreen && this.isVisible() && !this.widthTooNarrow) {
            this.xOffset = (CraftingTableLayoutAdapter.WORKBENCH_SIZE + 4) / 2;
        }
    }
}
