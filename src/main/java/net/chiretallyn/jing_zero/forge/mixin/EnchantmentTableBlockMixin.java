package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EnchantmentTableBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EnchantmentTableBlock.class, remap = false)
public class EnchantmentTableBlockMixin {

    @Inject(method = {"animateTick", "m_213898_"}, at = @At("HEAD"), cancellable = true)
    private void onAnimateTick(BlockState state, Level level, BlockPos pos, RandomSource random, CallbackInfo ci) {
        // Cancel vanilla random block sampling ticks.
        // Particle emission is handled steadily every 50ms in EnchantmentTableBlockEntityMixin,
        // completely eliminating random multi-second pauses and sudden burst spikes.
        ci.cancel();
    }
}
