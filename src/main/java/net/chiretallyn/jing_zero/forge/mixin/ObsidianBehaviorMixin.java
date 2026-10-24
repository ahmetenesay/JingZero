package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mixin patch for obsidian block hardness and breaking mechanics.
 * <p>
 * Adjusts obsidian breaking hardness from vanilla 50.0F down to 0.3F (identical to glass fragility),
 * reflecting realistic volcanic glass properties. Crying obsidian is unaffected.
 */
@Mixin(value = BlockBehaviour.BlockStateBase.class, remap = false)
public abstract class ObsidianBehaviorMixin {

    @Inject(method = {"getDestroySpeed", "m_60800_"}, at = @At("HEAD"), cancellable = true)
    private void onGetDestroySpeed(BlockGetter level, BlockPos pos, CallbackInfoReturnable<Float> cir) {
        BlockBehaviour.BlockStateBase self = (BlockBehaviour.BlockStateBase) (Object) this;
        if (self.is(Blocks.OBSIDIAN) && !self.is(Blocks.CRYING_OBSIDIAN)) {
            // Glass baseline fragility (0.3F hardness)
            cir.setReturnValue(0.3F);
        }
    }
}
