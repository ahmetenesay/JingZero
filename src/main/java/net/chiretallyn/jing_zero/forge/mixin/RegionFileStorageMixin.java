package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.core.exceptions.ChunkCorruptionException;
import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.chiretallyn.jing_zero.world.storage.SqliteWalChunkStorage;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StreamTagVisitor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;

/**
 * <h1>RegionFileStorageMixin</h1>
 * Replaces legacy Anvil ({@code .mca}) chunk region I/O with JingZero's
 * {@link SqliteWalChunkStorage} (SQLite WAL + per-chunk independent Zstd 1..22 blocks + CRC32 isolation
 * + bulk solid Zstd final-packing on Save &amp; Quit).
 * <p>
 * Existing legacy {@code .mca} chunks are read seamlessly as a migration fallback if absent from SQLite WAL,
 * then persisted into SQLite WAL on subsequent writes.
 */
@Mixin(value = RegionFileStorage.class, remap = false)
public abstract class RegionFileStorageMixin {

    @Unique
    private static final Logger JZ_STORAGE_LOG = LogManager.getLogger("JingZero-RegionStorage");

    @Unique
    private SqliteWalChunkStorage jingZero$sqliteStorage;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void jingZero$onInit(Path folder, boolean sync, CallbackInfo ci) {
        try {
            this.jingZero$sqliteStorage = new SqliteWalChunkStorage(folder, sync);
        } catch (Throwable t) {
            JZ_STORAGE_LOG.error("[RegionFileStorageMixin] Failed initializing SQLite WAL storage at {}: {}",
                    folder, t.getMessage(), t);
            this.jingZero$sqliteStorage = null;
        }
    }

    @Inject(method = {"read", "m_63706_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$onRead(ChunkPos chunkPos, CallbackInfoReturnable<CompoundTag> cir) throws IOException {
        SqliteWalChunkStorage store = this.jingZero$sqliteStorage;
        if (store == null || chunkPos == null) {
            return;
        }
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long t0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.MC_WORLD_IO, "RegionStorage::read");
        try {
            // Fast O(1) hit from TBB IO_ARENA parallel prefetch cache
            CompoundTag prefetched = store.pollPrefetchedChunk(chunkPos.x, chunkPos.z);
            if (prefetched != null) {
                cir.setReturnValue(prefetched);
                return;
            }
            byte[] raw = store.readRawChunkRecovered(chunkPos.x, chunkPos.z);
            if (raw != null) {
                // Opportunistically prefetch immediate 4-neighbors in parallel on TBB IO_ARENA
                store.prefetchChunksParallel(new long[]{
                        SqliteWalChunkStorage.packChunkKey(chunkPos.x + 1, chunkPos.z),
                        SqliteWalChunkStorage.packChunkKey(chunkPos.x - 1, chunkPos.z),
                        SqliteWalChunkStorage.packChunkKey(chunkPos.x, chunkPos.z + 1),
                        SqliteWalChunkStorage.packChunkKey(chunkPos.x, chunkPos.z - 1)
                });
                try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(raw))) {
                    CompoundTag tag = NbtIo.read(dis);
                    if (tag != null) {
                        NaNForbidEngine.sanitizeCompoundTag(tag);
                    }
                    cir.setReturnValue(tag);
                    return;
                }
            }
            // If absent in SQLite WAL, allow legacy .mca fallback read ONLY if a legacy file exists;
            // otherwise return null immediately without ever creating empty .mca files!
            Path legacyMca = store.getSqlitePath().getParent()
                    .resolve("r." + chunkPos.getRegionX() + "." + chunkPos.getRegionZ() + ".mca");
            if (!java.nio.file.Files.isRegularFile(legacyMca)) {
                cir.setReturnValue(null);
            }
        } catch (ChunkCorruptionException corrupt) {
            JZ_STORAGE_LOG.error("[RegionFileStorageMixin] Unrecoverable corrupt chunk {} isolated & skipped safely: {}",
                    chunkPos, corrupt.getMessage());
            cir.setReturnValue(null);
        } finally {
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.MC_WORLD_IO, t0, "RegionStorage::read");
        }
    }

    @Inject(method = {"scanChunk", "m_196956_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$onScanChunk(ChunkPos chunkPos, StreamTagVisitor visitor, CallbackInfo ci) throws IOException {
        SqliteWalChunkStorage store = this.jingZero$sqliteStorage;
        if (store == null || chunkPos == null) {
            return;
        }
        try {
            byte[] raw = store.readRawChunkRecovered(chunkPos.x, chunkPos.z);
            if (raw != null) {
                try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(raw))) {
                    NbtIo.parse(dis, visitor);
                }
                ci.cancel();
                return;
            }
            Path legacyMca = store.getSqlitePath().getParent()
                    .resolve("r." + chunkPos.getRegionX() + "." + chunkPos.getRegionZ() + ".mca");
            if (!java.nio.file.Files.isRegularFile(legacyMca)) {
                ci.cancel();
            }
        } catch (ChunkCorruptionException corrupt) {
            JZ_STORAGE_LOG.error("[RegionFileStorageMixin] Unrecoverable corrupt chunk {} skipped during scan: {}",
                    chunkPos, corrupt.getMessage());
            ci.cancel();
        }
    }

    @Inject(method = {"write", "m_63708_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$onWrite(ChunkPos chunkPos, CompoundTag chunkData, CallbackInfo ci) throws IOException {
        SqliteWalChunkStorage store = this.jingZero$sqliteStorage;
        if (store == null || chunkPos == null) {
            return;
        }
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long t0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.MC_WORLD_IO, "RegionStorage::write");
        try {
            if (chunkData == null) {
                store.writeRawChunk(chunkPos.x, chunkPos.z, null);
            } else {
                NaNForbidEngine.sanitizeCompoundTag(chunkData);
                ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
                try (DataOutputStream dos = new DataOutputStream(baos)) {
                    NbtIo.write(chunkData, dos);
                }
                store.writeRawChunk(chunkPos.x, chunkPos.z, baos.toByteArray());
            }
            ci.cancel();
        } finally {
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.MC_WORLD_IO, t0, "RegionStorage::write");
        }
    }

    @Inject(method = {"flush", "m_63705_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$onFlush(CallbackInfo ci) throws IOException {
        SqliteWalChunkStorage store = this.jingZero$sqliteStorage;
        if (store != null) {
            store.flush();
            ci.cancel();
        }
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void jingZero$onClose(CallbackInfo ci) throws IOException {
        SqliteWalChunkStorage store = this.jingZero$sqliteStorage;
        if (store != null) {
            this.jingZero$sqliteStorage = null;
            store.close();
        }
    }
}
