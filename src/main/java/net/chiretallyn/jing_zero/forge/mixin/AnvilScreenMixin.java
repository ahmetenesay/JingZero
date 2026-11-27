package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.AnvilLayoutAdapter;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.SkiaImagePipeline;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.client.gui.screens.inventory.ItemCombinerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AnvilMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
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

    @Inject(method = {"subInit", "m_5653_"}, at = @At("RETURN"))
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

    /**
     * @author JingZero
     * @reason Render 4K anvil.png 100% through native Skia (16x AF + Gaussian elevation shadow)
     *         directly via VulkanDrawBridge in exact background Z-order (zero guiGraphics.blit leak).
     */
    @Overwrite(aliases = {"m_7286_", "renderBg"})
    protected void renderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY) {
        guiGraphics.flush();
        SkiaImagePipeline.getInstance().renderContainerBackground(
                AnvilLayoutAdapter.ANVIL_LOCATION,
                this.leftPos, this.topPos, this.imageWidth, this.imageHeight,
                guiGraphics.guiWidth(), guiGraphics.guiHeight(), true);
        this.renderErrorIcon(guiGraphics, this.leftPos, this.topPos);
    }

    /**
     * @author JingZero
     * @reason Render anti-aliased Skia vector error badge &amp; diagonal cross (zero guiGraphics.fill loop).
     */
    @Overwrite(aliases = {"m_266390_", "renderErrorIcon"})
    protected void renderErrorIcon(GuiGraphics guiGraphics, int x, int y) {
        if ((this.menu.getSlot(0).hasItem() || this.menu.getSlot(1).hasItem())
                && !this.menu.getSlot(this.menu.getResultSlot()).hasItem()) {
            Skia2DRenderer skia = Skia2DRenderer.getInstance();
            if (!skia.isVectorUiReady()) return;
            float cx = this.leftPos + 142.0f;
            float cy = this.topPos + 77.0f;
            skia.drawVectorGaussianBlurBox(cx - 7.0f, cy - 7.0f, 14.0f, 14.0f, 4.0f, 0x66FF2222, 3.0f);
            skia.drawVectorCard(cx - 6.0f, cy - 6.0f, 12.0f, 12.0f, 3.0f, 0xB8000000, 0xCCFF3333, 1.0f, false);
            skia.drawVectorLine(cx - 3.5f, cy - 3.5f, cx + 3.5f, cy + 3.5f, 0xFFFF3333, 1.8f);
            skia.drawVectorLine(cx - 3.5f, cy + 3.5f, cx + 3.5f, cy - 3.5f, 0xFFFF3333, 1.8f);
        }
    }
}
