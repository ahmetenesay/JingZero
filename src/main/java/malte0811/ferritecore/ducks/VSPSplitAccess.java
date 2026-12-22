package malte0811.ferritecore.ducks;

import net.minecraft.world.phys.shapes.DiscreteVoxelShape;

/**
 * Direct duck accessor for {@link net.minecraft.world.phys.shapes.SubShape}.
 */
public interface VSPSplitAccess {
    DiscreteVoxelShape ferritecore$getParent();

    int ferritecore$getStartX();

    int ferritecore$getStartY();

    int ferritecore$getStartZ();

    int ferritecore$getEndX();

    int ferritecore$getEndY();

    int ferritecore$getEndZ();
}
