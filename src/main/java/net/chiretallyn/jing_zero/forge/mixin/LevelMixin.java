package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mixin patch for Minecraft's {@link Level} coordinate and world bounds validation.
 * <p>
 * Eliminates artificial 30,000,000 block boundary limits for spawnable and horizontal world queries.
 */
@Mixin(value = Level.class, remap = false)
public abstract class LevelMixin {

    @Inject(method = {"isInSpawnableBounds", "m_46741_"}, at = @At("HEAD"), cancellable = true)
    private static void onIsInSpawnableBounds(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        int y = pos.getY();
        cir.setReturnValue(y >= -20000000 && y < 20000000);
    }

    @Inject(method = {"isInWorldBoundsHorizontal", "m_46743_"}, at = @At("HEAD"), cancellable = true)
    private static void onIsInWorldBoundsHorizontal(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(true);
    }
}
