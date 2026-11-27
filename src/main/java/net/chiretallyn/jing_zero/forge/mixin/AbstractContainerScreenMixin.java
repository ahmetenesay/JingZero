package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.AnvilLayoutAdapter;
import net.chiretallyn.jing_zero.ui.ContainerLayoutAdapter;
import net.chiretallyn.jing_zero.ui.CraftingTableLayoutAdapter;
import net.chiretallyn.jing_zero.ui.FurnaceLayoutAdapter;
import net.chiretallyn.jing_zero.ui.SkiaGuiRenderer;
import net.chiretallyn.jing_zero.ui.SmithingTableLayoutAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractFurnaceScreen;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.SmithingScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = AbstractContainerScreen.class, remap = false)
public abstract class AbstractContainerScreenMixin extends net.minecraft.client.gui.screens.Screen {

    @Shadow(aliases = {"f_97735_", "leftPos"}) protected int leftPos;
    @Shadow(aliases = {"f_97736_", "topPos"}) protected int topPos;
    @Shadow(aliases = {"f_97726_", "imageWidth"}) protected int imageWidth;
    @Shadow(aliases = {"f_97727_", "imageHeight"}) protected int imageHeight;
    @Shadow(aliases = {"f_97729_", "titleLabelY"})
    protected int titleLabelY;
    @Shadow(aliases = {"f_97731_", "inventoryLabelY"})
    protected int inventoryLabelY;
    @Shadow(aliases = {"f_97734_", "hoveredSlot"}) protected Slot hoveredSlot;

    protected AbstractContainerScreenMixin(net.minecraft.network.chat.Component title) {
        super(title);
    }

    @Shadow(aliases = {"m_6774_", "isHovering"})
    protected abstract boolean isHovering(int x, int y, int width, int height, double mouseX, double mouseY);

    @Inject(method = {"init", "m_7856_"}, at = @At("RETURN"))
    private void onContainerInit(CallbackInfo ci) {
        // ContainerScreen does not override init() in Minecraft 1.20.1, so adapt 27/54-slot chests here!
        if ((Object) this instanceof ContainerScreen cs) {
            int rows = cs.getMenu().getRowCount();
            if (rows == 6 || rows == 3) {
                int size = ContainerLayoutAdapter.calculateWorkbenchSize(this.width, this.height);
                this.imageWidth = size;
                this.imageHeight = size;
                this.leftPos = (this.width - size) / 2;
                this.topPos = (this.height - size) / 2;
                this.titleLabelY = -9999;
                this.inventoryLabelY = -9999;
                ContainerLayoutAdapter.adaptSlots(cs.getMenu(), size);
            }
        }
    }

    @Inject(method = {"render", "m_88315_"}, at = @At("HEAD"))
    private void onRender(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        // Custom 4K workstation screens bake their Skia Gaussian drop shadow directly behind
        // their PNG inside SkiaImagePipeline.renderContainerBackground (exact background Z-order).
        Object self = this;
        if (self instanceof ContainerScreen || self instanceof CraftingScreen
                || self instanceof AnvilScreen || self instanceof SmithingScreen
                || self instanceof AbstractFurnaceScreen) {
            return;
        }
        SkiaGuiRenderer.renderPanelElevation(guiGraphics, this.leftPos, this.topPos, this.imageWidth, this.imageHeight);
    }

