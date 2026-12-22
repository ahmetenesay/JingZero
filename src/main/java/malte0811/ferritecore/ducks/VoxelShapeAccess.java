package malte0811.ferritecore.ducks;

import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Direct duck accessor for {@link VoxelShape}. Ported from FerriteCore (MIT).
 */
public interface VoxelShapeAccess {
    DiscreteVoxelShape ferritecore$getShape();

    @Nullable
    VoxelShape[] ferritecore$getFaces();

    void ferritecore$setShape(DiscreteVoxelShape newPart);

    void ferritecore$setFaces(@Nullable VoxelShape[] newCache);
}
