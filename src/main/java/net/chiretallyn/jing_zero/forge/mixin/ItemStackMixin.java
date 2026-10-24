package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * JingZero Bare-Metal ItemStack Stack Expansion.
 * Guarantees that active ItemStacks reflect the expanded 85 stack limit for all 64-stackable items.
 */
@Mixin(value = ItemStack.class, remap = false)
public abstract class ItemStackMixin {

    @Inject(method = {"getMaxStackSize()I", "m_41741_"}, at = @At("RETURN"), cancellable = true)
    private void onGetMaxStackSize(CallbackInfoReturnable<Integer> cir) {
        if (cir.getReturnValueI() == 64) {
            cir.setReturnValue(85);
        }
    }
}
