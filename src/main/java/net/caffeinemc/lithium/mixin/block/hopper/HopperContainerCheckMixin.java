package net.caffeinemc.lithium.mixin.block.hopper;

import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * Replaces vanilla's {@code IntStream.allMatch(...)} allocations in {@link HopperBlockEntity}'s
 * {@code isFullContainer} and {@code isEmptyContainer} checks with zero-allocation indexed loops,
 * preserving full compatibility with Forge's {@code VanillaInventoryCodeHooks}.
 * Adapted from CaffeineMC Lithium ({@code block/hopper}, LGPLv3) for Forge MC 1.20.1.
 */
@Mixin(value = HopperBlockEntity.class, remap = false)
public class HopperContainerCheckMixin {

    /**
     * @author Lithium / JingZero
     * @reason Eliminate per-tick IntStream and IntPredicate lambda allocations
     */
    @Overwrite(aliases = {"m_59385_"})
    private static boolean isFullContainer(Container container, Direction direction) {
        if (container instanceof WorldlyContainer worldly) {
            int[] slots = worldly.getSlotsForFace(direction);
            for (int slot : slots) {
                ItemStack stack = container.getItem(slot);
                if (stack.isEmpty() || stack.getCount() < stack.getMaxStackSize()) {
                    return false;
                }
            }
            return true;
        }
        int size = container.getContainerSize();
        for (int i = 0; i < size; i++) {
            ItemStack stack = container.getItem(i);
            if (stack.isEmpty() || stack.getCount() < stack.getMaxStackSize()) {
                return false;
            }
        }
        return true;
    }

    /**
     * @author Lithium / JingZero
     * @reason Eliminate per-tick IntStream and use Container.isEmpty() fast path when unsided
     */
    @Overwrite(aliases = {"m_59397_"})
    private static boolean isEmptyContainer(Container container, Direction direction) {
        if (container instanceof WorldlyContainer worldly) {
            int[] slots = worldly.getSlotsForFace(direction);
            for (int slot : slots) {
                if (!container.getItem(slot).isEmpty()) {
                    return false;
                }
            }
            return true;
        }
        return container.isEmpty();
    }
}
