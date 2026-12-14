package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.minecraft.client.Timer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * <h1>TimerTickSkewMixin</h1>
 * Client tick-skew &amp; sleep-wake spike shield on {@link Timer#advanceTime(long)}.
 * Clamps negative clock deltas and multi-second suspend spikes before {@code tickDelta}/{@code partialTick}
 * division occurs so interpolation weights stay strictly finite in {@code [0, 1]}.
 */
@Mixin(value = Timer.class, remap = false)
public abstract class TimerTickSkewMixin {

    @Shadow(aliases = {"f_92518_"})
    public float partialTick;

    @Shadow(aliases = {"f_92519_"})
    public float tickDelta;

    @Shadow(aliases = {"f_92520_"})
    private long lastMs;

    @Shadow(aliases = {"f_92521_"})
    @Final
    @Mutable
    private float msPerTick;

    @Inject(method = {"advanceTime(J)I", "m_92525_"}, at = @At("HEAD"))
    private void jingZero$guardTickSkewHead(long gameTimeMs, CallbackInfoReturnable<Integer> cir) {
        if (!Float.isFinite(this.msPerTick) || this.msPerTick < 1.0f || this.msPerTick > 1000.0f) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.TICK_SKEW, "msPerTick=" + this.msPerTick);
            this.msPerTick = 50.0f;
        }
        long elapsed = gameTimeMs - this.lastMs;
        if (elapsed < 0L || elapsed > NaNForbidEngine.MAX_TICK_MS_JUMP) {
            long clamped = NaNForbidEngine.clampTickElapsedMs(elapsed);
            this.lastMs = gameTimeMs - clamped;
        }
    }

    @Inject(method = {"advanceTime(J)I", "m_92525_"}, at = @At("RETURN"))
    private void jingZero$guardTickSkewReturn(long gameTimeMs, CallbackInfoReturnable<Integer> cir) {
        if (!Float.isFinite(this.tickDelta) || this.tickDelta < 0.0f || this.tickDelta > 20.0f) {
            this.tickDelta = NaNForbidEngine.sanitizeFiniteNonNegativeFloat(
                    this.tickDelta, 20.0f, 0.0f, NaNForbidEngine.Domain.TICK_SKEW);
        }
        if (!Float.isFinite(this.partialTick) || this.partialTick < 0.0f || this.partialTick > 1.0f) {
            this.partialTick = NaNForbidEngine.sanitizeFiniteNonNegativeFloat(
                    this.partialTick, 1.0f, 0.0f, NaNForbidEngine.Domain.TICK_SKEW);
        }
    }
}
