package net.chiretallyn.jing_zero.ui;

import net.minecraft.world.inventory.Slot;
import sun.misc.Unsafe;

import java.lang.reflect.Field;

/**
 * Bare-metal Unsafe position mutator for final Slot coordinate fields.
 * Works across both deobfuscated development environments ("x", "y")
 * and production obfuscated Forge runtime ("f_40220_", "f_40221_").
 */
public final class SlotPositionHelper {

    private static final Unsafe UNSAFE;
    private static final long X_OFFSET;
    private static final long Y_OFFSET;

    static {
        Unsafe u = null;
        long xOff = -1;
        long yOff = -1;
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            u = (Unsafe) f.get(null);

            Field xF = null;
            Field yF = null;
            try {
                xF = Slot.class.getDeclaredField("x");
                yF = Slot.class.getDeclaredField("y");
            } catch (Throwable t) {
                xF = Slot.class.getDeclaredField("f_40220_");
                yF = Slot.class.getDeclaredField("f_40221_");
            }
            xOff = u.objectFieldOffset(xF);
            yOff = u.objectFieldOffset(yF);
        } catch (Throwable t) {
            t.printStackTrace();
        }
        UNSAFE = u;
        X_OFFSET = xOff;
        Y_OFFSET = yOff;
    }

    private SlotPositionHelper() {}

    public static void setPosition(Slot slot, int x, int y) {
        if (UNSAFE != null && X_OFFSET != -1 && Y_OFFSET != -1) {
            UNSAFE.putInt(slot, X_OFFSET, x);
            UNSAFE.putInt(slot, Y_OFFSET, y);
        }
    }

    public static void setSlotPosition(Slot slot, int x, int y) {
        setPosition(slot, x, y);
    }
}
