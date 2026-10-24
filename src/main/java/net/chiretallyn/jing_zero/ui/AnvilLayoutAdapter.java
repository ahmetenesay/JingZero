package net.chiretallyn.jing_zero.ui;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.Slot;

/**
 * Intelligent Layout Adapter for 4K Photorealistic Anvil Workstation.
 * Dynamically maps all 39 anvil slots to the 9-column copper organizer and top forge slots.
 */
public final class AnvilLayoutAdapter {

    public static final ResourceLocation ANVIL_LOCATION =
            ResourceLocation.fromNamespaceAndPath("minecraft", "textures/gui/container/anvil.png");

    public static final int WORKBENCH_SIZE = 240;

    // Top slots centers in 240-space (from 4096 texture coordinates):
    // Slot 0 (Input 1): Center (56, 80), Size 30x30 -> top-left (41, 65)
    // Slot 1 (Input 2): Center (100, 80), Size 30x30 -> top-left (85, 65)
    // Slot 2 (Output): Center (185, 77), Size 34x34 -> top-left (168, 60)

    // 9 Columns in the bottom organizer tray
    private static final int[] TRAY_COLS = { 22, 46, 71, 95, 120, 144, 169, 193, 218 };

    // 4 Rows in the bottom organizer tray
    private static final int[] TRAY_ROWS = { 144, 170, 196, 222 };

    private AnvilLayoutAdapter() {}

    public static int getSlotWidth(int slotIndex) {
        if (slotIndex == 0 || slotIndex == 1) return 30;
        if (slotIndex == 2) return 34;
        return 22;
    }

    public static int getSlotHeight(int slotIndex) {
        if (slotIndex == 0 || slotIndex == 1) return 30;
        if (slotIndex == 2) return 34;
        return 22;
    }

    public static float getItemScale(int slotIndex) {
        if (slotIndex == 0 || slotIndex == 1) return 1.70f;
        if (slotIndex == 2) return 2.00f;
        return 1.30f;
    }

    public static int calculateWorkbenchSize(int screenWidth, int screenHeight) {
        return Math.min(WORKBENCH_SIZE, Math.min(screenWidth - 20, screenHeight - 20));
    }

    public static void adaptSlots(AnvilMenu menu, int size) {
        if (menu == null || menu.slots == null || menu.slots.isEmpty()) return;

        // Slot 0: Input 1 (Center 56, 80 - size 30 -> top-left 41, 65)
        if (menu.slots.size() > 0) {
            SlotPositionHelper.setPosition(menu.slots.get(0), 41, 65);
        }

        // Slot 1: Input 2 (Center 100, 80 - size 30 -> top-left 85, 65)
        if (menu.slots.size() > 1) {
            SlotPositionHelper.setPosition(menu.slots.get(1), 85, 65);
        }

        // Slot 2: Output Result (Center 185, 77 - size 34 -> top-left 168, 60)
        if (menu.slots.size() > 2) {
            SlotPositionHelper.setPosition(menu.slots.get(2), 168, 60);
        }

        // Slots 3..29: Player Inventory (3 rows of 9, size 22x22, center - 11)
        int invIdx = 3;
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

        // Slots 30..38: Player Hotbar (Row 3 of bottom tray, size 22x22, center - 11)
        int hotbarIdx = 30;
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