    @Inject(method = {"isHovering(Lnet/minecraft/world/inventory/Slot;DD)Z", "m_97774_"}, at = @At("HEAD"), cancellable = true)
    private void onIsHoveringSlot(Slot slot, double mouseX, double mouseY, CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof CraftingScreen) {
            int w = CraftingTableLayoutAdapter.getSlotWidth(slot.index);
            int h = CraftingTableLayoutAdapter.getSlotHeight(slot.index);
            cir.setReturnValue(this.isHovering(slot.x, slot.y, w, h, mouseX, mouseY));
        } else if ((Object) this instanceof AnvilScreen) {
            int w = AnvilLayoutAdapter.getSlotWidth(slot.index);
            int h = AnvilLayoutAdapter.getSlotHeight(slot.index);
            cir.setReturnValue(this.isHovering(slot.x, slot.y, w, h, mouseX, mouseY));
        } else if ((Object) this instanceof SmithingScreen) {
            int w = SmithingTableLayoutAdapter.getSlotWidth(slot.index);
            int h = SmithingTableLayoutAdapter.getSlotHeight(slot.index);
            cir.setReturnValue(this.isHovering(slot.x, slot.y, w, h, mouseX, mouseY));
        } else if ((Object) this instanceof AbstractFurnaceScreen) {
            int w = FurnaceLayoutAdapter.getSlotWidth(slot.index);
            int h = FurnaceLayoutAdapter.getSlotHeight(slot.index);
            cir.setReturnValue(this.isHovering(slot.x, slot.y, w, h, mouseX, mouseY));
        } else if ((Object) this instanceof ContainerScreen cs) {
            int rows = cs.getMenu().getRowCount();
            int w = ContainerLayoutAdapter.getSlotWidth(rows, slot.index);
            int h = ContainerLayoutAdapter.getSlotHeight(rows, slot.index);
            cir.setReturnValue(this.isHovering(slot.x, slot.y, w, h, mouseX, mouseY));
        }
    }

    @Inject(method = {"renderSlot", "m_280092_"}, at = @At("HEAD"))
    private void onRenderSlotHead(GuiGraphics guiGraphics, Slot slot, CallbackInfo ci) {
        float scale = 1.0f;
        float offsetX = 0.0f;
        float offsetY = 0.0f;

        if ((Object) this instanceof CraftingScreen) {
            scale = CraftingTableLayoutAdapter.getItemScale(slot.index);
            int w = CraftingTableLayoutAdapter.getSlotWidth(slot.index);
            int h = CraftingTableLayoutAdapter.getSlotHeight(slot.index);
            offsetX = (w - 16.0f * scale) / 2.0f;
            offsetY = (h - 16.0f * scale) / 2.0f;
        } else if ((Object) this instanceof AnvilScreen) {
            scale = AnvilLayoutAdapter.getItemScale(slot.index);
            int w = AnvilLayoutAdapter.getSlotWidth(slot.index);
            int h = AnvilLayoutAdapter.getSlotHeight(slot.index);
            offsetX = (w - 16.0f * scale) / 2.0f;
            offsetY = (h - 16.0f * scale) / 2.0f;
        } else if ((Object) this instanceof SmithingScreen) {
            scale = SmithingTableLayoutAdapter.getItemScale(slot.index);
            int w = SmithingTableLayoutAdapter.getSlotWidth(slot.index);
            int h = SmithingTableLayoutAdapter.getSlotHeight(slot.index);
            offsetX = (w - 16.0f * scale) / 2.0f;
            offsetY = (h - 16.0f * scale) / 2.0f;
        } else if ((Object) this instanceof AbstractFurnaceScreen) {
            scale = FurnaceLayoutAdapter.getItemScale(slot.index);
            int w = FurnaceLayoutAdapter.getSlotWidth(slot.index);
            int h = FurnaceLayoutAdapter.getSlotHeight(slot.index);
            offsetX = (w - 16.0f * scale) / 2.0f;
            offsetY = (h - 16.0f * scale) / 2.0f;
        } else if ((Object) this instanceof ContainerScreen cs) {
            int rows = cs.getMenu().getRowCount();
            scale = ContainerLayoutAdapter.getItemScale(rows, slot.index);
            int w = ContainerLayoutAdapter.getSlotWidth(rows, slot.index);
            int h = ContainerLayoutAdapter.getSlotHeight(rows, slot.index);
            offsetX = (w - 16.0f * scale) / 2.0f;
            offsetY = (h - 16.0f * scale) / 2.0f;
        }

        if (scale != 1.0f) {
            guiGraphics.pose().pushPose();
            guiGraphics.pose().translate(slot.x + offsetX, slot.y + offsetY, 0.0f);
            guiGraphics.pose().scale(scale, scale, 1.0f);
            guiGraphics.pose().translate(-slot.x, -slot.y, 0.0f);
        }
    }

    @Inject(method = {"renderSlot", "m_280092_"}, at = @At("RETURN"))
    private void onRenderSlotReturn(GuiGraphics guiGraphics, Slot slot, CallbackInfo ci) {
        float scale = 1.0f;
        if ((Object) this instanceof CraftingScreen) {
            scale = CraftingTableLayoutAdapter.getItemScale(slot.index);
        } else if ((Object) this instanceof AnvilScreen) {
            scale = AnvilLayoutAdapter.getItemScale(slot.index);
        } else if ((Object) this instanceof SmithingScreen) {
            scale = SmithingTableLayoutAdapter.getItemScale(slot.index);
        } else if ((Object) this instanceof AbstractFurnaceScreen) {
            scale = FurnaceLayoutAdapter.getItemScale(slot.index);
        } else if ((Object) this instanceof ContainerScreen cs) {
            int rows = cs.getMenu().getRowCount();
            scale = ContainerLayoutAdapter.getItemScale(rows, slot.index);
        }

        if (scale != 1.0f) {
            guiGraphics.pose().popPose();
        }
    }

    /**
     * @author JingZero
     * @reason Direct Skia vector slot highlight overwrite with custom workstation slot sizing.
     */
    @Overwrite
    public static void renderSlotHighlight(GuiGraphics guiGraphics, int x, int y, int blitOffset, int slotColor) {
        int w = 16;
        int h = 16;
        var screen = Minecraft.getInstance().screen;
        if (screen instanceof AbstractContainerScreen<?> containerScreen) {
            Slot hovered = containerScreen.getSlotUnderMouse();
            if (hovered != null) {
                if (screen instanceof CraftingScreen) {
                    w = CraftingTableLayoutAdapter.getSlotWidth(hovered.index);
                    h = CraftingTableLayoutAdapter.getSlotHeight(hovered.index);
                } else if (screen instanceof AnvilScreen) {
                    w = AnvilLayoutAdapter.getSlotWidth(hovered.index);
                    h = AnvilLayoutAdapter.getSlotHeight(hovered.index);
                } else if (screen instanceof SmithingScreen) {
                    w = SmithingTableLayoutAdapter.getSlotWidth(hovered.index);
                    h = SmithingTableLayoutAdapter.getSlotHeight(hovered.index);
                } else if (screen instanceof AbstractFurnaceScreen) {
                    w = FurnaceLayoutAdapter.getSlotWidth(hovered.index);
                    h = FurnaceLayoutAdapter.getSlotHeight(hovered.index);
                } else if (screen instanceof ContainerScreen cs) {
                    int rows = cs.getMenu().getRowCount();
                    w = ContainerLayoutAdapter.getSlotWidth(rows, hovered.index);
                    h = ContainerLayoutAdapter.getSlotHeight(rows, hovered.index);
                }
            }
        }
        SkiaGuiRenderer.renderSlotHighlight(guiGraphics, x, y, w, h, blitOffset, slotColor);
    }

    /**
     * @author JingZero
     * @reason Direct Skia vector slot highlight overwrite (vanilla 3-int overload).
     */
    @Overwrite(aliases = {"m_280359_", "renderSlotHighlight"})
    public static void renderSlotHighlight(GuiGraphics guiGraphics, int x, int y, int blitOffset) {
        renderSlotHighlight(guiGraphics, x, y, blitOffset, -2130706433);
    }
}
