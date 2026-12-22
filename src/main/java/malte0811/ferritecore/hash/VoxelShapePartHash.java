package malte0811.ferritecore.hash;

import it.unimi.dsi.fastutil.Hash;
import malte0811.ferritecore.ducks.VSPBitSetAccess;
import malte0811.ferritecore.ducks.VSPSplitAccess;
import malte0811.ferritecore.ducks.VSPartAccess;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.SubShape;

import java.util.Objects;

/**
 * Structural equality and hashing strategy for {@link DiscreteVoxelShape} parts.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public class VoxelShapePartHash implements Hash.Strategy<DiscreteVoxelShape> {
    public static final VoxelShapePartHash INSTANCE = new VoxelShapePartHash();

    @Override
    public int hashCode(DiscreteVoxelShape o) {
        VSPartAccess generalAccess = (VSPartAccess) o;
        int result = generalAccess.ferritecore$getXSize();
        result = 31 * result + generalAccess.ferritecore$getYSize();
        result = 31 * result + generalAccess.ferritecore$getZSize();
        if (o instanceof SubShape sub) {
            VSPSplitAccess access = (VSPSplitAccess) (Object) sub;
            result = 31 * result + access.ferritecore$getStartX();
            result = 31 * result + access.ferritecore$getStartY();
            result = 31 * result + access.ferritecore$getStartZ();
            result = 31 * result + access.ferritecore$getEndX();
            result = 31 * result + access.ferritecore$getEndY();
            result = 31 * result + access.ferritecore$getEndZ();
            result = 31 * result + hashCode(access.ferritecore$getParent());
            return result;
        } else if (o instanceof BitSetDiscreteVoxelShape bs) {
            VSPBitSetAccess access = (VSPBitSetAccess) (Object) bs;
            result = 31 * result + access.ferritecore$getXMin();
            result = 31 * result + access.ferritecore$getYMin();
            result = 31 * result + access.ferritecore$getZMin();
            result = 31 * result + access.ferritecore$getXMax();
            result = 31 * result + access.ferritecore$getYMax();
            result = 31 * result + access.ferritecore$getZMax();
            result = 31 * result + Objects.hashCode(access.ferritecore$getStorage());
            return result;
        } else {
            return 31 * result + Objects.hashCode(o);
        }
    }

    @Override
    public boolean equals(DiscreteVoxelShape a, DiscreteVoxelShape b) {
        if (a == b) {
            return true;
        } else if (a == null || b == null) {
            return false;
        } else if (a.getClass() != b.getClass()) {
            return false;
        }
        VSPartAccess genAccessA = (VSPartAccess) a;
        VSPartAccess genAccessB = (VSPartAccess) b;
        if (genAccessA.ferritecore$getXSize() != genAccessB.ferritecore$getXSize()
                || genAccessA.ferritecore$getYSize() != genAccessB.ferritecore$getYSize()
                || genAccessA.ferritecore$getZSize() != genAccessB.ferritecore$getZSize()) {
            return false;
        }
        if (a instanceof SubShape subA) {
            VSPSplitAccess accessA = (VSPSplitAccess) (Object) subA;
            VSPSplitAccess accessB = (VSPSplitAccess) b;
            return accessA.ferritecore$getEndX() == accessB.ferritecore$getEndX()
                    && accessA.ferritecore$getEndY() == accessB.ferritecore$getEndY()
                    && accessA.ferritecore$getEndZ() == accessB.ferritecore$getEndZ()
                    && accessA.ferritecore$getStartX() == accessB.ferritecore$getStartX()
                    && accessA.ferritecore$getStartY() == accessB.ferritecore$getStartY()
                    && accessA.ferritecore$getStartZ() == accessB.ferritecore$getStartZ()
                    && equals(accessA.ferritecore$getParent(), accessB.ferritecore$getParent());
        } else if (a instanceof BitSetDiscreteVoxelShape bsA) {
            VSPBitSetAccess accessA = (VSPBitSetAccess) (Object) bsA;
            VSPBitSetAccess accessB = (VSPBitSetAccess) b;
            return accessA.ferritecore$getXMax() == accessB.ferritecore$getXMax()
                    && accessA.ferritecore$getYMax() == accessB.ferritecore$getYMax()
                    && accessA.ferritecore$getZMax() == accessB.ferritecore$getZMax()
                    && accessA.ferritecore$getXMin() == accessB.ferritecore$getXMin()
                    && accessA.ferritecore$getYMin() == accessB.ferritecore$getYMin()
                    && accessA.ferritecore$getZMin() == accessB.ferritecore$getZMin()
                    && Objects.equals(accessA.ferritecore$getStorage(), accessB.ferritecore$getStorage());
        } else {
            return a.equals(b);
        }
    }
}
