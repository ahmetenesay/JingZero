package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.CraftingTableLayoutAdapter;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.CraftingMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CraftingScreen.class, remap = false)
public abstract class CraftingScreenMixin extends AbstractContainerScreen<CraftingMenu> {

    @Shadow(aliases = {"f_98444_", "recipeBookComponent"})
    private RecipeBookComponent recipeBookComponent;

    public CraftingScreenMixin(CraftingMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("RETURN"))
    private void onInit(CallbackInfo ci) {
        int size = CraftingTableLayoutAdapter.calculateWorkbenchSize(this.width, this.height);
        this.imageWidth = size;
        this.imageHeight = size;

        if (this.recipeBookComponent != null && this.recipeBookComponent.isVisible()) {
            this.leftPos = this.recipeBookComponent.updateScreenPosition(this.width, size);
        } else {
            this.leftPos = (this.width - size) / 2;
        }
        this.topPos = (this.height - size) / 2;

        this.titleLabelY = -9999;
        this.inventoryLabelY = -9999;

        CraftingTableLayoutAdapter.adaptSlots(this.menu, size);
        repositionRecipeButton();
    }

    @Inject(method = {"render", "m_88315_"}, at = @At("HEAD"))
    private void onRender(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        repositionRecipeButton();
    }

    @Inject(method = "lambda$init$0", at = @At("RETURN"))
    private void onRecipeButtonClicked(Button button, CallbackInfo ci) {
        repositionRecipeButton();
    }

    private void repositionRecipeButton() {
        int targetX = this.leftPos + 132;
        int targetY = this.topPos + 98;
        for (var child : this.children()) {
            if (child instanceof ImageButton btn) {
                btn.setPosition(targetX, targetY);
            }
        }
    }

    @Inject(method = {"renderBg", "m_7286_"}, at = @At("HEAD"), cancellable = true)
    private void onRenderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY, CallbackInfo ci) {
        // Render complete 4K photorealistic workbench workstation edge-to-edge
        guiGraphics.blit(
                CraftingTableLayoutAdapter.CRAFTING_TABLE_LOCATION,
                this.leftPos, this.topPos,
                0.0f, 0.0f,
                this.imageWidth, this.imageHeight,
                this.imageWidth, this.imageHeight
        );
        ci.cancel();
    }
}
