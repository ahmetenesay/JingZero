package malte0811.ferritecore.hash;

import it.unimi.dsi.fastutil.Hash;
import malte0811.ferritecore.ducks.VSArrayAccess;
import malte0811.ferritecore.ducks.VoxelShapeAccess;
import net.minecraft.world.phys.shapes.ArrayVoxelShape;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Objects;

/**
 * Structural equality and hashing strategy for {@link ArrayVoxelShape}.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public class VoxelShapeArrayHash implements Hash.Strategy<ArrayVoxelShape> {
    public static final VoxelShapeArrayHash INSTANCE = new VoxelShapeArrayHash();

    private static DiscreteVoxelShape getPart(VoxelShape a) {
        return ((VoxelShapeAccess) a).ferritecore$getShape();
    }

    @Override
    public int hashCode(ArrayVoxelShape o) {
        VSArrayAccess access = (VSArrayAccess) o;
        return 31 * Objects.hash(access.ferritecore$getXs(), access.ferritecore$getYs(), access.ferritecore$getZs())
                + VoxelShapePartHash.INSTANCE.hashCode(getPart(o));
    }

    @Override
    public boolean equals(ArrayVoxelShape a, ArrayVoxelShape b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        VSArrayAccess accessA = (VSArrayAccess) a;
        VSArrayAccess accessB = (VSArrayAccess) b;
        return Objects.equals(accessA.ferritecore$getXs(), accessB.ferritecore$getXs())
                && Objects.equals(accessA.ferritecore$getYs(), accessB.ferritecore$getYs())
                && Objects.equals(accessA.ferritecore$getZs(), accessB.ferritecore$getZs())
                && VoxelShapePartHash.INSTANCE.equals(getPart(a), getPart(b));
    }
}
