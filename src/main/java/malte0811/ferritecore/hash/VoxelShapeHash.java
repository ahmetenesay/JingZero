package malte0811.ferritecore.hash;

import it.unimi.dsi.fastutil.Hash;
import malte0811.ferritecore.ducks.VoxelShapeAccess;
import net.minecraft.world.phys.shapes.ArrayVoxelShape;
import net.minecraft.world.phys.shapes.CubeVoxelShape;
import net.minecraft.world.phys.shapes.SliceShape;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Structural equality and hashing strategy across {@link VoxelShape} implementations.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public class VoxelShapeHash implements Hash.Strategy<VoxelShape> {
    public static final VoxelShapeHash INSTANCE = new VoxelShapeHash();

    @Override
    public int hashCode(VoxelShape o) {
        if (o instanceof SliceShape slice) {
            return VoxelShapeSplitHash.INSTANCE.hashCode(slice);
        } else if (o instanceof ArrayVoxelShape array) {
            return VoxelShapeArrayHash.INSTANCE.hashCode(array);
        } else if (o instanceof CubeVoxelShape) {
            return VoxelShapePartHash.INSTANCE.hashCode(((VoxelShapeAccess) o).ferritecore$getShape());
        } else {
            return o.hashCode();
        }
    }

    @Override
    public boolean equals(VoxelShape a, VoxelShape b) {
        if (a == b) {
            return true;
        } else if (a == null || b == null) {
            return false;
        } else if (a.getClass() != b.getClass()) {
            return false;
        } else if (a instanceof SliceShape sliceA) {
            return VoxelShapeSplitHash.INSTANCE.equals(sliceA, (SliceShape) b);
        } else if (a instanceof ArrayVoxelShape arrayA) {
            return VoxelShapeArrayHash.INSTANCE.equals(arrayA, (ArrayVoxelShape) b);
        } else if (a instanceof CubeVoxelShape) {
            return VoxelShapePartHash.INSTANCE.equals(
                    ((VoxelShapeAccess) a).ferritecore$getShape(),
                    ((VoxelShapeAccess) b).ferritecore$getShape()
            );
        } else {
            return a.equals(b);
        }
    }
}
