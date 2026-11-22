package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.math.FP64PrecisionEngine;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replaces vanilla's 30,000,000-block {@code clampHorizontal} limit in
 * {@link ServerGamePacketListenerImpl} with {@link FP64PrecisionEngine#clampToQuintillion(double)}.
 */
@Mixin(value = ServerGamePacketListenerImpl.class, remap = false)
public abstract class ServerGamePacketListenerImplMixin {

    @Inject(method = {"clampHorizontal", "m_143653_"}, at = @At("HEAD"), cancellable = true)
    private static void onClampHorizontal(double value, CallbackInfoReturnable<Double> cir) {
        cir.setReturnValue(FP64PrecisionEngine.clampToQuintillion(value));
    }
}
