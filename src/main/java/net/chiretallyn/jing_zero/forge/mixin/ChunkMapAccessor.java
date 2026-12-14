package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Zero-overhead accessor to {@link ChunkMap#getChunks()} for 4-color TBB server tick partitioning.
 */
@Mixin(value = ChunkMap.class, remap = false)
public interface ChunkMapAccessor {

    @Invoker("getChunks")
    Iterable<ChunkHolder> jingZero$getChunks();

    @Invoker("getVisibleChunkIfPresent")
    ChunkHolder jingZero$getVisibleChunkIfPresent(long chunkPos);
}
