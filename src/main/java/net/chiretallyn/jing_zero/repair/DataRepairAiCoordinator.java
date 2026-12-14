package net.chiretallyn.jing_zero.repair;

import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.GZIPOutputStream;

/**
 * <h1>DataRepairAiCoordinator</h1>
 * Central orchestrator for JingZero's 4-Stage Chunk &amp; World Data Repair AI:
 * <ol>
 *   <li><b>Stage 1 — Forensic Quarantine:</b> Preserves damaged blobs and {@code .dat} files inside
 *       {@code jingzero_quarantine/} prior to mutation.</li>
 *   <li><b>Stage 2 — Zstd/GZip/Zlib Bitstream Carving:</b> Native {@code ZSTD_decompressStream} and
 *       multi-codec signature resynchronization via {@link ZstdBitstreamCarver}.</li>
 *   <li><b>Stage 3 — Structural NBT Backtracking &amp; NaN Scrubbing:</b> Recovers truncated/corrupt binary
 *       NBT trees and neutralizes all {@code NaN}/{@code ±Infinity} via {@link NbtTreeRepairEngine}.</li>
 *   <li><b>Stage 4 — MKL + TBB Spatial AI Reconstruction:</b> Reconstructs missing/torn chunk sections,
 *       palettes, light nibble volumes, and heightmaps from intact neighbors via {@link ChunkSpatialAiReconstructor}.</li>
 * </ol>
 */
public final class DataRepairAiCoordinator {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-DataRepairAI");
    private static final DataRepairAiCoordinator INSTANCE = new DataRepairAiCoordinator();

    private final AtomicLong totalRecoveriesAttempted = new AtomicLong(0L);
    private final AtomicLong chunksSalvaged = new AtomicLong(0L);
    private final AtomicLong chunksAiReconstructed = new AtomicLong(0L);
    private final AtomicLong nbtTreesRepaired = new AtomicLong(0L);
    private final AtomicLong datFilesRepaired = new AtomicLong(0L);
    private final AtomicLong nanValuesScrubbed = new AtomicLong(0L);

    private DataRepairAiCoordinator() {
    }

    public static DataRepairAiCoordinator getInstance() {
        return INSTANCE;
    }

