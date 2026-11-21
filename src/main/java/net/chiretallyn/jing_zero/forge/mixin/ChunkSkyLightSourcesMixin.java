package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.world.parallel.TbbWorldEngine;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.lighting.ChunkSkyLightSources;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Parallelizes {@link ChunkSkyLightSources#fillFrom(ChunkAccess)} across all 256 chunk columns
 * via Intel oneTBB with thread-local MutableBlockPos and race-free BitStorage commit.
 */
@Mixin(value = ChunkSkyLightSources.class, remap = false)
public abstract class ChunkSkyLightSourcesMixin {

    @Shadow(aliases = {"f_283758_", "minY"})
    @Final
    private int minY;

    @Shadow(aliases = {"m_284134_", "fill"})
    protected abstract void fill(int value);

    @Shadow(aliases = {"m_284514_", "set"})
    protected abstract void set(int index, int value);

    @Inject(method = {"fillFrom", "m_284271_"}, at = @At("HEAD"), cancellable = true)
    private void onFillFrom(ChunkAccess chunk, CallbackInfo ci) {
        int highest = chunk.getHighestFilledSectionIndex();
        if (highest == -1) {
            this.fill(this.minY);
        } else {
            TbbWorldEngine.parallelFillSkyLightSources(chunk, highest, this.minY, this::set);
        }
        ci.cancel();
    }
}
