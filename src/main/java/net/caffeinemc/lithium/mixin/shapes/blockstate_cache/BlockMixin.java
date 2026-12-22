package net.caffeinemc.lithium.mixin.shapes.blockstate_cache;

import net.caffeinemc.lithium.common.util.collections.Object2BooleanCacheTable;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;

/**
 * Replaces Guava's synchronized {@code LoadingCache} in {@link Block#isShapeFullBlock(VoxelShape)}
 * with Lithium's lock-free {@link Object2BooleanCacheTable}.
 * Ported from CaffeineMC Lithium ({@code shapes/blockstate_cache}, LGPLv3).
 */
@Mixin(value = Block.class, remap = false)
public class BlockMixin {
    @Unique
    private static final Object2BooleanCacheTable<VoxelShape> LITHIUM_FULL_CUBE_CACHE = new Object2BooleanCacheTable<>(
            512,
            shape -> !Shapes.joinIsNotEmpty(Shapes.block(), shape, BooleanOp.NOT_SAME)
    );

    /**
     * @author gegy1000 / Lithium
     * @reason Use a lock-free bounded cache table instead of Guava LoadingCache
     */
    @Overwrite(aliases = {"m_49916_"})
    public static boolean isShapeFullBlock(VoxelShape shape) {
        return LITHIUM_FULL_CUBE_CACHE.get(shape);
    }
}
