package net.caffeinemc.lithium.common.world;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/**
 * Allocation-free chunk random position sampler interface implemented on {@link Level}.
 * Ported from CaffeineMC Lithium ({@code alloc/chunk_random}, LGPLv3).
 * See {@code LICENSE_LITHIUM.txt} &amp; {@code NOTICE_LITHIUM.txt}.
 */
public interface ChunkRandomSource {
    /**
     * Populates {@code out} with the next pseudo-random block position inside the 16x16xN chunk volume.
     */
    void lithium$getRandomPosInChunk(int x, int y, int z, int mask, BlockPos.MutableBlockPos out);
}
