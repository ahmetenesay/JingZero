package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.ContainerLayoutAdapter;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ContainerScreen.class, remap = false)
public abstract class ContainerScreenMixin extends AbstractContainerScreen<ChestMenu> {

    @Shadow(aliases = {"f_98402_", "containerRows"})
    @Final
    private int containerRows;

    public ContainerScreenMixin(ChestMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("RETURN"), require = 0)
    private void onInit(CallbackInfo ci) {
        if (this.containerRows == 6 || this.containerRows == 3) {
            int size = ContainerLayoutAdapter.calculateWorkbenchSize(this.width, this.height);
            this.imageWidth = size;
            this.imageHeight = size;
            this.leftPos = (this.width - size) / 2;
            this.topPos = (this.height - size) / 2;

            this.titleLabelY = -9999;
            this.inventoryLabelY = -9999;

            ContainerLayoutAdapter.adaptSlots(this.menu, size);
        }
    }

    @Inject(method = {"renderBg", "m_7286_"}, at = @At("HEAD"), cancellable = true)
    private void onRenderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY, CallbackInfo ci) {
        if (this.containerRows == 6) {
            // Render complete 4K photorealistic 54-slot double chest edge-to-edge
            guiGraphics.blit(
                    ContainerLayoutAdapter.CONTAINER_54_LOCATION,
                    this.leftPos, this.topPos,
                    0.0f, 0.0f,
                    this.imageWidth, this.imageHeight,
                    this.imageWidth, this.imageHeight
            );
            ci.cancel();
        } else if (this.containerRows == 3) {
            // Render complete 4K photorealistic 27-slot single chest edge-to-edge
            guiGraphics.blit(
                    ContainerLayoutAdapter.CONTAINER_27_LOCATION,
                    this.leftPos, this.topPos,
                    0.0f, 0.0f,
                    this.imageWidth, this.imageHeight,
                    this.imageWidth, this.imageHeight
            );
            ci.cancel();
        }
    }
}
