package malte0811.ferritecore.hash;

import it.unimi.dsi.fastutil.Hash;
import malte0811.ferritecore.ducks.VSSplitAccess;
import malte0811.ferritecore.ducks.VoxelShapeAccess;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.SliceShape;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Objects;

/**
 * Structural equality and hashing strategy for {@link SliceShape}.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public class VoxelShapeSplitHash implements Hash.Strategy<SliceShape> {
    public static final VoxelShapeSplitHash INSTANCE = new VoxelShapeSplitHash();

    private static DiscreteVoxelShape getPart(VoxelShape a) {
        return ((VoxelShapeAccess) a).ferritecore$getShape();
    }

    @Override
    public int hashCode(SliceShape o) {
        VSSplitAccess access = (VSSplitAccess) o;
        int result = Objects.hashCode(access.ferritecore$getAxis());
        result = 31 * result + VoxelShapePartHash.INSTANCE.hashCode(getPart(o));
        result = 31 * result + VoxelShapeHash.INSTANCE.hashCode(access.ferritecore$getDelegate());
        return result;
    }

    @Override
    public boolean equals(SliceShape a, SliceShape b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        VSSplitAccess accessA = (VSSplitAccess) a;
        VSSplitAccess accessB = (VSSplitAccess) b;
        return Objects.equals(accessA.ferritecore$getAxis(), accessB.ferritecore$getAxis())
                && VoxelShapeHash.INSTANCE.equals(accessA.ferritecore$getDelegate(), accessB.ferritecore$getDelegate())
                && VoxelShapePartHash.INSTANCE.equals(getPart(a), getPart(b));
    }
}
