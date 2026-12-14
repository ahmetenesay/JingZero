package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Integrates 4-color spatial checkerboard TBB parallel chunk ticking into
 * {@link ServerChunkCache#tickChunks()} and provides a lock-free read-through fast path
 * on {@link ServerChunkCache#getChunk} / {@link ServerChunkCache#getChunkNow} for parallel
 * TBB tick workers so they NEVER deadlock waiting on {@code mainThreadProcessor.join()}.
 */
@Mixin(value = ServerChunkCache.class, remap = false)
public abstract class ServerChunkCacheTickMixin {

    @Shadow
    @Final
    public ServerLevel level;

    @Shadow
    @Final
    public ChunkMap chunkMap;

    @Shadow(aliases = {"f_8327_", "mainThread"})
    @Final
    Thread mainThread;

    /**
     * Lock-free read-through for loaded chunks during TBB 4-color parallel server ticks.
     * While parallel tick workers run, the Server Thread is parked at a deterministic cooperative
     * barrier and is NOT mutating {@code ChunkMap.visibleChunkMap}; reading it directly eliminates
     * both the {@code CompletableFuture.supplyAsync(..., mainThreadProcessor).join()} deadlock and
     * cross-thread queue latency.
     */
    @Inject(
            method = {"getChunk(IILnet/minecraft/world/level/chunk/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;", "m_7587_"},
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void jingZero$fastReadChunkOnParallelWorker(
            int chunkX, int chunkZ, ChunkStatus requiredStatus, boolean load,
            CallbackInfoReturnable<ChunkAccess> cir) {
        if (!DeferredServerMutationQueue.isOnParallelTickWorker() || Thread.currentThread() == this.mainThread) {
            return;
        }
        ChunkHolder holder = ((ChunkMapAccessor) this.chunkMap)
                .jingZero$getVisibleChunkIfPresent(ChunkPos.asLong(chunkX, chunkZ));
        if (holder != null) {
            LevelChunk full = holder.getFullChunk();
            if (full != null) {
                cir.setReturnValue(full);
                return;
            }
            ChunkAccess avail = holder.getLastAvailable();
            if (avail != null && (requiredStatus == null || avail.getStatus().isOrAfter(requiredStatus))) {
                cir.setReturnValue(avail);
                return;
            }
        }
        if (!load) {
            cir.setReturnValue(null);
        }
        // If load == true and the chunk is genuinely unloaded, fall through safely:
        // TbbServerTickCoordinator cooperatively pumps mainThreadProcessor so .join() never deadlocks.
    }

    @Inject(
            method = {"getChunkNow", "m_7131_"},
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void jingZero$fastGetChunkNowOnParallelWorker(
            int chunkX, int chunkZ, CallbackInfoReturnable<LevelChunk> cir) {
        if (!DeferredServerMutationQueue.isOnParallelTickWorker() || Thread.currentThread() == this.mainThread) {
            return;
        }
        ChunkHolder holder = ((ChunkMapAccessor) this.chunkMap)
                .jingZero$getVisibleChunkIfPresent(ChunkPos.asLong(chunkX, chunkZ));
        cir.setReturnValue(holder != null ? holder.getFullChunk() : null);
    }

    @Redirect(
            method = {"tickChunks", "m_8490_"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;tickChunk(Lnet/minecraft/world/level/chunk/LevelChunk;I)V"),
            require = 0
    )
    private void jingZero$collectChunkFor4ColorTick(ServerLevel targetLevel, LevelChunk chunk, int randomTickSpeed) {
        TbbServerTickCoordinator.getInstance().recordChunkFor4ColorTick(targetLevel, chunk, randomTickSpeed);
    }

    @Inject(method = {"tickChunks", "m_8490_"}, at = @At("TAIL"), require = 0)
    private void jingZero$onTickChunksTail(CallbackInfo ci) {
        if (this.level != null) {
            TbbServerTickCoordinator.getInstance().flushChunkTicks4Color(this.level);
        }
    }
}
