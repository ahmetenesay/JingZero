package net.chiretallyn.jing_zero.ui;

import net.minecraft.world.inventory.Slot;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;

/**
 * High-performance, modern VarHandle position mutator for final Slot coordinate fields.
 * Fully compliant with modern Java (JDK 9 through JDK 25+), avoiding deprecated sun.misc.Unsafe.
 * Works across both deobfuscated development environments ("x", "y")
 * and production obfuscated Forge runtime ("f_40220_", "f_40221_").
 */
public final class SlotPositionHelper {

    private static final VarHandle X_HANDLE;
    private static final VarHandle Y_HANDLE;

    static {
        VarHandle xh = null;
        VarHandle yh = null;
        try {
            Field xF = null;
            Field yF = null;
            try {
                xF = Slot.class.getDeclaredField("x");
                yF = Slot.class.getDeclaredField("y");
            } catch (Throwable t) {
                xF = Slot.class.getDeclaredField("f_40220_");
                yF = Slot.class.getDeclaredField("f_40221_");
            }

            xF.setAccessible(true);
            yF.setAccessible(true);

            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(Slot.class, MethodHandles.lookup());
            xh = lookup.unreflectVarHandle(xF);
            yh = lookup.unreflectVarHandle(yF);
        } catch (Throwable t) {
            t.printStackTrace();
        }
        X_HANDLE = xh;
        Y_HANDLE = yh;
    }

    private SlotPositionHelper() {}

    public static void setPosition(Slot slot, int x, int y) {
        if (slot != null && X_HANDLE != null && Y_HANDLE != null) {
            X_HANDLE.set(slot, x);
            Y_HANDLE.set(slot, y);
        }
    }

    public static void setSlotPosition(Slot slot, int x, int y) {
        setPosition(slot, x, y);
    }
}
