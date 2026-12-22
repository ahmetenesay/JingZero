package net.caffeinemc.lithium.mixin.world.temperature_cache;

import net.caffeinemc.lithium.common.world.BiomeTemperatureCache;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Replaces vanilla's synchronized {@code Long2FloatLinkedOpenHashMap} temperature cache
 * with a zero-contention thread-local direct-mapped {@link BiomeTemperatureCache}.
 * Adapted from CaffeineMC Lithium ({@code world/temperature_cache}, LGPLv3) for MC 1.20.1 / JingZero.
 */
@Mixin(value = Biome.class, remap = false)
public abstract class BiomeTemperatureMixin {

    @Unique
    private static final ThreadLocal<BiomeTemperatureCache> LITHIUM_TEMP_CACHE =
            ThreadLocal.withInitial(BiomeTemperatureCache::new);

    @Shadow(aliases = {"m_47505_"})
    private float getHeightAdjustedTemperature(BlockPos pos) {
        throw new AssertionError();
    }

    /**
     * @author Lithium / JingZero
     * @reason Use lock-free thread-local direct-mapped cache for biome temperature queries
     */
    @Overwrite(aliases = {"m_47508_"})
    private float getTemperature(BlockPos pos) {
        BiomeTemperatureCache cache = LITHIUM_TEMP_CACHE.get();
        int biomeId = System.identityHashCode(this);
        long packedPos = pos.asLong();
        float cached = cache.getOrNaN(biomeId, packedPos);
        if (!Float.isNaN(cached)) {
            return cached;
        }
        float computed = this.getHeightAdjustedTemperature(pos);
        cache.put(biomeId, packedPos, computed);
        return computed;
    }
}
