package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.ContainerLayoutAdapter;
import net.chiretallyn.jing_zero.ui.SkiaImagePipeline;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = ContainerScreen.class, remap = false)
public abstract class ContainerScreenMixin extends AbstractContainerScreen<ChestMenu> {

    @Shadow(aliases = {"f_98406_", "containerRows"})
    @Final
    private int containerRows;

    public ContainerScreenMixin(ChestMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    /**
     * @author JingZero
     * @reason Render all chest container PNG textures 100% through native Skia (16x AF + Gaussian elevation shadow)
     *         emitted directly via VulkanDrawBridge in exact background Z-order (zero guiGraphics.blit leak).
     */
    @Overwrite(aliases = {"m_7286_", "renderBg"})
    protected void renderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY) {
        guiGraphics.flush();
        int guiW = guiGraphics.guiWidth();
        int guiH = guiGraphics.guiHeight();
        SkiaImagePipeline skiaImg = SkiaImagePipeline.getInstance();

        if (this.containerRows == 6) {
            skiaImg.renderContainerBackground(
                    ContainerLayoutAdapter.CONTAINER_54_LOCATION,
                    this.leftPos, this.topPos, this.imageWidth, this.imageHeight,
                    guiW, guiH, true);
            return;
        }
        if (this.containerRows == 3) {
            skiaImg.renderContainerBackground(
                    ContainerLayoutAdapter.CONTAINER_27_LOCATION,
                    this.leftPos, this.topPos, this.imageWidth, this.imageHeight,
                    guiW, guiH, true);
            return;
        }

        // Modded row-count chest fallback: draw exact top/bottom UV crops through native Skia
        int topH = this.containerRows * 18 + 17;
        float uEnd = this.imageWidth / 256.0f;
        skiaImg.renderSubRegion(
                ContainerLayoutAdapter.CONTAINER_54_LOCATION,
                this.leftPos, this.topPos, this.imageWidth, topH,
                0.0f, 0.0f, uEnd, topH / 256.0f, guiW, guiH);
        skiaImg.renderSubRegion(
                ContainerLayoutAdapter.CONTAINER_54_LOCATION,
                this.leftPos, this.topPos + topH, this.imageWidth, 96,
                0.0f, 126.0f / 256.0f, uEnd, 222.0f / 256.0f, guiW, guiH);
    }
}
