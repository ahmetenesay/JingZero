package malte0811.ferritecore.mixin.blockstatecache;

import malte0811.ferritecore.ducks.BlockStateCacheAccess;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Exposes {@code collisionShape} and {@code occlusionShapes} on {@code BlockStateBase$Cache}.
 * Ported from malte0811's FerriteCore (MIT License) for MC 1.20.1 / Forge.
 */
@Mixin(targets = "net.minecraft.world.level.block.state.BlockBehaviour$BlockStateBase$Cache", remap = false)
public class BlockStateCacheMixin implements BlockStateCacheAccess {

    @Shadow(aliases = {"f_60842_"})
    @Final
    @Mutable
    protected VoxelShape collisionShape;

    @Shadow(aliases = {"f_60849_"})
    @Final
    @Mutable
    @Nullable
    private VoxelShape[] occlusionShapes;

    @Override
    public VoxelShape ferritecore$getCollisionShape() {
        return this.collisionShape;
    }

    @Override
    public void ferritecore$setCollisionShape(VoxelShape newShape) {
        this.collisionShape = newShape;
    }

    @Override
    public VoxelShape[] ferritecore$getOcclusionShapes() {
        return this.occlusionShapes;
    }

    @Override
    public void ferritecore$setOcclusionShapes(@Nullable VoxelShape[] newShapes) {
        this.occlusionShapes = newShapes;
    }
}
