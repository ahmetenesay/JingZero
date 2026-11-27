package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.SkiaImagePipeline;
import net.chiretallyn.jing_zero.ui.SmithingTableLayoutAdapter;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.CyclingSlotBackground;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.ItemCombinerScreen;
import net.minecraft.client.gui.screens.inventory.SmithingScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.SmithingMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SmithingScreen.class, remap = false)
public abstract class SmithingScreenMixin extends ItemCombinerScreen<SmithingMenu> {

    @Shadow(aliases = {"f_265977_", "templateIcon"})
    private CyclingSlotBackground templateIcon;

    @Shadow(aliases = {"f_265882_", "baseIcon"})
    private CyclingSlotBackground baseIcon;

    @Shadow(aliases = {"f_265985_", "additionalIcon"})
    private CyclingSlotBackground additionalIcon;

    @Shadow(aliases = {"f_266070_", "armorStandPreview"})
    private ArmorStand armorStandPreview;

    public SmithingScreenMixin(SmithingMenu menu, Inventory inventory, Component title, ResourceLocation menuResource) {
        super(menu, inventory, title, menuResource);
    }

    @Inject(method = {"subInit", "m_5653_"}, at = @At("RETURN"))
    private void onSubInit(CallbackInfo ci) {
        int size = SmithingTableLayoutAdapter.calculateWorkbenchSize(this.width, this.height);
        this.imageWidth = size;
        this.imageHeight = size;
        this.leftPos = (this.width - size) / 2;
        this.topPos = (this.height - size) / 2;

        this.titleLabelY = -9999;
        this.inventoryLabelY = -9999;

        SmithingTableLayoutAdapter.adaptSlots(this.menu, size);
    }

    /**
     * @author JingZero
     * @reason Render 4K smithing.png 100% through native Skia (16x AF + Gaussian elevation shadow)
     *         directly via VulkanDrawBridge in exact background Z-order (zero guiGraphics.blit leak).
     */
    @Overwrite(aliases = {"m_7286_", "renderBg"})
    protected void renderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY) {
        guiGraphics.flush();
        SkiaImagePipeline.getInstance().renderContainerBackground(
                SmithingTableLayoutAdapter.SMITHING_TABLE_LOCATION,
                this.leftPos, this.topPos, this.imageWidth, this.imageHeight,
                guiGraphics.guiWidth(), guiGraphics.guiHeight(), true);

        if (this.templateIcon != null) {
            renderCyclingIcon(this.templateIcon, 0, guiGraphics, partialTick);
        }
        if (this.baseIcon != null) {
            renderCyclingIcon(this.baseIcon, 1, guiGraphics, partialTick);
        }
        if (this.additionalIcon != null) {
            renderCyclingIcon(this.additionalIcon, 2, guiGraphics, partialTick);
        }

        if (this.armorStandPreview != null) {
            try {
                java.lang.reflect.Field angleField = SmithingScreen.class.getDeclaredField("ARMOR_STAND_ANGLE");
                angleField.setAccessible(true);
                Object angle = angleField.get(null);
                for (java.lang.reflect.Method m : InventoryScreen.class.getMethods()) {
                    if (m.getName().equals("renderEntityInInventory") && m.getParameterCount() == 7) {
                        m.invoke(null, guiGraphics, this.leftPos + 146, this.topPos + 72, 18, angle, null, this.armorStandPreview);
                        break;
                    }
                }
            } catch (Throwable ignored) {}
        }

        this.renderErrorIcon(guiGraphics, this.leftPos, this.topPos);
    }

    private void renderCyclingIcon(CyclingSlotBackground icon, int slotIndex, GuiGraphics guiGraphics, float partialTick) {
        if (icon == null || this.menu == null || slotIndex >= this.menu.slots.size()) return;
        var slot = this.menu.getSlot(slotIndex);
        if (slot.hasItem()) return;

        int w = SmithingTableLayoutAdapter.getSlotWidth(slotIndex);
        int h = SmithingTableLayoutAdapter.getSlotHeight(slotIndex);
        float scale = SmithingTableLayoutAdapter.getItemScale(slotIndex);
        float offsetX = (w - 16.0f * scale) / 2.0f;
        float offsetY = (h - 16.0f * scale) / 2.0f;

        guiGraphics.pose().pushPose();
        guiGraphics.pose().translate(this.leftPos + slot.x + offsetX, this.topPos + slot.y + offsetY, 0.0f);
        guiGraphics.pose().scale(scale, scale, 1.0f);
        guiGraphics.pose().translate(-(this.leftPos + slot.x), -(this.topPos + slot.y), 0.0f);

        icon.render(this.menu, guiGraphics, partialTick, this.leftPos, this.topPos);

        guiGraphics.pose().popPose();
    }

    /**
     * @author JingZero
     * @reason Render anti-aliased Skia vector error badge &amp; diagonal cross (zero guiGraphics.fill loop).
     */
    @Overwrite(aliases = {"m_266390_", "renderErrorIcon"})
    protected void renderErrorIcon(GuiGraphics guiGraphics, int x, int y) {
        if (hasCustomRecipeError()) {
            Skia2DRenderer skia = Skia2DRenderer.getInstance();
            if (!skia.isVectorUiReady()) return;
            float cx = this.leftPos + 146.0f;
            float cy = this.topPos + 76.0f;
            skia.drawVectorGaussianBlurBox(cx - 7.0f, cy - 7.0f, 14.0f, 14.0f, 4.0f, 0x66FF2222, 3.0f);
            skia.drawVectorCard(cx - 6.0f, cy - 6.0f, 12.0f, 12.0f, 3.0f, 0xB8000000, 0xCCFF3333, 1.0f, false);
            skia.drawVectorLine(cx - 3.5f, cy - 3.5f, cx + 3.5f, cy + 3.5f, 0xFFFF3333, 1.8f);
            skia.drawVectorLine(cx - 3.5f, cy + 3.5f, cx + 3.5f, cy - 3.5f, 0xFFFF3333, 1.8f);
        }
    }

    private boolean hasCustomRecipeError() {
        if (this.menu == null || this.menu.slots.size() <= 3) return false;
        return this.menu.getSlot(0).hasItem()
                && this.menu.getSlot(1).hasItem()
                && this.menu.getSlot(2).hasItem()
                && !this.menu.getSlot(this.menu.getResultSlot()).hasItem();
    }
}
