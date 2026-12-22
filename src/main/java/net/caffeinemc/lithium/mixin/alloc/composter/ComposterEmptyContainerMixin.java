package net.caffeinemc.lithium.mixin.alloc.composter;

import net.caffeinemc.lithium.common.util.ArrayConstants;
import net.minecraft.core.Direction;
import net.minecraft.world.WorldlyContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * Eliminates array allocations in {@code ComposterBlock$EmptyContainer.getSlotsForFace}.
 * Ported from CaffeineMC Lithium ({@code alloc/composter}, LGPLv3).
 */
@Mixin(targets = "net.minecraft.world.level.block.ComposterBlock$EmptyContainer", remap = false)
public abstract class ComposterEmptyContainerMixin implements WorldlyContainer {
    /**
     * @author 2No2Name / Lithium
     * @reason Reuse immutable empty slot array
     */
    @Overwrite(aliases = {"m_7071_"})
    public int[] getSlotsForFace(Direction side) {
        return ArrayConstants.EMPTY;
    }
}
