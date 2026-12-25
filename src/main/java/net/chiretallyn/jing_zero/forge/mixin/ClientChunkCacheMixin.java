package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.world.spatial.WorldSpatialManager;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Consumer;

/**
 * Keeps Embree 4 spatial voxel BVHs ({@link WorldSpatialManager}) and acoustic ray-tracing
 * caches ({@link EmbreeAcousticEngine}) strictly coherent when client chunks are loaded/replaced
 * by network packets or dropped/unloaded.
 */
@Mixin(value = ClientChunkCache.class, remap = false)
public abstract class ClientChunkCacheMixin {

    @Shadow(aliases = {"f_104411_", "level"})
    @Final
    ClientLevel level;

    @Inject(method = {"drop", "m_104455_"}, at = @At("HEAD"))
    private void jingZero$onChunkDropPre(int chunkX, int chunkZ, CallbackInfo ci) {
        if (this.level == null) return;
        LevelChunk ch = this.level.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (ch != null) {
            net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine.getInstance().captureLoadedChunk(this.level, ch);
        }
    }

    @Inject(method = {"drop", "m_104455_"}, at = @At("TAIL"))
    private void jingZero$onChunkDrop(int chunkX, int chunkZ, CallbackInfo ci) {
        if (this.level == null) return;
        WorldSpatialManager mgr = WorldSpatialManager.getIfPresent(this.level);
        if (mgr != null) {
            mgr.invalidateChunk(chunkX, chunkZ);
        }
        EmbreeAcousticEngine.getInstance().invalidateChunk(this.level, chunkX, chunkZ);
        net.chiretallyn.jing_zero.terrain.TerrainRenderEngine.getInstance().unloadColumn(chunkX, chunkZ);
    }

    @Inject(method = {"replaceWithPacketData", "m_194116_"}, at = @At("RETURN"))
    private void jingZero$onChunkPacketReplace(
            int chunkX, int chunkZ, FriendlyByteBuf buf, CompoundTag tag,
            Consumer<ClientboundLevelChunkPacketData.BlockEntityTagOutput> consumer,
            CallbackInfoReturnable<LevelChunk> cir) {
        if (this.level == null) return;
        LevelChunk replaced = cir.getReturnValue();
        if (replaced != null) {
            net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine.getInstance().captureLoadedChunk(this.level, replaced);
        }
        WorldSpatialManager mgr = WorldSpatialManager.getIfPresent(this.level);
        if (mgr != null) {
            mgr.invalidateChunk(chunkX, chunkZ);
        }
        EmbreeAcousticEngine.getInstance().invalidateChunk(this.level, chunkX, chunkZ);
        net.chiretallyn.jing_zero.terrain.TerrainRenderEngine.getInstance().markColumnAndLoadedNeighborsDirty(chunkX, chunkZ);
    }
}
