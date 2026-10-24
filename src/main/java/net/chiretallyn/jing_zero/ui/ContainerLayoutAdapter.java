package net.chiretallyn.jing_zero.ui;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;

/**
 * Layout adapter for Minecraft's Containers:
 * - Single Chest (Normal Sandık generic_27: 27 chest slots + 36 player slots)
 * - Large Double Chest (Geniş Sandık generic_54: 54 chest slots + 36 player slots)
 */
public final class ContainerLayoutAdapter {

    public static final ResourceLocation CONTAINER_27_LOCATION =
            ResourceLocation.fromNamespaceAndPath("minecraft", "textures/gui/container/generic_27.png");
    public static final ResourceLocation CONTAINER_54_LOCATION =
            ResourceLocation.fromNamespaceAndPath("minecraft", "textures/gui/container/generic_54.png");

    public static final int WORKBENCH_SIZE = 240;

    // 6-row Large Chest parameters
    public static final int SLOT_SIZE_6_ROW = 18;
    public static final float ITEM_SCALE_6_ROW = 1.15f;

    // 3-row Normal Chest parameters
    public static final int SLOT_SIZE_3_ROW = 20;
    public static final float ITEM_SCALE_3_ROW = 1.30f;

    // 9 Column Centers in 240-space
    private static final int[] COL_CENTERS = {46, 64, 83, 101, 120, 139, 157, 176, 194};

    // 6 Chest Row Centers (Double Chest)
    private static final int[] CHEST_6_ROW_CENTERS = {42, 56, 70, 84, 98, 111};

    // 3 Chest Row Centers (Single Chest)
    private static final int[] CHEST_3_ROW_CENTERS = {58, 78, 98};

    // 4 Player Row Centers (3 inventory + 1 hotbar)
    private static final int[] PLAYER_ROW_CENTERS = {137, 156, 175, 195};

    private ContainerLayoutAdapter() {}

    public static int calculateWorkbenchSize(int screenWidth, int screenHeight) {
        int maxAvailable = Math.min(screenWidth, screenHeight) - 20;
        return Math.max(WORKBENCH_SIZE, Math.min(240, maxAvailable));
    }

    public static void adaptSlots(ChestMenu menu, int size) {
        if (menu == null) return;
        int rowCount = menu.getRowCount();

        if (rowCount == 6) {
            // Large Double Chest: 54 chest slots + 36 player slots = 90 total
            for (int i = 0; i < menu.slots.size(); i++) {
                Slot slot = menu.slots.get(i);
                if (slot == null) continue;

                if (i < 54) {
                    int row = i / 9;
                    int col = i % 9;
                    int x = COL_CENTERS[col] - (SLOT_SIZE_6_ROW / 2);
                    int y = CHEST_6_ROW_CENTERS[row] - (SLOT_SIZE_6_ROW / 2);
                    SlotPositionHelper.setSlotPosition(slot, x, y);
                } else if (i >= 54 && i < 81) {
                    int invIndex = i - 54;
                    int row = invIndex / 9;
                    int col = invIndex % 9;
                    int x = COL_CENTERS[col] - (SLOT_SIZE_6_ROW / 2);
                    int y = PLAYER_ROW_CENTERS[row] - (SLOT_SIZE_6_ROW / 2);
                    SlotPositionHelper.setSlotPosition(slot, x, y);
                } else if (i >= 81 && i < 90) {
                    int col = i - 81;
                    int x = COL_CENTERS[col] - (SLOT_SIZE_6_ROW / 2);
                    int y = PLAYER_ROW_CENTERS[3] - (SLOT_SIZE_6_ROW / 2);
                    SlotPositionHelper.setSlotPosition(slot, x, y);
                }
            }
        } else if (rowCount == 3) {
            // Single Normal Chest: 27 chest slots + 36 player slots = 63 total
            for (int i = 0; i < menu.slots.size(); i++) {
                Slot slot = menu.slots.get(i);
                if (slot == null) continue;

                if (i < 27) {
                    int row = i / 9;
                    int col = i % 9;
                    int x = COL_CENTERS[col] - (SLOT_SIZE_3_ROW / 2);
                    int y = CHEST_3_ROW_CENTERS[row] - (SLOT_SIZE_3_ROW / 2);
                    SlotPositionHelper.setSlotPosition(slot, x, y);
                } else if (i >= 27 && i < 54) {
                    int invIndex = i - 27;
                    int row = invIndex / 9;
                    int col = invIndex % 9;
                    int x = COL_CENTERS[col] - (SLOT_SIZE_3_ROW / 2);
                    int y = PLAYER_ROW_CENTERS[row] - (SLOT_SIZE_3_ROW / 2);
                    SlotPositionHelper.setSlotPosition(slot, x, y);
                } else if (i >= 54 && i < 63) {
                    int col = i - 54;
                    int x = COL_CENTERS[col] - (SLOT_SIZE_3_ROW / 2);
                    int y = PLAYER_ROW_CENTERS[3] - (SLOT_SIZE_3_ROW / 2);
                    SlotPositionHelper.setSlotPosition(slot, x, y);
                }
            }
        }
    }

    public static int getSlotWidth(int index) {
        return SLOT_SIZE_6_ROW;
    }

    public static int getSlotHeight(int index) {
        return SLOT_SIZE_6_ROW;
    }

    public static float getItemScale(int index) {
        return ITEM_SCALE_6_ROW;
    }

    public static int getSlotWidth(int rowCount, int index) {
        return rowCount == 3 ? SLOT_SIZE_3_ROW : SLOT_SIZE_6_ROW;
    }

    public static int getSlotHeight(int rowCount, int index) {
        return rowCount == 3 ? SLOT_SIZE_3_ROW : SLOT_SIZE_6_ROW;
    }

    public static float getItemScale(int rowCount, int index) {
        return rowCount == 3 ? ITEM_SCALE_3_ROW : ITEM_SCALE_6_ROW;
    }
}
