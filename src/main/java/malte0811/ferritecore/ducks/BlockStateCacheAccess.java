package malte0811.ferritecore.ducks;

import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Duck interface implemented on {@code BlockBehaviour$BlockStateBase$Cache} and {@code BlockStateBase}.
 * Ported from malte0811's FerriteCore (MIT License).
 */
public interface BlockStateCacheAccess {
    VoxelShape ferritecore$getCollisionShape();

    void ferritecore$setCollisionShape(VoxelShape newShape);

    VoxelShape[] ferritecore$getOcclusionShapes();

    void ferritecore$setOcclusionShapes(@Nullable VoxelShape[] newShapes);
}
