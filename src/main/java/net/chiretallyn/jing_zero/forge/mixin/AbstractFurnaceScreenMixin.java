package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.FurnaceLayoutAdapter;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.SkiaImagePipeline;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractFurnaceScreen;
import net.minecraft.client.gui.screens.inventory.BlastFurnaceScreen;
import net.minecraft.client.gui.screens.inventory.SmokerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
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

    /**
     * @author JingZero
     * @reason Render 4K furnace/smoker/blast_furnace PNG 100% through native Skia (16x AF + Gaussian elevation shadow)
     *         and animated Skia Gaussian-bloom flame &amp; cook progress beam (zero guiGraphics.blit/fill leaks).
     */
    @Overwrite(aliases = {"m_7286_", "renderBg"})
    protected void renderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY) {
        guiGraphics.flush();
        // 1. Render 4K furnace/smoker/blast furnace PNG in exact background Z-order via Skia -> VulkanDrawBridge
        SkiaImagePipeline.getInstance().renderContainerBackground(
                resolveFurnaceTexture(),
                this.leftPos, this.topPos, this.imageWidth, this.imageHeight,
                guiGraphics.guiWidth(), guiGraphics.guiHeight(), true);

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (!skia.isVectorUiReady()) return;

        // 2. Burning Flame Animation (flame center at 102, 70) via Skia Gaussian bloom + rounded flame core
        if (this.menu.isLit()) {
            int litProgress = this.menu.getLitProgress(); // 0..13
            if (litProgress > 0) {
                float fx = this.leftPos + FurnaceLayoutAdapter.FLAME_X - 7.0f;
                float fy = this.topPos + FurnaceLayoutAdapter.FLAME_Y - 7.0f + (14.0f - litProgress);
                float flameH = litProgress;
                skia.drawVectorGaussianBlurBox(fx - 2.0f, fy - 2.0f, 18.0f, flameH + 4.0f, 4.0f, 0x66FF6600, 3.5f);
                skia.drawVectorRoundRect(fx, fy, 14.0f, flameH, 3.0f, 0xCCFF8800);
                if (flameH > 3.0f) {
                    skia.drawVectorRoundRect(fx + 2.0f, fy + 2.0f, 10.0f, flameH - 2.0f, 2.0f, 0xEEFFDD33);
                }
            }
        }

        // 3. Cook Arrow Progress Animation (arrow center at 142, 70) via Skia Gaussian cyan energy beam
        int burnProgress = this.menu.getBurnProgress(); // 0..24
        if (burnProgress > 0) {
            float ax = this.leftPos + FurnaceLayoutAdapter.ARROW_X - 12.0f;
            float ay = this.topPos + FurnaceLayoutAdapter.ARROW_Y - 8.0f;
            skia.drawVectorGaussianBlurBox(ax - 1.0f, ay + 3.0f, burnProgress + 2.0f, 10.0f, 3.0f, 0x5500E5FF, 3.0f);
            skia.drawVectorRoundRect(ax, ay + 4.0f, burnProgress, 8.0f, 2.5f, 0xBB00E5FF);
            skia.drawVectorRoundRect(ax, ay + 6.0f, burnProgress, 4.0f, 1.5f, 0xEEFFFFFF);
        }
    }
}
