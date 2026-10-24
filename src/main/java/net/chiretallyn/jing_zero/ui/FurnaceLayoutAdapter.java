package net.chiretallyn.jing_zero.ui;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.Slot;

/**
 * High-precision layout adapter for Minecraft's furnace workstations:
 * - Furnace (Ocak / Fırın)
 * - Smoker (Körüklü Duman Fırını)
 * - Blast Furnace (Maden Fırını)
 * <p>
 * Maps all slots to JingZero's 240x240 photorealistic 4K container textures.
 */
public final class FurnaceLayoutAdapter {

    public static final ResourceLocation FURNACE_LOCATION =
            ResourceLocation.fromNamespaceAndPath("minecraft", "textures/gui/container/furnace.png");
    public static final ResourceLocation SMOKER_LOCATION =
            ResourceLocation.fromNamespaceAndPath("minecraft", "textures/gui/container/smoker.png");
    public static final ResourceLocation BLAST_FURNACE_LOCATION =
            ResourceLocation.fromNamespaceAndPath("minecraft", "textures/gui/container/blast_furnace.png");

    public static final int WORKBENCH_SIZE = 240;

    // 9 Columns in the bottom organizer tray
    private static final int[] COL_CENTERS = { 22, 46, 71, 95, 120, 144, 169, 193, 218 };

    // 4 Rows in the bottom organizer tray
    private static final int[] ROW_CENTERS = { 143, 168, 194, 219 };

    // Top Workstation Slots (Input, Fuel, Output)
    // Input slot (ingredient): Center (102, 36), size 28x28 -> top-left (88, 22)
    public static final int INPUT_SLOT_X = 88;
    public static final int INPUT_SLOT_Y = 22;

    // Fuel slot: Center (102, 100), size 28x28 -> top-left (88, 86)
    public static final int FUEL_SLOT_X = 88;
    public static final int FUEL_SLOT_Y = 86;

    // Output slot (result): Center (185, 70), size 36x36 -> top-left (167, 52)
    public static final int OUTPUT_SLOT_X = 167;
    public static final int OUTPUT_SLOT_Y = 52;

    // Animations (Flame and Arrow)
    public static final int FLAME_X = 102;
    public static final int FLAME_Y = 70;
    public static final int ARROW_X = 142;
    public static final int ARROW_Y = 70;

    private FurnaceLayoutAdapter() {}

    public static int calculateWorkbenchSize(int screenWidth, int screenHeight) {
        int maxAvailable = Math.min(screenWidth, screenHeight) - 20;
        return Math.max(WORKBENCH_SIZE, Math.min(240, maxAvailable));
    }

    public static void adaptSlots(AbstractFurnaceMenu menu, int size) {
        if (menu == null) return;

        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            if (slot == null) continue;

            if (i == 0) {
                // Slot 0: Ingredient / Input (size 28x28)
                SlotPositionHelper.setPosition(slot, INPUT_SLOT_X, INPUT_SLOT_Y);
            } else if (i == 1) {
                // Slot 1: Fuel (size 28x28)
                SlotPositionHelper.setPosition(slot, FUEL_SLOT_X, FUEL_SLOT_Y);
            } else if (i == 2) {
                // Slot 2: Result / Output (size 36x36)
                SlotPositionHelper.setPosition(slot, OUTPUT_SLOT_X, OUTPUT_SLOT_Y);
            } else if (i >= 3 && i < 30) {
                // Slots 3..29: Player Inventory (3 rows x 9 columns, size 22x22, center - 11)
                int invIndex = i - 3;
                int row = invIndex / 9;
                int col = invIndex % 9;
                int x = COL_CENTERS[col] - 11;
                int y = ROW_CENTERS[row] - 11;
                SlotPositionHelper.setPosition(slot, x, y);
            } else if (i >= 30 && i < 39) {
                // Slots 30..38: Player Hotbar (1 row x 9 columns, size 22x22, center - 11)
                int hotbarCol = i - 30;
                int x = COL_CENTERS[hotbarCol] - 11;
                int y = ROW_CENTERS[3] - 11;
                SlotPositionHelper.setPosition(slot, x, y);
            }
        }
    }

    public static int getSlotWidth(int index) {
        if (index == 0 || index == 1) return 28;
        if (index == 2) return 36;
        return 22;
    }

    public static int getSlotHeight(int index) {
        if (index == 0 || index == 1) return 28;
        if (index == 2) return 36;
        return 22;
    }

    public static float getItemScale(int index) {
        if (index == 0 || index == 1) return 1.60f;
        if (index == 2) return 2.10f;
        return 1.30f;
    }
}
