package net.caffeinemc.lithium.mixin.shapes.optimized_matching;

import net.caffeinemc.lithium.common.shapes.VoxelShapeCubeMatcher;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Fast epsilon-exact cuboid matching bypass for {@link Shapes#joinIsNotEmpty}, avoiding
 * {@code IndirectMerger} / {@code DoubleList} allocations on single-box collisions.
 * Ported from CaffeineMC Lithium ({@code shapes/optimized_matching}, LGPLv3).
 */
@Mixin(value = Shapes.class, remap = false)
public class ShapesMatchMixin {

    @Inject(
            method = {"joinIsNotEmpty(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Z", "m_83157_"},
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private static void lithium$cuboidMatchesAnywhere(
            VoxelShape shapeA, VoxelShape shapeB, BooleanOp predicate, CallbackInfoReturnable<Boolean> cir) {
        int result = VoxelShapeCubeMatcher.cuboidMatchesAnywhere(shapeA, shapeB, predicate);
        if (result != -1) {
            cir.setReturnValue(result != 0);
        }
    }
}
