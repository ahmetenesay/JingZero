package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.anvil.AnvilDurabilityManager;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mixin patch for {@link AnvilMenu} repair usage.
 * <p>
 * Connects anvil repair usage directly to the 256-use progressive durability system,
 * replacing vanilla's RNG-based 12% break chance.
 */
@Mixin(value = AnvilMenu.class, remap = false)
public abstract class AnvilMenuMixin {

    @Inject(method = "lambda$onTake$2", at = @At("HEAD"), cancellable = true)
    private static void onAnvilMenuTake(Player player, float breakChance, Level level, BlockPos pos, CallbackInfo ci) {
        if (!player.getAbilities().instabuild) {
            BlockState state = level.getBlockState(pos);
            if (state.is(BlockTags.ANVIL)) {
                AnvilDurabilityManager.applyAnvilUse(level, pos, state);
                ci.cancel();
                return;
            }
        }
        level.levelEvent(1030, pos, 0);
        ci.cancel();
    }
}
