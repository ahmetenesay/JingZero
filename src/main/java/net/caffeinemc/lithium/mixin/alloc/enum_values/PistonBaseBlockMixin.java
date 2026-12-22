package net.caffeinemc.lithium.mixin.alloc.enum_values;

import net.caffeinemc.lithium.common.util.DirectionConstants;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Eliminates {@code Direction.values()} array cloning in {@link PistonBaseBlock#getNeighborSignal}.
 * Ported from CaffeineMC Lithium (LGPLv3).
 */
@Mixin(value = PistonBaseBlock.class, remap = false)
public class PistonBaseBlockMixin {

    @Redirect(
            method = {"getNeighborSignal", "m_60177_"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/core/Direction;values()[Lnet/minecraft/core/Direction;"),
            require = 0
    )
    private Direction[] lithium$directionValues() {
        return DirectionConstants.ALL;
    }
}
