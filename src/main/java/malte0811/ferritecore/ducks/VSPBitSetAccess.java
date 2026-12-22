package malte0811.ferritecore.ducks;

import java.util.BitSet;

/**
 * Direct duck accessor for {@link net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape}.
 */
public interface VSPBitSetAccess {
    BitSet ferritecore$getStorage();

    int ferritecore$getXMin();

    int ferritecore$getYMin();

    int ferritecore$getZMin();

    int ferritecore$getXMax();

    int ferritecore$getYMax();

    int ferritecore$getZMax();
}
