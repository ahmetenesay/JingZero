package net.chiretallyn.jing_zero.ui;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.Slot;

/**
 * Intelligent Layout Adapter for 4K Photorealistic Crafting Table Workstation.
 * Dynamically maps all 46 vanilla slot interaction bounds to the exact sub-pixel
 * wooden grid chambers and turquoise output box detected in the 4K master texture.
 */
public final class CraftingTableLayoutAdapter {

    public static final ResourceLocation CRAFTING_TABLE_LOCATION =
            ResourceLocation.fromNamespaceAndPath("minecraft", "textures/gui/container/crafting_table.png");

    public static final int WORKBENCH_SIZE = 240;

    // Proportional centers (0.0 to 1.0) on the 4096 x 4096 photorealistic workbench
    private static final double RESULT_X = 0.7727;
    private static final double RESULT_Y = 0.3125;

    private static final double[] CRAFT_X = { 0.2115, 0.3173, 0.4230 };
    private static final double[] CRAFT_Y = { 0.2091, 0.3148, 0.4205 };

    private static final double[] TRAY_COLS = {
            0.0894, 0.1919, 0.2944, 0.3970, 0.4995, 0.6021, 0.7046, 0.8071, 0.9097
    };
    private static final double[] TRAY_ROWS = {
            0.5925, 0.6975, 0.8025, 0.9075
    };

    private CraftingTableLayoutAdapter() {}

    public static int getSlotWidth(int slotIndex) {
        return slotIndex == 0 ? 34 : 24;
    }

    public static int getSlotHeight(int slotIndex) {
        return slotIndex == 0 ? 34 : 24;
    }

    public static float getItemScale(int slotIndex) {
        return slotIndex == 0 ? 2.0f : 1.5f;
    }

    public static int calculateWorkbenchSize(int screenWidth, int screenHeight) {
        return Math.min(WORKBENCH_SIZE, Math.min(screenWidth - 20, screenHeight - 20));
    }

    public static void adaptSlots(CraftingMenu menu, int size) {
        if (menu == null || menu.slots == null || menu.slots.isEmpty()) return;

        // Slot 0: Result Slot (Turquoise box, 34x34, center - 17)
        Slot resultSlot = menu.slots.get(0);
        SlotPositionHelper.setPosition(
                resultSlot,
                (int) Math.round(RESULT_X * size) - 17,
                (int) Math.round(RESULT_Y * size) - 17
        );

        // Slots 1..9: 3x3 Crafting Grid (24x24, center - 12)
        int craftIdx = 1;
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                if (craftIdx < menu.slots.size()) {
                    Slot slot = menu.slots.get(craftIdx++);
                    SlotPositionHelper.setPosition(
                            slot,
                            (int) Math.round(CRAFT_X[c] * size) - 12,
                            (int) Math.round(CRAFT_Y[r] * size) - 12
                    );
                }
            }
        }

        // Slots 10..36: Player Inventory (3 rows of 9, 24x24, center - 12)
        int invIdx = 10;
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                if (invIdx < menu.slots.size()) {
                    Slot slot = menu.slots.get(invIdx++);
                    SlotPositionHelper.setPosition(
                            slot,
                            (int) Math.round(TRAY_COLS[c] * size) - 12,
                            (int) Math.round(TRAY_ROWS[r] * size) - 12
                    );
                }
            }
        }

        // Slots 37..45: Player Hotbar (Row 3 of bottom tray, 24x24, center - 12)
        int hotbarIdx = 37;
        for (int c = 0; c < 9; c++) {
            if (hotbarIdx < menu.slots.size()) {
                Slot slot = menu.slots.get(hotbarIdx++);
                SlotPositionHelper.setPosition(
                        slot,
                        (int) Math.round(TRAY_COLS[c] * size) - 12,
                        (int) Math.round(TRAY_ROWS[3] * size) - 12
                );
            }
        }
    }
}
