package net.caffeinemc.lithium.common.util;

import net.minecraft.world.phys.AABB;

/**
 * Pre-initialized shared empty array constants to avoid unnecessary allocations.
 * <p>
 * Ported from CaffeineMC Lithium (LGPLv3). See {@code LICENSE_LITHIUM.txt} &amp; {@code NOTICE_LITHIUM.txt}.
 */
public final class ArrayConstants {
    public static final int[] EMPTY = new int[0];
    public static final AABB[] EMPTY_AABBS = new AABB[0];
    public static final int[] ZERO = new int[]{0};
    private ArrayConstants() {
    }
}
