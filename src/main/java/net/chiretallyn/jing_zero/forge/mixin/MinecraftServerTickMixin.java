package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator;
import net.minecraft.Util;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;

/**
 * Integrates {@link TbbServerTickCoordinator} into {@link MinecraftServer#tickChildren(BooleanSupplier)}:
 * <ul>
 *   <li><b>HEAD (Phase 1):</b> Cross-dimension parallel pre-tick DAG (Embree 4 spatial sync &amp; entity snapshots).</li>
 *   <li><b>TAIL (Phase 3):</b> Deterministic drain of any deferred cross-region/cross-dimension mutations.</li>
 * </ul>
 */
@Mixin(value = MinecraftServer.class, remap = false)
public abstract class MinecraftServerTickMixin {

    @Shadow(aliases = {"f_129726_"})
    private long nextTickTime;

    @Inject(method = {"tickChildren", "m_5703_"}, at = @At("HEAD"), require = 0)
    private void jingZero$onTickChildrenHead(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        long nowMs = Util.getMillis();
        long drift = nowMs - this.nextTickTime;
        if (drift > 2500L || drift < -2500L) {
            NaNForbidEngine.recordViolation(NaNForbidEngine.Domain.TICK_SKEW,
                    "Server nextTickTime driftMs=" + drift + " clamped");
            this.nextTickTime = nowMs - 50L;
        }
        TbbServerTickCoordinator.getInstance().beginServerTick((MinecraftServer) (Object) this);
    }

    @Inject(method = {"tickChildren", "m_5703_"}, at = @At("TAIL"), require = 0)
    private void jingZero$onTickChildrenTail(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        TbbServerTickCoordinator.getInstance().endServerTick((MinecraftServer) (Object) this);
    }
}
