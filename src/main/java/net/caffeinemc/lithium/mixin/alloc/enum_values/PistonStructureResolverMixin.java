package net.caffeinemc.lithium.mixin.alloc.enum_values;

import net.caffeinemc.lithium.common.util.DirectionConstants;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Eliminates {@code Direction.values()} array cloning in {@link PistonStructureResolver#addBranchingBlocks}.
 * Ported from CaffeineMC Lithium (LGPLv3).
 */
@Mixin(value = PistonStructureResolver.class, remap = false)
public class PistonStructureResolverMixin {

    @Redirect(
            method = {"addBranchingBlocks", "m_60431_"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/core/Direction;values()[Lnet/minecraft/core/Direction;"),
            require = 0
    )
    private Direction[] lithium$directionValues() {
        return DirectionConstants.ALL;
    }
}
