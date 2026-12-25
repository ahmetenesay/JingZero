package net.chiretallyn.jing_zero.repair;

import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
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
     * Collects all currently loaded mod IDs and registered Forge namespaces so missing-mod detection
     * avoids false positives on multi-namespace mods.
     */
    private static Set<String> collectKnownNamespaces() {
        Set<String> known = new HashSet<>();
        Collections.addAll(known, "minecraft", "forge", "brigadier", "realms", "c", "fabric", "vanilla", "jing_zero");
        try {
            var modList = net.minecraftforge.fml.ModList.get();
            if (modList != null) {
                for (var mod : modList.getMods()) {
                    if (mod.getModId() != null && !mod.getModId().isBlank()) {
                        known.add(mod.getModId().toLowerCase(java.util.Locale.ROOT));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            var registries = new net.minecraftforge.registries.IForgeRegistry<?>[]{
                    net.minecraftforge.registries.ForgeRegistries.BLOCKS,
                    net.minecraftforge.registries.ForgeRegistries.ITEMS,
                    net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES,
                    net.minecraftforge.registries.ForgeRegistries.BLOCK_ENTITY_TYPES,
                    net.minecraftforge.registries.ForgeRegistries.ENCHANTMENTS,
                    net.minecraftforge.registries.ForgeRegistries.FLUIDS,
                    net.minecraftforge.registries.ForgeRegistries.MOB_EFFECTS
            };
            for (var reg : registries) {
                if (reg == null) continue;
                for (var key : reg.getKeys()) {
                    if (key != null && key.getNamespace() != null && !key.getNamespace().isBlank()) {
                        known.add(key.getNamespace().toLowerCase(java.util.Locale.ROOT));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return known;
    }

    private static String extractNamespace(String id) {
        if (id == null) return "";
        int colon = id.indexOf(':');
        if (colon <= 0) return "";
        return id.substring(0, colon).toLowerCase(java.util.Locale.ROOT);
    }

    private static boolean isUnknownNamespace(String ns, Set<String> knownNamespaces) {
        return ns != null && !ns.isEmpty() && !knownNamespaces.contains(ns);
    }

    private static int scanMissingModDataInLevelTag(
            CompoundTag levelRoot,
            Set<String> knownNamespaces,
            Set<String> outMissingNamespaces) {
        if (levelRoot == null || knownNamespaces.size() <= 8) {
            // Skip missing-mod scan if Forge ModList / registries are not initialized yet
            return 0;
        }
        int unknownCount = 0;

        // A. Data.DataPacks.Enabled ("mod:<id>")
        if (levelRoot.contains("Data", Tag.TAG_COMPOUND)) {
            CompoundTag data = levelRoot.getCompound("Data");
            if (data.contains("DataPacks", Tag.TAG_COMPOUND)) {
                CompoundTag packs = data.getCompound("DataPacks");
                if (packs.contains("Enabled", Tag.TAG_LIST)) {
                    ListTag enabled = packs.getList("Enabled", Tag.TAG_STRING);
                    for (int i = 0; i < enabled.size(); i++) {
                        String name = enabled.getString(i);
                        if (name.startsWith("mod:")) {
                            String modId = name.substring(4).toLowerCase(java.util.Locale.ROOT);
                            if (isUnknownNamespace(modId, knownNamespaces)) {
                                outMissingNamespaces.add(modId);
                                unknownCount++;
                            }
                        }
                    }
                }
            }
            // B. Data.WorldGenSettings.dimensions
            if (data.contains("WorldGenSettings", Tag.TAG_COMPOUND)) {
                CompoundTag wg = data.getCompound("WorldGenSettings");
                if (wg.contains("dimensions", Tag.TAG_COMPOUND)) {
                    CompoundTag dims = wg.getCompound("dimensions");
                    for (String dimKey : dims.getAllKeys()) {
                        String ns = extractNamespace(dimKey);
                        if (isUnknownNamespace(ns, knownNamespaces)) {
                            outMissingNamespaces.add(ns);
                            unknownCount++;
                        }
                    }
                }
            }
        }

        // C. fml.Registries.<reg>.ids[{K:"ns:path", V:id}]
        if (levelRoot.contains("fml", Tag.TAG_COMPOUND)) {
            CompoundTag fml = levelRoot.getCompound("fml");
            if (fml.contains("Registries", Tag.TAG_COMPOUND)) {
                CompoundTag regs = fml.getCompound("Registries");
                for (String regName : regs.getAllKeys()) {
                    if (!regs.contains(regName, Tag.TAG_COMPOUND)) continue;
                    CompoundTag regObj = regs.getCompound(regName);
                    if (!regObj.contains("ids", Tag.TAG_LIST)) continue;
                    ListTag ids = regObj.getList("ids", Tag.TAG_COMPOUND);
                    for (int i = 0; i < ids.size(); i++) {
                        CompoundTag entry = ids.getCompound(i);
                        String key = entry.getString("K");
                        String ns = extractNamespace(key);
                        if (isUnknownNamespace(ns, knownNamespaces)) {
                            outMissingNamespaces.add(ns);
                            unknownCount++;
                        }
                    }
                }
            }
        }
        return unknownCount;
    }

    private static int stripUnknownItemsFromList(ListTag list, Set<String> knownNamespaces, ListTag archivedOut) {
        int removed = 0;
        for (int i = list.size() - 1; i >= 0; i--) {
            Tag elem = list.get(i);
            if (!(elem instanceof CompoundTag stack)) continue;
            String id = stack.getString("id");
            String ns = extractNamespace(id);
            if (isUnknownNamespace(ns, knownNamespaces)) {
                if (archivedOut != null) {
                    archivedOut.add(stack.copy());
                }
                list.remove(i);
                removed++;
            }
        }
        return removed;
    }

    /**
     * Strips unknown-mod datapacks, dimensions, FML registry IDs, and player inventory items from
     * a {@code level.dat} root tag, optionally storing every stripped entry inside {@code archiveOut}.
     */
    private static int cleanUnknownModDataInLevelTag(
            CompoundTag levelRoot,
            Set<String> knownNamespaces,
            Set<String> removedNamespaces,
            CompoundTag archiveOut) {
        int removedTotal = 0;
        ListTag removedPacks = new ListTag();
        CompoundTag removedDims = new CompoundTag();
        CompoundTag removedRegs = new CompoundTag();
        ListTag removedItems = new ListTag();

        if (levelRoot.contains("Data", Tag.TAG_COMPOUND)) {
            CompoundTag data = levelRoot.getCompound("Data");
            if (data.contains("DataPacks", Tag.TAG_COMPOUND)) {
                CompoundTag packs = data.getCompound("DataPacks");
                if (packs.contains("Enabled", Tag.TAG_LIST)) {
                    ListTag enabled = packs.getList("Enabled", Tag.TAG_STRING);
                    for (int i = enabled.size() - 1; i >= 0; i--) {
                        String name = enabled.getString(i);
                        if (name.startsWith("mod:")) {
                            String modId = name.substring(4).toLowerCase(java.util.Locale.ROOT);
                            if (isUnknownNamespace(modId, knownNamespaces)) {
                                removedNamespaces.add(modId);
                                if (archiveOut != null) removedPacks.add(StringTag.valueOf(name));
                                enabled.remove(i);
                                removedTotal++;
                            }
                        }
                    }
                }
            }
            if (data.contains("WorldGenSettings", Tag.TAG_COMPOUND)) {
                CompoundTag wg = data.getCompound("WorldGenSettings");
                if (wg.contains("dimensions", Tag.TAG_COMPOUND)) {
                    CompoundTag dims = wg.getCompound("dimensions");
                    List<String> keys = new ArrayList<>(dims.getAllKeys());
                    for (String dimKey : keys) {
                        if ("minecraft:overworld".equals(dimKey)
                                || "minecraft:the_nether".equals(dimKey)
                                || "minecraft:the_end".equals(dimKey)) {
                            continue;
                        }
                        String ns = extractNamespace(dimKey);
                        if (isUnknownNamespace(ns, knownNamespaces)) {
                            removedNamespaces.add(ns);
                            if (archiveOut != null) {
                                Tag dTag = dims.get(dimKey);
                                if (dTag != null) removedDims.put(dimKey, dTag.copy());
                            }
                            dims.remove(dimKey);
                            removedTotal++;
                        }
                    }
                }
            }
            if (data.contains("Player", Tag.TAG_COMPOUND)) {
                CompoundTag player = data.getCompound("Player");
                if (player.contains("Inventory", Tag.TAG_LIST)) {
                    removedTotal += stripUnknownItemsFromList(
                            player.getList("Inventory", Tag.TAG_COMPOUND),
                            knownNamespaces,
                            archiveOut != null ? removedItems : null);
                }
                if (player.contains("EnderItems", Tag.TAG_LIST)) {
                    removedTotal += stripUnknownItemsFromList(
                            player.getList("EnderItems", Tag.TAG_COMPOUND),
                            knownNamespaces,
                            archiveOut != null ? removedItems : null);
                }
            }
        }

        if (levelRoot.contains("fml", Tag.TAG_COMPOUND)) {
            CompoundTag fml = levelRoot.getCompound("fml");
            if (fml.contains("Registries", Tag.TAG_COMPOUND)) {
                CompoundTag regs = fml.getCompound("Registries");
                for (String regName : new ArrayList<>(regs.getAllKeys())) {
                    if (!regs.contains(regName, Tag.TAG_COMPOUND)) continue;
                    CompoundTag regObj = regs.getCompound(regName);
                    if (!regObj.contains("ids", Tag.TAG_LIST)) continue;
                    ListTag ids = regObj.getList("ids", Tag.TAG_COMPOUND);
                    ListTag keptRemoved = (archiveOut != null) ? new ListTag() : null;
                    for (int i = ids.size() - 1; i >= 0; i--) {
                        CompoundTag entry = ids.getCompound(i);
                        String ns = extractNamespace(entry.getString("K"));
                        if (isUnknownNamespace(ns, knownNamespaces)) {
                            removedNamespaces.add(ns);
                            if (keptRemoved != null) keptRemoved.add(entry.copy());
                            ids.remove(i);
                            removedTotal++;
                        }
                    }
                    if (keptRemoved != null && !keptRemoved.isEmpty()) {
                        removedRegs.put(regName, keptRemoved);
                    }
                }
            }
        }

        if (archiveOut != null) {
            if (!removedPacks.isEmpty()) archiveOut.put("removed_datapacks", removedPacks);
            if (!removedDims.isEmpty()) archiveOut.put("removed_dimensions", removedDims);
            if (!removedRegs.isEmpty()) archiveOut.put("removed_fml_registries", removedRegs);
            if (!removedItems.isEmpty()) archiveOut.put("removed_player_items", removedItems);
        }
        return removedTotal;
    }

    /**
     * Fast pre-load forensic scan of a Minecraft world folder ({@code level.dat}, {@code playerdata/*.dat},
     * {@code region/*.mca}, and missing-mod registry/datapack/dimension references) to decide whether
     * {@code JZWorldRepairScreen} should offer interactive repair before entering the world.
     */
    public WorldCorruptionReport scanWorldCorruption(Path worldFolder) {
        List<Path> damaged = new ArrayList<>();
        int totalDat = 0;
        int corruptDat = 0;
        int totalRegions = 0;
        int totalChunksEst = 0;
        int corruptChunks = 0;
        TreeSet<String> missingModNamespaces = new TreeSet<>();
        int unknownModEntries = 0;

        if (worldFolder == null || !Files.isDirectory(worldFolder)) {
            return new WorldCorruptionReport(worldFolder, 0, 0, 0, 0, 0, damaged, List.of(), 0);
        }

        Set<String> knownNamespaces = collectKnownNamespaces();

        // 1. Check level.dat & playerdata/*.dat
        List<Path> datCandidates = new ArrayList<>();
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
                CompoundTag tag = (bytes.length >= 16) ? tryStandardDatRead(bytes) : null;
                if (tag == null) {
                    corruptDat++;
                    damaged.add(dat);
                } else if (dat.equals(levelDat)) {
                    unknownModEntries += scanMissingModDataInLevelTag(tag, knownNamespaces, missingModNamespaces);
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
                List<Path> mcas = stream.filter(p -> p.getFileName().toString().endsWith(".mca")).toList();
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
                Math.max(totalChunksEst, corruptChunks), corruptChunks, damaged,
                List.copyOf(missingModNamespaces), unknownModEntries);
    }

    /**
     * Backward-compatible overload defaulting unknown mod data to {@link UnknownModDataAction#ARCHIVE}
     * with report export enabled.
     */
    public WorldRepairSummary repairWorldFolderWithProgress(
            WorldCorruptionReport report,
            WorldRepairProgressListener listener) {
        return repairWorldFolderWithProgress(report, UnknownModDataAction.ARCHIVE, true, listener);
    }

    /**
     * Executes interactive world repair (corrupted {@code .dat}/{@code .mca} recovery + optional
     * missing-mod archive/delete cleanup + report generation) with live progress callbacks.
     */
    public WorldRepairSummary repairWorldFolderWithProgress(
            WorldCorruptionReport report,
            UnknownModDataAction modAction,
            boolean saveReport,
            WorldRepairProgressListener listener) {
        long startMs = System.currentTimeMillis();
        UnknownModDataAction effectiveModAction = modAction != null ? modAction : UnknownModDataAction.ARCHIVE;
        if (report == null || report.worldFolder() == null) {
            return new WorldRepairSummary(0, 0, 0, 0, 0L, 0L, 0, 0, false, false, null, null);
        }

        Path worldFolder = report.worldFolder();
        Path quarantineRoot = worldFolder.resolve("jingzero_quarantine");
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        List<String> reportLines = new ArrayList<>();
        reportLines.add("JingZero World & Chunk Repair Report");
        reportLines.add("World: " + worldFolder.getFileName());
        reportLines.add("Timestamp: " + stamp);
        reportLines.add("Unknown Mod Action: " + effectiveModAction.name());
        reportLines.add("------------------------------------------------------------");

        List<Path> damaged = report.damagedFiles();
        boolean processMissingMods = report.hasMissingModData();
        int totalWork = Math.max(1, damaged.size() + (processMissingMods ? 1 : 0));
        int processed = 0;
        int repairedDat = 0;
        int repairedChunks = 0;
        int unrecoverable = 0;
        boolean usedLevelOld = false;
        long nanBefore = nanValuesScrubbed.get();

        // 1. Repair damaged .dat and .mca files
        for (Path file : damaged) {
            String name = file.getFileName().toString();
            if (listener != null) {
                listener.onProgress(processed, totalWork, repairedChunks + repairedDat, unrecoverable, 0,
                        Math.max(0L, nanValuesScrubbed.get() - nanBefore), name);
            }
            if (name.endsWith(".dat")) {
                boolean isLevelDat = "level.dat".equalsIgnoreCase(name);
                NbtTreeRepairEngine.NbtRepairReport r = repairDatFile(file, true);
                if (r != null && r.root() != null) {
                    repairedDat++;
                    if (isLevelDat && r.summary() != null && r.summary().toLowerCase(java.util.Locale.ROOT).contains("old")) {
                        usedLevelOld = true;
                    }
                    reportLines.add("[OK .dat] " + name + " -> " + r.summary());
                } else {
                    unrecoverable++;
                    reportLines.add("[FAIL .dat] " + name);
                }
            } else if (name.endsWith(".mca")) {
                try {
                    byte[] raw = Files.readAllBytes(file);
                    ZstdBitstreamCarver.quarantineSnapshot(worldFolder, "region", 0, 0, raw, "corrupt_mca_header");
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
                            reportLines.add("[OK .mca] " + name + " sanitized " + fixedHere + " bad sector pointers");
                        }
                    } else {
                        Files.deleteIfExists(file);
                        repairedChunks++;
                        reportLines.add("[RESET .mca] " + name + " (truncated < 8KB, quarantined & removed)");
                    }
                } catch (Throwable t) {
                    unrecoverable++;
                    reportLines.add("[FAIL .mca] " + name + " -> " + t.getMessage());
                }
            }
            processed++;
            if (listener != null) {
                listener.onProgress(processed, totalWork, repairedChunks + repairedDat, unrecoverable, 0,
                        Math.max(0L, nanValuesScrubbed.get() - nanBefore), name);
            }
        }

        // 2. Handle missing/unknown mod data (Archive & backup OR Delete)
        int modEntriesHandled = 0;
        TreeSet<String> removedNamespaces = new TreeSet<>(report.missingModNamespaces());
        boolean archivedModData = false;
        if (processMissingMods) {
            String stepLabel = (effectiveModAction == UnknownModDataAction.ARCHIVE)
                    ? "unknown_mod_data -> archive"
                    : "unknown_mod_data -> delete";
            if (listener != null) {
                listener.onProgress(processed, totalWork, repairedChunks + repairedDat, unrecoverable, 0,
                        Math.max(0L, nanValuesScrubbed.get() - nanBefore), stepLabel);
            }
            try {
                Set<String> knownNs = collectKnownNamespaces();
                boolean doArchive = (effectiveModAction == UnknownModDataAction.ARCHIVE);
                Path archiveDir = quarantineRoot.resolve("unknown_mod_data").resolve(stamp);
                if (doArchive) {
                    Files.createDirectories(archiveDir);
                }

                Path levelDat = worldFolder.resolve("level.dat");
                if (Files.isRegularFile(levelDat)) {
                    byte[] rawBytes = Files.readAllBytes(levelDat);
                    CompoundTag levelTag = tryStandardDatRead(rawBytes);
                    if (levelTag != null) {
                        if (doArchive) {
                            Files.copy(levelDat, archiveDir.resolve("level.dat.bak"), StandardCopyOption.REPLACE_EXISTING);
                        }
                        CompoundTag archiveBag = doArchive ? new CompoundTag() : null;
                        int strippedLevel = cleanUnknownModDataInLevelTag(levelTag, knownNs, removedNamespaces, archiveBag);
                        modEntriesHandled += strippedLevel;
                        if (strippedLevel > 0) {
                            atomicWriteGzipDat(levelDat, levelTag);
                            if (doArchive && archiveBag != null && !archiveBag.isEmpty()) {
                                atomicWriteGzipDat(archiveDir.resolve("removed_level_entries.nbt"), archiveBag);
                                archivedModData = true;
                            }
                            reportLines.add("[" + effectiveModAction.name() + " level.dat] stripped "
                                    + strippedLevel + " unknown mod entries; namespaces=" + removedNamespaces);
                        }
                    }
                }

                // Also clean unknown mod items from playerdata/*.dat
                Path playerDataDir = worldFolder.resolve("playerdata");
                if (Files.isDirectory(playerDataDir)) {
                    try (var stream = Files.list(playerDataDir)) {
                        List<Path> pFiles = stream.filter(p -> p.getFileName().toString().endsWith(".dat")).toList();
                        for (Path pf : pFiles) {
                            byte[] pBytes = Files.readAllBytes(pf);
                            CompoundTag pTag = tryStandardDatRead(pBytes);
                            if (pTag == null) continue;
                            ListTag removedItems = doArchive ? new ListTag() : null;
                            int rm = 0;
                            if (pTag.contains("Inventory", Tag.TAG_LIST)) {
                                rm += stripUnknownItemsFromList(pTag.getList("Inventory", Tag.TAG_COMPOUND), knownNs, removedItems);
                            }
                            if (pTag.contains("EnderItems", Tag.TAG_LIST)) {
                                rm += stripUnknownItemsFromList(pTag.getList("EnderItems", Tag.TAG_COMPOUND), knownNs, removedItems);
                            }
                            if (rm > 0) {
                                if (doArchive) {
                                    Path pdBak = archiveDir.resolve("playerdata");
                                    Files.createDirectories(pdBak);
                                    Files.copy(pf, pdBak.resolve(pf.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                                    archivedModData = true;
                                }
                                atomicWriteGzipDat(pf, pTag);
                                modEntriesHandled += rm;
                                reportLines.add("[" + effectiveModAction.name() + " playerdata] "
                                        + pf.getFileName() + " removed " + rm + " unknown items");
                            }
                        }
                    }
                }

                if (doArchive && archivedModData) {
                    String manifest = "Timestamp: " + stamp + System.lineSeparator()
                            + "Missing Namespaces: " + removedNamespaces + System.lineSeparator()
                            + "Entries Archived & Stripped: " + modEntriesHandled + System.lineSeparator();
                    Files.writeString(archiveDir.resolve("manifest.txt"), manifest, StandardCharsets.UTF_8);
                }
            } catch (Throwable t) {
                LOGGER.warn("[DataRepairAI] Unknown mod cleanup error: {}", t.getMessage());
                reportLines.add("[WARN mod_cleanup] " + t.getMessage());
            }
            processed++;
            if (listener != null) {
                listener.onProgress(processed, totalWork, repairedChunks + repairedDat, unrecoverable, modEntriesHandled,
                        Math.max(0L, nanValuesScrubbed.get() - nanBefore), stepLabel);
            }
        }

        long elapsed = Math.max(1L, System.currentTimeMillis() - startMs);
        long nanFixed = Math.max(0L, nanValuesScrubbed.get() - nanBefore);
        int totalChunks = Math.max(report.totalChunksEstimated(), repairedChunks + unrecoverable);

        Path reportPath = null;
        if (saveReport) {
            try {
                Files.createDirectories(quarantineRoot);
                reportLines.add("------------------------------------------------------------");
                reportLines.add("Summary: chunks=" + repairedChunks + "/" + totalChunks
                        + ", dat=" + repairedDat + ", nan=" + nanFixed
                        + ", unrecoverable=" + unrecoverable
                        + ", modNamespaces=" + removedNamespaces.size()
                        + ", modEntries=" + modEntriesHandled
                        + ", archived=" + archivedModData
                        + ", usedLevelDatOld=" + usedLevelOld
                        + ", elapsedMs=" + elapsed);
                reportPath = quarantineRoot.resolve("repair_report_" + stamp + ".txt");
                Files.write(reportPath, reportLines, StandardCharsets.UTF_8);
            } catch (IOException ignored) {
            }
        }

        return new WorldRepairSummary(
                totalChunks, repairedChunks, unrecoverable, repairedDat, nanFixed, elapsed,
                removedNamespaces.size(), modEntriesHandled, archivedModData, usedLevelOld,
                quarantineRoot, reportPath);
    }

    public enum UnknownModDataAction {
        ARCHIVE,
        DELETE
    }

    @FunctionalInterface
    public interface WorldRepairProgressListener {
        void onProgress(int processedItems, int totalItems, int repairedCount, int failedCount,
                        int modEntriesCount, long nanScrubbed, String currentItemLabel);
    }

    public record WorldCorruptionReport(
            Path worldFolder,
            int totalDatFiles,
            int corruptedDatFiles,
            int totalRegionFiles,
            int totalChunksEstimated,
            int corruptedChunksDetected,
            List<Path> damagedFiles,
            List<String> missingModNamespaces,
            int unknownModEntriesCount
    ) {
        public WorldCorruptionReport(
                Path worldFolder,
                int totalDatFiles,
                int corruptedDatFiles,
                int totalRegionFiles,
                int totalChunksEstimated,
                int corruptedChunksDetected,
                List<Path> damagedFiles) {
            this(worldFolder, totalDatFiles, corruptedDatFiles, totalRegionFiles,
                    totalChunksEstimated, corruptedChunksDetected, damagedFiles, List.of(), 0);
        }

        public boolean hasCorruption() {
            return corruptedDatFiles > 0 || corruptedChunksDetected > 0;
        }

        public boolean hasMissingModData() {
            return missingModNamespaces != null && !missingModNamespaces.isEmpty();
        }
    }

    public record WorldRepairSummary(
            int totalChunks,
            int repairedChunks,
            int unrecoverableChunks,
            int repairedDatFiles,
            long nanScrubbed,
            long elapsedMs,
            int missingModNamespacesHandled,
            int unknownModEntriesHandled,
            boolean unknownModDataArchived,
            boolean usedLevelDatOldFallback,
            Path quarantineDir,
            Path reportFilePath
    ) {
    }
}
