package net.caffeinemc.lithium.mixin.alloc.composter;

import net.caffeinemc.lithium.common.util.ArrayConstants;
import net.minecraft.core.Direction;
import net.minecraft.world.WorldlyContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * Eliminates array allocations in {@code ComposterBlock$OutputContainer.getSlotsForFace}.
 * Ported from CaffeineMC Lithium ({@code alloc/composter}, LGPLv3).
 */
@Mixin(targets = "net.minecraft.world.level.block.ComposterBlock$OutputContainer", remap = false)
public abstract class ComposterOutputContainerMixin implements WorldlyContainer {
    /**
     * @author 2No2Name / Lithium
     * @reason Reuse immutable zero/empty slot arrays
     */
    @Overwrite(aliases = {"m_7071_"})
    public int[] getSlotsForFace(Direction side) {
        return side == Direction.DOWN ? ArrayConstants.ZERO : ArrayConstants.EMPTY;
    }
}
