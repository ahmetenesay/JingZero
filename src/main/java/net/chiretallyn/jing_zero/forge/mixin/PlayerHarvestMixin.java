package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TieredItem;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mixin patch for {@link Player#hasCorrectToolForDrops(BlockState)}.
 * <p>
 * Ensures that delicate obsidian requires a minimum of an iron pickaxe (Tier level >= 2)
 * to harvest its drops. Breaking by hand, wooden, or stone tools yields no drops.
 */
@Mixin(value = Player.class, remap = false)
public abstract class PlayerHarvestMixin {

    @Inject(method = {"hasCorrectToolForDrops", "m_36299_"}, at = @At("HEAD"), cancellable = true)
    private void onHasCorrectToolForDrops(BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (state.is(Blocks.OBSIDIAN) && !state.is(Blocks.CRYING_OBSIDIAN)) {
            Player self = (Player) (Object) this;
            ItemStack held = self.getInventory().getSelected();
            if (held.is(ItemTags.PICKAXES) && held.getItem() instanceof TieredItem tieredItem) {
                cir.setReturnValue(tieredItem.getTier().getLevel() >= Tiers.IRON.getLevel());
            } else {
                cir.setReturnValue(false);
            }
        }
    }
}
