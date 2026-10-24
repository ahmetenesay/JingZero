package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.world.item.Tier;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.TierSortingRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mixin patch for Forge's {@link TierSortingRegistry}.
 * <p>
 * Configures obsidian harvest requirements so that a minimum of an Iron Pickaxe
 * (Tier level >= 2) is required to harvest obsidian drops. Crying obsidian remains unaffected.
 */
@Mixin(value = TierSortingRegistry.class, remap = false)
public abstract class TierSortingRegistryMixin {

    @Inject(method = "isCorrectTierForDrops", at = @At("HEAD"), cancellable = true, remap = false)
    private static void onIsCorrectTierForDrops(Tier tier, BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (state.is(Blocks.OBSIDIAN) && !state.is(Blocks.CRYING_OBSIDIAN)) {
            cir.setReturnValue(tier.getLevel() >= Tiers.IRON.getLevel());
        }
    }
}
