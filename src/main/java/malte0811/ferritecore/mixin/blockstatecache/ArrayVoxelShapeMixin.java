package malte0811.ferritecore.mixin.blockstatecache;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import malte0811.ferritecore.ducks.VSArrayAccess;
import net.minecraft.world.phys.shapes.ArrayVoxelShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Duck accessor mixin on {@link ArrayVoxelShape}. Ported from FerriteCore (MIT License).
 */
@Mixin(value = ArrayVoxelShape.class, remap = false)
public class ArrayVoxelShapeMixin implements VSArrayAccess {
    @Shadow(aliases = {"f_82563_"})
    @Final
    @Mutable
    private DoubleList xs;
    @Shadow(aliases = {"f_82564_"})
    @Final
    @Mutable
    private DoubleList ys;
    @Shadow(aliases = {"f_82565_"})
    @Final
    @Mutable
    private DoubleList zs;

    @Override
    public void ferritecore$setXs(DoubleList newPoints) {
        this.xs = newPoints;
    }

    @Override
    public void ferritecore$setYs(DoubleList newPoints) {
        this.ys = newPoints;
    }

    @Override
    public void ferritecore$setZs(DoubleList newPoints) {
        this.zs = newPoints;
    }

    @Override
    public DoubleList ferritecore$getXs() {
        return this.xs;
    }

    @Override
    public DoubleList ferritecore$getYs() {
        return this.ys;
    }

    @Override
    public DoubleList ferritecore$getZs() {
        return this.zs;
    }
}
