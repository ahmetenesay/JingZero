package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * JingZero Bare-Metal Item Stack Expansion.
 * Increases default Minecraft maximum item stack limit from 64 to 85.
 * Non-stackable items (1) and specialized stack limits (16) remain intact.
 */
@Mixin(value = Item.class, remap = false)
public abstract class ItemMixin {

    @Shadow(aliases = {"f_41370_"})
    private int maxStackSize;

    @Inject(method = {"getMaxStackSize()I", "m_41459_"}, at = @At("HEAD"), cancellable = true)
    private void onGetMaxStackSize(CallbackInfoReturnable<Integer> cir) {
        if (this.maxStackSize == 64) {
            cir.setReturnValue(85);
        }
    }
}
