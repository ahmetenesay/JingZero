package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EnchantmentTableBlock;
import net.minecraft.world.level.block.entity.EnchantmentTableBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EnchantmentTableBlockEntity.class, remap = false)
public class EnchantmentTableBlockEntityMixin {

    @Inject(method = {"bookAnimationTick", "m_155503_"}, at = @At("TAIL"))
    private static void onBookAnimationTick(Level level, BlockPos pos, BlockState state, EnchantmentTableBlockEntity blockEntity, CallbackInfo ci) {
        if (!level.isClientSide) return;

        // Ticks every 50ms (every client tick).
        // Provides a continuous, steady stream of runes flowing from nearby bookshelves towards the table.
        // Spawns 1 to 2 runes per tick to achieve a millisecond-level steady stream without pauses or lag.
        // Spawns 2.52 particles on average per tick (26% increase from 2.0 to 2.52)
        int count = 2 + (level.random.nextFloat() < 0.52f ? 1 : 0);
        for (int i = 0; i < count; i++) {
            BlockPos offset = EnchantmentTableBlock.BOOKSHELF_OFFSETS.get(level.random.nextInt(EnchantmentTableBlock.BOOKSHELF_OFFSETS.size()));
            if (EnchantmentTableBlock.isValidBookShelf(level, pos, offset)) {
                level.addParticle(
                    ParticleTypes.ENCHANT,
                    (double) pos.getX() + 0.5D,
                    (double) pos.getY() + 2.0D,
                    (double) pos.getZ() + 0.5D,
                    (double) ((float) offset.getX() + level.random.nextFloat()) - 0.5D,
                    (double) ((float) offset.getY() - level.random.nextFloat() - 1.0F),
                    (double) ((float) offset.getZ() + level.random.nextFloat()) - 0.5D
                );
            }
        }
    }
}
