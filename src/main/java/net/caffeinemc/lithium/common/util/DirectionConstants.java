package net.caffeinemc.lithium.common.util;

import net.minecraft.core.Direction;

/**
 * Pre-initialized immutable-intent {@link Direction} arrays to eliminate
 * repeated {@code Direction.values()} defensive array cloning in hot paths.
 * <p>
 * Ported from CaffeineMC Lithium (LGPLv3). See {@code LICENSE_LITHIUM.txt} &amp; {@code NOTICE_LITHIUM.txt}.
 */
public final class DirectionConstants {
    public static final Direction[] ALL = Direction.values();
    public static final Direction[] VERTICAL = {Direction.DOWN, Direction.UP};
    public static final Direction[] HORIZONTAL = {Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH};
    public static final byte[] HORIZONTAL_OPPOSITE_INDICES = {1, 0, 3, 2};
    private DirectionConstants() {
    }
}
