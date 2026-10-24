package net.chiretallyn.jing_zero.ui;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.SmithingMenu;

/**
 * Intelligent Layout Adapter for 4K Photorealistic Smithing Table Workstation (Minecraft 1.20+).
 * Dynamically maps 3 input slots (Template, Base, Additional), 1 result slot,
 * and the complete 9x4 player inventory tray.
 */
public final class SmithingTableLayoutAdapter {

    public static final ResourceLocation SMITHING_TABLE_LOCATION =
            ResourceLocation.fromNamespaceAndPath("minecraft", "textures/gui/container/smithing.png");

    public static final int WORKBENCH_SIZE = 240;

    // Top slots centers in 240-space (from 4096 texture coordinates):
    // Slot 0 (Template): Center (41, 77), Size 22x22 -> top-left (30, 66)
    // Slot 1 (Base - Armor): Center (77, 76), Size 36x36 -> top-left (59, 58)
    // Slot 2 (Additional - Ingot): Center (111, 77), Size 22x22 -> top-left (100, 66)
    // Slot 3 (Result): Center (185, 76), Size 40x40 -> top-left (165, 56)

    // 9 Columns in the bottom organizer tray
    private static final int[] TRAY_COLS = { 22, 46, 71, 96, 120, 144, 169, 193, 218 };

    // 4 Rows in the bottom organizer tray
    private static final int[] TRAY_ROWS = { 143, 168, 194, 219 };

    private SmithingTableLayoutAdapter() {}

    public static int getSlotWidth(int slotIndex) {
        if (slotIndex == 0) return 22; // Template
        if (slotIndex == 1) return 36; // Base Armor
        if (slotIndex == 2) return 22; // Ingot
        if (slotIndex == 3) return 40; // Result
        return 22; // Inventory tray
    }

    public static int getSlotHeight(int slotIndex) {
        if (slotIndex == 0) return 22; // Template
        if (slotIndex == 1) return 36; // Base Armor
        if (slotIndex == 2) return 22; // Ingot
        if (slotIndex == 3) return 40; // Result
        return 22; // Inventory tray
    }

    public static float getItemScale(int slotIndex) {
        if (slotIndex == 0) return 1.35f; // Template
        if (slotIndex == 1) return 2.10f; // Base Armor
        if (slotIndex == 2) return 1.35f; // Ingot
        if (slotIndex == 3) return 2.30f; // Result
        return 1.30f; // Inventory tray
    }

    public static int calculateWorkbenchSize(int screenWidth, int screenHeight) {
        return Math.min(WORKBENCH_SIZE, Math.min(screenWidth - 20, screenHeight - 20));
    }

    public static void adaptSlots(SmithingMenu menu, int size) {
        if (menu == null || menu.slots == null || menu.slots.isEmpty()) return;

        // Slot 0: Template (Center 41, 77 - size 22 -> top-left 30, 66)
        if (menu.slots.size() > 0) {
            SlotPositionHelper.setPosition(menu.slots.get(0), 30, 66);
        }

        // Slot 1: Base Armor (Center 77, 76 - size 36 -> top-left 59, 58)
        if (menu.slots.size() > 1) {
            SlotPositionHelper.setPosition(menu.slots.get(1), 59, 58);
        }

        // Slot 2: Additional Ingot (Center 111, 77 - size 22 -> top-left 100, 66)
        if (menu.slots.size() > 2) {
            SlotPositionHelper.setPosition(menu.slots.get(2), 100, 66);
        }

        // Slot 3: Result Slot (Center 185, 76 - size 40 -> top-left 165, 56)
        if (menu.slots.size() > 3) {
            SlotPositionHelper.setPosition(menu.slots.get(3), 165, 56);
        }

        // Slots 4..30: Player Inventory (3 rows of 9, size 22x22, center - 11)
        int invIdx = 4;
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 9; c++) {
                if (invIdx < menu.slots.size()) {
                    Slot slot = menu.slots.get(invIdx++);
                    SlotPositionHelper.setPosition(
                            slot,
                            TRAY_COLS[c] - 11,
                            TRAY_ROWS[r] - 11
                    );
                }
            }
        }

        // Slots 31..39: Player Hotbar (Row 3 of bottom tray, size 22x22, center - 11)
        int hotbarIdx = 31;
        for (int c = 0; c < 9; c++) {
            if (hotbarIdx < menu.slots.size()) {
                Slot slot = menu.slots.get(hotbarIdx++);
                SlotPositionHelper.setPosition(
                        slot,
                        TRAY_COLS[c] - 11,
                        TRAY_ROWS[3] - 11
                );
            }
        }
    }
}
