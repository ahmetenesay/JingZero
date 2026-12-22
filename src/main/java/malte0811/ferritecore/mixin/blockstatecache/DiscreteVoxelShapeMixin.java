package malte0811.ferritecore.mixin.blockstatecache;

import malte0811.ferritecore.ducks.VSPartAccess;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Duck accessor mixin on {@link DiscreteVoxelShape}. Ported from FerriteCore (MIT License).
 */
@Mixin(value = DiscreteVoxelShape.class, remap = false)
public class DiscreteVoxelShapeMixin implements VSPartAccess {
    @Shadow(aliases = {"f_82781_"})
    @Final
    protected int xSize;
    @Shadow(aliases = {"f_82782_"})
    @Final
    protected int ySize;
    @Shadow(aliases = {"f_82783_"})
    @Final
    protected int zSize;

    @Override
    public int ferritecore$getXSize() {
        return this.xSize;
    }

    @Override
    public int ferritecore$getYSize() {
        return this.ySize;
    }

    @Override
    public int ferritecore$getZSize() {
        return this.zSize;
    }
}
