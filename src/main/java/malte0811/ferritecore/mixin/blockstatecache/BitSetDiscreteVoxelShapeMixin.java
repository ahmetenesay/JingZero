package malte0811.ferritecore.mixin.blockstatecache;

import malte0811.ferritecore.ducks.VSPBitSetAccess;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.BitSet;

/**
 * Duck accessor mixin on {@link BitSetDiscreteVoxelShape}. Ported from FerriteCore (MIT License).
 */
@Mixin(value = BitSetDiscreteVoxelShape.class, remap = false)
public class BitSetDiscreteVoxelShapeMixin implements VSPBitSetAccess {
    @Shadow(aliases = {"f_82580_"})
    @Final
    private BitSet storage;
    @Shadow(aliases = {"f_82581_"})
    private int xMin;
    @Shadow(aliases = {"f_82582_"})
    private int yMin;
    @Shadow(aliases = {"f_82583_"})
    private int zMin;
    @Shadow(aliases = {"f_82584_"})
    private int xMax;
    @Shadow(aliases = {"f_82585_"})
    private int yMax;
    @Shadow(aliases = {"f_82586_"})
    private int zMax;

    @Override
    public BitSet ferritecore$getStorage() {
        return this.storage;
    }

    @Override
    public int ferritecore$getXMin() {
        return this.xMin;
    }

    @Override
    public int ferritecore$getYMin() {
        return this.yMin;
    }

    @Override
    public int ferritecore$getZMin() {
        return this.zMin;
    }

    @Override
    public int ferritecore$getXMax() {
        return this.xMax;
    }

    @Override
    public int ferritecore$getYMax() {
        return this.yMax;
    }

    @Override
    public int ferritecore$getZMax() {
        return this.zMax;
    }
}
