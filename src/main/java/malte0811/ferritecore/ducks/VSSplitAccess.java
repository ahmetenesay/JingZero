package malte0811.ferritecore.ducks;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Direct duck accessor for {@link net.minecraft.world.phys.shapes.SliceShape}.
 */
public interface VSSplitAccess {
    VoxelShape ferritecore$getDelegate();

    Direction.Axis ferritecore$getAxis();
}