    private static CompoundTag tryStandardDatRead(byte[] fileBytes) {
        try {
            return NbtIo.readCompressed(new ByteArrayInputStream(fileBytes));
        } catch (Throwable ignored) {
        }
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(fileBytes))) {
            return NbtIo.read(dis);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void atomicWriteGzipDat(Path datFile, CompoundTag tag) throws IOException {
        Path tmp = datFile.resolveSibling(datFile.getFileName().toString() + ".jzrepair.tmp");
        try {
            try (DataOutputStream dos = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp)))) {
                NbtIo.write(tag, dos);
            }
            try {
                Files.move(tmp, datFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException moveEx) {
                Files.move(tmp, datFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
            }
        }
    }

    /**
     * Executes the full 4-Stage Chunk Repair AI pipeline on a corrupted or CRC-mismatched chunk payload.
     */
    public RecoveryOutcome recoverCorruptedChunk(
            int chunkX,
            int chunkZ,
            byte[] damagedCompressedBytes,
            int expectedRawLenHint,
            Path worldFolder,
            String reason,
            ChunkSpatialAiReconstructor.NeighborChunkSampler neighborSampler) {

        totalRecoveriesAttempted.incrementAndGet();

        // Stage 1: Quarantine forensic snapshot
        Path qPath = ZstdBitstreamCarver.quarantineSnapshot(
                worldFolder, "chunk", chunkX, chunkZ, damagedCompressedBytes, reason);

        // Stage 2: Bitstream carving (Zstd DStream prefix salvage / GZip / Zlib / signature resync)
        ZstdBitstreamCarver.CarveResult carved = ZstdBitstreamCarver.carveAndDecompress(
                damagedCompressedBytes, expectedRawLenHint);

        // Stage 3: Structural NBT backtracking + NaN scrub
        NbtTreeRepairEngine.NbtRepairReport nbtReport = carved.hasUsableData()
                ? NbtTreeRepairEngine.parseAndRepair(carved.data())
                : null;
        CompoundTag partialTag = (nbtReport != null && nbtReport.isUsable()) ? nbtReport.root() : null;
        if (nbtReport != null && nbtReport.structuralFaultsBypassed() > 0) {
            nbtTreesRepaired.incrementAndGet();
        }
        if (nbtReport != null && nbtReport.nanValuesFixed() > 0) {
            nanValuesScrubbed.addAndGet(nbtReport.nanValuesFixed());
        }

        // Only synthesize spatially if we have either usable carved NBT OR neighbor context
        if (partialTag == null && neighborSampler == null) {
            String failMsg = "Repair AI stage 2/3 failed cleanly with no neighbor context: " + carved.diagnostics();
            LOGGER.warn("[DataRepairAI] Chunk ({},{}): {}", chunkX, chunkZ, failMsg);
            return new RecoveryOutcome(false, null, null, qPath, carved, nbtReport, null, failMsg);
        }

        // Stage 4: MKL/TBB Spatial AI completion & PalettedContainer invariant healing
        ChunkSpatialAiReconstructor.SpatialAiReport spatialReport =
                ChunkSpatialAiReconstructor.repairOrSynthesizeChunk(chunkX, chunkZ, partialTag, neighborSampler);

        CompoundTag finalTag = spatialReport.repairedChunkTag();
        if (finalTag == null || finalTag.isEmpty()) {
            return new RecoveryOutcome(false, null, null, qPath, carved, nbtReport, spatialReport,
                    "Spatial AI produced empty chunk");
        }

        // Serialize healed chunk back to uncompressed MC NBT bytes for immediate WAL persistence
        byte[] finalBytes;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
            try (DataOutputStream dos = new DataOutputStream(baos)) {
                NbtIo.write(finalTag, dos);
            }
            finalBytes = baos.toByteArray();
        } catch (IOException e) {
            return new RecoveryOutcome(false, finalTag, null, qPath, carved, nbtReport, spatialReport,
                    "Serialization failed after AI repair: " + e.getMessage());
        }

        if (carved.hasUsableData()) {
            chunksSalvaged.incrementAndGet();
        }
        if (spatialReport.sectionsSynthesized() > 0) {
            chunksAiReconstructed.incrementAndGet();
        }

        String summary = String.format(
                "Repaired chunk(%d,%d) [%s] -> [%s] -> [%s]",
                chunkX, chunkZ,
                carved.diagnostics(),
                nbtReport != null ? nbtReport.summary() : "synth-from-neighbors",
                spatialReport.summary());
        LOGGER.info("[DataRepairAI] {}", summary);
        return new RecoveryOutcome(true, finalTag, finalBytes, qPath, carved, nbtReport, spatialReport, summary);
    }

    /**
     * Repairs a damaged Minecraft {@code .dat} file ({@code level.dat}, {@code playerdata/*.dat},
     * {@code data/raids.dat}, etc.) via GZip/Zstd carving + structural NBT healing + {@link NaNForbidEngine}
     * scrubbing, backing up the damaged original in {@code jingzero_quarantine/} and atomically replacing if writable.
     */
    public NbtTreeRepairEngine.NbtRepairReport repairDatFile(Path datFile, boolean writeBack) {
        if (datFile == null || !Files.isRegularFile(datFile)) {
            return new NbtTreeRepairEngine.NbtRepairReport(null, 0, 0, 1, 0, 0, true, "missing .dat file");
        }
        try {
            byte[] fileBytes = Files.readAllBytes(datFile);
            if (fileBytes.length == 0) {
                return tryLevelOldFallback(datFile);
            }

            // Try normal compressed/raw NbtIo first
            CompoundTag intact = tryStandardDatRead(fileBytes);
            if (intact != null) {
                int nanFixes = NaNForbidEngine.sanitizeCompoundTag(intact);
                if (nanFixes > 0) {
                    nanValuesScrubbed.addAndGet(nanFixes);
                    if (writeBack) {
                        atomicWriteGzipDat(datFile, intact);
                    }
                    datFilesRepaired.incrementAndGet();
                }
                return new NbtTreeRepairEngine.NbtRepairReport(
                        intact, intact.size(), intact.size(), 0, 0, nanFixes, false,
                        nanFixes > 0 ? ".dat NaN scrubbed (" + nanFixes + ")" : ".dat intact");
            }

            // Stage 1 Quarantine + Stage 2 Bitstream carve + Stage 3 Structural NBT repair
            ZstdBitstreamCarver.quarantineSnapshot(
                    datFile.getParent(), datFile.getFileName().toString(), 0, 0, fileBytes, "corrupt .dat load");
            ZstdBitstreamCarver.CarveResult carved = ZstdBitstreamCarver.carveAndDecompress(fileBytes, fileBytes.length * 4);
            byte[] rawNbt = carved.hasUsableData() ? carved.data() : fileBytes;
            NbtTreeRepairEngine.NbtRepairReport rep = NbtTreeRepairEngine.parseAndRepair(rawNbt);

            if (!rep.isUsable() && "level.dat".equalsIgnoreCase(datFile.getFileName().toString())) {
                NbtTreeRepairEngine.NbtRepairReport oldRep = tryLevelOldFallback(datFile);
                if (oldRep.isUsable()) {
                    if (writeBack) atomicWriteGzipDat(datFile, oldRep.root());
                    datFilesRepaired.incrementAndGet();
                    return oldRep;
                }
            }

            if (rep.isUsable()) {
                datFilesRepaired.incrementAndGet();
                nbtTreesRepaired.incrementAndGet();
                nanValuesScrubbed.addAndGet(rep.nanValuesFixed());
                if (writeBack) {
                    atomicWriteGzipDat(datFile, rep.root());
                }
                LOGGER.warn("[DataRepairAI] Recovered damaged .dat file {}: {}", datFile.getFileName(), rep.summary());
            }
            return rep;
        } catch (IOException e) {
            return new NbtTreeRepairEngine.NbtRepairReport(null, 0, 0, 1, 0, 0, true,
                    "I/O failure reading .dat: " + e.getMessage());
        }
    }

    private NbtTreeRepairEngine.NbtRepairReport tryLevelOldFallback(Path datFile) {
        Path parent = datFile.getParent();
        if (parent == null) {
            return new NbtTreeRepairEngine.NbtRepairReport(null, 0, 0, 1, 0, 0, true, "no parent dir");
        }
        Path oldDat = parent.resolve("level.dat_old");
        if (!Files.isRegularFile(oldDat)) {
            return new NbtTreeRepairEngine.NbtRepairReport(null, 0, 0, 1, 0, 0, true, "no level.dat_old");
        }
        return repairDatFile(oldDat, false);
    }

    public long getTotalRecoveriesAttempted() {
        return totalRecoveriesAttempted.get();
    }

    public long getChunksSalvaged() {
        return chunksSalvaged.get();
    }

    public long getChunksAiReconstructed() {
        return chunksAiReconstructed.get();
    }

    public long getNbtTreesRepaired() {
        return nbtTreesRepaired.get();
    }

    public long getDatFilesRepaired() {
        return datFilesRepaired.get();
    }

    public long getNanValuesScrubbed() {
        return nanValuesScrubbed.get();
    }

    public String getDiagnosticSummary() {
        return String.format(
                "RepairAI[attempted=%d, salvaged=%d, aiSynth=%d, nbtFixed=%d, datFixed=%d, nanScrubbed=%d, nanTotalBlocked=%d]",
                totalRecoveriesAttempted.get(), chunksSalvaged.get(), chunksAiReconstructed.get(),
                nbtTreesRepaired.get(), datFilesRepaired.get(), nanValuesScrubbed.get(),
                NaNForbidEngine.getTotalBlockedCount());
    }

    public record RecoveryOutcome(
            boolean recovered,
            CompoundTag chunkTag,
            byte[] serializedNbt,
            Path quarantineSnapshotPath,
            ZstdBitstreamCarver.CarveResult carveResult,
            NbtTreeRepairEngine.NbtRepairReport nbtReport,
            ChunkSpatialAiReconstructor.SpatialAiReport spatialReport,
            String summary
    ) {
    }
}
