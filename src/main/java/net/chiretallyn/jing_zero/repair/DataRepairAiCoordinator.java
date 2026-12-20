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

    /**
     * Fast pre-load forensic scan of a Minecraft world folder ({@code level.dat}, {@code playerdata/*.dat},
     * and {@code region/*.mca} / {@code chunks.jzpack}) to decide whether {@code JZWorldRepairScreen}
     * should offer interactive repair before entering the world.
     */
    public WorldCorruptionReport scanWorldCorruption(Path worldFolder) {
        java.util.List<Path> damaged = new java.util.ArrayList<>();
        int totalDat = 0;
        int corruptDat = 0;
        int totalRegions = 0;
        int totalChunksEst = 0;
        int corruptChunks = 0;

        if (worldFolder == null || !Files.isDirectory(worldFolder)) {
            return new WorldCorruptionReport(worldFolder, 0, 0, 0, 0, 0, damaged);
        }

        // 1. Check level.dat & playerdata/*.dat
        java.util.List<Path> datCandidates = new java.util.ArrayList<>();
        Path levelDat = worldFolder.resolve("level.dat");
        if (Files.isRegularFile(levelDat)) datCandidates.add(levelDat);
        Path playerDataDir = worldFolder.resolve("playerdata");
        if (Files.isDirectory(playerDataDir)) {
            try (var stream = Files.list(playerDataDir)) {
                stream.filter(p -> p.getFileName().toString().endsWith(".dat"))
                        .forEach(datCandidates::add);
            } catch (IOException ignored) {
            }
        }
        for (Path dat : datCandidates) {
            totalDat++;
            try {
                byte[] bytes = Files.readAllBytes(dat);
                if (bytes.length < 16 || tryStandardDatRead(bytes) == null) {
                    corruptDat++;
                    damaged.add(dat);
                }
            } catch (Throwable t) {
                corruptDat++;
                damaged.add(dat);
            }
        }

        // 2. Check region/*.mca sector headers (fast header-only scan, 4KB per file)
        Path regionDir = worldFolder.resolve("region");
        if (Files.isDirectory(regionDir)) {
            try (var stream = Files.list(regionDir)) {
                java.util.List<Path> mcas = stream.filter(p -> p.getFileName().toString().endsWith(".mca")).toList();
                for (Path mca : mcas) {
                    totalRegions++;
                    try {
                        long fileSize = Files.size(mca);
                        if (fileSize < 8192L) {
                            corruptChunks++;
                            damaged.add(mca);
                            continue;
                        }
                        byte[] header = new byte[4096];
                        try (var in = Files.newInputStream(mca)) {
                            int r = in.read(header);
                            if (r < 4096) {
                                corruptChunks++;
                                damaged.add(mca);
                                continue;
                            }
                        }
                        int maxSectors = (int) (fileSize / 4096L);
                        boolean fileBad = false;
                        for (int i = 0; i < 1024; i++) {
                            int off = ((header[i * 4] & 0xFF) << 16)
                                    | ((header[i * 4 + 1] & 0xFF) << 8)
                                    | (header[i * 4 + 2] & 0xFF);
                            int cnt = header[i * 4 + 3] & 0xFF;
                            if (off == 0 && cnt == 0) continue;
                            totalChunksEst++;
                            if (off < 2 || off + cnt > maxSectors) {
                                corruptChunks++;
                                fileBad = true;
                            }
                        }
                        if (fileBad) {
                            damaged.add(mca);
                        }
                    } catch (Throwable t) {
                        corruptChunks++;
                        damaged.add(mca);
                    }
                }
            } catch (IOException ignored) {
            }
        }

        return new WorldCorruptionReport(
                worldFolder, totalDat, corruptDat, totalRegions,
                Math.max(totalChunksEst, corruptChunks), corruptChunks, damaged);
    }

    /**
     * Executes interactive world repair with live progress callbacks for {@code JZWorldRepairScreen}.
     */
    public WorldRepairSummary repairWorldFolderWithProgress(
            WorldCorruptionReport report,
            WorldRepairProgressListener listener) {
        long startMs = System.currentTimeMillis();
        if (report == null || report.worldFolder() == null) {
            return new WorldRepairSummary(0, 0, 0, 0, 0L, 0L);
        }

        java.util.List<Path> damaged = report.damagedFiles();
        int totalWork = Math.max(1, damaged.size());
        int processed = 0;
        int repairedDat = 0;
        int repairedChunks = 0;
        int unrecoverable = 0;
        long nanBefore = nanValuesScrubbed.get();

        for (Path file : damaged) {
            String name = file.getFileName().toString();
            if (listener != null) {
                listener.onProgress(processed, totalWork, repairedChunks + repairedDat, unrecoverable, name);
            }
            if (name.endsWith(".dat")) {
                NbtTreeRepairEngine.NbtRepairReport r = repairDatFile(file, true);
                if (r != null && r.root() != null) {
                    repairedDat++;
                } else {
                    unrecoverable++;
                }
            } else if (name.endsWith(".mca")) {
                // Quarantine damaged region header & sanitize out-of-bounds sector pointers
                try {
                    byte[] raw = Files.readAllBytes(file);
                    ZstdBitstreamCarver.quarantineSnapshot(report.worldFolder(), "region", 0, 0, raw, "corrupt_mca_header");
                    if (raw.length >= 8192) {
                        int maxSectors = raw.length / 4096;
                        int fixedHere = 0;
                        for (int i = 0; i < 1024; i++) {
                            int off = ((raw[i * 4] & 0xFF) << 16)
                                    | ((raw[i * 4 + 1] & 0xFF) << 8)
                                    | (raw[i * 4 + 2] & 0xFF);
                            int cnt = raw[i * 4 + 3] & 0xFF;
                            if (off == 0 && cnt == 0) continue;
                            if (off < 2 || off + cnt > maxSectors) {
                                raw[i * 4] = 0;
                                raw[i * 4 + 1] = 0;
                                raw[i * 4 + 2] = 0;
                                raw[i * 4 + 3] = 0;
                                fixedHere++;
                            }
                        }
                        if (fixedHere > 0) {
                            Files.write(file, raw);
                            repairedChunks += fixedHere;
                            chunksSalvaged.addAndGet(fixedHere);
                        }
                    } else {
                        // Truncated empty/corrupt region file -> remove after quarantine so MC regenerates cleanly
                        Files.deleteIfExists(file);
                        repairedChunks++;
                    }
                } catch (Throwable t) {
                    unrecoverable++;
                }
            }
            processed++;
            if (listener != null) {
                listener.onProgress(processed, totalWork, repairedChunks + repairedDat, unrecoverable, name);
            }
        }

        long elapsed = Math.max(1L, System.currentTimeMillis() - startMs);
        long nanFixed = Math.max(0L, nanValuesScrubbed.get() - nanBefore);
        int totalChunks = Math.max(report.totalChunksEstimated(), repairedChunks + unrecoverable);
        return new WorldRepairSummary(totalChunks, repairedChunks, unrecoverable, repairedDat, nanFixed, elapsed);
    }

    @FunctionalInterface
    public interface WorldRepairProgressListener {
        void onProgress(int processedItems, int totalItems, int repairedCount, int failedCount, String currentItemLabel);
    }

    public record WorldCorruptionReport(
            Path worldFolder,
            int totalDatFiles,
            int corruptedDatFiles,
            int totalRegionFiles,
            int totalChunksEstimated,
            int corruptedChunksDetected,
            java.util.List<Path> damagedFiles
    ) {
        public boolean hasCorruption() {
            return corruptedDatFiles > 0 || corruptedChunksDetected > 0;
        }
    }

    public record WorldRepairSummary(
            int totalChunks,
            int repairedChunks,
            int unrecoverableChunks,
            int repairedDatFiles,
            long nanScrubbed,
            long elapsedMs
    ) {
    }
}
