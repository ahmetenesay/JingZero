package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.FurnaceLayoutAdapter;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractFurnaceScreen;
import net.minecraft.client.gui.screens.inventory.BlastFurnaceScreen;
import net.minecraft.client.gui.screens.inventory.FurnaceScreen;
import net.minecraft.client.gui.screens.inventory.SmokerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AbstractFurnaceScreen.class, remap = false)
public abstract class AbstractFurnaceScreenMixin<T extends AbstractFurnaceMenu> extends AbstractContainerScreen<T> {

    public AbstractFurnaceScreenMixin(T menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    private ResourceLocation resolveFurnaceTexture() {
        if ((Object) this instanceof SmokerScreen) {
            return FurnaceLayoutAdapter.SMOKER_LOCATION;
        } else if ((Object) this instanceof BlastFurnaceScreen) {
            return FurnaceLayoutAdapter.BLAST_FURNACE_LOCATION;
        } else {
            return FurnaceLayoutAdapter.FURNACE_LOCATION;
        }
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("RETURN"))
    private void onInit(CallbackInfo ci) {
        int size = FurnaceLayoutAdapter.calculateWorkbenchSize(this.width, this.height);
        this.imageWidth = size;
        this.imageHeight = size;
        this.leftPos = (this.width - size) / 2;
        this.topPos = (this.height - size) / 2;

        this.titleLabelY = -9999;
        this.inventoryLabelY = -9999;

        FurnaceLayoutAdapter.adaptSlots(this.menu, size);
        repositionRecipeButton();
    }

    @Inject(method = {"render", "m_88315_"}, at = @At("HEAD"))
    private void onRender(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        repositionRecipeButton();
    }

    private void repositionRecipeButton() {
        int targetX = this.leftPos + 20;
        int targetY = this.topPos + 35;
        for (var child : this.children()) {
            if (child instanceof ImageButton btn) {
                btn.setPosition(targetX, targetY);
            }
        }
    }

    @Inject(method = {"renderBg", "m_7286_"}, at = @At("HEAD"), cancellable = true)
    private void onRenderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY, CallbackInfo ci) {
        // 1. Render complete 4K photorealistic furnace/smoker/blast furnace edge-to-edge
        guiGraphics.blit(
                resolveFurnaceTexture(),
                this.leftPos, this.topPos,
                0.0f, 0.0f,
                this.imageWidth, this.imageHeight,
                this.imageWidth, this.imageHeight
        );

        // 2. Burning Flame Animation (flame center at 102, 70)
        if (this.menu.isLit()) {
            int litProgress = this.menu.getLitProgress(); // 0..13
            int fx = this.leftPos + FurnaceLayoutAdapter.FLAME_X - 7;
            int fy = this.topPos + FurnaceLayoutAdapter.FLAME_Y - 7 + (14 - litProgress);
            int flameH = litProgress;
            // Glowing flame core
            guiGraphics.fill(fx - 1, fy - 1, fx + 15, fy + flameH + 1, 0x40FF6600); // Ambient bloom halo
            guiGraphics.fill(fx, fy, fx + 14, fy + flameH, 0xAAFF8800); // Outer flame
            guiGraphics.fill(fx + 2, fy + 2, fx + 12, fy + flameH, 0xDDFFDD33); // Hot core
        }

        // 3. Cook Arrow Progress Animation (arrow center at 142, 70)
        int burnProgress = this.menu.getBurnProgress(); // 0..24
        if (burnProgress > 0) {
            int ax = this.leftPos + FurnaceLayoutAdapter.ARROW_X - 12;
            int ay = this.topPos + FurnaceLayoutAdapter.ARROW_Y - 8;
            guiGraphics.fill(ax, ay + 4, ax + burnProgress, ay + 12, 0x9900E5FF); // Cyan energy beam
            guiGraphics.fill(ax, ay + 6, ax + burnProgress, ay + 10, 0xDDFFFFFF); // Bright center core
        }

        ci.cancel();
    }
}
