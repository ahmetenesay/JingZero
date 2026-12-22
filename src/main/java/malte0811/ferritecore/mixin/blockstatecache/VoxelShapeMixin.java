package malte0811.ferritecore.mixin.blockstatecache;

import malte0811.ferritecore.ducks.VoxelShapeAccess;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Duck accessor mixin on {@link VoxelShape}. Ported from FerriteCore (MIT License).
 */
@Mixin(value = VoxelShape.class, remap = false)
public class VoxelShapeMixin implements VoxelShapeAccess {
    @Shadow(aliases = {"f_83211_"})
    @Final
    @Mutable
    protected DiscreteVoxelShape shape;

    @Shadow(aliases = {"f_83212_"})
    @Nullable
    private VoxelShape[] faces;

    @Override
    public DiscreteVoxelShape ferritecore$getShape() {
        return this.shape;
    }

    @Override
    @Nullable
    public VoxelShape[] ferritecore$getFaces() {
        return this.faces;
    }

    @Override
    public void ferritecore$setShape(DiscreteVoxelShape newPart) {
        this.shape = newPart;
    }

    @Override
    public void ferritecore$setFaces(@Nullable VoxelShape[] newCache) {
        this.faces = newCache;
    }
}
