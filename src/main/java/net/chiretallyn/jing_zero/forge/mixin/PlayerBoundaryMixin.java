package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.math.FP64PrecisionEngine;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Expands the per-tick horizontal position clamp in {@link Player#tick()} from
 * {@code ±29,999,999} blocks to {@code ±10^18} blocks.
 */
@Mixin(value = Player.class, remap = false)
public abstract class PlayerBoundaryMixin {

    @ModifyConstant(method = {"tick", "m_8119_"}, constant = @Constant(doubleValue = 2.9999999E7D))
    private double expandMaxPlayerCoord(double original) {
        return FP64PrecisionEngine.QUINTILLION_COORD;
    }

    @ModifyConstant(method = {"tick", "m_8119_"}, constant = @Constant(doubleValue = -2.9999999E7D))
    private double expandMinPlayerCoord(double original) {
        return FP64PrecisionEngine.MIN_QUINTILLION_COORD;
    }
}
