package net.caffeinemc.lithium.mixin.alloc.enum_values;

import net.caffeinemc.lithium.common.util.DirectionConstants;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.RedStoneWireBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Eliminates {@code Direction.values()} array cloning across {@link RedStoneWireBlock} hot paths.
 * Ported from CaffeineMC Lithium ({@code alloc/enum_values/redstone_wire}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = RedStoneWireBlock.class, remap = false)
public class RedStoneWireBlockMixin {

    @Redirect(
            method = {"updatePowerStrength", "m_55530_"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/core/Direction;values()[Lnet/minecraft/core/Direction;"),
            require = 0
    )
    private Direction[] lithium$directionValuesUpdatePowerStrength() {
        return DirectionConstants.ALL;
    }

    @Redirect(
            method = {"updateNeighborsOfNeighboringWires", "m_55637_"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/core/Direction;values()[Lnet/minecraft/core/Direction;"),
            require = 0
    )
    private Direction[] lithium$directionValuesUpdateNeighbors() {
        return DirectionConstants.ALL;
    }

    @Redirect(
            method = {"onRemove", "m_6810_"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/core/Direction;values()[Lnet/minecraft/core/Direction;"),
            require = 0
    )
    private Direction[] lithium$directionValuesOnRemove() {
        return DirectionConstants.ALL;
    }

    @Redirect(
            method = {"checkCornerChangeAt", "m_55573_"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/core/Direction;values()[Lnet/minecraft/core/Direction;"),
            require = 0
    )
    private Direction[] lithium$directionValuesCheckCorner() {
        return DirectionConstants.ALL;
    }
}
