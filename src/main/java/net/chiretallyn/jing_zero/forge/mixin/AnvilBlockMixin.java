package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.anvil.AnvilDurabilityManager;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mixin patch for {@link AnvilBlock} falling impact damage.
 * <p>
 * Routes anvil fall impact damage to the 256-use durability manager.
 */
@Mixin(value = AnvilBlock.class, remap = false)
public abstract class AnvilBlockMixin {

    @Inject(method = {"onLand", "m_142387_"}, at = @At("HEAD"), cancellable = true)
    private void onAnvilLand(Level level, BlockPos pos, BlockState state, BlockState state2, FallingBlockEntity fallingBlockEntity, CallbackInfo ci) {
        if (!level.isClientSide) {
            AnvilDurabilityManager.applyFallDamage(level, pos, state, fallingBlockEntity.fallDistance);
        }
        ci.cancel();
    }
}
