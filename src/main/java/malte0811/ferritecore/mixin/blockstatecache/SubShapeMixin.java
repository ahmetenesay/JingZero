package malte0811.ferritecore.mixin.blockstatecache;

import malte0811.ferritecore.ducks.VSPSplitAccess;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.SubShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Duck accessor mixin on {@link SubShape}. Ported from FerriteCore (MIT License).
 */
@Mixin(value = SubShape.class, remap = false)
public class SubShapeMixin implements VSPSplitAccess {
    @Shadow(aliases = {"f_83182_"})
    @Final
    private DiscreteVoxelShape parent;
    @Shadow(aliases = {"f_83183_"})
    @Final
    private int startX;
    @Shadow(aliases = {"f_83184_"})
    @Final
    private int startY;
    @Shadow(aliases = {"f_83185_"})
    @Final
    private int startZ;
    @Shadow(aliases = {"f_83186_"})
    @Final
    private int endX;
    @Shadow(aliases = {"f_83187_"})
    @Final
    private int endY;
    @Shadow(aliases = {"f_83188_"})
    @Final
    private int endZ;

    @Override
    public DiscreteVoxelShape ferritecore$getParent() {
        return this.parent;
    }

    @Override
    public int ferritecore$getStartX() {
        return this.startX;
    }

    @Override
    public int ferritecore$getStartY() {
        return this.startY;
    }

    @Override
    public int ferritecore$getStartZ() {
        return this.startZ;
    }

    @Override
    public int ferritecore$getEndX() {
        return this.endX;
    }

    @Override
    public int ferritecore$getEndY() {
        return this.endY;
    }

    @Override
    public int ferritecore$getEndZ() {
        return this.endZ;
    }
}
