package malte0811.ferritecore.mixin.blockstatecache;

import malte0811.ferritecore.ducks.VSSplitAccess;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.SliceShape;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Duck accessor mixin on {@link SliceShape}. Ported from FerriteCore (MIT License).
 */
@Mixin(value = SliceShape.class, remap = false)
public class SliceShapeMixin implements VSSplitAccess {
    @Shadow(aliases = {"f_83168_"})
    @Final
    private VoxelShape delegate;
    @Shadow(aliases = {"f_83169_"})
    @Final
    private Direction.Axis axis;

    @Override
    public VoxelShape ferritecore$getDelegate() {
        return this.delegate;
    }

    @Override
    public Direction.Axis ferritecore$getAxis() {
        return this.axis;
    }
}
