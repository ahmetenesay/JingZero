package net.chiretallyn.jing_zero.ui;

import net.minecraft.world.inventory.Slot;

/**
 * Native Java 25-safe Slot coordinate mutator backed by {@code SlotMixin} ({@code @Mutable @Shadow}).
 * Avoids {@code VarHandle.set()} on {@code public final int} fields, which throws
 * {@link UnsupportedOperationException} on modern JVMs.
 */
public final class SlotPositionHelper {

    private SlotPositionHelper() {}

    public static void setPosition(Slot slot, int x, int y) {
        if (slot instanceof JingZeroSlotAccess access) {
            access.jingZero$setPosition(x, y);
        }
    }

    public static void setSlotPosition(Slot slot, int x, int y) {
        setPosition(slot, x, y);
    }
}
