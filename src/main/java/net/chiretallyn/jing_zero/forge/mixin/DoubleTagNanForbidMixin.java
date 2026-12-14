package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.minecraft.nbt.DoubleTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * <h1>DoubleTagNanForbidMixin</h1>
 * Intercepts {@link DoubleTag#valueOf(double)} so {@code NaN} or {@code ±Infinity} can never enter world/entity NBT.
 */
@Mixin(value = DoubleTag.class, remap = false)
public abstract class DoubleTagNanForbidMixin {

    @ModifyVariable(
            method = {"valueOf(D)Lnet/minecraft/nbt/DoubleTag;", "m_128500_"},
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0
    )
    private static double jingZero$forbidDoubleTagNaN(double value) {
        if (!Double.isFinite(value)) {
            return NaNForbidEngine.sanitizeDouble(value, 0.0, NaNForbidEngine.Domain.NBT_DAT);
        }
        if (Math.abs(value) > NaNForbidEngine.MAX_SAFE_NBT_DOUBLE) {
            double clamped = Math.copySign(NaNForbidEngine.MAX_SAFE_NBT_DOUBLE, value);
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.NBT_DAT, "DoubleTag extreme=" + value + " -> " + clamped);
            return clamped;
        }
        return NaNForbidEngine.flushSubnormalAndNegZero(value);
    }
}
