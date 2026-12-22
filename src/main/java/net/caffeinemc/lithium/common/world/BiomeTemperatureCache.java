package net.caffeinemc.lithium.common.world;

import it.unimi.dsi.fastutil.HashCommon;

import java.util.Arrays;

/**
 * Thread-local 1024-entry direct-mapped cache for {@code Biome.getTemperature(BlockPos)}
 * keyed by {@code (biomeIdentityHash, BlockPos.asLong())}, replacing vanilla's synchronized
 * {@code Long2FloatLinkedOpenHashMap} cache with zero contention and zero allocation.
 * <p>
 * Adapted from CaffeineMC Lithium ({@code world/temperature_cache}, LGPLv3) for JingZero 1.20.1.
 * See {@code LICENSE_LITHIUM.txt} &amp; {@code NOTICE_LITHIUM.txt}.
 */
public final class BiomeTemperatureCache {

    public static final int CAPACITY = 1024;
    private static final int MASK = CAPACITY - 1;

    private final long[] keys = new long[CAPACITY];
    private final int[] biomeIds = new int[CAPACITY];
    private final float[] values = new float[CAPACITY];

    public BiomeTemperatureCache() {
        Arrays.fill(this.keys, Long.MIN_VALUE);
    }

    private static int slotIndex(int biomeId, long packedPos) {
        long mixed = HashCommon.mix(packedPos ^ (biomeId * 0x9E3779B97F4A7C15L));
        return (int) (mixed & MASK);
    }

    public boolean tryGet(int biomeId, long packedPos, float[] outValue) {
        int slot = slotIndex(biomeId, packedPos);
        if (this.keys[slot] == packedPos && this.biomeIds[slot] == biomeId) {
            outValue[0] = this.values[slot];
            return true;
        }
        return false;
    }

    public float getOrNaN(int biomeId, long packedPos) {
        int slot = slotIndex(biomeId, packedPos);
        if (this.keys[slot] == packedPos && this.biomeIds[slot] == biomeId) {
            return this.values[slot];
        }
        return Float.NaN;
    }

    public void put(int biomeId, long packedPos, float temperature) {
        int slot = slotIndex(biomeId, packedPos);
        this.keys[slot] = packedPos;
        this.biomeIds[slot] = biomeId;
        this.values[slot] = temperature;
    }

    public void clear() {
        Arrays.fill(this.keys, Long.MIN_VALUE);
    }
}
