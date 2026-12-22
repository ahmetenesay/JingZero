package net.caffeinemc.lithium.mixin.shapes.precompute_shape_arrays;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.CubePointRange;
import net.minecraft.world.phys.shapes.CubeVoxelShape;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Constructor;

/**
 * Precomputes and caches per-axis {@link CubePointRange} instances on {@link CubeVoxelShape}
 * construction so {@code getCoords} never allocates on collision or merge checks.
 * Ported from CaffeineMC Lithium ({@code shapes/precompute_shape_arrays}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = CubeVoxelShape.class, remap = false)
public class CubeVoxelShapeMixin {
    @Unique
    private static final Direction.Axis[] LITHIUM_AXES = Direction.Axis.values();

    @Unique
    private static final Constructor<CubePointRange> LITHIUM_CTOR = lithium$resolveCtor();

    @Unique
    private static final DoubleList[] LITHIUM_SMALL_RANGES = lithium$buildSmallRanges();

    @Unique
    private DoubleList[] lithium$coordsByAxis;

    @Unique
    private static Constructor<CubePointRange> lithium$resolveCtor() {
        try {
            Constructor<CubePointRange> ctor = CubePointRange.class.getDeclaredConstructor(int.class);
            ctor.setAccessible(true);
            return ctor;
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to resolve CubePointRange(int)", t);
        }
    }

    @Unique
    private static DoubleList[] lithium$buildSmallRanges() {
        DoubleList[] ranges = new DoubleList[17];
        for (int i = 0; i < ranges.length; i++) {
            ranges[i] = lithium$newRange(i);
        }
        return ranges;
    }

    @Unique
    private static DoubleList lithium$newRange(int size) {
        try {
            return LITHIUM_CTOR.newInstance(size);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to construct CubePointRange(" + size + ")", t);
        }
    }

    @Unique
    private static DoubleList lithium$getOrCreateRange(int size) {
        if (size >= 0 && size < LITHIUM_SMALL_RANGES.length) {
            return LITHIUM_SMALL_RANGES[size];
        }
        return lithium$newRange(size);
    }

    @Inject(method = "<init>(Lnet/minecraft/world/phys/shapes/DiscreteVoxelShape;)V", at = @At("RETURN"))
    private void lithium$onConstructed(DiscreteVoxelShape voxels, CallbackInfo ci) {
        DoubleList[] arr = new DoubleList[LITHIUM_AXES.length];
        for (Direction.Axis axis : LITHIUM_AXES) {
            arr[axis.ordinal()] = lithium$getOrCreateRange(voxels.getSize(axis));
        }
        this.lithium$coordsByAxis = arr;
    }

    /**
     * @author JellySquid / Lithium
     * @reason Return precomputed axis DoubleList instead of allocating CubePointRange per call
     */
    @Overwrite(aliases = {"m_7700_"})
    protected DoubleList getCoords(Direction.Axis axis) {
        return this.lithium$coordsByAxis[axis.ordinal()];
    }
}
