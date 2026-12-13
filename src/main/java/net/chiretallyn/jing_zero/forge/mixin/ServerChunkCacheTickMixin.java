package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Integrates 4-color spatial checkerboard TBB parallel chunk ticking into
 * {@link ServerChunkCache#tickChunks()}.
 */
@Mixin(value = ServerChunkCache.class, remap = false)
public abstract class ServerChunkCacheTickMixin {

    @Shadow
    @Final
    public ServerLevel level;

    @Shadow
    @Final
    public ChunkMap chunkMap;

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
