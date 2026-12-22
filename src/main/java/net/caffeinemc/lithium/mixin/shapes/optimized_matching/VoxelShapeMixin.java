package net.caffeinemc.lithium.mixin.shapes.optimized_matching;

import net.caffeinemc.lithium.common.shapes.LithiumVoxelShapeAccessor;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Exposes a zero-allocation single full cuboid check on {@link VoxelShape} for
 * {@link net.caffeinemc.lithium.common.shapes.VoxelShapeCubeMatcher}.
 * Ported from CaffeineMC Lithium (LGPLv3).
 */
@Mixin(value = VoxelShape.class, remap = false)
public abstract class VoxelShapeMixin implements LithiumVoxelShapeAccessor {

    @Shadow(aliases = {"f_83211_"})
    @Final
    protected DiscreteVoxelShape shape;

    @Override
    public boolean lithium$isSingleFullCuboid() {
        DiscreteVoxelShape s = this.shape;
        if (s == null) {
            return false;
        }
        return s.getXSize() == 1 && s.getYSize() == 1 && s.getZSize() == 1 && s.isFull(0, 0, 0);
    }
}
