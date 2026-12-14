package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.minecraft.nbt.FloatTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * <h1>FloatTagNanForbidMixin</h1>
 * Intercepts {@link FloatTag#valueOf(float)} so {@code NaN} or {@code ±Infinity} can never be boxed into NBT.
 */
@Mixin(value = FloatTag.class, remap = false)
public abstract class FloatTagNanForbidMixin {

    @ModifyVariable(
            method = {"valueOf(F)Lnet/minecraft/nbt/FloatTag;", "m_128566_"},
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0
    )
    private static float jingZero$forbidFloatTagNaN(float value) {
        if (!Float.isFinite(value)) {
            return NaNForbidEngine.sanitizeFloat(value, 0.0f, NaNForbidEngine.Domain.NBT_DAT);
        }
        return NaNForbidEngine.flushSubnormalAndNegZero(value);
    }
}
