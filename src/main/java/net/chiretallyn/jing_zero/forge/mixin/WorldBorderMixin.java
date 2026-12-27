package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.math.FP64PrecisionEngine;
import net.minecraft.world.level.border.WorldBorder;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mixin patch for Minecraft's {@link WorldBorder}.
 * <p>
 * Eliminates the artificial 30,000,000 block boundary, replacing it with the full FP64
 * quadrillion (10^15 blocks) coordinate horizon.
 */
@Mixin(value = WorldBorder.class, remap = false)
public abstract class WorldBorderMixin {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-FP64");
    private static final java.util.concurrent.atomic.AtomicBoolean JZ_LOGGED_ONCE =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    @Shadow int absoluteMaxSize;
    @Shadow public abstract void setSize(double size);
    @Shadow public abstract void setAbsoluteMaxSize(int size);

    @Inject(method = "<init>", at = @At("RETURN"))
    private void onWorldBorderInit(CallbackInfo ci) {
        try {
            this.absoluteMaxSize = FP64PrecisionEngine.EXTENDED_ABSOLUTE_MAX_BORDER;
            this.setSize(FP64PrecisionEngine.QUADRILLION_WORLD_SIZE);
            if (JZ_LOGGED_ONCE.compareAndSet(false, true)) {
                LOGGER.info("[WorldBorderMixin] WorldBorder extended to quadrillion limit: ±{} blocks (Diameter: {} blocks). Far Lands eliminated.",
                        FP64PrecisionEngine.QUADRILLION_COORD,
                        FP64PrecisionEngine.QUADRILLION_WORLD_SIZE);
                NativeAPIEventHandler.info(NativeAPIEventHandler.NativeAPI.MKL,
                        "WorldBorder expanded to quadrillion horizon (±" + FP64PrecisionEngine.QUADRILLION_COORD + " blocks).");
            }
        } catch (Throwable t) {
            LOGGER.warn("[WorldBorderMixin] Failed applying extended WorldBorder limits:", t);
        }
    }

    @Inject(method = {"isWithinBounds(DD)Z", "m_6380_"}, at = @At("HEAD"), cancellable = true)
    private void onIsWithinBounds(double x, double z, CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(FP64PrecisionEngine.isWithinQuadrillionLimits(x, z));
    }

    @Inject(method = {"getMinX", "m_6381_"}, at = @At("HEAD"), cancellable = true)
    private void onGetMinX(CallbackInfoReturnable<Double> cir) {
        cir.setReturnValue(FP64PrecisionEngine.MIN_QUADRILLION_COORD);
    }

    @Inject(method = {"getMaxX", "m_6382_"}, at = @At("HEAD"), cancellable = true)
    private void onGetMaxX(CallbackInfoReturnable<Double> cir) {
        cir.setReturnValue(FP64PrecisionEngine.QUADRILLION_COORD);
    }

    @Inject(method = {"getMinZ", "m_6383_"}, at = @At("HEAD"), cancellable = true)
    private void onGetMinZ(CallbackInfoReturnable<Double> cir) {
        cir.setReturnValue(FP64PrecisionEngine.MIN_QUADRILLION_COORD);
    }

    @Inject(method = {"getMaxZ", "m_6384_"}, at = @At("HEAD"), cancellable = true)
    private void onGetMaxZ(CallbackInfoReturnable<Double> cir) {
        cir.setReturnValue(FP64PrecisionEngine.QUADRILLION_COORD);
    }
}
