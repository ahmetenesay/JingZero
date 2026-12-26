package net.caffeinemc.lithium.mixin.alloc.chunk_random;

import net.caffeinemc.lithium.common.world.ChunkRandomSource;
import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Implements zero-allocation, thread-safe {@link ChunkRandomSource#lithium$getRandomPosInChunk} on {@link Level}.
 * Ported from CaffeineMC Lithium ({@code alloc/chunk_random}, LGPLv3) and hardened for TBB parallel ticks.
 */
@Mixin(value = Level.class, remap = false)
public class LevelMixin implements ChunkRandomSource {
    @Shadow(aliases = {"f_46435_"})
    protected int randValue;

    @Unique
    private static final ThreadLocal<int[]> LITHIUM_WORKER_LCG =
            ThreadLocal.withInitial(() -> new int[]{ThreadLocalRandom.current().nextInt()});

    @Override
    public void lithium$getRandomPosInChunk(int x, int y, int z, int mask, BlockPos.MutableBlockPos out) {
        int val;
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            int[] state = LITHIUM_WORKER_LCG.get();
            val = state[0] * 3 + 1013904223;
            state[0] = val;
        } else {
            val = this.randValue * 3 + 1013904223;
            this.randValue = val;
        }
        int rand = val >> 2;
        out.set(x + (rand & 15), y + ((rand >> 16) & mask), z + ((rand >> 8) & 15));
    }
}
