package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Makes {@link LegacyRandomSource#next(int)} lock-free CAS-safe when accessed concurrently
 * by TBB 4-color region workers (preventing Vanilla's {@code ThreadingDetector} crash).
 */
@Mixin(value = LegacyRandomSource.class, remap = false)
public abstract class LegacyRandomSourceMixin {

    @Shadow
    @Final
    private AtomicLong seed;

    @Inject(method = {"next", "m_64707_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onNextParallel(int bits, CallbackInfoReturnable<Integer> cir) {
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            long oldSeed;
            long nextSeed;
            do {
                oldSeed = this.seed.get();
                nextSeed = (oldSeed * 25214903917L + 11L) & 281474976710655L;
            } while (!this.seed.compareAndSet(oldSeed, nextSeed));
            cir.setReturnValue((int) (nextSeed >>> (48 - bits)));
        }
    }
}
