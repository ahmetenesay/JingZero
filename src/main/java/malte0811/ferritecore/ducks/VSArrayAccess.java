package malte0811.ferritecore.ducks;

import it.unimi.dsi.fastutil.doubles.DoubleList;

/**
 * Direct duck accessor for {@link net.minecraft.world.phys.shapes.ArrayVoxelShape}.
 */
public interface VSArrayAccess {
    void ferritecore$setXs(DoubleList newPoints);

    void ferritecore$setYs(DoubleList newPoints);

    void ferritecore$setZs(DoubleList newPoints);

    DoubleList ferritecore$getXs();

    DoubleList ferritecore$getYs();

    DoubleList ferritecore$getZs();
}
