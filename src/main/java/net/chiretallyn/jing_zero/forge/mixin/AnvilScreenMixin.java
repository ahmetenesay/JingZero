package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.AnvilLayoutAdapter;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.client.gui.screens.inventory.ItemCombinerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AnvilMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AnvilScreen.class, remap = false)
public abstract class AnvilScreenMixin extends ItemCombinerScreen<AnvilMenu> {

    @Shadow(aliases = {"f_97885_", "name"})
    private EditBox name;

    public AnvilScreenMixin(AnvilMenu menu, Inventory inventory, Component title, ResourceLocation menuResource) {
        super(menu, inventory, title, menuResource);
    }

    @Inject(method = {"subInit", "m_7856_"}, at = @At("RETURN"))
    private void onSubInit(CallbackInfo ci) {
        int size = AnvilLayoutAdapter.calculateWorkbenchSize(this.width, this.height);
        this.imageWidth = size;
        this.imageHeight = size;
        this.leftPos = (this.width - size) / 2;
        this.topPos = (this.height - size) / 2;

        this.titleLabelY = -9999;
        this.inventoryLabelY = -9999;

        AnvilLayoutAdapter.adaptSlots(this.menu, size);

        if (this.name != null) {
            this.name.setX(this.leftPos + 50);
            this.name.setY(this.topPos + 38);
            this.name.setWidth(105);
        }
    }

    @Inject(method = {"renderBg", "m_7286_"}, at = @At("HEAD"), cancellable = true)
    private void onRenderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY, CallbackInfo ci) {
        guiGraphics.blit(
                AnvilLayoutAdapter.ANVIL_LOCATION,
                this.leftPos, this.topPos,
                0.0f, 0.0f,
                this.imageWidth, this.imageHeight,
                this.imageWidth, this.imageHeight
        );
        ci.cancel();
    }

    @Inject(method = {"renderErrorIcon", "m_280016_"}, at = @At("HEAD"), cancellable = true)
    private void onRenderErrorIcon(GuiGraphics guiGraphics, int x, int y, CallbackInfo ci) {
        // Render sleek modern red vector cross over the 3D arrow
        int cx = this.leftPos + 142;
        int cy = this.topPos + 77;
        int errColor = 0xFFFF3333;
        guiGraphics.fill(cx - 5, cy - 5, cx + 6, cy + 6, 0x88000000);
        // Diagonal cross
        for (int i = -4; i <= 4; i++) {
            guiGraphics.fill(cx + i, cy + i, cx + i + 1, cy + i + 1, errColor);
            guiGraphics.fill(cx + i, cy - i, cx + i + 1, cy - i + 1, errColor);
        }
        ci.cancel();
    }
}
