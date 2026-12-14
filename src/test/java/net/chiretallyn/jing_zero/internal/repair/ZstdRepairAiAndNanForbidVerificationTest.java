package net.chiretallyn.jing_zero.internal.repair;

import net.chiretallyn.jing_zero.core.exceptions.ChunkCorruptionException;
import net.chiretallyn.jing_zero.ffm.UniversalNativeFastBridge;
import net.chiretallyn.jing_zero.repair.ChunkSpatialAiReconstructor;
import net.chiretallyn.jing_zero.repair.DataRepairAiCoordinator;
import net.chiretallyn.jing_zero.repair.NbtTreeRepairEngine;
import net.chiretallyn.jing_zero.repair.ZstdBitstreamCarver;
import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.chiretallyn.jing_zero.world.storage.SqliteWalChunkStorage;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.GZIPOutputStream;

/**
 * Comprehensive verification suite for:
 * 1. Zstandard Chunk Compression Pipeline (Tier 6/15 FFM, reusable CCtx/DCtx, XXH32 checksum, magic 0xFD2FB528, .jzpack parity)
 * 2. 4-Stage Chunk &amp; Data Repair AI (Quarantine, Zstd DStream carving, Structural NBT backtracking, MKL RBF + TBB Spatial Reconstruction)
 * 3. General Minecraft NaN Forbid Firewall (.dat read/write scrubbing, Tick Skew clamping, Entity/Health/Matrix sanitization)
 */
public final class ZstdRepairAiAndNanForbidVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero Zstd Pipeline, 4-Stage Repair AI & NaN Forbid Verification Suite");
        System.out.println("================================================================================");

        runTest("1. Zstd Pipeline Level 1..22, Magic 0xFD2FB528 & Bit-Flip Rejection",
                ZstdRepairAiAndNanForbidVerificationTest::testZstdCompressVerifyLevels);
        runTest("2. SQLite WAL + .jzpack Solid Pack/Unpack Parity & Multi-Thread Stress",
                ZstdRepairAiAndNanForbidVerificationTest::testSqliteWalAndJzpackParity);
        runTest("3. Repair AI Stage 1-2: Quarantine & Zstd DStream Bitstream Carving",
                ZstdRepairAiAndNanForbidVerificationTest::testZstdBitstreamCarver);
        runTest("4. Repair AI Stage 3: Structural NBT Backtracking & Resync",
                ZstdRepairAiAndNanForbidVerificationTest::testNbtTreeRepairBacktracking);
        runTest("5. Repair AI Stage 4: MKL RBF + TBB Spatial Reconstruction & Self-Heal",
                ZstdRepairAiAndNanForbidVerificationTest::testSpatialAiReconstructionAndWalHeal);
        runTest("6. Damaged chunks.jzpack Archive Forensic Recovery",
                ZstdRepairAiAndNanForbidVerificationTest::testDamagedJzpackSalvage);
        runTest("7. Damaged & NaN-Poisoned .dat Recovery (level.dat / playerdata)",
                ZstdRepairAiAndNanForbidVerificationTest::testDatFileRepairAndNanScrub);
        runTest("8. General NaN Forbid Firewall (Tick Skew, Entity Bounds, Matrices & Quats)",
                ZstdRepairAiAndNanForbidVerificationTest::testGeneralNanForbidFirewall);

        System.out.println("================================================================================");
        System.out.printf("  TEST RESULTS: Passed: %d | Failed: %d%n", passed, failed);
        System.out.println("================================================================================");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void runTest(String name, ThrowingRunnable body) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            body.run();
            System.out.println("PASSED");
            passed++;
        } catch (Throwable t) {
            System.out.println("FAILED: " + t);
            t.printStackTrace(System.out);
            failed++;
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static CompoundTag buildSyntheticChunkTag(int cx, int cz, double slopeBaseY) {
        int[] heights = new int[256];
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                double wx = cx * 16.0 + lx;
                double wz = cz * 16.0 + lz;
                heights[(lz << 4) | lx] = (int) Math.round(slopeBaseY + 0.25 * wx - 0.18 * wz);
            }
        }
        return buildChunkFromHeights(cx, cz, heights, "minecraft:grass_block", "minecraft:dirt", "minecraft:plains");
    }

    private static CompoundTag buildChunkFromHeights(
            int cx, int cz, int[] heights256, String surfaceBlock, String subBlock, String biome) {
        CompoundTag root = new CompoundTag();
        root.putInt("DataVersion", ChunkSpatialAiReconstructor.MC_1201_DATA_VERSION);
        root.putInt("xPos", cx);
        root.putInt("yPos", -4);
        root.putInt("zPos", cz);
        root.putString("Status", "minecraft:full");
        root.putByte("isLightOn", (byte) 1);

        ListTag sections = new ListTag();
        for (int sy = 0; sy <= 5; sy++) {
            CompoundTag sec = new CompoundTag();
            sec.putByte("Y", (byte) sy);
            CompoundTag bs = new CompoundTag();
            ListTag pal = new ListTag();
            for (String b : new String[]{"minecraft:air", surfaceBlock, subBlock, "minecraft:stone"}) {
                CompoundTag pe = new CompoundTag();
                pe.putString("Name", b);
                pal.add(pe);
            }
            bs.put("palette", pal);

            int[] idx = new int[4096];
            int baseY = sy * 16;
            for (int ly = 0; ly < 16; ly++) {
                int wy = baseY + ly;
                for (int c = 0; c < 256; c++) {
                    int h = heights256[c];
                    int pIdx;
                    if (wy < h - 3) pIdx = 3;
                    else if (wy < h) pIdx = 2;
                    else if (wy == h) pIdx = 1;
                    else pIdx = 0;
                    idx[(ly << 8) | c] = pIdx;
                }
            }
            bs.putLongArray("data", ChunkSpatialAiReconstructor.packSimpleBitStorage(idx, 4));
            sec.put("block_states", bs);

            CompoundTag biomes = new CompoundTag();
            ListTag bPal = new ListTag();
            bPal.add(StringTag.valueOf(biome));
            biomes.put("palette", bPal);
            sec.put("biomes", biomes);
            sections.add(sec);
        }
        root.put("sections", sections);
        root.put("Heightmaps", new CompoundTag());
        root.put("block_entities", new ListTag());
        root.put("entities", new ListTag());
        return root;
    }

    private static byte[] serializeTag(CompoundTag tag) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            NbtIo.write(tag, dos);
        }
        return baos.toByteArray();
    }

    private static CompoundTag deserializeTag(byte[] bytes) throws IOException {
        try (DataInputStream dis = new DataInputStream(new java.io.ByteArrayInputStream(bytes))) {
            return NbtIo.read(dis);
        }
    }

    private static int extractSurfaceYAt(CompoundTag chunkTag, int lx, int lz) {
        ListTag secs = chunkTag.getList("sections", Tag.TAG_COMPOUND);
        int topSolid = Integer.MIN_VALUE;
        for (int i = 0; i < secs.size(); i++) {
            CompoundTag sec = secs.getCompound(i);
            int sy = sec.getByte("Y");
            CompoundTag bs = sec.getCompound("block_states");
            ListTag pal = bs.getList("palette", Tag.TAG_COMPOUND);
            if (pal.isEmpty()) continue;
            if (pal.size() == 1) {
                String n = pal.getCompound(0).getString("Name");
                if (!"minecraft:air".equals(n)) topSolid = Math.max(topSolid, sy * 16 + 15);
                continue;
            }
            int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(pal.size() - 1));
            int[] decoded = new int[4096];
            ChunkSpatialAiReconstructor.unpackSimpleBitStorage(bs.getLongArray("data"), bits, 4096, decoded);
            for (int ly = 15; ly >= 0; ly--) {
                int p = decoded[(ly << 8) | (lz << 4) | lx];
                if (p >= 0 && p < pal.size() && !"minecraft:air".equals(pal.getCompound(p).getString("Name"))) {
                    topSolid = Math.max(topSolid, sy * 16 + ly);
                    break;
                }
            }
        }
        return topSolid;
    }

    private static void testZstdCompressVerifyLevels() throws Exception {
        assertTrue(UniversalNativeFastBridge.isZstdFastAvailable(), "Zstd fast bridge must be available");
        assertTrue(UniversalNativeFastBridge.isZstdCtxAvailable(), "Zstd CCtx/DCtx fast handles must be bound");

        byte[] payload = serializeTag(buildSyntheticChunkTag(3, -2, 70.0));
        // Also test >256 KB Tier 15 safepoint payload
        byte[] largePayload = new byte[340_000];
        for (int i = 0; i < largePayload.length; i++) {
            largePayload[i] = (byte) ((i * 31) ^ (i >>> 7));
        }

        for (int lvl : new int[]{1, 3, 9, 19, 22}) {
            byte[] comp = SqliteWalChunkStorage.zstdCompress(payload, lvl);
            assertTrue(ZstdBitstreamCarver.hasZstdMagicAt(comp, 0), "Missing Zstd magic 0xFD2FB528 at level " + lvl);
            byte[] roundtrip = SqliteWalChunkStorage.zstdDecompress(comp, payload.length);
            assertTrue(Arrays.equals(payload, roundtrip), "Zstd roundtrip mismatch at level " + lvl);

            // Corrupt 1 byte inside compressed payload body -> must fail checksum/decode
            byte[] corrupted = comp.clone();
            int mid = Math.max(6, corrupted.length - 5);
            corrupted[mid] ^= 0x5A;
            boolean threw = false;
            try {
                SqliteWalChunkStorage.zstdDecompress(corrupted, payload.length);
            } catch (RuntimeException expected) {
                threw = true;
            }
            assertTrue(threw, "Bit flip in Zstd payload at level " + lvl + " was not rejected!");
        }

        byte[] largeComp = SqliteWalChunkStorage.zstdCompress(largePayload, 6);
        byte[] largeOut = SqliteWalChunkStorage.zstdDecompress(largeComp, largePayload.length);
        assertTrue(Arrays.equals(largePayload, largeOut), "Large >256KB Tier 15 Zstd roundtrip failed");
    }

    private static void testSqliteWalAndJzpackParity() throws Exception {
        Path tmpDir = Files.createTempDirectory("jz_zstd_pack_test_");
        try {
            int count = 24;
            byte[][] expected = new byte[count][];
            for (int i = 0; i < count; i++) {
                expected[i] = serializeTag(buildSyntheticChunkTag(i - 12, (i * 3) % 7, 64.0 + i));
            }

            try (SqliteWalChunkStorage store = new SqliteWalChunkStorage(tmpDir, false)) {
                ExecutorService pool = Executors.newFixedThreadPool(4);
                List<Callable<Void>> tasks = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    final int idx = i;
                    tasks.add(() -> {
                        store.writeRawChunk(idx - 12, (idx * 3) % 7, expected[idx], 3);
                        return null;
                    });
                }
                for (Future<Void> f : pool.invokeAll(tasks)) {
                    f.get();
                }
                pool.shutdown();
                assertTrue(store.countChunks() == count, "Expected " + count + " chunks in SQLite WAL");
                store.closeAndFinalPack(6);
            }

            Path packFile = tmpDir.resolve(SqliteWalChunkStorage.FINAL_PACK_FILE_NAME);
            assertTrue(Files.isRegularFile(packFile), "chunks.jzpack must exist after solid final pack");
            assertTrue(!Files.exists(tmpDir.resolve(SqliteWalChunkStorage.SQLITE_FILE_NAME)),
                    "Live chunks.sqlite must be cleaned up after verified final pack");

            // Re-open to trigger automatic unpack into SQLite WAL
            try (SqliteWalChunkStorage reopened = new SqliteWalChunkStorage(tmpDir, false)) {
                assertTrue(!Files.exists(packFile), "chunks.jzpack must unpack cleanly on open");
                assertTrue(reopened.countChunks() == count, "Chunk count mismatch after unpack");
                for (int i = 0; i < count; i++) {
                    byte[] actual = reopened.readRawChunk(i - 12, (i * 3) % 7);
                    assertTrue(Arrays.equals(expected[i], actual), "Data mismatch after pack/unpack at idx=" + i);
                }
            }
        } finally {
            deleteDirRecursive(tmpDir);
        }
    }

    private static void testZstdBitstreamCarver() throws Exception {
        Path tmpDir = Files.createTempDirectory("jz_carver_test_");
        try {
            CompoundTag bigTag = buildSyntheticChunkTag(4, -5, 68.0);
            // Multi-block payload (>190 KB mixed entropy) so Zstd emits multiple 128 KB blocks;
            // truncating the final tail bytes preserves intact preceding Zstd blocks!
            byte[] padA = new byte[100_000];
            byte[] padB = new byte[100_000];
            for (int i = 0; i < padA.length; i++) {
                padA[i] = (byte) ((i * 73 + 17) ^ (i >>> 5));
                padB[i] = (byte) ((i * 131 + 3) ^ (i >>> 6));
            }
            bigTag.putByteArray("PaddingA", padA);
            bigTag.putByteArray("PaddingB", padB);
            byte[] raw = serializeTag(bigTag);
            byte[] comp = SqliteWalChunkStorage.zstdCompress(raw, 3);

            // 1. Prepend 19 junk bytes & truncate tail 160 bytes
            byte[] shiftedTruncated = new byte[19 + comp.length - 160];
            Arrays.fill(shiftedTruncated, 0, 19, (byte) 0xAB);
            System.arraycopy(comp, 0, shiftedTruncated, 19, comp.length - 160);

            ZstdBitstreamCarver.CarveResult res = ZstdBitstreamCarver.carveAndDecompress(shiftedTruncated, raw.length);
            assertTrue(res.hasUsableData(), "ZstdBitstreamCarver failed to salvage shifted/truncated Zstd frame: " + res.diagnostics());
            assertTrue(res.frameOffset() == 19, "Expected frame offset 19, got " + res.frameOffset());
            assertTrue(res.data().length >= 32_768, "Salvaged too few prefix bytes: " + res.data().length);

            Path qSnap = ZstdBitstreamCarver.quarantineSnapshot(tmpDir, "unit_carve", 4, -5, shiftedTruncated, "test");
            assertTrue(qSnap != null && Files.isRegularFile(qSnap), "Quarantine binary snapshot not created");
        } finally {
            deleteDirRecursive(tmpDir);
        }
    }

    private static void testNbtTreeRepairBacktracking() throws Exception {
        CompoundTag src = buildSyntheticChunkTag(2, 7, 72.0);
        CompoundTag badEntity = new CompoundTag();
        ListTag pos = new ListTag();
        pos.add(DoubleTag.valueOf(Double.NaN));
        pos.add(DoubleTag.valueOf(Double.POSITIVE_INFINITY));
        pos.add(DoubleTag.valueOf(42.5));
        badEntity.put("Pos", pos);
        badEntity.put("Health", FloatTag.valueOf(Float.NaN));
        ListTag entities = new ListTag();
        entities.add(badEntity);
        src.put("entities", entities);

        byte[] raw = serializeTag(src);
        // Truncate tail 220 bytes abruptly (no final TAG_End terminators!)
        byte[] truncated = Arrays.copyOf(raw, raw.length - 220);

        NbtTreeRepairEngine.NbtRepairReport report = NbtTreeRepairEngine.parseAndRepair(truncated);
        assertTrue(report.isUsable(), "NBT backtracking repair failed: " + report.summary());
        CompoundTag fixed = report.root();
        assertTrue(fixed.getInt("xPos") == 2 && fixed.getInt("zPos") == 7, "Recovered xPos/zPos lost");
        assertTrue("minecraft:full".equals(fixed.getString("Status")), "Recovered Status lost");
        assertTrue(fixed.contains("sections", Tag.TAG_LIST), "Recovered sections subtree lost");
        assertTrue(!fixed.getList("sections", Tag.TAG_COMPOUND).isEmpty(), "Sections list empty after repair");
    }

    private static void testSpatialAiReconstructionAndWalHeal() throws Exception {
        Path tmpDir = Files.createTempDirectory("jz_spatial_ai_test_");
        try {
            // Write 8 valid neighbor chunks around (0, 0) following smooth sloped terrain h = 68 + 0.25*x - 0.18*z
            int[][] neighbors = {{-1, -1}, {0, -1}, {1, -1}, {-1, 0}, {1, 0}, {-1, 1}, {0, 1}, {1, 1}};
            try (SqliteWalChunkStorage store = new SqliteWalChunkStorage(tmpDir, false)) {
                for (int[] nc : neighbors) {
                    CompoundTag nTag = buildSyntheticChunkTag(nc[0], nc[1], 68.0);
                    store.writeRawChunk(nc[0], nc[1], serializeTag(nTag), 3);
                }
                // Write a valid dummy chunk at (0,0), then directly corrupt its BLOB in SQLite!
                store.writeRawChunk(0, 0, serializeTag(buildSyntheticChunkTag(0, 0, 68.0)), 3);
                store.closeWithoutFinalPack();
            }

            // Corrupt ONLY chunk (0,0) in chunks.sqlite directly via JDBC so Zstd magic + payload are garbage
            String url = "jdbc:sqlite:" + tmpDir.resolve(SqliteWalChunkStorage.SQLITE_FILE_NAME).toAbsolutePath();
            try (Connection c = org.sqlite.JDBC.createConnection(url, new Properties());
                 PreparedStatement ps = c.prepareStatement("UPDATE chunks SET payload = ?, crc32 = 123456 WHERE chunk_key = 0")) {
                byte[] garbage = "TOTALLY_CORRUPTED_ZEROED_CHUNK_SECTOR".getBytes(StandardCharsets.UTF_8);
                ps.setBytes(1, garbage);
                ps.executeUpdate();
            }

            try (SqliteWalChunkStorage store = new SqliteWalChunkStorage(tmpDir, false)) {
                boolean isolationWorked = false;
                try {
                    store.readRawChunk(0, 0);
                } catch (ChunkCorruptionException expected) {
                    isolationWorked = true;
                }
                assertTrue(isolationWorked, "Strict readRawChunk must isolate & report corruption");

                // Now trigger full 4-stage AI recovery + WAL self-heal!
                byte[] healedBytes = store.readRawChunkRecovered(0, 0);
                assertTrue(healedBytes != null && healedBytes.length > 0, "Recovery returned null/empty bytes");
                CompoundTag healedTag = deserializeTag(healedBytes);
                assertTrue(healedTag.getInt("xPos") == 0 && healedTag.getInt("zPos") == 0, "Healed xPos/zPos invalid");
                assertTrue("minecraft:full".equals(healedTag.getString("Status")), "Healed Status invalid");
                assertTrue(healedTag.getList("sections", Tag.TAG_COMPOUND).size() >= 6, "Expected synthesized sections");

                // Measure spatial terrain accuracy at seam and interior vs true plane y = 68 + 0.25*x - 0.18*z
                double absErrSum = 0.0;
                int samples = 0;
                for (int lz = 0; lz < 16; lz += 3) {
                    for (int lx = 0; lx < 16; lx += 3) {
                        int predY = extractSurfaceYAt(healedTag, lx, lz);
                        double truthY = 68.0 + 0.25 * lx - 0.18 * lz;
                        absErrSum += Math.abs(predY - truthY);
                        samples++;
                    }
                }
                double mae = absErrSum / samples;
                assertTrue(mae < 2.5, "MKL RBF spatial heightfield error too high: MAE=" + mae);

                // Verify WAL self-heal persisted back so subsequent strict readRawChunk succeeds!
                byte[] persisted = store.readRawChunk(0, 0);
                assertTrue(Arrays.equals(healedBytes, persisted), "Self-healed chunk did not persist in SQLite WAL");
            }
            assertTrue(Files.isDirectory(tmpDir.resolve("jingzero_quarantine")),
                    "Forensic quarantine dir must exist after recovery");
        } finally {
            deleteDirRecursive(tmpDir);
        }
    }

    private static void testDamagedJzpackSalvage() throws Exception {
        Path tmpDir = Files.createTempDirectory("jz_pack_salvage_");
        try {
            int count = 8;
            byte[][] expected = new byte[count][];
            try (SqliteWalChunkStorage store = new SqliteWalChunkStorage(tmpDir, false)) {
                for (int i = 0; i < count; i++) {
                    expected[i] = serializeTag(buildSyntheticChunkTag(i, 0, 64.0));
                    store.writeRawChunk(i, 0, expected[i], 3);
                }
                store.closeAndFinalPack(3);
            }

            // Corrupt outer JZPK header version field (offset 4..7) & outer CRC (offset 16..19)
            Path packFile = tmpDir.resolve(SqliteWalChunkStorage.FINAL_PACK_FILE_NAME);
            byte[] packBytes = Files.readAllBytes(packFile);
            packBytes[7] = (byte) 99;  // bogus PACK_VERSION
            packBytes[16] ^= 0x7F;     // bogus outer bundle CRC
            Files.write(packFile, packBytes);

            // Opening storage should trigger forensic salvage of the inner Zstd stream cleanly
            try (SqliteWalChunkStorage recoveredStore = new SqliteWalChunkStorage(tmpDir, false)) {
                assertTrue(recoveredStore.countChunks() == count,
                        "Expected all " + count + " chunks salvaged from damaged .jzpack, got " + recoveredStore.countChunks());
                for (int i = 0; i < count; i++) {
                    assertTrue(Arrays.equals(expected[i], recoveredStore.readRawChunk(i, 0)),
                            "Salvaged chunk mismatch at cx=" + i);
                }
            }
        } finally {
            deleteDirRecursive(tmpDir);
        }
    }

    private static void testDatFileRepairAndNanScrub() throws Exception {
        Path tmpDir = Files.createTempDirectory("jz_dat_repair_");
        try {
            CompoundTag playerDat = new CompoundTag();
            ListTag pos = new ListTag();
            pos.add(DoubleTag.valueOf(Double.NaN));
            pos.add(DoubleTag.valueOf(Double.NEGATIVE_INFINITY));
            pos.add(DoubleTag.valueOf(9.0e9)); // far beyond 30M world border
            playerDat.put("Pos", pos);

            ListTag motion = new ListTag();
            motion.add(DoubleTag.valueOf(Double.POSITIVE_INFINITY));
            motion.add(DoubleTag.valueOf(Double.NaN));
            motion.add(DoubleTag.valueOf(-5000.0));
            playerDat.put("Motion", motion);

            ListTag rot = new ListTag();
            rot.add(FloatTag.valueOf(Float.NaN));
            rot.add(FloatTag.valueOf(900_000.0f));
            playerDat.put("Rotation", rot);
            playerDat.put("Health", FloatTag.valueOf(Float.NaN));
            playerDat.put("FallDistance", FloatTag.valueOf(Float.POSITIVE_INFINITY));

            Path datPath = tmpDir.resolve("player_corrupt.dat");
            ByteArrayOutputStream gzBaos = new ByteArrayOutputStream();
            try (DataOutputStream dos = new DataOutputStream(new GZIPOutputStream(gzBaos))) {
                NbtIo.write(playerDat, dos);
            }
            byte[] gzBytes = gzBaos.toByteArray();
            Files.write(datPath, gzBytes);

            NbtTreeRepairEngine.NbtRepairReport rep = DataRepairAiCoordinator.getInstance().repairDatFile(datPath, true);
            assertTrue(rep.isUsable() && rep.nanValuesFixed() >= 5, "Expected NaN scrubbing on .dat, got: " + rep);

            CompoundTag loaded;
            try (DataInputStream dis = new DataInputStream(new java.util.zip.GZIPInputStream(new FileInputStream(datPath.toFile())))) {
                loaded = NbtIo.read(dis);
            }
            ListTag loadedPos = loaded.getList("Pos", Tag.TAG_DOUBLE);
            for (int i = 0; i < 3; i++) {
                double v = loadedPos.getDouble(i);
                assertTrue(Double.isFinite(v) && Math.abs(v) <= NaNForbidEngine.MAX_WORLD_COORD,
                        "Loaded Pos[" + i + "] not finite/clamped: " + v);
            }
            float health = loaded.getFloat("Health");
            assertTrue(Float.isFinite(health) && health > 0.0f, "Loaded Health must be finite positive, got " + health);

            // Also verify truncated GZip .dat structural salvage (real MC level.dat schema: single root "Data" compound)
            Path truncDat = tmpDir.resolve("level_truncated.dat");
            CompoundTag bigDat = new CompoundTag();
            CompoundTag dataSub = new CompoundTag();
            dataSub.putString("LevelName", "RepairWorld");
            dataSub.putLong("Time", 123456L);
            for (int k = 0; k < 8; k++) {
                byte[] block = new byte[16_384];
                for (int i = 0; i < block.length; i++) {
                    block[i] = (byte) ((i * (97 + k) + 11) ^ (i >>> 6));
                }
                dataSub.putByteArray("CustomWorldData_" + k, block);
            }
            bigDat.put("Data", dataSub);
            ByteArrayOutputStream bigGz = new ByteArrayOutputStream();
            try (DataOutputStream dos = new DataOutputStream(new GZIPOutputStream(bigGz))) {
                NbtIo.write(bigDat, dos);
            }
            byte[] fullGz = bigGz.toByteArray();
            Files.write(truncDat, Arrays.copyOf(fullGz, Math.max(256, fullGz.length - 512)));

            NbtTreeRepairEngine.NbtRepairReport truncRep = DataRepairAiCoordinator.getInstance().repairDatFile(truncDat, true);
            assertTrue(truncRep.isUsable() && "RepairWorld".equals(truncRep.root().getCompound("Data").getString("LevelName")),
                    "Failed rescuing truncated gzipped .dat LevelName: " + truncRep.summary());
        } finally {
            deleteDirRecursive(tmpDir);
        }
    }

    private static void testGeneralNanForbidFirewall() {
        NaNForbidEngine.resetStats();

        assertTrue(NaNForbidEngine.clampTickElapsedMs(-2500L) == 0L, "Negative tick skew must clamp to 0");
        assertTrue(NaNForbidEngine.clampTickElapsedMs(500_000L) == NaNForbidEngine.MAX_TICK_MS_JUMP,
                "Huge clock jump must clamp to MAX_TICK_MS_JUMP");
        float dtNan = NaNForbidEngine.clampTickDeltaSec(Float.NaN, NaNForbidEngine.Domain.TICK_SKEW);
        assertTrue(Float.isFinite(dtNan) && dtNan > 0.0f, "NaN dtSec not sanitized");

        assertTrue(NaNForbidEngine.sanitizeHealth(Float.NaN, 20.0f, NaNForbidEngine.Domain.LIVING_HEALTH_ATTR) == 20.0f,
                "NaN health must restore safely");
        assertTrue(NaNForbidEngine.sanitizeCoord(Double.POSITIVE_INFINITY, NaNForbidEngine.Domain.ENTITY_POS) == 0.0,
                "+Inf coord must reset cleanly");

        float[] mat = new float[16];
        mat[7] = Float.NaN;
        NaNForbidEngine.sanitizeMatrix16(mat, true);
        assertTrue(Float.isFinite(mat[7]) && mat[0] == 1.0f && mat[15] == 1.0f, "NaN matrix must reset to identity");

        float[] quat = new float[]{0.0f, 0.0f, 0.0f, 0.0f};
        NaNForbidEngine.sanitizeQuaternion4(quat);
        assertTrue(quat[3] == 1.0f, "Degenerate zero quaternion must reset to w=1 identity");

        assertTrue(NaNForbidEngine.getTotalBlockedCount() >= 5L, "Violation telemetry did not increment");
    }

    private static void deleteDirRecursive(Path dir) throws IOException {
        if (dir == null || !Files.exists(dir)) return;
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Throwable;
    }
}
