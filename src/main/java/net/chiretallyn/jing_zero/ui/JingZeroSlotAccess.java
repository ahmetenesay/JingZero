package net.chiretallyn.jing_zero.ui;

/**
 * Mixin duck-interface implemented by {@code SlotMixin} to mutate Minecraft's
 * {@code public final int x, y} fields natively on Java 25 without reflection or {@code VarHandle.set}.
 */
public interface JingZeroSlotAccess {
    void jingZero$setPosition(int x, int y);
}
