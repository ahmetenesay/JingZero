package net.caffeinemc.lithium.common.shapes;

/**
 * Accessor interface implemented on {@code net.minecraft.world.phys.shapes.VoxelShape}
 * by {@code LithiumVoxelShapeMixin} to allow zero-allocation single-cuboid detection.
 * <p>
 * Ported from CaffeineMC Lithium (LGPLv3). See {@code LICENSE_LITHIUM.txt} &amp; {@code NOTICE_LITHIUM.txt}.
 */
public interface LithiumVoxelShapeAccessor {
    boolean lithium$isSingleFullCuboid();
}
